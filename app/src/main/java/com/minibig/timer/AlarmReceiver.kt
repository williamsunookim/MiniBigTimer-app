package com.minibig.timer

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val serviceIntent = Intent(context, BleCommandService::class.java).apply {
            putExtra(
                ScheduleManager.EXTRA_IS_TIMER,
                intent.getBooleanExtra(ScheduleManager.EXTRA_IS_TIMER, false)
            )
            putExtra(
                ScheduleManager.EXTRA_SCHEDULE_ID,
                intent.getIntExtra(ScheduleManager.EXTRA_SCHEDULE_ID, -1)
            )
            putExtra(
                ScheduleManager.EXTRA_TIMER_ID,
                intent.getIntExtra(ScheduleManager.EXTRA_TIMER_ID, -1)
            )
            putExtra(
                ScheduleManager.EXTRA_TURN_ON,
                intent.getBooleanExtra(ScheduleManager.EXTRA_TURN_ON, false)
            )
            putExtra(
                ScheduleManager.EXTRA_LABEL,
                intent.getStringExtra(ScheduleManager.EXTRA_LABEL) ?: "예약 실행"
            )
        }
        ContextCompat.startForegroundService(context, serviceIntent)
    }
}
