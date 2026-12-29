package com.carykees.dawnstep

import android.content.Intent
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.carykees.dawnstep.core.MathPuzzle
import com.carykees.dawnstep.core.MemoryPuzzle
import com.carykees.dawnstep.core.PuzzleType
import com.carykees.dawnstep.core.WatchProtocol
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The alarm going off, what silences it, and everything that must not. */
@RunWith(AndroidJUnit4::class)
class RingingTest : Phone() {
    private fun tomorrowAt(hour: Int, minute: Int, second: Int) =
        ZonedDateTime.now().plusDays(1).withHour(hour).withMinute(minute).withSecond(second).withNano(0)

    // region A whole morning

    @Test fun aWholeMorningWithMath() {
        val a = save(Alarm(hour = 7))
        ui.sleep()
        setClock(tomorrowAt(6, 59, 56))
        assertNull("Rang early", ring)
        until("the alarm to go off", 10) { ring != null }
        assertTrue("Rang at ${ZonedDateTime.now()}", ZonedDateTime.now().let { it.hour == 7 && it.minute == 0 && it.second < 5 })
        shows("steps to go") // over the lock screen, by itself
        assertTrue(ui.isScreenOn)
        assertRinging()
        assertTrue(audio.getStreamVolume(AudioManager.STREAM_ALARM) >= audio.getStreamMaxVolume(AudioManager.STREAM_ALARM) * 0.7)
        until("the one-time alarm to switch off") { !alarms().single { it.id == a.id }.enabled }
        assertNull(next())
        for (round in 1..3) {
            shows("Round $round of 3")
            assertNull("No puzzle before the walk", ring!!.puzzle)
            assertRinging()
            walk()
            solve()
        }
        assertSilenced()
    }

    @Test fun aWholeMorningWithMemoryTiles() {
        ring(Alarm(puzzle = PuzzleType.MEMORY))
        repeat(3) { walk(); assertTrue(ring!!.puzzle is MemoryPuzzle); solve() }
        assertSilenced()
    }

    @Test fun aRepeatingAlarmPlansItsNextDay() {
        save(Alarm(hour = 7, days = 0b1111111))
        val day = tomorrowAt(6, 59, 57)
        setClock(day)
        until("the alarm to go off", 10) { ring != null }
        until("the day after to be planned") { next()?.toLocalDateTime() == day.plusDays(1).withHour(7).withMinute(0).withSecond(0).toLocalDateTime() }
        assertTrue(alarms().single().enabled)
    }

    /** Phones correct their own clock now and then. If that happens around the alarm time, the alarm must not be skipped. */
    @Test fun aClockCorrectionPastTheAlarmStillRings() {
        for (secondsPast in listOf(0, 1, 5, 300)) {
            save(Alarm(hour = 7))
            setClock(tomorrowAt(6, 50, 0))
            ui.executeShellCommand("cmd alarm set-time ${ZonedDateTime.now().withHour(7).withMinute(0).withSecond(0).withNano(0).plusSeconds(secondsPast.toLong()).toInstant().toEpochMilli()}")
            until("the alarm, $secondsPast s late", 10) { ring != null }
            reset()
        }
    }

    /** The same, at the worst moment: the alarm is due, but Android hasn't delivered it yet. */
    @Test fun rePlanningKeepsAnAlarmThatIsJustDue() {
        save(Alarm(hour = 7))
        setClock(tomorrowAt(6, 59, 0))
        val id = alarms().single().id.toString()
        val due = app.early.getSharedPreferences("due", android.content.Context.MODE_PRIVATE)
        due.edit().putLong(id, System.currentTimeMillis() - 500).commit()
        val missed = kotlinx.coroutines.runBlocking { app.scheduler.replan() }
        assertEquals("Re-planning must hand the alarm back to be rung", id, missed?.id.toString())
    }

    // endregion

    // region No way out

    @Test fun backHomeAndVolumeDoNotSilenceIt() {
        ring()
        repeat(3) { ui.pressBack() }
        shows("steps to go")
        val loud = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        repeat(8) { ui.pressKeyCode(KeyEvent.KEYCODE_VOLUME_DOWN) }
        audio.setStreamVolume(AudioManager.STREAM_ALARM, 1, 0)
        until("the volume to come back up") { audio.getStreamVolume(AudioManager.STREAM_ALARM) == loud }
        ui.pressHome()
        SystemClock.sleep(1000)
        assertRinging()
    }

    @Test fun openingTheAppLeadsBackToThePuzzle() {
        ring()
        ui.pressHome()
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        shows("steps to go")
    }

    @Test fun aRealAlarmHasNoEndButton() {
        ring()
        assertTrue(lacks("End test"))
        main { RingService.instance!!.endTest() }
        assertRinging()
    }

    @Test fun aTestCanBeEnded() {
        startRinging(RingService.TEST)
        assertRinging()
        tap("End test")
        assertSilenced()
    }

    @Test fun aRealAlarmTakesOverFromATest() {
        startRinging(RingService.TEST)
        shows("End test")
        AlarmReceiver().onReceive(context, Intent().putExtra(Scheduler.EXTRA_ID, save(Alarm()).id))
        until("the End button to go") { lacks("End test") }
        assertRinging()
    }

    @Test fun aSecondAlarmKeepsYourProgress() {
        ring()
        walk(); solve()
        RingService.start(context, save(Alarm(hour = 8)).id)
        SystemClock.sleep(800)
        assertEquals(1, ring!!.round)
        assertRinging()
    }

    @Test fun aWrongAnswerGivesANewProblem() {
        ring()
        walk()
        val first = ring!!.puzzle as MathPuzzle
        type(first.answer + 1)
        shows("Not quite")
        assertNotEquals(first, ring!!.puzzle)
        assertEquals(0, ring!!.round)
        assertRinging()
        solve()
        assertEquals(1, ring!!.round)
    }

    @Test fun aWrongTileGivesANewPattern() {
        ring(Alarm(puzzle = PuzzleType.MEMORY))
        walk()
        val first = ring!!.puzzle as MemoryPuzzle
        until("the pattern to finish", 10) { ui.hasObject(By.text("Repeat it: 0 of 3")) }
        find(By.desc("Tile ${(first.sequence[0] + 1) % 9 + 1}")).click()
        until("a new pattern") { ring!!.puzzle != first }
        assertRinging()
    }

    @Test fun thePopUpOnlyShowsAwayFromThePuzzle() {
        ring()
        until("no pop-up over the puzzle") { channel() == App.QUIET_CHANNEL }
        ui.pressHome()
        until("the pop-up elsewhere") { channel() == App.CHANNEL }
    }

    // endregion

    // region Sound

    @Test fun aMissingSoundFileStillRings() {
        ring(Alarm(sound = "content://media/external/audio/media/999999"))
        assertRinging()
    }

    @Test fun ringsInSilentModeAndDoNotDisturb() {
        try {
            ui.executeShellCommand("cmd audio set-ringer-mode SILENT")
            ui.executeShellCommand("cmd notification set_dnd alarms")
            ring()
            assertRinging()
            assertFalse(audio.isStreamMute(AudioManager.STREAM_ALARM))
            assertTrue(audio.getStreamVolume(AudioManager.STREAM_ALARM) > QUIET_VOLUME)
        } finally {
            ui.executeShellCommand("cmd notification set_dnd off")
            ui.executeShellCommand("cmd audio set-ringer-mode NORMAL")
        }
    }

    // endregion

    // region Your recorded walks and cheats

    @Test fun recordedWalksReachThePuzzle() {
        for (walk in listOf("walk_reading", "walk_slow", "walk_soft", "w_soft")) {
            ring()
            assertEquals(walk, 15, replay(walk))
            shows("Submit")
            reset()
        }
    }

    @Test fun recordedCheatsCountNothing() {
        ring()
        for (cheat in listOf("bounce_standing", "bounce_bed", "shake_bed", "lying_tapping")) assertEquals(cheat, 0, replay(cheat))
        assertRinging()
    }

    @Test fun theWatchStopsTheOneHandCheat() {
        ring()
        assertEquals(0, replay("w_cheat_hand", watch = WatchProtocol.STILL))
        shows("Your watch doesn't feel you walking.")
        assertEquals("With a walking wrist, steps count", 15, replay("w_walk", watch = WatchProtocol.MOVING))
    }

    @Test fun stepsStillCountWithoutAWatch() {
        ring()
        assertEquals("The watch is off the wrist", 15, replay("w_walk", watch = WatchProtocol.UNKNOWN))
    }

    @Test fun aDeadSensorOffersTenProblemsInstead() {
        ring()
        assertTrue(lacks("Motion sensor not working"))
        main { context.app.let { RingService.instance!!.run { getSystemService(android.hardware.SensorManager::class.java).unregisterListener(this) } } }
        RingService.sensorDeadMs = 1000
        tap("Motion sensor not working. Solve 10 problems")
        until("ten rounds") { ring!!.rounds == 10 }
        repeat(10) { solve() }
        assertSilenced()
    }

    // endregion

    // region Going back to bed

    @Test fun goingBackToBedRingsAgainOnce() {
        ring()
        repeat(3) { walk(); solve() }
        assertSilenced()
        RingService.start(context, RingService.BACK_IN_BED)
        until("the alarm to ring again") { ring != null }
        assertEquals("From the beginning", 0, ring!!.round)
        assertRinging()
        context.stopService(Intent(context, RingService::class.java))
        until("the alarm to stop") { ring == null }
        RingStore(app).clear(stayUp = false)
        RingService.start(context, RingService.BACK_IN_BED)
        SystemClock.sleep(1500)
        assertNull("Nothing was solved, so there is nothing to ring again", ring)
    }

    @Test fun aTestNeverRingsAgain() {
        startRinging(RingService.TEST)
        tap("End test")
        assertSilenced()
        RingService.start(context, RingService.BACK_IN_BED)
        SystemClock.sleep(1500)
        assertNull(ring)
    }

    // endregion
}
