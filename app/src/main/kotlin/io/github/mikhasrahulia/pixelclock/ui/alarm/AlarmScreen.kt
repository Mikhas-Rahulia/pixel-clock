package io.github.mikhasrahulia.pixelclock.ui.alarm

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.mikhasrahulia.pixelclock.R
import io.github.mikhasrahulia.pixelclock.alarm.AlarmScheduler
import io.github.mikhasrahulia.pixelclock.alarm.SystemAlarmResult
import io.github.mikhasrahulia.pixelclock.alarm.SystemClockBridge
import io.github.mikhasrahulia.pixelclock.data.AlarmBackup
import io.github.mikhasrahulia.pixelclock.data.AlarmModel
import io.github.mikhasrahulia.pixelclock.data.AlarmRepository
import io.github.mikhasrahulia.pixelclock.ui.components.AppIcons
import io.github.mikhasrahulia.pixelclock.ui.components.ExpressiveDatePickerDialog
import io.github.mikhasrahulia.pixelclock.ui.components.ExpressiveDateRangePickerDialog
import io.github.mikhasrahulia.pixelclock.ui.components.ExpressiveSwitch
import io.github.mikhasrahulia.pixelclock.ui.components.ExpressiveTimePickerDialog
import io.github.mikhasrahulia.pixelclock.ui.components.ScallopedShape
import io.github.mikhasrahulia.pixelclock.ui.components.groupedCardShape
import io.github.mikhasrahulia.pixelclock.ui.theme.ExpressiveMotion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val ScallopedBadgeShape = ScallopedShape(lobes = 10, depthFraction = 0.08f)

private enum class ReliabilityIssue {
    NOTIFICATIONS_DISABLED,
    FULL_SCREEN_INTENT_DISABLED,
    EXACT_ALARM_DISABLED,
    ALARM_VOLUME_MUTED
}

private data class EditorSession(
    val initialAlarm: AlarmModel,
    val isNew: Boolean
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AlarmScreen(
    repository: AlarmRepository,
    scheduler: AlarmScheduler,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val view = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val storedAlarms by repository.alarms.collectAsStateWithLifecycle()
    val alarms = remember(storedAlarms) {
        storedAlarms.sortedBy { it.hour * 60 + it.minute }
    }
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }

    var isCreatingAlarm by remember { mutableStateOf(false) }
    var editorSession by remember { mutableStateOf<EditorSession?>(null) }
    var menuExpanded by remember { mutableStateOf(false) }
    var reliabilityCheckTick by remember { mutableIntStateOf(0) }
    var dismissedVolumeWarning by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                reliabilityCheckTick++
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val reliabilityIssue = remember(reliabilityCheckTick, dismissedVolumeWarning) {
        detectReliabilityIssue(context, includeVolume = !dismissedVolumeWarning)
    }

    // Periodic 30s tick so upcoming alarm banner & relative countdowns stay fresh
    var minuteTick by remember { mutableLongStateOf(System.currentTimeMillis() / 30_000L) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(30_000L)
            minuteTick = System.currentTimeMillis() / 30_000L
        }
    }

    // Zero-permission SAF JSON Export & Import launchers
    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    runCatching {
                        val payload = repository.exportAlarmsJson()
                        context.contentResolver.openOutputStream(uri)?.use { out ->
                            out.write(payload.toByteArray(Charsets.UTF_8))
                            out.flush()
                        }
                        true
                    }.getOrDefault(false)
                }
                snackbarHostState.showSnackbar(
                    context.getString(if (ok) R.string.backup_exported else R.string.backup_failed)
                )
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            coroutineScope.launch {
                val added = withContext(Dispatchers.IO) {
                    runCatching {
                        val raw = context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                            ?: return@runCatching -1
                        val count = repository.importAlarmsJson(raw)
                        if (count >= 0) scheduler.rescheduleAllAlarms()
                        count
                    }.getOrDefault(-1)
                }
                snackbarHostState.showSnackbar(
                    if (added >= 0) context.getString(R.string.backup_imported, added)
                    else context.getString(R.string.backup_failed)
                )
            }
        }
    }

    // Soonest upcoming enabled alarm summary for the header banner
    val nextAlarmBanner = remember(alarms, minuteTick) {
        val nowInstant = Instant.now()
        alarms
            .filter { it.isEnabled }
            .mapNotNull { alarm -> alarm.nextTriggerMillisOrNull()?.let { alarm to it } }
            .minByOrNull { it.second }
            ?.let { (alarm, triggerMillis) ->
                val formattedWhen = alarm.getFormattedNextOccurrence(context)
                val relative = formatRelativeDuration(nowInstant, Instant.ofEpochMilli(triggerMillis))
                if (formattedWhen.isNotBlank()) "$formattedWhen · $relative" else relative
            }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp)
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp, bottom = 6.dp, start = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.tab_alarm),
                    style = MaterialTheme.typography.headlineLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Box {
                    IconButton(onClick = { menuExpanded = true }) {
                        Icon(
                            imageVector = AppIcons.MoreVert,
                            contentDescription = stringResource(R.string.more_options),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false },
                        shape = RoundedCornerShape(20.dp),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.backup_share)) },
                            onClick = {
                                menuExpanded = false
                                coroutineScope.launch {
                                    val shareFile = withContext(Dispatchers.IO) {
                                        AlarmBackup.createShareBackupFile(context, repository.exportAlarmsJson())
                                    }
                                    if (shareFile != null) {
                                        val uri = FileProvider.getUriForFile(
                                            context,
                                            "${context.packageName}.fileprovider",
                                            shareFile
                                        )
                                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                            type = "application/json"
                                            putExtra(Intent.EXTRA_STREAM, uri)
                                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                        }
                                        context.startActivity(
                                            Intent.createChooser(shareIntent, context.getString(R.string.backup_share))
                                        )
                                    } else {
                                        snackbarHostState.showSnackbar(context.getString(R.string.backup_failed))
                                    }
                                }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.backup_export)) },
                            onClick = {
                                menuExpanded = false
                                exportLauncher.launch("alarms-backup.json")
                            }
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.backup_import)) },
                            onClick = {
                                menuExpanded = false
                                importLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                            }
                        )
                    }
                }
            }

            // Reliability warning pill (shown only if a system permission or mute blocks ringing)
            AnimatedVisibility(
                visible = reliabilityIssue != null,
                enter = fadeIn(ExpressiveMotion.fastEffects()) + expandVertically(ExpressiveMotion.defaultSpatial()),
                exit = fadeOut(ExpressiveMotion.fastEffects()) + shrinkVertically(ExpressiveMotion.defaultSpatial())
            ) {
                reliabilityIssue?.let { issue ->
                    val labelRes = when (issue) {
                        ReliabilityIssue.NOTIFICATIONS_DISABLED -> R.string.reliability_notif_title
                        ReliabilityIssue.FULL_SCREEN_INTENT_DISABLED -> R.string.reliability_fsi_title
                        ReliabilityIssue.EXACT_ALARM_DISABLED -> R.string.reliability_exact_title
                        ReliabilityIssue.ALARM_VOLUME_MUTED -> R.string.reliability_volume_title
                    }
                    Surface(
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.errorContainer,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Warning,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.size(18.dp)
                            )
                            Text(
                                text = stringResource(labelRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(
                                onClick = {
                                    resolveReliabilityIssue(context, issue)
                                    if (issue == ReliabilityIssue.ALARM_VOLUME_MUTED) {
                                        dismissedVolumeWarning = true
                                    }
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = stringResource(R.string.fix_now),
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.onErrorContainer
                                )
                            }
                        }
                    }
                }
            }

            // Live Next Alarm Pill
            AnimatedVisibility(
                visible = nextAlarmBanner != null,
                enter = fadeIn(ExpressiveMotion.fastEffects()) +
                    expandVertically(ExpressiveMotion.defaultSpatial()),
                exit = fadeOut(ExpressiveMotion.fastEffects()) +
                    shrinkVertically(ExpressiveMotion.defaultSpatial())
            ) {
                nextAlarmBanner?.let { banner ->
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier.padding(start = 4.dp, bottom = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Alarm,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                            AnimatedContent(
                                targetState = banner,
                                transitionSpec = {
                                    fadeIn(ExpressiveMotion.fastEffects()) togetherWith fadeOut(ExpressiveMotion.fastEffects())
                                },
                                label = "nextBannerText"
                            ) { text ->
                                Text(
                                    text = text,
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            if (alarms.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(116.dp)
                                .clip(ScallopedBadgeShape)
                                .background(MaterialTheme.colorScheme.secondaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = AppIcons.Alarm,
                                contentDescription = null,
                                modifier = Modifier.size(44.dp),
                                tint = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                        }
                        Spacer(modifier = Modifier.height(18.dp))
                        Text(
                            text = stringResource(R.string.no_alarms),
                            style = MaterialTheme.typography.titleLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .weight(1f),
                    contentPadding = PaddingValues(bottom = 112.dp, top = 4.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(alarms, key = { it.id }) { alarm ->
                        val isSelected = editorSession?.let { !it.isNew && it.initialAlarm.id == alarm.id } == true
                        ExpressiveAlarmCard(
                            alarm = alarm,
                            minuteTick = minuteTick,
                            isSelected = isSelected,
                            onClick = {
                                view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                editorSession = EditorSession(initialAlarm = alarm, isNew = false)
                            },
                            onToggleEnabled = { enabled ->
                                val updated = repository.toggleAlarm(alarm.id, enabled)
                                if (updated != null) {
                                    if (enabled) scheduler.scheduleAlarm(updated)
                                    else scheduler.cancelAlarm(alarm.id)
                                }
                            },
                            modifier = Modifier.animateItem(
                                fadeInSpec = ExpressiveMotion.fastEffects(),
                                fadeOutSpec = ExpressiveMotion.fastEffects(),
                                placementSpec = ExpressiveMotion.defaultSpatial()
                            )
                        )
                    }
                }
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(horizontal = 16.dp, vertical = 88.dp)
        )

        // Material 3 Expressive Rounded-Square Large FAB
        FloatingActionButton(
            onClick = {
                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                isCreatingAlarm = true
            },
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 20.dp, bottom = 16.dp)
                .size(64.dp),
            shape = RoundedCornerShape(22.dp),
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ) {
            Icon(
                imageVector = AppIcons.Add,
                contentDescription = stringResource(R.string.add_alarm),
                modifier = Modifier.size(30.dp)
            )
        }
    }

    // Unified Draft-Based Alarm Editor Sheet (zero stale closures, zero accidental loss)
    editorSession?.let { session ->
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { editorSession = null },
            sheetState = sheetState,
            shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            dragHandle = {
                BottomSheetDefaults.DragHandle(
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.4f)
                )
            }
        ) {
            AlarmEditorSheetContent(
                initialAlarm = session.initialAlarm,
                isNew = session.isNew,
                minuteTick = minuteTick,
                onSave = { savedAlarm ->
                    val normalized = if (savedAlarm.isEnabled) {
                        savedAlarm.withEnabledForNow(true)
                    } else {
                        savedAlarm.copy(lastFiredAtMillis = null)
                    }
                    if (session.isNew) {
                        repository.addAlarm(normalized)
                    } else {
                        repository.updateAlarm(normalized)
                    }
                    if (normalized.isEnabled) {
                        scheduler.scheduleAlarm(normalized)
                    } else {
                        scheduler.cancelAlarm(normalized.id)
                    }
                    coroutineScope.launch {
                        sheetState.hide()
                        editorSession = null
                        if (session.isNew) {
                            val idx = repository.alarms.value
                                .sortedBy { it.hour * 60 + it.minute }
                                .indexOfFirst { it.id == normalized.id }
                                .coerceAtLeast(0)
                            listState.animateScrollToItem(idx)
                        }
                    }
                },
                onDelete = if (!session.isNew) {
                    {
                        val deleted = session.initialAlarm
                        coroutineScope.launch {
                            sheetState.hide()
                            editorSession = null
                            scheduler.cancelAlarm(deleted.id)
                            repository.deleteAlarm(deleted.id)
                            val result = snackbarHostState.showSnackbar(
                                message = context.getString(R.string.alarm_deleted),
                                actionLabel = context.getString(R.string.undo),
                                duration = SnackbarDuration.Short
                            )
                            if (result == SnackbarResult.ActionPerformed) {
                                repository.restoreAlarm(deleted)
                                if (deleted.isEnabled) scheduler.scheduleAlarm(deleted)
                            }
                        }
                    }
                } else null,
                onSendToSystemClock = { currentDraft ->
                    val res = SystemClockBridge.sendToSystemClock(context, currentDraft)
                    val msg = when (res) {
                        SystemAlarmResult.CreatedSilently,
                        SystemAlarmResult.OpenedSystemClock -> context.getString(R.string.system_alarm_created)
                        SystemAlarmResult.NoSystemClockApp -> context.getString(R.string.system_alarm_unavailable)
                    }
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            )
        }
    }

    // Create new alarm time picker: 1-tap Save OR 1-tap Customize in editor
    if (isCreatingAlarm) {
        val nextSlot = remember { AlarmModel.nextHourSlot() }
        ExpressiveTimePickerDialog(
            initialHour = nextSlot.hour,
            initialMinute = nextSlot.minute,
            onCustomize = { hour, minute ->
                val date = AlarmModel.oneTimeDate(hour, minute)
                val draftAlarm = AlarmModel(
                    hour = hour,
                    minute = minute,
                    daysOfWeek = emptySet(),
                    specificDate = date.format(DateTimeFormatter.ISO_LOCAL_DATE),
                    isEnabled = true
                )
                isCreatingAlarm = false
                editorSession = EditorSession(initialAlarm = draftAlarm, isNew = true)
            },
            onConfirm = { hour, minute ->
                val date = AlarmModel.oneTimeDate(hour, minute)
                val newAlarm = AlarmModel(
                    hour = hour,
                    minute = minute,
                    daysOfWeek = emptySet(),
                    specificDate = date.format(DateTimeFormatter.ISO_LOCAL_DATE),
                    isEnabled = true
                )
                repository.addAlarm(newAlarm)
                scheduler.scheduleAlarm(newAlarm)
                isCreatingAlarm = false
                coroutineScope.launch {
                    val idx = repository.alarms.value
                        .sortedBy { it.hour * 60 + it.minute }
                        .indexOfFirst { it.id == newAlarm.id }
                        .coerceAtLeast(0)
                    listState.animateScrollToItem(idx)
                }
            },
            onDismiss = { isCreatingAlarm = false }
        )
    }
}

private fun detectReliabilityIssue(context: Context, includeVolume: Boolean): ReliabilityIssue? {
    if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
        != PackageManager.PERMISSION_GRANTED
    ) {
        return ReliabilityIssue.NOTIFICATIONS_DISABLED
    }
    val nm = context.getSystemService(NotificationManager::class.java)
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && nm != null && !nm.canUseFullScreenIntent()) {
        return ReliabilityIssue.FULL_SCREEN_INTENT_DISABLED
    }
    val am = context.getSystemService(AlarmManager::class.java)
    if (am != null && !am.canScheduleExactAlarms()) {
        return ReliabilityIssue.EXACT_ALARM_DISABLED
    }
    if (includeVolume) {
        val audio = context.getSystemService(AudioManager::class.java)
        if (audio != null && audio.getStreamVolume(AudioManager.STREAM_ALARM) == 0) {
            return ReliabilityIssue.ALARM_VOLUME_MUTED
        }
    }
    return null
}

private fun resolveReliabilityIssue(context: Context, issue: ReliabilityIssue) {
    when (issue) {
        ReliabilityIssue.NOTIFICATIONS_DISABLED -> {
            val intent = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            }
            runCatching { context.startActivity(intent) }
        }
        ReliabilityIssue.FULL_SCREEN_INTENT_DISABLED -> {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val intent = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT).apply {
                    data = Uri.fromParts("package", context.packageName, null)
                }
                runCatching { context.startActivity(intent) }
            }
        }
        ReliabilityIssue.EXACT_ALARM_DISABLED -> {
            val intent = Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM).apply {
                data = Uri.fromParts("package", context.packageName, null)
            }
            runCatching { context.startActivity(intent) }
        }
        ReliabilityIssue.ALARM_VOLUME_MUTED -> {
            val audio = context.getSystemService(AudioManager::class.java)
            runCatching {
                audio?.adjustStreamVolume(
                    AudioManager.STREAM_ALARM,
                    AudioManager.ADJUST_RAISE,
                    AudioManager.FLAG_SHOW_UI
                )
            }
        }
    }
}

/**
 * Calm, uncluttered Material 3 Expressive Alarm Card.
 * Avoids jarring color flips on tap and keeps schedule pills concise.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExpressiveAlarmCard(
    alarm: AlarmModel,
    minuteTick: Long,
    isSelected: Boolean,
    onClick: () -> Unit,
    onToggleEnabled: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colorScheme = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()

    val daysSummary = remember(alarm.daysOfWeek, alarm.specificDate, alarm.hour, alarm.minute, minuteTick) {
        alarm.getDaysSummary(context)
    }
    val formattedTime = remember(alarm.hour, alarm.minute) {
        String.format(Locale.getDefault(), "%02d:%02d", alarm.hour, alarm.minute)
    }
    val relativeCountdown = remember(alarm, minuteTick) {
        if (!alarm.isEnabled) ""
        else alarm.nextTriggerMillisOrNull()?.let { millis ->
            formatRelativeDuration(Instant.now(), Instant.ofEpochMilli(millis))
        }.orEmpty()
    }

    val pauseRange = remember(alarm.pauseFrom, alarm.pauseUntil) { alarm.pauseRange() }
    val pauseDayFormat = remember { DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()) }
    val today = remember(minuteTick) { LocalDate.now() }
    val pauseText: String? = pauseRange?.takeIf { !it.second.isBefore(today) }?.let { (from, until) ->
        when {
            !from.isAfter(today) && until == today -> stringResource(R.string.pause_today)
            !from.isAfter(today) -> stringResource(R.string.pause_until, until.format(pauseDayFormat))
            from == until -> stringResource(R.string.pause_single, from.format(pauseDayFormat))
            else -> stringResource(
                R.string.pause_range,
                from.format(pauseDayFormat),
                until.format(pauseDayFormat)
            )
        }
    }

    val isEnabled = alarm.isEnabled

    val cardScale by animateFloatAsState(
        targetValue = if (isPressed) 0.98f else 1f,
        animationSpec = ExpressiveMotion.fastSpatial(),
        label = "cardScale"
    )
    val containerColor by animateColorAsState(
        targetValue = when {
            isSelected -> colorScheme.surfaceContainerHighest
            isEnabled -> colorScheme.surfaceContainerHigh
            else -> colorScheme.surfaceContainerLow
        },
        animationSpec = ExpressiveMotion.fastEffects(),
        label = "alarmCardBg"
    )
    val primaryTextColor by animateColorAsState(
        targetValue = if (isEnabled) colorScheme.onSurface else colorScheme.onSurfaceVariant.copy(alpha = 0.50f),
        animationSpec = ExpressiveMotion.fastEffects(),
        label = "alarmCardTitle"
    )
    val secondaryTextColor by animateColorAsState(
        targetValue = if (isEnabled) colorScheme.onSurfaceVariant else colorScheme.onSurfaceVariant.copy(alpha = 0.42f),
        animationSpec = ExpressiveMotion.fastEffects(),
        label = "alarmCardSub"
    )
    val borderColor by animateColorAsState(
        targetValue = when {
            isSelected -> colorScheme.primary.copy(alpha = 0.7f)
            isEnabled -> colorScheme.primary.copy(alpha = 0.22f)
            else -> colorScheme.outlineVariant.copy(alpha = 0.14f)
        },
        animationSpec = ExpressiveMotion.fastEffects(),
        label = "alarmCardBorder"
    )
    val cornerRadius by animateDpAsState(
        targetValue = if (isSelected) 22.dp else 28.dp,
        animationSpec = ExpressiveMotion.fastSpatial(),
        label = "alarmCardCorner"
    )

    val hasLabel = alarm.label.isNotBlank() && !alarm.label.equals(daysSummary, ignoreCase = true)

    Surface(
        onClick = onClick,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(cornerRadius),
        color = containerColor,
        border = BorderStroke(if (isSelected) 1.5.dp else 1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                scaleX = cardScale
                scaleY = cardScale
            }
            .animateContentSize(ExpressiveMotion.defaultSpatial())
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 22.dp, vertical = 18.dp)
        ) {
            // Top schedule + optional status pills
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (alarm.isBiWeekly) {
                        "${stringResource(R.string.repeat_biweekly)} · $daysSummary"
                    } else {
                        daysSummary
                    },
                    style = MaterialTheme.typography.labelLarge,
                    color = if (isEnabled) colorScheme.primary else secondaryTextColor
                )

                if (alarm.isBiWeekly) {
                    val weekStatus = stringResource(
                        if (alarm.isCurrentWeekActive()) R.string.active_this_week else R.string.active_next_week
                    )
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = if (isEnabled) {
                            colorScheme.secondaryContainer
                        } else {
                            colorScheme.surfaceContainerHighest
                        }
                    ) {
                        Text(
                            text = weekStatus,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isEnabled) colorScheme.onSecondaryContainer else secondaryTextColor,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                    }
                }

                if (isEnabled && pauseText != null) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = colorScheme.tertiaryContainer
                    ) {
                        Text(
                            text = pauseText,
                            style = MaterialTheme.typography.labelSmall,
                            color = colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            if (hasLabel) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = alarm.label,
                    style = MaterialTheme.typography.bodyLarge,
                    color = primaryTextColor.copy(alpha = 0.88f),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            // Hero time + relative countdown + M3E Switch
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = formattedTime,
                        style = MaterialTheme.typography.displayMedium.copy(
                            fontSize = 52.sp,
                            lineHeight = 56.sp
                        ),
                        color = primaryTextColor
                    )
                    if (relativeCountdown.isNotBlank()) {
                        Text(
                            text = relativeCountdown,
                            style = MaterialTheme.typography.labelMedium,
                            color = secondaryTextColor,
                            modifier = Modifier.padding(bottom = 10.dp)
                        )
                    }
                }

                ExpressiveSwitch(
                    checked = isEnabled,
                    onCheckedChange = onToggleEnabled
                )
            }
        }
    }
}

/**
 * Uncluttered, draft-based Alarm Editor Bottom Sheet.
 * - Single [draft] state eliminates race conditions or lost weekday edits.
 * - Weekday pills are NEVER highlighted when a specific date / one-time schedule is active.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AlarmEditorSheetContent(
    initialAlarm: AlarmModel,
    isNew: Boolean = false,
    minuteTick: Long,
    onSave: (AlarmModel) -> Unit,
    onDelete: (() -> Unit)? = null,
    onSendToSystemClock: (AlarmModel) -> Unit = {}
) {
    val context = LocalContext.current
    val view = LocalView.current
    val colorScheme = MaterialTheme.colorScheme

    var draft by remember(initialAlarm.id, isNew) { mutableStateOf(initialAlarm) }
    var showTimePicker by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }
    var showPausePicker by remember { mutableStateOf(false) }

    val ringtoneLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data ?: return@rememberLauncherForActivityResult
        @Suppress("DEPRECATION")
        val pickedUri = data.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
        if (pickedUri != null) {
            val title = runCatching {
                RingtoneManager.getRingtone(context, pickedUri)?.getTitle(context)
            }.getOrNull().orEmpty()
            draft = draft.copy(
                soundUri = pickedUri.toString(),
                soundTitle = title
            )
        } else {
            draft = draft.copy(soundUri = null, soundTitle = "")
        }
    }

    val formattedTime = remember(draft.hour, draft.minute) {
        String.format(Locale.getDefault(), "%02d:%02d", draft.hour, draft.minute)
    }
    val daysSummary = remember(draft.daysOfWeek, draft.specificDate, draft.hour, draft.minute, minuteTick) {
        draft.getDaysSummary(context)
    }
    val nextOccurrence = remember(draft, minuteTick) {
        val previewAlarm = if (draft.isEnabled) draft else draft.copy(isEnabled = true)
        previewAlarm.nextTriggerMillisOrNull()?.let { millis ->
            formatRelativeDuration(Instant.now(), Instant.ofEpochMilli(millis))
        }.orEmpty()
    }

    val pauseRange = remember(draft.pauseFrom, draft.pauseUntil) { draft.pauseRange() }
    val pauseDayFormat = remember { DateTimeFormatter.ofPattern("d MMM", Locale.getDefault()) }
    val pauseRangeFormatted: String? = pauseRange?.let { (from, until) ->
        if (from == until) from.format(pauseDayFormat)
        else "${from.format(pauseDayFormat)} – ${until.format(pauseDayFormat)}"
    }

    val isRepeating = draft.daysOfWeek.isNotEmpty() && draft.specificDate == null
    val defaultOneTimeDate = remember(draft.hour, draft.minute, minuteTick) {
        AlarmModel.oneTimeDate(draft.hour, draft.minute).format(DateTimeFormatter.ISO_LOCAL_DATE)
    }
    val hasExplicitDate = !isRepeating && !draft.specificDate.isNullOrBlank() && draft.specificDate != defaultOneTimeDate

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .imePadding()
            .padding(horizontal = 20.dp)
            .padding(bottom = 20.dp)
    ) {
        // 1. Clean Hero Time Header + Optional Delete Action
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    showTimePicker = true
                },
                shape = RoundedCornerShape(24.dp),
                color = colorScheme.primaryContainer.copy(alpha = 0.65f),
                modifier = Modifier.weight(1f)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column {
                        Text(
                            text = formattedTime,
                            style = MaterialTheme.typography.displayLarge.copy(
                                fontSize = 54.sp,
                                lineHeight = 58.sp
                            ),
                            color = colorScheme.onPrimaryContainer
                        )
                        Text(
                            text = if (nextOccurrence.isNotBlank()) "$daysSummary · $nextOccurrence" else daysSummary,
                            style = MaterialTheme.typography.labelLarge,
                            color = colorScheme.onPrimaryContainer.copy(alpha = 0.78f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Icon(
                        imageVector = AppIcons.Edit,
                        contentDescription = stringResource(R.string.edit),
                        tint = colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            if (onDelete != null) {
                Spacer(modifier = Modifier.width(10.dp))
                IconButton(
                    onClick = {
                        view.performHapticFeedback(HapticFeedbackConstants.REJECT)
                        onDelete()
                    },
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .background(colorScheme.errorContainer.copy(alpha = 0.75f))
                ) {
                    Icon(
                        imageVector = AppIcons.Delete,
                        contentDescription = stringResource(R.string.delete),
                        tint = colorScheme.onErrorContainer,
                        modifier = Modifier.size(22.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // 2. Clean Weekday Selector (zero highlights when a specific date / one-time mode is active)
        ExpressiveDayOfWeekSelector(
            selectedDays = if (isRepeating) draft.daysOfWeek else emptySet(),
            onDaysChanged = { newDays ->
                draft = if (newDays.isNotEmpty()) {
                    draft.copy(
                        daysOfWeek = newDays,
                        specificDate = null,
                        isEnabled = true
                    )
                } else {
                    val onceDate = AlarmModel.oneTimeDate(draft.hour, draft.minute)
                        .format(DateTimeFormatter.ISO_LOCAL_DATE)
                    draft.copy(
                        daysOfWeek = emptySet(),
                        specificDate = onceDate,
                        isBiWeekly = false
                    )
                }
            }
        )

        Spacer(modifier = Modifier.height(16.dp))

        // 3. Compact Schedule Group (Bi-Weekly + Specific Date + Pause)
        val itemContainer = colorScheme.surfaceContainerHigh
        Column(
            verticalArrangement = Arrangement.spacedBy(3.dp),
            modifier = Modifier.animateContentSize(ExpressiveMotion.defaultSpatial())
        ) {
            // Row 0: Every 2 Weeks
            Surface(
                shape = groupedCardShape(0, 3),
                color = itemContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .weight(1f)
                                .padding(end = 12.dp)
                        ) {
                            Icon(
                                imageVector = AppIcons.Repeat,
                                contentDescription = null,
                                tint = if (draft.isBiWeekly) colorScheme.primary else colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = stringResource(R.string.repeat_biweekly),
                                style = MaterialTheme.typography.titleSmall,
                                color = colorScheme.onSurface
                            )
                        }
                        ExpressiveSwitch(
                            checked = draft.isBiWeekly,
                            onCheckedChange = { checked ->
                                draft = if (checked && !isRepeating) {
                                    val fallbackDay = draft.specificDate
                                        ?.let { runCatching { LocalDate.parse(it).dayOfWeek.value }.getOrNull() }
                                        ?: AlarmModel.oneTimeDate(draft.hour, draft.minute).dayOfWeek.value
                                    draft.copy(
                                        daysOfWeek = setOf(fallbackDay),
                                        specificDate = null,
                                        isBiWeekly = true,
                                        isEnabled = true
                                    )
                                } else {
                                    draft.copy(isBiWeekly = checked)
                                }
                            }
                        )
                    }

                    AnimatedVisibility(
                        visible = draft.isBiWeekly,
                        enter = expandVertically(ExpressiveMotion.defaultSpatial()) + fadeIn(ExpressiveMotion.fastEffects()),
                        exit = shrinkVertically(ExpressiveMotion.defaultSpatial()) + fadeOut(ExpressiveMotion.fastEffects())
                    ) {
                        val isThisWeek = draft.isCurrentWeekActive()
                        SingleChoiceSegmentedButtonRow(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp)
                        ) {
                            SegmentedButton(
                                selected = isThisWeek,
                                onClick = {
                                    if (!isThisWeek) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        draft = draft.shiftCycleOneWeek()
                                    }
                                },
                                icon = {},
                                shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                                colors = SegmentedButtonDefaults.colors(
                                    activeContainerColor = colorScheme.secondaryContainer,
                                    activeContentColor = colorScheme.onSecondaryContainer,
                                    inactiveContainerColor = colorScheme.surfaceContainer,
                                    inactiveContentColor = colorScheme.onSurfaceVariant
                                )
                            ) {
                                Text(
                                    text = stringResource(R.string.active_this_week),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                            SegmentedButton(
                                selected = !isThisWeek,
                                onClick = {
                                    if (isThisWeek) {
                                        view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                                        draft = draft.shiftCycleOneWeek()
                                    }
                                },
                                icon = {},
                                shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                                colors = SegmentedButtonDefaults.colors(
                                    activeContainerColor = colorScheme.secondaryContainer,
                                    activeContentColor = colorScheme.onSecondaryContainer,
                                    inactiveContainerColor = colorScheme.surfaceContainer,
                                    inactiveContentColor = colorScheme.onSurfaceVariant
                                )
                            ) {
                                Text(
                                    text = stringResource(R.string.active_next_week),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }
            }

            // Row 1: Specific Date
            Surface(
                onClick = { showDatePicker = true },
                shape = groupedCardShape(1, 3),
                color = itemContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = AppIcons.CalendarMonth,
                            contentDescription = null,
                            tint = if (hasExplicitDate) colorScheme.primary else colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.set_alarm_date),
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface
                        )
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = if (hasExplicitDate) daysSummary else stringResource(R.string.select_date),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (hasExplicitDate) colorScheme.primary else colorScheme.onSurfaceVariant
                        )
                        if (hasExplicitDate) {
                            Spacer(modifier = Modifier.width(4.dp))
                            IconButton(
                                onClick = {
                                    val defaultDate = AlarmModel.oneTimeDate(draft.hour, draft.minute)
                                        .format(DateTimeFormatter.ISO_LOCAL_DATE)
                                    draft = draft.copy(specificDate = defaultDate)
                                },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = AppIcons.Close,
                                    contentDescription = stringResource(R.string.clear_date),
                                    tint = colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Row 2: Pause Between Dates
            Surface(
                onClick = { showPausePicker = true },
                shape = groupedCardShape(2, 3),
                color = itemContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                    ) {
                        Icon(
                            imageVector = AppIcons.PauseCircle,
                            contentDescription = null,
                            tint = if (pauseRange != null) colorScheme.tertiary else colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.pause_button),
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface
                        )
                    }
                    if (pauseRangeFormatted != null) {
                        Surface(
                            onClick = { draft = draft.copy(pauseFrom = null, pauseUntil = null) },
                            shape = RoundedCornerShape(50),
                            color = colorScheme.tertiaryContainer
                        ) {
                            Text(
                                text = "$pauseRangeFormatted ×",
                                style = MaterialTheme.typography.labelMedium,
                                color = colorScheme.onTertiaryContainer,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                            )
                        }
                    } else {
                        Text(
                            text = stringResource(R.string.pause_none),
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        // 4. Compact Alert & Label & System Clock Group
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            // Row 0: Label
            Surface(
                shape = groupedCardShape(0, 4),
                color = itemContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = AppIcons.Label,
                        contentDescription = null,
                        tint = colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    BasicTextField(
                        value = draft.label,
                        onValueChange = { draft = draft.copy(label = it) },
                        textStyle = MaterialTheme.typography.bodyLarge.copy(color = colorScheme.onSurface),
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        cursorBrush = SolidColor(colorScheme.primary),
                        decorationBox = { innerTextField ->
                            if (draft.label.isEmpty()) {
                                Text(
                                    text = stringResource(R.string.alarm_name_hint),
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                                )
                            }
                            innerTextField()
                        }
                    )
                }
            }

            // Row 1: Sound Picker
            Surface(
                onClick = {
                    val currentUri = draft.soundUri?.let { runCatching { Uri.parse(it) }.getOrNull() }
                        ?: RingtoneManager.getActualDefaultRingtoneUri(context, RingtoneManager.TYPE_ALARM)
                    val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
                        putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                        putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                        putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
                        putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, currentUri)
                        putExtra(RingtoneManager.EXTRA_RINGTONE_TITLE, context.getString(R.string.alarm_sound))
                    }
                    runCatching { ringtoneLauncher.launch(intent) }
                },
                shape = groupedCardShape(1, 4),
                color = itemContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = AppIcons.MusicNote,
                            contentDescription = null,
                            tint = colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.alarm_sound),
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface
                        )
                    }
                    Text(
                        text = draft.soundTitle.ifBlank { stringResource(R.string.default_sound) },
                        style = MaterialTheme.typography.bodySmall,
                        color = colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Row 2: Vibration
            Surface(
                shape = groupedCardShape(2, 4),
                color = itemContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = AppIcons.Vibration,
                            contentDescription = null,
                            tint = if (draft.vibrate) colorScheme.primary else colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.vibration),
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface
                        )
                    }
                    ExpressiveSwitch(
                        checked = draft.vibrate,
                        onCheckedChange = { draft = draft.copy(vibrate = it) }
                    )
                }
            }

            // Row 3: System Clock Backup
            Surface(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    onSendToSystemClock(draft)
                },
                shape = groupedCardShape(3, 4),
                color = itemContainer,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = AppIcons.Alarm,
                        contentDescription = null,
                        tint = colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.system_alarm_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.system_alarm_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = colorScheme.onSurfaceVariant
                        )
                    }
                    Icon(
                        imageVector = AppIcons.ChevronRight,
                        contentDescription = null,
                        tint = colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(18.dp))

        // 5. Primary Save Button
        Button(
            onClick = {
                view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                onSave(draft)
            },
            shape = RoundedCornerShape(24.dp),
            contentPadding = PaddingValues(vertical = 15.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = AppIcons.Check,
                contentDescription = null,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.save),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        }
    }

    if (showTimePicker) {
        ExpressiveTimePickerDialog(
            initialHour = draft.hour,
            initialMinute = draft.minute,
            onConfirm = { hour, minute ->
                draft = draft.copy(
                    hour = hour,
                    minute = minute,
                    isEnabled = true
                ).let { updated ->
                    if (!updated.isRepeating && updated.isExpiredOneTime()) {
                        updated.copy(
                            specificDate = AlarmModel.oneTimeDate(hour, minute)
                                .format(DateTimeFormatter.ISO_LOCAL_DATE)
                        )
                    } else updated
                }
                showTimePicker = false
            },
            onDismiss = { showTimePicker = false }
        )
    }

    if (showDatePicker) {
        val currentSelected = draft.specificDate?.let { dateStr ->
            runCatching {
                LocalDate.parse(dateStr).atStartOfDay(java.time.ZoneOffset.UTC).toInstant().toEpochMilli()
            }.getOrNull()
        }
        ExpressiveDatePickerDialog(
            initialDateMillis = currentSelected,
            onDateSelected = { pickedDate ->
                draft = draft.copy(
                    specificDate = pickedDate.format(DateTimeFormatter.ISO_LOCAL_DATE),
                    daysOfWeek = emptySet(),
                    isBiWeekly = false,
                    isEnabled = true
                )
                showDatePicker = false
            },
            onDismiss = { showDatePicker = false }
        )
    }

    if (showPausePicker) {
        val parseStart = draft.pauseFrom?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val parseEnd = draft.pauseUntil?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        ExpressiveDateRangePickerDialog(
            initialStart = parseStart,
            initialEnd = parseEnd,
            onConfirm = { start, end ->
                draft = draft.copy(
                    pauseFrom = start.format(DateTimeFormatter.ISO_LOCAL_DATE),
                    pauseUntil = end.format(DateTimeFormatter.ISO_LOCAL_DATE)
                )
                showPausePicker = false
            },
            onClear = if (draft.pauseRange() != null) {
                {
                    draft = draft.copy(pauseFrom = null, pauseUntil = null)
                    showPausePicker = false
                }
            } else null,
            onDismiss = { showPausePicker = false }
        )
    }
}

/**
 * Shape-morphing Day-of-Week toggle pills:
 * unselected days are soft circles; selected repeating days spring-morph into rounded squares.
 */
@Composable
fun ExpressiveDayOfWeekSelector(
    selectedDays: Set<Int>,
    onDaysChanged: (Set<Int>) -> Unit
) {
    val colorScheme = MaterialTheme.colorScheme
    val view = LocalView.current

    val days = listOf(
        1 to stringResource(R.string.day_mon_initial),
        2 to stringResource(R.string.day_tue_initial),
        3 to stringResource(R.string.day_wed_initial),
        4 to stringResource(R.string.day_thu_initial),
        5 to stringResource(R.string.day_fri_initial),
        6 to stringResource(R.string.day_sat_initial),
        7 to stringResource(R.string.day_sun_initial)
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        days.forEach { (dayIndex, dayLabel) ->
            val isSelected = selectedDays.contains(dayIndex)

            val corner by animateDpAsState(
                targetValue = if (isSelected) 14.dp else 22.dp,
                animationSpec = ExpressiveMotion.fastSpatial(),
                label = "dayCorner"
            )
            val pillScale by animateFloatAsState(
                targetValue = if (isSelected) 1.03f else 1f,
                animationSpec = ExpressiveMotion.fastSpatial(),
                label = "dayScale"
            )
            val bg by animateColorAsState(
                targetValue = if (isSelected) colorScheme.primary else colorScheme.surfaceContainerHigh,
                animationSpec = ExpressiveMotion.fastEffects(),
                label = "dayBg"
            )
            val fg by animateColorAsState(
                targetValue = if (isSelected) colorScheme.onPrimary else colorScheme.onSurfaceVariant,
                animationSpec = ExpressiveMotion.fastEffects(),
                label = "dayFg"
            )

            Surface(
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    val newSet = if (selectedDays.contains(dayIndex)) {
                        selectedDays - dayIndex
                    } else {
                        selectedDays + dayIndex
                    }
                    onDaysChanged(newSet)
                },
                shape = RoundedCornerShape(corner),
                color = bg,
                modifier = Modifier
                    .weight(1f)
                    .height(44.dp)
                    .graphicsLayer {
                        scaleX = pillScale
                        scaleY = pillScale
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = dayLabel,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        color = fg
                    )
                }
            }
        }
    }
}

private fun formatRelativeDuration(now: Instant, target: Instant): String {
    val diff = Duration.between(now, target)
    val totalMins = diff.toMinutes().coerceAtLeast(1L)
    val days = totalMins / (24 * 60)
    val hours = (totalMins % (24 * 60)) / 60
    val minutes = totalMins % 60
    return when {
        days > 0 -> "${days}d ${hours}h"
        hours > 0 -> "${hours}h ${minutes}m"
        else -> "${minutes}m"
    }
}
