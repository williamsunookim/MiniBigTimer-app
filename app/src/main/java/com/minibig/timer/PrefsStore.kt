package com.minibig.timer

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class PrefsStore(context: Context) {
    private val prefs = context.getSharedPreferences("minibig_timer_prefs", Context.MODE_PRIVATE)

    fun saveDevice(device: DeviceConfig) {
        val prev = getDevice()
        val obj = JSONObject().apply {
            put("address", device.address)
            put("name", device.name)
            put("idvHex", device.idvHex)
            put("isLegacy", device.isLegacy)
            put("dpId", device.dpId)
        }
        val editor = prefs.edit().putString(KEY_DEVICE, obj.toString())
        if (prev == null || prev.address != device.address) {
            editor.remove(KEY_BATTERY_PERCENT).remove(KEY_BATTERY_UPDATED_AT)
        }
        editor.apply()
    }

    fun saveBattery(percent: Int) {
        prefs.edit()
            .putInt(KEY_BATTERY_PERCENT, percent.coerceIn(0, 100))
            .putLong(KEY_BATTERY_UPDATED_AT, System.currentTimeMillis())
            .apply()
    }

    fun getBatteryPercent(): Int? {
        val v = prefs.getInt(KEY_BATTERY_PERCENT, -1)
        return if (v in 0..100) v else null
    }

    fun getBatteryUpdatedAt(): Long = prefs.getLong(KEY_BATTERY_UPDATED_AT, 0L)

    fun getDevice(): DeviceConfig? {
        val raw = prefs.getString(KEY_DEVICE, null) ?: return null
        return try {
            val obj = JSONObject(raw)
            DeviceConfig(
                address = obj.getString("address"),
                name = obj.optString("name", "MiniBig"),
                idvHex = obj.optString("idvHex", "0000"),
                isLegacy = obj.optBoolean("isLegacy", false),
                dpId = obj.optInt("dpId", 0)
            )
        } catch (_: Exception) {
            null
        }
    }

    fun getSchedules(): MutableList<ScheduleItem> {
        val raw = prefs.getString(KEY_SCHEDULES, "[]") ?: "[]"
        val result = mutableListOf<ScheduleItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                result.add(
                    ScheduleItem(
                        id = obj.getInt("id"),
                        label = obj.optString("label", ""),
                        hour = obj.getInt("hour"),
                        minute = obj.getInt("minute"),
                        turnOn = obj.getBoolean("turnOn"),
                        daysMask = obj.optInt("daysMask", 0),
                        enabled = obj.optBoolean("enabled", true)
                    )
                )
            }
        } catch (_: Exception) {
        }
        return result.sortedWith(compareBy({ it.hour }, { it.minute })).toMutableList()
    }

    fun saveSchedules(list: List<ScheduleItem>) {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("label", item.label)
                    put("hour", item.hour)
                    put("minute", item.minute)
                    put("turnOn", item.turnOn)
                    put("daysMask", item.daysMask)
                    put("enabled", item.enabled)
                }
            )
        }
        prefs.edit().putString(KEY_SCHEDULES, arr.toString()).apply()
    }

    fun nextScheduleId(): Int {
        val next = prefs.getInt(KEY_NEXT_ID, 100) + 1
        prefs.edit().putInt(KEY_NEXT_ID, next).apply()
        return next
    }

    fun getTimers(): MutableList<TimerItem> {
        val raw = prefs.getString(KEY_TIMERS, "[]") ?: "[]"
        val result = mutableListOf<TimerItem>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                result.add(
                    TimerItem(
                        id = obj.getInt("id"),
                        label = obj.optString("label", ""),
                        durationMillis = obj.getLong("durationMillis"),
                        triggerAtMillis = obj.getLong("triggerAtMillis"),
                        turnOn = obj.getBoolean("turnOn")
                    )
                )
            }
        } catch (_: Exception) {
        }
        return result.sortedBy { it.triggerAtMillis }.toMutableList()
    }

    fun saveTimers(list: List<TimerItem>) {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("label", item.label)
                    put("durationMillis", item.durationMillis)
                    put("triggerAtMillis", item.triggerAtMillis)
                    put("turnOn", item.turnOn)
                }
            )
        }
        prefs.edit().putString(KEY_TIMERS, arr.toString()).apply()
    }

    fun removeTimer(timerId: Int) {
        val updated = getTimers().filterNot { it.id == timerId }
        saveTimers(updated)
    }

    fun nextTimerId(): Int {
        val next = prefs.getInt(KEY_NEXT_TIMER_ID, 10000) + 1
        prefs.edit().putInt(KEY_NEXT_TIMER_ID, next).apply()
        return next
    }

    fun appendLog(message: String) {
        val fmt = SimpleDateFormat("MM-dd HH:mm:ss", Locale.KOREA)
        val entry = "[${fmt.format(Date())}] $message"
        val current = getLogs().toMutableList()
        current.add(0, entry)
        val trimmed = current.take(40)
        val arr = JSONArray()
        trimmed.forEach { arr.put(it) }
        prefs.edit().putString(KEY_LOGS, arr.toString()).apply()
    }

    fun getLogs(): List<String> {
        val raw = prefs.getString(KEY_LOGS, "[]") ?: "[]"
        val list = mutableListOf<String>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                list.add(arr.getString(i))
            }
        } catch (_: Exception) {
        }
        return list
    }

    fun clearLogs() {
        prefs.edit().putString(KEY_LOGS, "[]").apply()
    }

    companion object {
        private const val KEY_DEVICE = "device_config"
        private const val KEY_BATTERY_PERCENT = "battery_percent"
        private const val KEY_BATTERY_UPDATED_AT = "battery_updated_at"
        private const val KEY_SCHEDULES = "schedules"
        private const val KEY_TIMERS = "countdown_timers"
        private const val KEY_NEXT_ID = "next_schedule_id"
        private const val KEY_NEXT_TIMER_ID = "next_timer_id"
        private const val KEY_LOGS = "execution_logs"
    }
}
