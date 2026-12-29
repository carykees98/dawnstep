package com.carykees.dawnstep.core

import java.time.DayOfWeek
import java.time.LocalTime
import java.time.ZonedDateTime

/** Repeat days as a bitmask: bit 0 is Monday, bit 6 is Sunday. 0 means "ring once". */
object Days {
    /** The order days are shown in. Stored alarms don't depend on it. */
    val WEEK: List<DayOfWeek> = listOf(DayOfWeek.SUNDAY) + (DayOfWeek.entries - DayOfWeek.SUNDAY)

    fun bit(day: DayOfWeek): Int = 1 shl (day.value - 1)
    fun contains(mask: Int, day: DayOfWeek): Boolean = mask and bit(day) != 0
    fun toggle(mask: Int, day: DayOfWeek): Int = mask xor bit(day)
}

/**
 * The next time this alarm rings, strictly after [now].
 * A time skipped by daylight saving rings just after the gap; a repeated time rings once, at the first.
 */
fun nextTrigger(hour: Int, minute: Int, daysMask: Int, now: ZonedDateTime): ZonedDateTime {
    val time = LocalTime.of(hour, minute)
    for (offset in 0L..7L) {
        val date = now.toLocalDate().plusDays(offset)
        if (daysMask != 0 && !Days.contains(daysMask, date.dayOfWeek)) continue
        val candidate = ZonedDateTime.of(date, time, now.zone)
        if (candidate.toInstant().isAfter(now.toInstant())) return candidate
    }
    error("No trigger found for $hour:$minute mask=$daysMask")
}
