package io.github.mikhasrahulia.pixelclock.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.Ringtone
import android.media.RingtoneManager
import android.net.Uri
import android.os.IBinder
import android.os.PowerManager
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.mikhasrahulia.pixelclock.R
import io.github.mikhasrahulia.pixelclock.data.AlarmRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin

class AlarmService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var mediaPlayer: MediaPlayer? = null
    private var fallbackRingtone: Ringtone? = null
    private var synthToneJob: Job? = null
    private var vibrator: Vibrator? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var audioFocusRequest: AudioFocusRequest? = null
    private var volumeRampJob: Job? = null
    private var hapticLoopJob: Job? = null
    private var autoSilenceJob: Job? = null
    private var isStopped = false
    private var isDucked = false
    private var currentVolume = INITIAL_VOLUME

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                isDucked = true
                runCatching { mediaPlayer?.setVolume(0.6f, 0.6f) }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                isDucked = false
                runCatching { mediaPlayer?.setVolume(currentVolume, currentVolume) }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        runCatching {
            val powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = powerManager.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "pixelclock:alarm_wakelock"
            ).apply {
                acquire(AUTO_SILENCE_MILLIS + 30_000L)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null || intent.action == ACTION_STOP_ALARM) {
            cleanUpAndStop()
            return START_NOT_STICKY
        }

        val alarmId = intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_ID).orEmpty()
        val alarmLabel = intent.getStringExtra(AlarmScheduler.EXTRA_ALARM_LABEL).orEmpty()
        val alarm = AlarmRepository.getInstance(applicationContext).getAlarmById(alarmId)

        val notification = buildAlarmNotification(alarmId, alarmLabel)
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
        )

        val soundUri = alarm?.soundUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
        startAlarmAudio(soundUri)

        if (alarm?.vibrate != false) {
            startPixelHaptics()
        }

        scheduleAutoSilence()
        return START_NOT_STICKY
    }

    private fun scheduleAutoSilence() {
        autoSilenceJob?.cancel()
        autoSilenceJob = scope.launch {
            delay(AUTO_SILENCE_MILLIS)
            sendBroadcast(Intent(AlarmScheduler.ACTION_ALARM_DISMISSED).setPackage(packageName))
            cleanUpAndStop()
        }
    }

    private fun startAlarmAudio(customUri: Uri?) {
        if (mediaPlayer?.isPlaying == true || fallbackRingtone?.isPlaying == true || synthToneJob?.isActive == true) {
            return
        }

        val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val alarmVol = audioManager.getStreamVolume(AudioManager.STREAM_ALARM)
        val mediaVol = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val usage = if (alarmVol == 0 && mediaVol > 0) {
            AudioAttributes.USAGE_MEDIA
        } else {
            AudioAttributes.USAGE_ALARM
        }

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(usage)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .setHapticChannelsMuted(false)
            .build()

        runCatching {
            audioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(audioAttributes)
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
            audioManager.requestAudioFocus(audioFocusRequest!!)
        }

        val candidates = listOfNotNull(
            customUri,
            RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE),
            RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        ).distinct()

        tryNextUri(candidates, index = 0, audioAttributes = audioAttributes)
    }

    private fun tryNextUri(
        candidates: List<Uri>,
        index: Int,
        audioAttributes: AudioAttributes
    ) {
        if (isStopped) return
        if (index >= candidates.size) {
            startSynthesizedAlarmTone(audioAttributes)
            return
        }
        val uri = candidates[index]
        try {
            val mp = MediaPlayer()
            mp.setDataSource(applicationContext, uri)
            mp.setAudioAttributes(audioAttributes)
            currentVolume = INITIAL_VOLUME
            mp.setVolume(INITIAL_VOLUME, INITIAL_VOLUME)
            mp.isLooping = true
            mp.setOnPreparedListener { player ->
                if (isStopped) {
                    runCatching { player.release() }
                } else {
                    runCatching {
                        player.start()
                        startVolumeCrescendo(player)
                    }.onFailure {
                        Log.w(TAG, "MediaPlayer start failed for $uri", it)
                        runCatching { player.release() }
                        mediaPlayer = null
                        tryNextUri(candidates, index + 1, audioAttributes)
                    }
                }
            }
            mp.setOnErrorListener { failedPlayer, _, _ ->
                runCatching { failedPlayer.release() }
                if (mediaPlayer === failedPlayer) mediaPlayer = null
                tryNextUri(candidates, index + 1, audioAttributes)
                true
            }
            mediaPlayer = mp
            mp.prepareAsync()
        } catch (e: Exception) {
            Log.w(TAG, "MediaPlayer setup failed for $uri, trying next", e)
            mediaPlayer = null
            if (index + 1 < candidates.size) {
                tryNextUri(candidates, index + 1, audioAttributes)
            } else {
                startFallbackRingtone(uri, audioAttributes)
            }
        }
    }

    private fun startVolumeCrescendo(player: MediaPlayer) {
        volumeRampJob?.cancel()
        volumeRampJob = scope.launch {
            val steps = 7
            for (i in 1..steps) {
                delay(500L)
                if (isStopped) break
                val t = i.toFloat() / steps
                val gain = (INITIAL_VOLUME + (1.0f - INITIAL_VOLUME) * t).coerceIn(INITIAL_VOLUME, 1.0f)
                currentVolume = gain
                if (!isDucked) {
                    runCatching { player.setVolume(gain, gain) }
                }
            }
        }
    }

    private fun startFallbackRingtone(alertUri: Uri, audioAttributes: AudioAttributes) {
        if (isStopped || fallbackRingtone?.isPlaying == true) return
        val fallbackUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: alertUri
        val started = runCatching {
            val rt = RingtoneManager.getRingtone(applicationContext, fallbackUri)
            if (rt != null) {
                rt.isLooping = true
                rt.audioAttributes = audioAttributes
                rt.play()
                fallbackRingtone = rt
                rt.isPlaying
            } else {
                false
            }
        }.getOrDefault(false)

        if (!started) {
            startSynthesizedAlarmTone(audioAttributes)
        }
    }

    /**
     * Last-resort guaranteed audible alarm tone via AudioTrack if all system ringtone URIs fail.
     */
    private fun startSynthesizedAlarmTone(audioAttributes: AudioAttributes) {
        if (isStopped || synthToneJob?.isActive == true) return
        synthToneJob = scope.launch(Dispatchers.IO) {
            val sampleRate = 22050
            val beepSamples = sampleRate / 4 // 250ms beep
            val pauseSamples = sampleRate / 6 // 166ms gap
            val pcm = ShortArray(beepSamples) { i ->
                val t = i.toDouble() / sampleRate
                val env = when {
                    i < 220 -> i / 220.0
                    i > beepSamples - 220 -> (beepSamples - i) / 220.0
                    else -> 1.0
                }
                val wave = 0.6 * sin(2.0 * PI * 880.0 * t) + 0.4 * sin(2.0 * PI * 1320.0 * t)
                (wave * env * Short.MAX_VALUE * 0.75).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
            }
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(beepSamples * 2)

            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(audioAttributes)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            }.getOrNull() ?: return@launch

            try {
                track.play()
                val silence = ShortArray(pauseSamples)
                while (isActive && !isStopped) {
                    track.write(pcm, 0, pcm.size)
                    track.write(silence, 0, silence.size)
                    track.write(pcm, 0, pcm.size)
                    delay(450L)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Synthesized alarm tone stopped", e)
            } finally {
                runCatching { track.stop() }
                runCatching { track.release() }
            }
        }
    }

    /**
     * Pixel 7 Pro X-axis Linear Resonant Actuator (LRA) haptics.
     * Uses crisp VibrationEffect.Composition primitives with USAGE_ALARM so DND/Bedtime never mutes it.
     */
    private fun startPixelHaptics() {
        if (hapticLoopJob?.isActive == true) return
        val vib = (getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        vibrator = vib
        val attrs = VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM)

        val supportsPrimitives = vib.areAllPrimitivesSupported(
            VibrationEffect.Composition.PRIMITIVE_SLOW_RISE,
            VibrationEffect.Composition.PRIMITIVE_THUD,
            VibrationEffect.Composition.PRIMITIVE_TICK
        )

        if (supportsPrimitives) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_SLOW_RISE, 0.75f, 0)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 1.0f, 60)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, 0.9f, 140)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 1.0f, 140)
                .compose()
            hapticLoopJob = scope.launch {
                while (isActive && !isStopped) {
                    runCatching { vib.vibrate(effect, attrs) }
                    delay(1450L)
                }
            }
        } else if (vib.hasAmplitudeControl()) {
            val timings = longArrayOf(0, 120, 80, 260, 120, 340, 680)
            val amplitudes = intArrayOf(0, 110, 0, 210, 0, 255, 0)
            runCatching {
                vib.vibrate(VibrationEffect.createWaveform(timings, amplitudes, 0), attrs)
            }
        } else {
            runCatching {
                vib.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 600, 500), 0), attrs)
            }
        }
    }

    private fun buildAlarmNotification(alarmId: String, label: String): Notification {
        val fullScreenIntent = Intent(this, AlarmRingingActivity::class.java).apply {
            putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarmId)
            putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, label)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val fullScreenPendingIntent = PendingIntent.getActivity(
            this,
            alarmId.hashCode() + 500,
            fullScreenIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = Intent(this, AlarmReceiver::class.java).apply {
            action = AlarmScheduler.ACTION_ALARM_DISMISS
            putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarmId)
        }
        val dismissPendingIntent = PendingIntent.getBroadcast(
            this,
            alarmId.hashCode() + 501,
            dismissIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val snoozeIntent = Intent(this, AlarmReceiver::class.java).apply {
            action = AlarmScheduler.ACTION_ALARM_SNOOZE
            putExtra(AlarmScheduler.EXTRA_ALARM_ID, alarmId)
            putExtra(AlarmScheduler.EXTRA_ALARM_LABEL, label)
        }
        val snoozePendingIntent = PendingIntent.getBroadcast(
            this,
            alarmId.hashCode() + 502,
            snoozeIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val title = label.ifBlank { getString(R.string.tab_alarm) }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_alarm)
            .setContentTitle(title)
            .setContentText(getString(R.string.alarm_ringing))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(fullScreenPendingIntent, true)
            .setContentIntent(fullScreenPendingIntent)
            .setOngoing(true)
            .setAutoCancel(false)
            .addAction(R.drawable.ic_notif_snooze, getString(R.string.snooze), snoozePendingIntent)
            .addAction(R.drawable.ic_notif_stop, getString(R.string.dismiss), dismissPendingIntent)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.tab_alarm),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = getString(R.string.alarm_ringing)
            setSound(null, null)
            enableVibration(false) // Managed directly with Pixel LRA USAGE_ALARM
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            setBypassDnd(true)
        }
        manager.createNotificationChannel(channel)
    }

    private fun cleanUpAndStop() {
        if (isStopped) return
        isStopped = true
        volumeRampJob?.cancel()
        hapticLoopJob?.cancel()
        autoSilenceJob?.cancel()
        synthToneJob?.cancel()

        val mp = mediaPlayer
        mediaPlayer = null
        if (mp != null) {
            try {
                if (mp.isPlaying) mp.stop()
            } catch (_: Exception) {
            } finally {
                runCatching { mp.release() }
            }
        }

        runCatching { fallbackRingtone?.stop() }
        fallbackRingtone = null

        runCatching {
            audioFocusRequest?.let { req ->
                val audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                audioManager.abandonAudioFocusRequest(req)
            }
        }
        audioFocusRequest = null

        runCatching { vibrator?.cancel() }
        vibrator = null

        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null

        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        getSystemService(NotificationManager::class.java)?.cancel(NOTIFICATION_ID)
        stopSelf()
    }

    override fun onDestroy() {
        cleanUpAndStop()
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val TAG = "AlarmService"
        const val CHANNEL_ID = "pixel_clock_alarm_channel_v3"
        const val NOTIFICATION_ID = 2001
        const val ACTION_STOP_ALARM = "io.github.mikhasrahulia.pixelclock.ACTION_STOP_ALARM"
        private const val AUTO_SILENCE_MILLIS = 15 * 60 * 1000L
        private const val INITIAL_VOLUME = 0.50f
    }
}
