package com.minibig.timer

import java.util.Calendar

data class DeviceConfig(
    val address: String,
    val name: String,
    val idvHex: String,
    val isLegacy: Boolean = false,
    val dpId: Int = 0
)

data class ScheduleItem(
    val id: Int,
    val label: String,
    val hour: Int,
    val minute: Int,
    val turnOn: Boolean,
    val daysMask: Int, // Calendar.SUNDAY(1)..SATURDAY(7) -> bit (dayOfWeek - 1); 0이면 1회성
    val enabled: Boolean
) {
    fun formattedTime(): String = String.format("%02d:%02d", hour, minute)

    fun formattedDays(): String {
        if (daysMask == 0) return "1회 실행"
        val allMask = 0b1111111
        val weekdayMask = (1 shl (Calendar.MONDAY - 1)) or
            (1 shl (Calendar.TUESDAY - 1)) or
            (1 shl (Calendar.WEDNESDAY - 1)) or
            (1 shl (Calendar.THURSDAY - 1)) or
            (1 shl (Calendar.FRIDAY - 1))
        val weekendMask = (1 shl (Calendar.SATURDAY - 1)) or
            (1 shl (Calendar.SUNDAY - 1))

        if (daysMask == allMask) return "매일"
        if (daysMask == weekdayMask) return "평일 (월~금)"
        if (daysMask == weekendMask) return "주말 (토·일)"

        val order = listOf(
            Calendar.MONDAY to "월",
            Calendar.TUESDAY to "화",
            Calendar.WEDNESDAY to "수",
            Calendar.THURSDAY to "목",
            Calendar.FRIDAY to "금",
            Calendar.SATURDAY to "토",
            Calendar.SUNDAY to "일"
        )
        return order.filter { (calDay, _) ->
            (daysMask and (1 shl (calDay - 1))) != 0
        }.joinToString("·") { it.second }
    }
}
