package com.carykees.dawnstep

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import com.carykees.dawnstep.core.nextTrigger
import java.time.ZonedDateTime
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class Scheduler(private val app: App) {
    private val manager = app.getSystemService(AlarmManager::class.java)
    private val dao get() = app.db.alarms()
    private val lock = Mutex()
    /** When each alarm is due, so a reboot can tell that one was missed while the phone was off. */
    private val due by lazy { app.early.getSharedPreferences("due", Context.MODE_PRIVATE) }

    private fun fireIntent(id: Long) = PendingIntent.getBroadcast(
        app, id.toInt(), Intent(app, AlarmReceiver::class.java).putExtra(EXTRA_ID, id),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    private fun schedule(alarm: Alarm) {
        if (!alarm.enabled) return cancel(alarm.id)
        val at = nextTrigger(alarm.hour, alarm.minute, alarm.days, ZonedDateTime.now()).toInstant().toEpochMilli()
        val show = PendingIntent.getActivity(
            app, 0, Intent(app, MainActivity::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        manager.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), fireIntent(alarm.id))
        due.edit(commit = true) { putLong(alarm.id.toString(), at) }
    }

    private fun cancel(id: Long) {
        manager.cancel(fireIntent(id))
        due.edit(commit = true) { remove(id.toString()) }
    }

    suspend fun save(alarm: Alarm) = lock.withLock {
        val inserted = dao.save(alarm.copy(paused = alarm.paused && !alarm.enabled))
        schedule(if (alarm.id == 0L) alarm.copy(id = inserted) else alarm)
    }

    suspend fun setEnabled(alarm: Alarm, on: Boolean) = lock.withLock {
        dao.setEnabled(alarm.id, on)
        schedule(alarm.copy(enabled = on))
    }

    suspend fun delete(ids: Collection<Long>) = lock.withLock { ids.forEach(::cancel); dao.delete(ids) }
    suspend fun delete(id: Long) = delete(listOf(id))

    /** Moves alarms into a group, or out of any when [group] is null. Doesn't switch them on or off. */
    suspend fun setGroup(ids: Collection<Long>, group: String?) = lock.withLock { dao.setGroup(ids, group) }

    /**
     * Switches a group's alarms, so that an alarm shown as on always rings.
     * Switching it back on restores the alarms that were on before, or all of them if none is known to have been.
     * Returns false if there is no such group.
     */
    suspend fun setGroupEnabled(group: String, on: Boolean): Boolean = lock.withLock {
        val before = dao.inGroup(group)
        val restore = before.any { it.paused }
        val after = before.map {
            if (on) it.copy(enabled = it.enabled || it.paused || !restore, paused = false)
            else it.copy(enabled = false, paused = it.enabled)
        }
        dao.saveAll(after)
        after.forEach(::schedule)
        after.isNotEmpty()
    }

    /** The alarm has begun ringing: line up its next day, or switch it off if it rings once. */
    suspend fun onFired(alarm: Alarm) = lock.withLock {
        // Re-read: it may have been edited in the moment before it rang.
        val current = dao.get(alarm.id) ?: return@withLock
        if (current.days == 0) { dao.setEnabled(current.id, false); cancel(current.id) } else schedule(current)
    }

    /**
     * Plans every alarm again, after a restart, an update or a change of clock or time zone.
     * Returns an alarm that recently came due without ringing. Planning that one for its next day would skip it:
     * the phone may have been off, or have corrected its clock just as the alarm was about to be delivered.
     */
    suspend fun replan(wasOff: Boolean = false): Alarm? = lock.withLock {
        val now = System.currentTimeMillis()
        var missed: Alarm? = null
        for (alarm in dao.all().filter { it.enabled }) {
            val at = due.getLong(alarm.id.toString(), 0)
            if (at !in 1..now) { schedule(alarm); continue }
            val recent = now - at < MISSED_WINDOW_MS
            if (recent) missed = alarm
            // A one-time alarm is used up once missed, unless only the clock was moved far ahead.
            if (alarm.days == 0 && (recent || wasOff)) { dao.setEnabled(alarm.id, false); cancel(alarm.id) } else schedule(alarm)
        }
        missed
    }

    companion object {
        const val EXTRA_ID = "id"
        const val MISSED_WINDOW_MS = 60 * 60 * 1000L
    }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        RingService.start(context, intent.getLongExtra(Scheduler.EXTRA_ID, 0))
    }
}

class SystemReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.app
        val pending = goAsync()
        app.scope.launch {
            try {
                val action = intent.action
                val missed = app.scheduler.replan(wasOff = action == Intent.ACTION_LOCKED_BOOT_COMPLETED)
                // Restarting the phone is not a way out: carry on with an unfinished alarm.
                val interrupted = action in setOf(Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED) && RingStore(app).load() != null
                if (interrupted) RingService.start(app, RingService.RESUME)
                else if (missed != null) RingService.start(app, missed.id)
            } finally {
                pending.finish()
            }
        }
    }
}
