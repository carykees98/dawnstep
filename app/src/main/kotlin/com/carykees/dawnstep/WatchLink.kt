package com.carykees.dawnstep

import android.content.Context
import android.util.Log
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.PutDataMapRequest
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.carykees.dawnstep.core.WatchAlarm
import com.carykees.dawnstep.core.WatchEdit
import com.carykees.dawnstep.core.WatchProtocol
import kotlinx.coroutines.runBlocking

/** Best-effort messages to the watch. The alarm must work the same when there is no watch, so failures are only logged. */
object WatchLink {
    /** Shares the alarms with the watch. The system delivers them later if it is out of reach now. */
    fun publish(context: Context, alarms: List<Alarm>) {
        try {
            val list = alarms.map { WatchAlarm(it.id, it.hour, it.minute, it.days, it.enabled, it.group) }
            val request = PutDataMapRequest.create(WatchProtocol.ALARMS)
            request.dataMap.putString(WatchProtocol.ALARMS_KEY, WatchAlarm.encodeAll(list))
            Wearable.getDataClient(context).putDataItem(request.asPutDataRequest().setUrgent())
                .addOnFailureListener { Log.w("Dawnstep", "Couldn't share alarms: ${it.message}") }
        } catch (e: RuntimeException) {
            Log.w("Dawnstep", "Couldn't share alarms", e)
        }
    }

    fun send(context: Context, path: String, data: String = "") {
        try {
            val messages = Wearable.getMessageClient(context)
            Wearable.getNodeClient(context).connectedNodes
                .addOnSuccessListener { nodes ->
                    for (node in nodes) messages.sendMessage(node.id, path, data.toByteArray())
                        .addOnFailureListener { Log.w("Dawnstep", "Watch didn't get $path: ${it.message}") }
                }
                .addOnFailureListener { Log.w("Dawnstep", "No watch link: ${it.message}") }
        } catch (e: RuntimeException) { // Play services may be unavailable before the first unlock
            Log.w("Dawnstep", "No watch link", e)
        }
    }
}

/** Woken by the watch: the user went back to bed, or changed an alarm there. */
class WatchListener : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        when (event.path) {
            WatchProtocol.ASLEEP -> ringAgain()
            WatchProtocol.EDIT -> edit(event)
        }
    }

    private fun ringAgain() {
        if (RingService.state.value != null) return
        try {
            RingService.start(this, RingService.BACK_IN_BED)
        } catch (e: IllegalStateException) { // Android refused a start from the background
            Log.e("Dawnstep", "Couldn't ring again", e)
        }
    }

    /** Runs on this service's background thread, and waits, so Android keeps the app alive until it is done. */
    private fun edit(event: MessageEvent) {
        val edit = WatchEdit.decode(String(event.data)) ?: return
        val result = runBlocking { applyWatchEdit(app, edit) }
        Wearable.getMessageClient(this)
            .sendMessage(event.sourceNodeId, WatchProtocol.EDITED, WatchEdit.Reply(edit.request, result).encode().toByteArray())
    }

}

/** Makes a change asked for on the watch. Refused while ringing, or the watch would be a way out of the alarm. */
internal suspend fun applyWatchEdit(app: App, edit: WatchEdit): WatchEdit.Result {
    if (RingService.state.value != null) return WatchEdit.Result.RINGING
    try {
        when (edit) {
            is WatchEdit.Delete -> app.scheduler.delete(edit.id)
            is WatchEdit.Group -> if (!app.scheduler.setGroupEnabled(edit.name, edit.on)) return WatchEdit.Result.FAILED
            is WatchEdit.Save -> {
                val a = edit.alarm
                // An alarm deleted on the phone meanwhile must not come back.
                val base = if (a.id == 0L) Alarm() else app.db.alarms().get(a.id) ?: return WatchEdit.Result.FAILED
                app.scheduler.save(base.copy(hour = a.hour, minute = a.minute, days = a.days, enabled = a.enabled))
            }
        }
        return WatchEdit.Result.OK
    } catch (e: Exception) {
        Log.e("Dawnstep", "Watch edit failed", e)
        return WatchEdit.Result.FAILED
    }
}
