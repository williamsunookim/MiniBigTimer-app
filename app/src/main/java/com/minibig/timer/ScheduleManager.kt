package com.minibig.timer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar

object ScheduleManager {
    const val EXTRA_SCHEDULE_ID = "extra_schedule_id"
    const val EXTRA_TURN_ON = "extra_turn_on"
    const val EXTRA_LABEL = "extra_label"

    fun computeNextTriggerMillis(item: ScheduleItem, nowMillis: Long = System.currentTimeMillis()): Long? {
        val now = Calendar.getInstance().apply { timeInMillis = nowMillis }

        for (dayOffset in 0..7) {
            val candidate = Calendar.getInstance().apply {
                timeInMillis = nowMillis
                add(Calendar.DAY_OF_YEAR, dayOffset)
                set(Calendar.HOUR_OF_DAY, item.hour)
                set(Calendar.MINUTE, item.minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (candidate.timeInMillis <= now.timeInMillis + 1500L) {
                continue
            }
            if (item.daysMask == 0) {
                return candidate.timeInMillis
            }
            val dow = candidate.get(Calendar.DAY_OF_WEEK) // 1..7
            if ((item.daysMask and (1 shl (dow - 1))) != 0) {
                return candidate.timeInMillis
            }
        }
        return null
    }

    fun schedule(context: Context, item: ScheduleItem) {
        cancel(context, item.id)
        if (!item.enabled) return

        val triggerAt = computeNextTriggerMillis(item) ?: return
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pendingIntent = buildPendingIntent(context, item)

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                if (alarmManager.canScheduleExactAlarms()) {
                    alarmManager.setExactAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAt,
                        pendingIntent
                    )
                } else {
                    alarmManager.setAndAllowWhileIdle(
                        AlarmManager.RTC_WAKEUP,
                        triggerAt,
                        pendingIntent
                    )
                }
            } else {
                alarmManager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    triggerAt,
                    pendingIntent
                )
            }
        } catch (_: SecurityException) {
            alarmManager.setAndAllowWhileIdle(
                AlarmManager.RTC_WAKEUP,
                triggerAt,
                pendingIntent
            )
        }
    }

    fun cancel(context: Context, scheduleId: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, AlarmReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            scheduleId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        alarmManager.cancel(pendingIntent)
    }

    fun rescheduleAll(context: Context) {
        val store = PrefsStore(context)
        store.getSchedules().forEach { item ->
            if (item.enabled) {
                schedule(context, item)
            } else {
                cancel(context, item.id)
            }
        }
    }

    private fun buildPendingIntent(context: Context, item: ScheduleItem): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra(EXTRA_SCHEDULE_ID, item.id)
            putExtra(EXTRA_TURN_ON, item.turnOn)
            putExtra(EXTRA_LABEL, item.label.ifBlank { item.formattedTime() })
        }
        return PendingIntent.getBroadcast(
            context,
            item.id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
