package com.carykees.dawnstep.core

import java.time.DayOfWeek.*
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random
import kotlin.test.*

class ScheduleTest {
    @Test fun weekStartsOnSundayWithEveryDayOnce() {
        assertEquals(SUNDAY, Days.WEEK.first()); assertEquals(SATURDAY, Days.WEEK.last())
        assertEquals(7, Days.WEEK.toSet().size)
    }
    private val ny = ZoneId.of("America/New_York")
    private fun at(y: Int, mo: Int, d: Int, h: Int, mi: Int) = ZonedDateTime.of(y, mo, d, h, mi, 0, 0, ny)

    @Test fun laterToday() = assertEquals(at(2026, 12, 29, 7, 0), nextTrigger(7, 0, 0, at(2026, 12, 29, 6, 0)))
    @Test fun exactlyNowMeansTomorrow() = assertEquals(at(2026, 12, 30, 7, 0), nextTrigger(7, 0, 0, at(2026, 12, 29, 7, 0)))

    @Test fun weekdaysSkipWeekend() {
        val mask = listOf(MONDAY, TUESDAY, WEDNESDAY, THURSDAY, FRIDAY).sumOf(Days::bit)
        assertEquals(at(2027, 1, 4, 7, 0), nextTrigger(7, 0, mask, at(2027, 1, 1, 8, 0))) // Fri -> Mon, over new year
    }

    @Test fun sameDayNextWeek() =
        assertEquals(at(2027, 1, 5, 7, 0), nextTrigger(7, 0, Days.bit(TUESDAY), at(2026, 12, 29, 7, 0)))

    @Test fun springForwardGapStillRings() =
        assertEquals(at(2027, 3, 14, 3, 30), nextTrigger(2, 30, 0, at(2027, 3, 14, 0, 0)))

    @Test fun fallBackRingsOnce() {
        val first = nextTrigger(1, 30, 0, at(2027, 11, 7, 0, 0))
        assertEquals(first.withEarlierOffsetAtOverlap(), first)
        assertEquals(at(2027, 11, 8, 1, 30), nextTrigger(1, 30, 0, first))
    }

    @Test fun wallClockTimeHeldAcrossDst() =
        assertEquals(at(2027, 3, 14, 7, 0), nextTrigger(7, 0, 0, at(2027, 3, 13, 22, 0)))
}

class PuzzleTest {
    @Test fun mathAnswersMatchTheirText() {
        val rng = Random(1)
        for (d in Difficulty.entries) repeat(500) {
            val p = mathPuzzle(d, rng)
            val t = p.text.split(" ")
            val a = t[0].toInt(); val b = t[2].toInt()
            var v = if (t[1] == "×") a * b else a + b
            if (t.size == 5) v += (if (t[3] == "−") -1 else 1) * t[4].toInt()
            assertEquals(v, p.answer)
            assertTrue(p.answer > 0) // the keypad has no minus key
        }
    }
    @Test fun memoryNeverRepeatsATileInARow() = repeat(500) {
        val s = memoryPuzzle(Random(it)).sequence
        assertEquals(MemoryPuzzle.LENGTH, s.size)
        assertTrue(s.zipWithNext().all { (a, b) -> a != b })
    }
}

/** Replays real recordings from the phone. */
class StepCounterTest {
    private fun count(name: String, requireScreenUp: Boolean = true, confirmed: () -> Boolean = { true }): Int {
        val counter = StepCounter(requireScreenUp, confirmed)
        var steps = 0
        javaClass.getResourceAsStream("/$name.csv")!!.bufferedReader().forEachLine { line ->
            val p = line.split(",")
            val (x, y, z) = p.drop(2).map(String::toDouble)
            if (p[0] == "9") counter.onGravity(x, y, z) else steps += counter.onAccelerometer(p[1].toLong(), x, y, z)
        }
        return steps
    }
    @Test fun thirtyStepsReadingTheScreen() = count("walk_reading").let { assertTrue(it in 28..32, "$it") }
    @Test fun slowWalkOverTheSameRoute() = count("walk_slow").let { assertTrue(it in 34..46, "$it") }
    @Test fun aboutThirtyNormalSteps() = count("walk_again").let { assertTrue(it in 28..36, "$it") }
    @Test fun aboutThirtySoftSteps() = count("walk_soft").let { assertTrue(it in 28..40, "$it") }
    @Test fun walkWithWatch() = count("w_walk").let { assertTrue(it in 28..34, "$it") }
    @Test fun verySoftWalk() = count("w_soft").let { assertTrue(it in 27..36, "$it") }
    @Test fun nothingCountsUntilTheWatchAgrees() {
        assertTrue(count("w_cheat_hand") > 15) // fools the phone alone
        assertEquals(0, count("w_cheat_hand", confirmed = { false }))
    }
    @Test fun bouncingByHandWhileStandingCountsNothing() = assertEquals(0, count("bounce_standing"))
    @Test fun bouncingByHandInBedCountsNothing() = assertEquals(0, count("bounce_bed"))
    @Test fun shakingInBedCountsNothing() = assertEquals(0, count("shake_bed"))
    @Test fun usingThePhoneInBedCountsNothing() = assertEquals(0, count("lying_tapping"))
    @Test fun shakingIsRejectedEvenWithoutTheScreenCheck() = assertEquals(0, count("shake_bed", requireScreenUp = false))
}

class WristTest {
    /** The share of readings, after settling in, that say the wrist is moving. */
    private fun moving(name: String): Double {
        val wrist = WristMotion()
        val said = mutableListOf<Boolean>()
        var start = 0L
        javaClass.getResourceAsStream("/$name.csv")!!.bufferedReader().forEachLine { line ->
            val p = line.split(",")
            val (x, y, z) = p.drop(2).map(String::toDouble)
            if (p[0] == "9") return@forEachLine wrist.onGravity(x, y, z)
            val t = p[1].toLong()
            if (start == 0L) start = t
            wrist.onAccelerometer(t, x, y, z)
            if (t - start > 4_000_000_000L) said += wrist.moving
        }
        return said.count { it } / said.size.toDouble()
    }
    @Test fun walkingMovesTheWrist() = assertEquals(1.0, moving("watch_w_walk"))
    @Test fun softWalkingMovesTheWrist() = assertEquals(1.0, moving("watch_w_soft"))
    @Test fun cheatingWithTheOtherHandDoesNot() = assertEquals(0.0, moving("watch_w_cheat_hand"))
}

class StayUpTest {
    private fun run(moving: (second: Int) -> Boolean): Pair<StayUp.Verdict, Int> {
        val s = StayUp(0)
        for (t in 1..2000) s.update(t * 1000L, moving(t)).let { if (it != StayUp.Verdict.WATCHING) return it to t }
        error("never decided")
    }
    @Test fun lyingStillFromTheStart() = assertEquals(StayUp.Verdict.ASLEEP to 300, run { false })
    @Test fun upAndAbout() = assertEquals(StayUp.Verdict.DONE to 900, run { it % 6 == 0 })
    @Test fun turningOverInBedIsNotBeingUp() = assertEquals(StayUp.Verdict.ASLEEP, run { it % 100 < 3 }.first)
    @Test fun backToBedAfterFourMinutes() {
        val (verdict, at) = run { it < 240 }
        assertEquals(StayUp.Verdict.ASLEEP, verdict); assertTrue(at in 500..545, "$at")
    }
}

class AlarmSyncTest {
    private val a = WatchAlarm(3, 6, 30, 0b0011111, true)
    @Test fun listSurvivesTheTrip() {
        val all = listOf(a, WatchAlarm(4, 23, 59, 0, false), a.copy(id = 5, group = "Work; early, 100% +é 🌅"))
        assertEquals(all, WatchAlarm.decodeAll(WatchAlarm.encodeAll(all)))
        assertEquals(emptyList(), WatchAlarm.decodeAll(""))
    }
    @Test fun editsSurviveTheTrip() {
        for (e in listOf(WatchEdit.Save(7, a), WatchEdit.Delete(8, 3), WatchEdit.Save(9, a.copy(group = "Early shift")), WatchEdit.Group(10, "Early shift", true), WatchEdit.Group(11, "a;b,c", false))) assertEquals(e, WatchEdit.decode(e.encode()))
        val r = WatchEdit.Reply(7, WatchEdit.Result.RINGING)
        assertEquals(r, WatchEdit.decodeReply(r.encode()))
    }
    @Test fun nonsenseIsRefused() {
        for (t in listOf("", "1 save 3,24,0,0,1", "1 save 3,6,60,0,1", "1 save 3,6,0,128,1", "1 save x", "1 drop 3", "1 delete x", "1 group-on ", "1 group-on %zz", "1 save 3,6,0,0,1,a,b", "1 save 3,6,0,0,1,"))
            assertNull(WatchEdit.decode(t), t)
        assertNull(WatchEdit.decodeReply("1 MAYBE"))
    }
}

class GroupsTest {
    @Test fun namesAreTidied() {
        assertEquals("Early shift", Groups.clean("  Early   shift "))
        assertNull(Groups.clean("   "))
        assertEquals("Work", Groups.clean("work", listOf("Home", "Work")))
        assertEquals(Groups.MAX_LENGTH, Groups.clean("x".repeat(99))!!.length)
    }
    @Test fun summaries() = assertEquals(listOf("Off", "1 of 2 on", "All on", "On"), listOf(Groups.summary(0, 2), Groups.summary(1, 2), Groups.summary(2, 2), Groups.summary(1, 1)))
    @Test fun looseAlarmsComeFirstThenGroupsByName() {
        val (loose, groups) = Groups.arrange(listOf("7 work", "8", "9 Gym", "10 work")) { it.substringAfter(" ", "").ifEmpty { null } }
        assertEquals(listOf("8"), loose)
        assertEquals(listOf("Gym" to listOf("9 Gym"), "work" to listOf("7 work", "10 work")), groups)
    }
}

class WakeSessionTest {
    private val math = Challenge(PuzzleType.MATH, Difficulty.EASY)
    private fun WakeSession.walk() = repeat(challenge.stepsPerRound) { step() }

    @Test fun threeRoundsInOrder() {
        val s = WakeSession(math)
        repeat(3) {
            assertNull(s.puzzle)
            assertEquals(Answer.IGNORED, s.answerMath(1))
            repeat(14) { s.step() }
            assertNull(s.puzzle)
            s.step()
            assertFalse(s.step())
            assertEquals(Answer.CORRECT, s.answerMath((s.puzzle as MathPuzzle).answer))
        }
        assertTrue(s.done)
    }
    @Test fun wrongAnswerGivesANewPuzzleInTheSameRound() {
        val s = WakeSession(math); s.walk()
        val old = s.puzzle as MathPuzzle
        assertEquals(Answer.WRONG, s.answerMath(old.answer + 1))
        assertNotEquals<Puzzle?>(old, s.puzzle)
        assertEquals(0, s.round)
    }
    @Test fun memoryGrowsFromThreeToFive() {
        val s = WakeSession(math.copy(type = PuzzleType.MEMORY)); s.walk()
        val seq = (s.puzzle as MemoryPuzzle).sequence
        for (len in 3..5) { assertEquals(len, s.stage); for (i in 0 until len) s.tapTile(seq[i]) }
        assertEquals(1, s.round); assertNull(s.puzzle)
    }
    @Test fun memoryMistakeStartsOver() {
        val s = WakeSession(math.copy(type = PuzzleType.MEMORY)); s.walk()
        val seq = (s.puzzle as MemoryPuzzle).sequence
        s.tapTile(seq[0])
        assertEquals(Answer.WRONG, s.tapTile((seq[1] + 1) % 9))
        assertEquals(0, s.tapped); assertEquals(3, s.stage)
    }
    @Test fun fallbackIsTenPuzzlesWithoutWalking() {
        val s = WakeSession(Challenge.FALLBACK)
        repeat(10) { assertFalse(s.done); s.answerMath((s.puzzle as MathPuzzle).answer) }
        assertTrue(s.done)
    }
    @Test fun resumesAfterRestart() {
        val s = WakeSession(math); s.walk(); s.answerMath((s.puzzle as MathPuzzle).answer); s.walk()
        val r = WakeSession(math, s.progress)
        assertEquals(1, r.round); assertNotNull(r.puzzle)
    }
}

/** Android only delivers a message whose path is also listed in the receiving app's manifest. */
class ManifestTest {
    private fun paths(app: String, attribute: String) =
        Regex("""android:$attribute="(/dawnstep[^"]*)"""").findAll(java.io.File("../$app/src/main/AndroidManifest.xml").readText()).map { it.groupValues[1] }.toSet()

    @Test fun phoneWakesForTheWatch() = assertEquals(setOf(WatchProtocol.ASLEEP, WatchProtocol.EDIT), paths("app", "path"))
    @Test fun watchWakesForThePhone() {
        val prefix = paths("wear", "pathPrefix").single()
        for (path in listOf(WatchProtocol.RING, WatchProtocol.RING_STOP, WatchProtocol.STAY_UP, WatchProtocol.EDITED)) assertTrue(path.startsWith(prefix), path)
    }
}
