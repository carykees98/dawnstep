package com.carykees.dawnstep

import android.graphics.Point
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.carykees.dawnstep.core.Difficulty
import com.carykees.dawnstep.core.PuzzleType
import com.carykees.dawnstep.core.WatchAlarm
import com.carykees.dawnstep.core.WatchEdit
import com.carykees.dawnstep.core.nextTrigger
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Setting alarms, on the phone and as asked by the watch. "Set" always means Android itself will go off at that time. */
@RunWith(AndroidJUnit4::class)
class AlarmsTest : Phone() {
    private fun expected(hour: Int, minute: Int, days: Int) = nextTrigger(hour, minute, days, ZonedDateTime.now()).toInstant()

    @Test fun addingAnAlarm() {
        openApp()
        shows("No alarms")
        tap("Add alarm")
        for (day in listOf("Monday", "Wednesday")) tap(day)
        shows("Mon, Wed")
        tap("Memory tiles")
        tap("Save")
        shows("Walk and memory tiles")
        val a = alarms().single()
        assertEquals(Alarm(a.id, 7, 0, 0b0000101, true, PuzzleType.MEMORY), a)
        assertEquals(expected(7, 0, a.days), next()?.toInstant())
        shows("Alarm in")
    }

    @Test fun changingTimeAndDifficulty() {
        save(Alarm(hour = 7, minute = 30))
        openApp()
        tap("7:30")
        // Tap the row below the middle: one hour and one minute later, and from AM to PM.
        for (wheel in listOf("Hour", "Minute", "AM or PM")) find(By.desc(wheel)).let {
            val b = it.visibleBounds
            ui.click(b.centerX(), b.bottom - b.height() / 6)
            android.os.SystemClock.sleep(600)
        }
        tap("Hard")
        tap("Save")
        shows("8:31")
        val a = alarms().single()
        assertEquals(listOf(20, 31, Difficulty.HARD), listOf(a.hour, a.minute, a.difficulty))
        assertEquals(expected(20, 31, 0), next()?.toInstant())
    }

    @Test fun cancellingChangesNothing() {
        val a = save(Alarm())
        openApp()
        tap("7:00")
        tap("Sunday")
        tap("Cancel")
        shows("Once")
        assertEquals(a, alarms().single())
    }

    @Test fun switchingOffAndOn() {
        save(Alarm())
        openApp()
        find(By.checkable(true)).click()
        shows("All alarms are off")
        until("Android to forget the alarm") { next() == null }
        find(By.checkable(true)).click()
        shows("Alarm in")
        until("Android to know the alarm") { next()?.toInstant() == expected(7, 0, 0) }
    }

    @Test fun deleting() {
        save(Alarm())
        openApp()
        tap("7:00")
        tap("Delete alarm")
        shows("No alarms")
        until("Android to forget the alarm") { next() == null }
        assertTrue(alarms().isEmpty())
    }

    @Test fun theWeekStartsOnSunday() {
        openApp()
        tap("Add alarm")
        val days = listOf("Sunday", "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday")
        val centres: List<Point> = days.map { find(By.desc(it)).visibleCenter }
        assertEquals(centres.sortedBy { it.x }, centres)
    }

    @Test fun theEarliestAlarmIsNext() {
        save(Alarm(hour = 9)); save(Alarm(hour = 6, minute = 15)); save(Alarm(hour = 8))
        val soonest = listOf(expected(9, 0, 0), expected(6, 15, 0), expected(8, 0, 0)).min()
        assertEquals(soonest, next()?.toInstant())
    }

    @Test fun movingTheClockKeepsTheAlarmTime() {
        save(Alarm(hour = 7))
        setClock(ZonedDateTime.now().plusDays(3).withHour(5).withMinute(0))
        until("the alarm to be planned again") { next()?.toInstant() == expected(7, 0, 0) }
    }

    @Test fun aNewTimeZoneKeepsTheAlarmTime() {
        save(Alarm(hour = 7))
        try {
            ui.executeShellCommand("cmd alarm set-timezone America/Los_Angeles")
            until("7:00 in the new zone") {
                next()?.withZoneSameInstant(java.time.ZoneId.of("America/Los_Angeles"))?.let { it.hour to it.minute } == 7 to 0
            }
        } finally {
            ui.executeShellCommand("cmd alarm set-timezone America/New_York")
        }
    }

    // region Asked by the watch

    private fun watch(edit: WatchEdit) = runBlocking { applyWatchEdit(app, edit) }

    @Test fun watchAddsAnAlarm() {
        assertEquals(WatchEdit.Result.OK, watch(WatchEdit.Save(1, WatchAlarm(0, 6, 45, 0b0011111, true))))
        val a = alarms().single()
        assertEquals(listOf(6, 45, 0b0011111), listOf(a.hour, a.minute, a.days))
        assertEquals(expected(6, 45, a.days), next()?.toInstant())
    }

    @Test fun watchChangesOnlyWhatItShows() {
        val a = save(Alarm(puzzle = PuzzleType.MEMORY, difficulty = Difficulty.HARD, sound = "content://some/sound"))
        assertEquals(WatchEdit.Result.OK, watch(WatchEdit.Save(1, WatchAlarm(a.id, 8, 5, 3, true))))
        assertEquals(a.copy(hour = 8, minute = 5, days = 3), alarms().single())
    }

    @Test fun watchSwitchesOffAndDeletes() {
        val a = save(Alarm())
        watch(WatchEdit.Save(1, WatchAlarm(a.id, 7, 0, 0, false)))
        assertNull(next())
        watch(WatchEdit.Delete(2, a.id))
        assertTrue(alarms().isEmpty())
    }

    @Test fun watchCannotReviveADeletedAlarm() {
        assertEquals(WatchEdit.Result.FAILED, watch(WatchEdit.Save(1, WatchAlarm(99_999, 7, 0, 0, true))))
        assertTrue(alarms().isEmpty())
    }

    @Test fun watchIsNoWayOutOfARingingAlarm() {
        val a = ring()
        assertEquals(WatchEdit.Result.RINGING, watch(WatchEdit.Delete(1, a.id)))
        assertRinging()
        assertEquals(1, alarms().size)
    }

    // endregion
}
