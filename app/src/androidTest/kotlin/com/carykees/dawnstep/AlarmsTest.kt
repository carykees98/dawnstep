package com.carykees.dawnstep

import android.database.sqlite.SQLiteDatabase
import android.graphics.Point
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Direction
import androidx.test.uiautomator.Until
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
        find(By.scrollable(true).hasDescendant(By.text("Alarm sound"))).scrollUntil(Direction.DOWN, Until.findObject(By.text("Delete alarm")))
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

    // region Several at once, and groups

    private fun hold(text: String) = find(By.text(text)).longClick()
    private fun hours(on: Boolean = true) = alarms().filter { it.enabled == on }.map { it.hour }.sorted()
    private fun groupSwitch(name: String) = find(By.desc("Group $name")).click()

    @Test fun deletingSeveral() {
        for (h in 6..8) save(Alarm(hour = h))
        openApp()
        hold("6:00")
        shows("1 selected")
        tap("8:00")
        shows("2 selected")
        tap("Delete")
        shows("Delete 2 alarms?")
        assertEquals("Nothing goes before it is confirmed", 3, alarms().size)
        ui.wait(Until.findObjects(By.text("Delete")), 5_000).maxBy { it.visibleBounds.right - it.visibleBounds.top }.click()
        until("two alarms to go") { alarms().map { it.hour } == listOf(7) }
        until("Android to forget them") { next()?.toInstant() == expected(7, 0, 0) }
        shows("Alarm in")
    }

    @Test fun selectingAllAndBackingOut() {
        for (h in 6..8) save(Alarm(hour = h))
        openApp()
        tap("Select alarms")
        tap("Select all")
        shows("3 selected")
        tap("Select none")
        shows("Select alarms")
        tap("7:00") // picks it, rather than opening it
        shows("1 selected")
        ui.pressBack()
        shows("Alarm in")
        assertEquals(listOf(6, 7, 8), hours())
    }

    @Test fun makingAGroupAndSwitchingIt() {
        for (h in 6..8) save(Alarm(hour = h, enabled = h != 7))
        openApp()
        hold("6:00"); tap("7:00")
        tap("Group")
        find(By.clazz("android.widget.EditText")).text = " Work "
        tap("Save")
        shows("1 of 2 on")
        assertEquals(listOf("Work", "Work", null), alarms().sortedBy { it.hour }.map { it.group })
        groupSwitch("Work")
        until("only the alarm outside the group to be on") { hours() == listOf(8) }
        until("Android to forget the group's alarm") { next()?.toInstant() == expected(8, 0, 0) }
        shows("Off")
        groupSwitch("Work")
        until("only the alarm that was on before to be back") { hours() == listOf(6, 8) }
        until("Android to know it") { next()?.toInstant() == minOf(expected(6, 0, 0), expected(8, 0, 0)) }
    }

    @Test fun aGroupThatWasAllOffTurnsAllOn() {
        for (h in 6..7) save(Alarm(hour = h, enabled = false, group = "Work"))
        runBlocking { assertTrue(app.scheduler.setGroupEnabled("Work", true)) }
        assertEquals(listOf(6, 7), hours())
        assertEquals(minOf(expected(6, 0, 0), expected(7, 0, 0)), next()?.toInstant())
    }

    /** An alarm shown as on must ring, whatever its group did before. */
    @Test fun oneAlarmCanBeOnInAGroupThatIsOff() = runBlocking {
        for (h in 6..7) save(Alarm(hour = h, group = "Work"))
        app.scheduler.setGroupEnabled("Work", false)
        assertNull(next())
        app.scheduler.setEnabled(alarms().first { it.hour == 7 }, true)
        assertEquals(expected(7, 0, 0), next()?.toInstant())
        app.scheduler.setGroupEnabled("Work", false)
        app.scheduler.setGroupEnabled("Work", true)
        assertEquals("Back to how it was when last switched off", listOf(7), hours())
    }

    @Test fun choosingAGroupWhileEditingAndLeavingIt() {
        save(Alarm(hour = 6, group = "Work")); save(Alarm(hour = 7))
        openApp()
        tap("7:00")
        tap("None")
        tap("Work")
        ui.wait(Until.findObjects(By.text("Save")), 5_000).minBy { it.visibleBounds.top }.click()
        find(By.text("Save")).click()
        shows("All on")
        tap("Work") // picks the whole group
        shows("2 selected")
        tap("Group")
        tap("No group")
        until("the group to be gone") { alarms().all { it.group == null } }
        assertEquals(listOf(6, 7), hours())
    }

    @Test fun anUpdateKeepsAlarmsFromTheFirstVersion() {
        val name = "old.db"
        context.deleteDatabase(name)
        SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name).also { it.parentFile!!.mkdirs() }, null).use {
            it.execSQL("CREATE TABLE alarms (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, hour INTEGER NOT NULL, minute INTEGER NOT NULL, days INTEGER NOT NULL, enabled INTEGER NOT NULL, puzzle TEXT NOT NULL, difficulty TEXT NOT NULL, sound TEXT)")
            it.execSQL("INSERT INTO alarms VALUES (4, 7, 5, 31, 1, 'MEMORY', 'HARD', 'content://some/sound')")
            it.version = 1
        }
        val db = Db.open(context, name)
        try {
            assertEquals(listOf(Alarm(4, 7, 5, 31, true, PuzzleType.MEMORY, Difficulty.HARD, "content://some/sound")), runBlocking { db.alarms().all() })
        } finally {
            db.close(); context.deleteDatabase(name)
        }
    }

    // endregion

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

    @Test fun watchSwitchesAGroup() {
        save(Alarm(hour = 6, group = "Work"))
        assertEquals(WatchEdit.Result.OK, watch(WatchEdit.Group(1, "Work", false)))
        assertNull(next())
        assertEquals(WatchEdit.Result.OK, watch(WatchEdit.Group(2, "Work", true)))
        assertEquals(expected(6, 0, 0), next()?.toInstant())
        assertEquals(WatchEdit.Result.FAILED, watch(WatchEdit.Group(3, "Gone", true)))
    }

    @Test fun watchCannotReviveADeletedAlarm() {
        assertEquals(WatchEdit.Result.FAILED, watch(WatchEdit.Save(1, WatchAlarm(99_999, 7, 0, 0, true))))
        assertTrue(alarms().isEmpty())
    }

    @Test fun watchIsNoWayOutOfARingingAlarm() {
        val a = ring()
        assertEquals(WatchEdit.Result.RINGING, watch(WatchEdit.Delete(1, a.id)))
        assertEquals(WatchEdit.Result.RINGING, watch(WatchEdit.Group(2, "Work", false)))
        assertRinging()
        assertEquals(1, alarms().size)
    }

    // endregion
}
