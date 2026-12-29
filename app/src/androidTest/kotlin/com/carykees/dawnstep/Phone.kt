package com.carykees.dawnstep

import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.Configurator
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import com.carykees.dawnstep.core.MathPuzzle
import com.carykees.dawnstep.core.MemoryPuzzle
import java.time.ZonedDateTime
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before

/** Drives the app as a person would, on an emulator. */
abstract class Phone {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    protected val context = instrumentation.targetContext!!
    protected val app = context.app
    protected val ui: UiDevice = UiDevice.getInstance(instrumentation)
    protected val audio = context.getSystemService(AudioManager::class.java)!!
    protected val ring get() = RingService.state.value

    @Before fun cleanStart() {
        check(Build.HARDWARE == "ranchu") { "These tests delete every alarm, so they only run on an emulator." }
        Configurator.getInstance().waitForIdleTimeout = 200
        RingService.sensorDeadMs = 60_000
        reset()
        audio.setStreamVolume(AudioManager.STREAM_ALARM, QUIET_VOLUME, 0)
        ui.wakeUp()
        ui.pressHome()
    }

    @After fun reset() {
        context.stopService(Intent(context, RingService::class.java))
        until("the last alarm to end") { RingService.instance == null }
        RingStore(app).clear(stayUp = false)
        runBlocking { for (a in alarms()) app.scheduler.delete(a.id) }
    }

    protected fun <T> until(what: String, seconds: Int = 15, value: () -> T): T {
        val end = SystemClock.elapsedRealtime() + seconds * 1000
        while (true) {
            val v = value()
            if (v != null && v != false) return v
            if (SystemClock.elapsedRealtime() > end) throw AssertionError("Waited $seconds s for $what")
            SystemClock.sleep(50)
        }
    }

    /** Runs on the main thread, where the service expects its calls. */
    protected fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return result!!.getOrThrow()
    }

    // region Screen

    protected fun find(s: BySelector): UiObject2 = ui.wait(Until.findObject(s), 15_000) ?: throw AssertionError("Not on screen: $s")
    protected fun tap(text: String) = find(if (ui.hasObject(By.text(text))) By.text(text) else By.desc(text).takeIf { ui.hasObject(it) } ?: By.text(text)).click()
    protected fun shows(text: String) = until("\"$text\" on screen") { ui.hasObject(By.textContains(text)) || ui.hasObject(By.descContains(text)) }
    protected fun lacks(text: String) = !ui.hasObject(By.textContains(text)) && !ui.hasObject(By.descContains(text))
    protected fun openApp() {
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        find(By.desc("Add alarm"))
    }

    // endregion

    // region Alarms

    protected fun alarms() = runBlocking { app.db.alarms().all() }
    protected fun save(alarm: Alarm): Alarm = runBlocking { app.scheduler.save(alarm); alarms().maxBy { it.id } }
    /** When Android will next set off an alarm clock. */
    protected fun next(): ZonedDateTime? = context.getSystemService(AlarmManager::class.java).nextAlarmClock
        ?.let { java.time.Instant.ofEpochMilli(it.triggerTime).atZone(java.time.ZoneId.systemDefault()) }
    protected fun setClock(at: ZonedDateTime) {
        ui.executeShellCommand("settings put global auto_time 0")
        ui.executeShellCommand("cmd alarm set-time ${at.toInstant().toEpochMilli()}")
        // Reacting to the change re-plans every alarm; let that finish so it can't overlap the test.
        SystemClock.sleep(700)
    }

    // endregion

    // region Ringing

    protected fun startRinging(id: Long) {
        RingService.start(context, id)
        until("ringing") { ring != null }
        context.startActivity(Intent(context, RingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        shows("steps to go")
    }
    protected fun ring(alarm: Alarm = Alarm()): Alarm = save(alarm).also { startRinging(it.id) }

    protected fun isLoud() = audio.activePlaybackConfigurations.any { it.audioAttributes.usage == AudioAttributes.USAGE_ALARM }
    protected fun assertRinging() {
        assertNotNull("The alarm should still be going", ring)
        until("the alarm sound") { isLoud() }
    }
    protected fun assertSilenced() {
        until("the alarm to stop") { ring == null && !isLoud() }
        until("the puzzle to close") { !ui.hasObject(By.textContains("to go")) && !ui.hasObject(By.desc("Submit")) }
        assertEquals(null, RingStore(app).load())
        until("the volume to be put back") { audio.getStreamVolume(AudioManager.STREAM_ALARM) == QUIET_VOLUME }
    }
    protected fun channel() = context.getSystemService(NotificationManager::class.java).activeNotifications.firstOrNull()?.notification?.channelId

    /** Only the emulator accepts these pretend steps. */
    protected fun walk(steps: Int = 15) {
        for (i in 1..steps) {
            val before = ring!!.steps
            context.sendBroadcast(Intent("com.carykees.dawnstep.STEP").setPackage(context.packageName))
            until("step $i") { ring?.puzzle != null || ring!!.steps > before }
        }
    }

    protected fun type(answer: Int) { for (key in answer.toString()) find(By.desc(key.toString())).click(); find(By.desc("Submit")).click() }

    /** Solves the puzzle showing now by pressing what a person would press. */
    protected fun solve() {
        val round = ring!!.round
        when (val p = ring!!.puzzle!!) {
            is MathPuzzle -> { shows(p.text); type(p.answer) }
            is MemoryPuzzle -> for (length in MemoryPuzzle.FIRST_STAGE..MemoryPuzzle.LENGTH) {
                until("the pattern to finish", 10) { ui.hasObject(By.text("Repeat it: 0 of $length")) }
                for (tile in p.sequence.take(length)) find(By.desc("Tile ${tile + 1}")).click()
            }
        }
        until("round ${round + 1} to be accepted") { ring?.round != round }
    }

    private var clockNs = SystemClock.elapsedRealtimeNanos()

    /** Feeds a recorded walk through the alarm instead of the emulator's motionless sensors. Returns the steps it counted. */
    protected fun replay(name: String, watch: String? = null): Int {
        val service = RingService.instance!!
        val lines = instrumentation.context.assets.open("$name.csv").bufferedReader().readLines().mapNotNull { line ->
            val p = line.split(",").map { it.toDoubleOrNull() ?: return@mapNotNull null }
            p
        }
        val before = ring!!.steps
        // Recordings follow each other in time, whenever they were made.
        val shift = clockNs + 5_000_000_000 - lines.first()[1].toLong()
        main {
            service.getSystemService(SensorManager::class.java).unregisterListener(service)
            // Starts in the recording's own pose. A jump from the emulator's would feel like a violent sway.
            lines.first { it[0] == 9.0 }.let { service.onReading(9, 0, it[2], it[3], it[4]) }
            for ((i, p) in lines.withIndex()) {
                if (watch != null && i % 50 == 0) service.onWatchMotion(watch)
                clockNs = p[1].toLong() + shift
                service.onReading(p[0].toInt(), clockNs, p[2], p[3], p[4])
            }
        }
        return if (ring!!.puzzle != null) ring!!.stepsNeeded else ring!!.steps - before
    }

    // endregion

    companion object { const val QUIET_VOLUME = 2 }
}
