package com.minibig.timer

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import java.util.concurrent.Executors

class BleCommandService : Service() {
    private val executor = Executors.newSingleThreadExecutor()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ensureChannels()

        val turnOn = intent?.getBooleanExtra(ScheduleManager.EXTRA_TURN_ON, false) ?: false
        val isTimer = intent?.getBooleanExtra(ScheduleManager.EXTRA_IS_TIMER, false) ?: false
        val scheduleId = intent?.getIntExtra(ScheduleManager.EXTRA_SCHEDULE_ID, -1) ?: -1
        val timerId = intent?.getIntExtra(ScheduleManager.EXTRA_TIMER_ID, -1) ?: -1
        val label = intent?.getStringExtra(ScheduleManager.EXTRA_LABEL) ?: "수동 제어"
        val actionText = if (turnOn) "불 켜기 (ON)" else "불 끄기 (OFF)"

        val fgNotification = buildProgressNotification("미니빅 $actionText 실행 중...")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIF_ID_FG,
                fgNotification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIF_ID_FG, fgNotification)
        }

        executor.execute {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            val wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MiniBigTimer:BleWake")
            wakeLock.acquire(35_000L)

            try {
                val store = PrefsStore(this)
                val device = store.getDevice()
                if (device == null) {
                    store.appendLog("[$label] 실패: 등록된 미니빅 기기가 없습니다.")
                    postResultNotification("미니빅 실행 실패", "등록된 기기가 없습니다.")
                } else {
                    val res = BleExecutor.sendSwitchCommand(this, device, turnOn)
                    res.batteryPercent?.let { store.saveBattery(it) }
                    val prefix = if (res.success) "성공" else "실패"
                    store.appendLog("[$label] $actionText $prefix - ${res.message}")
                    postResultNotification(
                        "미니빅 $actionText $prefix",
                        "[$label] ${res.message}"
                    )
                }

                // 타이머 완료 시 목록에서 제거
                if (isTimer && timerId != -1) {
                    store.removeTimer(timerId)
                }

                // 예약 실행이었다면 다음 스케줄 재등록 또는 1회성 비활성화
                if (!isTimer && scheduleId != -1) {
                    val schedules = store.getSchedules()
                    val idx = schedules.indexOfFirst { it.id == scheduleId }
                    if (idx != -1) {
                        val item = schedules[idx]
                        if (item.daysMask == 0) {
                            schedules[idx] = item.copy(enabled = false)
                            store.saveSchedules(schedules)
                        } else if (item.enabled) {
                            ScheduleManager.schedule(this, item)
                        }
                    }
                }

                sendBroadcast(Intent(ACTION_LOG_UPDATED).setPackage(packageName))
            } finally {
                if (wakeLock.isHeld) {
                    wakeLock.release()
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf(startId)
            }
        }

        return START_NOT_STICKY
    }

    private fun ensureChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val fgChannel = NotificationChannel(
            CHANNEL_FG,
            "미니빅 백그라운드 제어",
            NotificationManager.IMPORTANCE_LOW
        )
        val resChannel = NotificationChannel(
            CHANNEL_RESULT,
            "예약 실행 결과 알림",
            NotificationManager.IMPORTANCE_DEFAULT
        )
        nm.createNotificationChannel(fgChannel)
        nm.createNotificationChannel(resChannel)
    }

    private fun buildProgressNotification(text: String): Notification {
        return NotificationCompat.Builder(this, CHANNEL_FG)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("미니빅 타이머")
            .setContentText(text)
            .setOngoing(true)
            .build()
    }

    private fun postResultNotification(title: String, text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notif = NotificationCompat.Builder(this, CHANNEL_RESULT)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .build()
        nm.notify(NOTIF_ID_RESULT, notif)
    }

    override fun onDestroy() {
        executor.shutdown()
        super.onDestroy()
    }

    companion object {
        const val ACTION_LOG_UPDATED = "com.minibig.timer.ACTION_LOG_UPDATED"
        private const val CHANNEL_FG = "minibig_ble_fg"
        private const val CHANNEL_RESULT = "minibig_ble_result"
        private const val NOTIF_ID_FG = 1001
        private const val NOTIF_ID_RESULT = 1002
    }
}
