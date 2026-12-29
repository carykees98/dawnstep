package com.carykees.dawnstep.watch

import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.carykees.dawnstep.core.WatchAlarm
import com.carykees.dawnstep.core.WatchEdit
import com.carykees.dawnstep.core.WatchProtocol
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private fun onlyOnAnEmulator() = check(Build.HARDWARE == "ranchu") { "These tests only run on an emulator." }

/** The watch's alarm screens, talking to a pretend phone. */
@RunWith(AndroidJUnit4::class)
class WatchScreensTest {
    @get:Rule val screen = createComposeRule()

    private class FakePhone(var alarms: List<WatchAlarm>?) : PhoneLink {
        var connected = true
        /** null: the phone never answers. */
        var answer: WatchEdit.Result? = WatchEdit.Result.OK
        val edits = mutableListOf<WatchEdit>()
        private lateinit var onAlarms: (String) -> Unit
        private lateinit var onReply: (String) -> Unit

        override suspend fun phones() = if (connected) listOf("phone") else emptyList()
        override suspend fun listen(onAlarms: (String) -> Unit, onReply: (String) -> Unit) {
            this.onAlarms = onAlarms; this.onReply = onReply
            alarms?.let { onAlarms(WatchAlarm.encodeAll(it)) }
        }
        override fun send(phone: String, edit: String) {
            val e = WatchEdit.decode(edit)!!
            edits += e
            val result = answer ?: return
            if (result == WatchEdit.Result.OK) {
                alarms = when (e) {
                    is WatchEdit.Save -> alarms!!.filter { it.id != e.alarm.id } + if (e.alarm.id == 0L) e.alarm.copy(id = 50) else e.alarm
                    is WatchEdit.Delete -> alarms!!.filter { it.id != e.id }
                    is WatchEdit.Group -> alarms!!.map { if (it.group == e.name) it.copy(enabled = e.on) else it }
                }
                onAlarms(WatchAlarm.encodeAll(alarms!!))
            }
            onReply(WatchEdit.Reply(e.request, result).encode())
        }
        override fun stop() = Unit
    }

    private val seven = WatchAlarm(1, 7, 0, 0b0011111, true)

    @Before fun guard() = onlyOnAnEmulator()

    private fun open(vararg alarms: WatchAlarm) = FakePhone(alarms.toList()).also { show(it) }
    private fun show(phone: FakePhone) { screen.setContent { WatchApp(PhoneAlarms(phone)) }; screen.waitForIdle() }
    private fun tap(text: String) { scrollTo(text); screen.onNodeWithText(text).performClick(); screen.waitForIdle() }
    private fun scrollTo(text: String) {
        if (screen.onAllNodes(hasScrollToNodeAction()).fetchSemanticsNodes().isNotEmpty()) {
            screen.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text))
        }
    }
    private fun shows(text: String) { scrollTo(text); screen.onNodeWithText(text).assertIsDisplayed() }

    @Test fun listsThePhonesAlarmsEarliestFirst() {
        open(seven.copy(id = 2, hour = 21, days = 0), seven)
        shows("Weekdays"); shows("7:00 AM"); shows("9:00 PM"); shows("Once")
        val y = listOf("7:00 AM", "9:00 PM").map { screen.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertEquals(y.sorted(), y)
    }

    @Test fun switchingOff() {
        val phone = open(seven)
        screen.onNodeWithContentDescription("Alarm on").performClick()
        screen.waitForIdle()
        assertEquals(seven.copy(enabled = false), (phone.edits.single() as WatchEdit.Save).alarm)
        screen.onNodeWithContentDescription("Alarm on").assertIsOff()
    }

    @Test fun switchingAGroup() {
        val phone = open(seven, seven.copy(id = 2, hour = 6, group = "Gym"), seven.copy(id = 3, hour = 8, group = "Gym", enabled = false))
        shows("Gym"); shows("1 of 2 on")
        tap("Gym")
        val e = phone.edits.single() as WatchEdit.Group
        assertEquals("Gym" to false, e.name to e.on)
        shows("Off")
        tap("Gym")
        shows("All on")
    }

    @Test fun editingKeepsTheGroup() {
        val phone = open(seven.copy(group = "Gym"))
        tap("7:00 AM"); tap("Friday"); tap("Save")
        assertEquals(seven.copy(days = 0b0001111, group = "Gym"), (phone.edits.single() as WatchEdit.Save).alarm)
    }

    @Test fun addingAnAlarm() {
        val phone = open()
        shows("No alarms yet")
        tap("Add alarm")
        repeat(3) { // hour, minute, AM or PM
            val confirm = screen.onAllNodes(hasContentDescription("Confirm") or hasContentDescription("Next"))
            if (confirm.fetchSemanticsNodes().isNotEmpty()) { confirm.onFirst().performClick(); screen.waitForIdle() }
        }
        tap("Sunday"); tap("Tuesday")
        shows("Repeat: Sun Tue")
        tap("Save")
        val sent = (phone.edits.single() as WatchEdit.Save).alarm
        assertEquals(WatchAlarm(0, 7, 0, 0b1000010, true), sent)
        shows("7:00 AM") // back on the list
        shows("Add alarm")
    }

    @Test fun changingTheDays() {
        val phone = open(seven)
        tap("7:00 AM"); tap("Friday"); tap("Save")
        assertEquals(seven.copy(days = 0b0001111), (phone.edits.single() as WatchEdit.Save).alarm)
    }

    @Test fun deletingTakesTwoTaps() {
        val phone = open(seven)
        tap("7:00 AM"); tap("Delete")
        assertTrue(phone.edits.isEmpty())
        tap("Tap again to delete")
        assertEquals(1L, (phone.edits.single() as WatchEdit.Delete).id)
        shows("No alarms yet")
    }

    @Test fun theWeekStartsOnSunday() {
        open(seven)
        tap("7:00 AM")
        scrollTo("Sunday")
        val y = listOf("Sunday", "Monday").map { screen.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        assertTrue("$y", y[0] < y[1])
    }

    @Test fun saysWhenThePhoneIsRinging() = failure(WatchEdit.Result.RINGING, "Finish the alarm on your phone first.")
    @Test fun saysWhenThePhoneRefuses() = failure(WatchEdit.Result.FAILED, "Not saved. Check the alarm on your phone.")
    @Test fun saysWhenThePhoneNeverAnswers() = failure(null, "Your phone didn't answer. Check the alarm there.")

    private fun failure(answer: WatchEdit.Result?, message: String) {
        val phone = open(seven).also { it.answer = answer }
        tap("7:00 AM"); tap("Save")
        screen.mainClock.advanceTimeBy(9_000)
        screen.waitForIdle()
        shows(message)
        phone.answer = WatchEdit.Result.OK
        tap("Save")
        shows("Add alarm") // trying again works
    }

    @Test fun saysWhenThePhoneIsOutOfReach() {
        val phone = open(seven).also { it.connected = false }
        tap("7:00 AM"); tap("Save")
        shows("Not saved. Your phone isn't connected.")
        assertTrue(phone.edits.isEmpty())
    }

    @Test fun beforeThePhoneHasSharedAnything() {
        show(FakePhone(null))
        shows("Open the app on your phone once to see alarms here.")
        screen.onNodeWithText("Add alarm").assertDoesNotExist()
    }
}

/** Buzzing and the stay-up check, as the phone's messages start and stop them. */
@RunWith(AndroidJUnit4::class)
class WatchServiceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun phoneSays(path: String, data: String = "") {
        context.startForegroundService(Intent(context, WatchService::class.java).setAction(path).putExtra("data", data))
    }
    private fun until(what: String, seconds: Int = 5, ok: () -> Boolean) {
        val end = SystemClock.elapsedRealtime() + seconds * 1000
        while (!ok()) { if (SystemClock.elapsedRealtime() > end) throw AssertionError("Waited $seconds s for $what"); SystemClock.sleep(50) }
    }

    @Before fun guard() = onlyOnAnEmulator()
    @After fun stop() { context.stopService(Intent(context, WatchService::class.java)); until("the service to end") { !WatchService.running } }

    @Test fun buzzesUntilThePhoneStops() {
        phoneSays(WatchProtocol.RING, WatchProtocol.LOUD)
        until("buzzing") { WatchService.instance?.buzzing == true }
        phoneSays(WatchProtocol.RING, WatchProtocol.QUIET)
        until("quiet while walking") { WatchService.instance?.buzzing == false }
        phoneSays(WatchProtocol.RING, WatchProtocol.LOUD)
        until("buzzing again") { WatchService.instance?.buzzing == true }
        phoneSays(WatchProtocol.RING_STOP)
        until("the service to end") { !WatchService.running }
    }

    @Test fun keepsWatchAfterTheAlarmIsSolved() {
        phoneSays(WatchProtocol.RING, WatchProtocol.LOUD)
        until("buzzing") { WatchService.instance?.buzzing == true }
        phoneSays(WatchProtocol.STAY_UP)
        phoneSays(WatchProtocol.RING_STOP)
        until("quiet") { WatchService.instance?.buzzing == false }
        SystemClock.sleep(1500)
        assertTrue("Should still be checking that the wearer stays up", WatchService.running)
    }

    @Test fun stopsBuzzingWhenThePhoneGoesSilent() {
        phoneSays(WatchProtocol.RING, WatchProtocol.LOUD)
        until("buzzing") { WatchService.instance?.buzzing == true }
        SystemClock.sleep(WatchProtocol.LOST_MS - 5_000)
        assertTrue("Gave up too soon", WatchService.instance?.buzzing == true)
        until("the watch to give up", 10) { !WatchService.running }
    }
}
