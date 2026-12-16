package io.github.mikhasrahulia.pixelclock.alarm

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.provider.AlarmClock
import io.github.mikhasrahulia.pixelclock.data.AlarmModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Locale

sealed interface SystemAlarmResult {
    data object CreatedSilently : SystemAlarmResult
    data object OpenedSystemClock : SystemAlarmResult
    data object NoSystemClockApp : SystemAlarmResult
}

/**
 * Mirrors an alarm into the device's built-in system Clock app (e.g. Google Clock on Pixel)
 * via [AlarmClock.ACTION_SET_ALARM], explicitly excluding this app's own [SetAlarmActivity].
 */
object SystemClockBridge {

    fun findSystemClockPackage(context: Context): String? {
        val probe = Intent(AlarmClock.ACTION_SET_ALARM)
        val handlers = context.packageManager.queryIntentActivities(probe, 0)
            .mapNotNull { it.activityInfo?.applicationInfo }
            .filter { it.packageName != context.packageName }

        if (handlers.isEmpty()) return null
        return handlers.firstOrNull { it.packageName == "com.google.android.deskclock" }?.packageName
            ?: handlers.firstOrNull { (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0 }?.packageName
            ?: handlers.first().packageName
    }

    fun sendToSystemClock(context: Context, alarm: AlarmModel): SystemAlarmResult {
        val targetPackage = findSystemClockPackage(context) ?: return SystemAlarmResult.NoSystemClockApp

        val messageParts = buildList {
            if (alarm.label.isNotBlank()) add(alarm.label.trim())
            if (alarm.isBiWeekly) {
                add("2w")
            } else if (!alarm.specificDate.isNullOrBlank()) {
                runCatching {
                    val date = LocalDate.parse(alarm.specificDate)
                    add(date.format(DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())))
                }
            }
        }

        val intent = Intent(AlarmClock.ACTION_SET_ALARM).apply {
            setPackage(targetPackage)
            putExtra(AlarmClock.EXTRA_HOUR, alarm.hour)
            putExtra(AlarmClock.EXTRA_MINUTES, alarm.minute)
            putExtra(AlarmClock.EXTRA_VIBRATE, alarm.vibrate)
            if (messageParts.isNotEmpty()) {
                putExtra(AlarmClock.EXTRA_MESSAGE, messageParts.joinToString(" · "))
            }
            if (alarm.daysOfWeek.isNotEmpty() && !alarm.isBiWeekly) {
                putIntegerArrayListExtra(
                    AlarmClock.EXTRA_DAYS,
                    ArrayList(alarm.daysOfWeek.mapNotNull(::isoDayToCalendar))
                )
            }
            putExtra(AlarmClock.EXTRA_SKIP_UI, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

        val silentOk = runCatching {
            context.startActivity(intent)
            true
        }.getOrDefault(false)

        if (silentOk) return SystemAlarmResult.CreatedSilently

        // Fallback: open the system Clock UI prefilled if silent creation was blocked
        intent.putExtra(AlarmClock.EXTRA_SKIP_UI, false)
        return runCatching {
            context.startActivity(intent)
            SystemAlarmResult.OpenedSystemClock
        }.getOrElse {
            SystemAlarmResult.NoSystemClockApp
        }
    }

    private fun isoDayToCalendar(isoDay: Int): Int? = when (isoDay) {
        1 -> Calendar.MONDAY
        2 -> Calendar.TUESDAY
        3 -> Calendar.WEDNESDAY
        4 -> Calendar.THURSDAY
        5 -> Calendar.FRIDAY
        6 -> Calendar.SATURDAY
        7 -> Calendar.SUNDAY
        else -> null
    }
}
