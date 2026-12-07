package com.minibig.timer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.util.Calendar

object ScheduleManager {
    const val EXTRA_SCHEDULE_ID = "extra_schedule_id"
    const val EXTRA_TIMER_ID = "extra_timer_id"
    const val EXTRA_IS_TIMER = "extra_is_timer"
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
        val pendingIntent = buildSchedulePendingIntent(context, item)
        setExactAlarm(context, triggerAt, pendingIntent)
    }

    fun scheduleTimer(context: Context, item: TimerItem) {
        cancel(context, item.id)
        if (item.triggerAtMillis <= System.currentTimeMillis()) return

        val pendingIntent = buildTimerPendingIntent(context, item)
        setExactAlarm(context, item.triggerAtMillis, pendingIntent)
    }

    fun cancel(context: Context, requestId: Int) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, AlarmReceiver::class.java)
        val pendingIntent = PendingIntent.getBroadcast(
            context,
            requestId,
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

        val now = System.currentTimeMillis()
        val timers = store.getTimers()
        val activeTimers = timers.filter { it.triggerAtMillis > now + 1000L }
        if (activeTimers.size != timers.size) {
            store.saveTimers(activeTimers)
        }
        activeTimers.forEach { timer ->
            scheduleTimer(context, timer)
        }
    }

    private fun setExactAlarm(context: Context, triggerAt: Long, pendingIntent: PendingIntent) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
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

    private fun buildSchedulePendingIntent(context: Context, item: ScheduleItem): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra(EXTRA_IS_TIMER, false)
            putExtra(EXTRA_SCHEDULE_ID, item.id)
            putExtra(EXTRA_TIMER_ID, -1)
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

    private fun buildTimerPendingIntent(context: Context, item: TimerItem): PendingIntent {
        val intent = Intent(context, AlarmReceiver::class.java).apply {
            putExtra(EXTRA_IS_TIMER, true)
            putExtra(EXTRA_SCHEDULE_ID, -1)
            putExtra(EXTRA_TIMER_ID, item.id)
            putExtra(EXTRA_TURN_ON, item.turnOn)
            putExtra(EXTRA_LABEL, item.label.ifBlank { "타이머" })
        }
        return PendingIntent.getBroadcast(
            context,
            item.id,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }
}
