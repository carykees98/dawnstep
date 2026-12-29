package com.carykees.dawnstep.watch

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.text.format.DateFormat
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.items
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material3.*
import com.google.android.gms.tasks.Task
import com.google.android.gms.wearable.DataClient
import com.google.android.gms.wearable.DataItem
import com.google.android.gms.wearable.DataMapItem
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import com.carykees.dawnstep.core.Days
import com.carykees.dawnstep.core.Groups
import com.carykees.dawnstep.core.WatchAlarm
import com.carykees.dawnstep.core.WatchEdit
import com.carykees.dawnstep.core.WatchProtocol
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.coroutines.resume
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull

/** Null when the task fails; every caller treats that as "the phone can't be reached". */
private suspend fun <T> Task<T>.orNull(): T? = suspendCancellableCoroutine { c ->
    addOnCompleteListener { t ->
        if (!t.isSuccessful) Log.w("DawnstepWatch", "Phone link: ${t.exception?.message}")
        c.resume(if (t.isSuccessful) t.result else null)
    }
}

/** The connection to the phone. Tests put a pretend phone behind it. */
internal interface PhoneLink {
    suspend fun phones(): List<String>
    fun send(phone: String, edit: String)
    /** Reports the current alarm list, if the phone has shared one, and then every change and reply. */
    suspend fun listen(onAlarms: (String) -> Unit, onReply: (String) -> Unit)
    fun stop()
}

private class WearLink(activity: ComponentActivity) : PhoneLink {
    private val data = Wearable.getDataClient(activity)
    private val messages = Wearable.getMessageClient(activity)
    private val nodes = Wearable.getNodeClient(activity)
    private var dataListener: DataClient.OnDataChangedListener? = null
    private var replyListener: MessageClient.OnMessageReceivedListener? = null

    override suspend fun phones() = nodes.connectedNodes.orNull().orEmpty().map { it.id }

    override fun send(phone: String, edit: String) { messages.sendMessage(phone, WatchProtocol.EDIT, edit.toByteArray()) }

    override suspend fun listen(onAlarms: (String) -> Unit, onReply: (String) -> Unit) {
        fun read(item: DataItem) {
            if (item.uri.path == WatchProtocol.ALARMS) onAlarms(DataMapItem.fromDataItem(item).dataMap.getString(WatchProtocol.ALARMS_KEY).orEmpty())
        }
        data.addListener(DataClient.OnDataChangedListener { events -> for (e in events) read(e.dataItem) }.also { dataListener = it })
        messages.addListener(
            MessageClient.OnMessageReceivedListener { m -> if (m.path == WatchProtocol.EDITED) onReply(String(m.data)) }.also { replyListener = it },
        )
        val items = data.dataItems.orNull() ?: return
        for (i in items) read(i)
        items.release()
    }

    override fun stop() { dataListener?.let(data::removeListener); replyListener?.let(messages::removeListener) }
}

/** The phone's alarms as last shared, and changes sent back to it. */
internal class PhoneAlarms(private val link: PhoneLink) {
    private var waiting: Pair<Int, CompletableDeferred<WatchEdit.Result>>? = null

    /** null until the phone's list has been read. */
    var alarms by mutableStateOf<List<WatchAlarm>?>(null); private set
    var connected by mutableStateOf(true); private set

    suspend fun start() {
        link.listen(
            onAlarms = { text -> alarms = WatchAlarm.decodeAll(text).sortedBy { it.hour * 60 + it.minute } },
            onReply = { text ->
                val reply = WatchEdit.decodeReply(text)
                if (reply != null && reply.request == waiting?.first) waiting?.second?.complete(reply.result)
            },
        )
        connected = link.phones().isNotEmpty()
    }

    fun stop() = link.stop()

    /** Returns null once the phone has made the change, or what to tell the user. */
    suspend fun send(make: (request: Int) -> WatchEdit): String? {
        val request = (0..Int.MAX_VALUE).random()
        val answer = CompletableDeferred<WatchEdit.Result>()
        waiting = request to answer
        val phones = link.phones()
        connected = phones.isNotEmpty()
        val phone = phones.firstOrNull() ?: return "Not saved. Your phone isn't connected."
        link.send(phone, make(request).encode())
        return when (withTimeoutOrNull(8_000) { answer.await() }) {
            WatchEdit.Result.OK -> null
            WatchEdit.Result.RINGING -> "Finish the alarm on your phone first."
            WatchEdit.Result.FAILED -> "Not saved. Check the alarm on your phone."
            null -> "Your phone didn't answer. Check the alarm there."
        }
    }
}

class WatchActivity : ComponentActivity() {
    private val phone by lazy { PhoneAlarms(WearLink(this)) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
        setContent {
            WatchApp(phone)
        }
    }
}

@Composable
internal fun WatchApp(phone: PhoneAlarms) {
    MaterialTheme(colorScheme = dynamicColorScheme(LocalContext.current) ?: MaterialTheme.colorScheme) {
        DisposableEffect(Unit) { onDispose { phone.stop() } }
        LaunchedEffect(Unit) { phone.start() }
        AppScaffold { Root(phone) }
    }
}

@Composable
private fun time(a: WatchAlarm): String =
    LocalTime.of(a.hour, a.minute).format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(LocalContext.current)) "HH:mm" else "h:mm a"))

private fun days(mask: Int) = when (mask) {
    0 -> "Once"
    0b1111111 -> "Every day"
    0b0011111 -> "Weekdays"
    0b1100000 -> "Weekends"
    else -> Days.WEEK.filter { Days.contains(mask, it) }.joinToString(" ") { it.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
}

private enum class Screen { LIST, EDIT, TIME }

@Composable
private fun Root(phone: PhoneAlarms) {
    val scope = rememberCoroutineScope()
    var screen by remember { mutableStateOf(Screen.LIST) }
    var draft by remember { mutableStateOf<WatchAlarm?>(null) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }

    fun send(make: (Int) -> WatchEdit) {
        if (busy) return
        busy = true; problem = null
        scope.launch {
            problem = phone.send(make)
            busy = false
            if (problem == null) screen = Screen.LIST
        }
    }

    BackHandler(screen != Screen.LIST) { problem = null; screen = if (screen == Screen.TIME && draft?.id != 0L) Screen.EDIT else Screen.LIST }
    val d = draft
    when {
        screen == Screen.TIME && d != null -> ScreenScaffold(timeText = {}) { // the clock would cover the picker's heading
            TimePicker(
                initialTime = LocalTime.of(d.hour, d.minute),
                onTimePicked = { draft = d.copy(hour = it.hour, minute = it.minute); screen = Screen.EDIT },
                timePickerType = if (DateFormat.is24HourFormat(LocalContext.current)) TimePickerType.HoursMinutes24H else TimePickerType.HoursMinutesAmPm12H,
            )
        }
        screen == Screen.EDIT && d != null -> EditScreen(
            d, busy, problem, onChange = { draft = it }, onTime = { screen = Screen.TIME },
            onSave = { send { WatchEdit.Save(it, d.copy(enabled = true)) } }, onDelete = { send { WatchEdit.Delete(it, d.id) } },
        )
        else -> ListScreen(
            phone, busy, problem,
            onAdd = { problem = null; draft = WatchAlarm(0, 7, 0, 0, true); screen = Screen.TIME },
            onEdit = { problem = null; draft = it; screen = Screen.EDIT },
            onToggle = { a, on -> send { WatchEdit.Save(it, a.copy(enabled = on)) } },
            onGroup = { name, on -> send { WatchEdit.Group(it, name, on) } },
        )
    }
}

@Composable
private fun Problem(text: String) = Text(
    text, Modifier.fillMaxWidth().padding(horizontal = 12.dp), color = MaterialTheme.colorScheme.error,
    textAlign = TextAlign.Center, style = MaterialTheme.typography.bodyMedium,
)

@Composable
private fun ListScreen(
    phone: PhoneAlarms, busy: Boolean, problem: String?,
    onAdd: () -> Unit, onEdit: (WatchAlarm) -> Unit, onToggle: (WatchAlarm, Boolean) -> Unit, onGroup: (String, Boolean) -> Unit,
) {
    val list = rememberScalingLazyListState()
    ScreenScaffold(scrollState = list) { pad ->
        ScalingLazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = pad) {
            item { ListHeader { Text("Alarms") } }
            if (problem != null) item { Problem(problem) }
            else if (!phone.connected) item { Problem("Phone not connected. You can look, but not change alarms.") }
            val alarms = phone.alarms
            if (alarms == null) item { Text("Open the app on your phone once to see alarms here.", textAlign = TextAlign.Center) }
            else if (alarms.isEmpty()) item { Text("No alarms yet") }
            val (loose, groups) = Groups.arrange(alarms.orEmpty()) { it.group }
            fun rows(list: List<WatchAlarm>) = items(list, key = { it.id }) { a ->
                SplitSwitchButton(
                    checked = a.enabled, onCheckedChange = { onToggle(a, it) }, toggleContentDescription = "Alarm on",
                    onContainerClick = { onEdit(a) }, modifier = Modifier.fillMaxWidth(), enabled = !busy,
                    secondaryLabel = { Text(days(a.days), maxLines = 1) },
                ) { Text(time(a), style = MaterialTheme.typography.titleLarge) }
            }
            rows(loose)
            for ((name, members) in groups) {
                val on = members.count { it.enabled }
                item(key = name) {
                    SwitchButton(
                        on > 0, { onGroup(name, it) }, Modifier.fillMaxWidth().padding(top = 8.dp), enabled = !busy,
                        secondaryLabel = { Text(Groups.summary(on, members.size)) },
                    ) { Text(name, maxLines = 2) }
                }
                rows(members)
            }
            if (alarms != null) item { FilledTonalButton(onAdd, Modifier.fillMaxWidth(), enabled = !busy) { Text("Add alarm") } }
        }
    }
}

@Composable
private fun EditScreen(
    a: WatchAlarm, busy: Boolean, problem: String?,
    onChange: (WatchAlarm) -> Unit, onTime: () -> Unit, onSave: () -> Unit, onDelete: () -> Unit,
) {
    val list = rememberScalingLazyListState()
    val locale = LocalConfiguration.current.locales[0]
    var sure by remember { mutableStateOf(false) }
    ScreenScaffold(scrollState = list) { pad ->
        ScalingLazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = pad) {
            item {
                FilledTonalButton(onTime, Modifier.fillMaxWidth(), enabled = !busy, secondaryLabel = { Text("Tap to change") }) {
                    Text(time(a), style = MaterialTheme.typography.titleLarge)
                }
            }
            if (problem != null) item { Problem(problem) }
            item { Button(onSave, Modifier.fillMaxWidth(), enabled = !busy) { Text(if (busy) "Saving…" else "Save") } }
            item { ListHeader { Text("Repeat: ${days(a.days)}", textAlign = TextAlign.Center) } }
            items(Days.WEEK) { d ->
                CheckboxButton(
                    Days.contains(a.days, d), { onChange(a.copy(days = Days.toggle(a.days, d))) }, Modifier.fillMaxWidth(), enabled = !busy,
                ) { Text(d.getDisplayName(TextStyle.FULL, locale)) }
            }
            if (a.id != 0L) item {
                OutlinedButton({ if (sure) onDelete() else sure = true }, Modifier.fillMaxWidth(), enabled = !busy) {
                    Text(if (sure) "Tap again to delete" else "Delete", color = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}
