package com.carykees.dawnstep

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.carykees.dawnstep.core.Days
import com.carykees.dawnstep.core.Difficulty
import com.carykees.dawnstep.core.Groups
import com.carykees.dawnstep.core.PuzzleType
import com.carykees.dawnstep.core.nextTrigger
import java.time.Duration
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                RingService.state.map { it != null }.distinctUntilChanged().filter { it }.collect {
                    startActivity(Intent(this@MainActivity, RingActivity::class.java))
                }
            }
        }
        setContent { AppTheme { Backdrop { Root() } } }
    }

    override fun onStart() {
        super.onStart()
        // Opening the app during an alarm leads back to the puzzle, even if the alarm had been force-stopped.
        if (RingService.state.value == null && RingStore(app).load() != null) RingService.start(this, RingService.RESUME)
    }
}

fun formatTime(context: Context, hour: Int, minute: Int): String = LocalTime.of(hour, minute)
    .format(DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a"))

private fun daysText(mask: Int) = when (mask) {
    0 -> "Once"
    0b1111111 -> "Every day"
    0b0011111 -> "Weekdays"
    0b1100000 -> "Weekends"
    else -> Days.WEEK.filter { Days.contains(mask, it) }
        .joinToString(", ") { it.getDisplayName(TextStyle.SHORT, Locale.getDefault()) }
}

private fun Alarm.next(now: ZonedDateTime) = nextTrigger(hour, minute, days, now)

private fun untilText(at: ZonedDateTime, now: ZonedDateTime): String {
    val minutes = Duration.between(now, at).toMinutes() + 1
    val d = minutes / 1440; val h = minutes % 1440 / 60; val m = minutes % 60
    fun part(n: Long, unit: String) = if (n == 0L) null else "$n $unit${if (n == 1L) "" else "s"}"
    return "Alarm in " + listOfNotNull(part(d, "day"), part(h, "hour"), if (d == 0L) part(m, "minute") else null).joinToString("\n")
}

private fun puzzleText(a: Alarm) =
    if (a.puzzle == PuzzleType.MEMORY) "Walk and memory tiles" else "Walk and ${a.difficulty.name.lowercase()} math"

private fun List<Alarm>.groupNames() = mapNotNull { it.group }.distinct().sortedBy { it.lowercase() }

@Composable
private fun Root() {
    val app = LocalContext.current.app
    val alarms by remember { app.db.alarms().watch() }.collectAsState(null)
    var editing by remember { mutableStateOf<Alarm?>(null) }
    var setup by remember { mutableStateOf(false) }
    val edit = editing
    when {
        edit != null -> EditScreen(edit, alarms.orEmpty().groupNames()) { editing = null }
        setup -> SetupScreen { setup = false }
        else -> ListScreen(alarms, onEdit = { editing = it }, onSetup = { setup = true })
    }
}

@Composable
private fun ListScreen(alarms: List<Alarm>?, onEdit: (Alarm) -> Unit, onSetup: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val problems = rememberChecks().count { !it.ok }
    var now by remember { mutableStateOf(ZonedDateTime.now()) }
    LaunchedEffect(Unit) { while (true) { delay(5000); now = ZonedDateTime.now() } }
    val next = alarms.orEmpty().filter { it.enabled }.minOfOrNull { it.next(now) }
    // The alarms picked for deleting or grouping; null when not picking.
    var picked by remember { mutableStateOf<Set<Long>?>(null) }
    var grouping by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    // Alarms can disappear meanwhile, as when deleted on the watch.
    val chosen = picked?.let { ids -> alarms.orEmpty().filter { it.id in ids } }
    BackHandler(picked != null) { picked = null }

    @Composable
    fun Entry(a: Alarm) = AlarmRow(
        a, picked?.contains(a.id),
        onClick = { picked = picked?.let { if (a.id in it) it - a.id else it + a.id } ?: return@AlarmRow onEdit(a) },
        onHold = { picked = picked.orEmpty() + a.id },
        onToggle = { on -> app.scope.launch { app.scheduler.setEnabled(a, on) } },
    )
    val (loose, groups) = Groups.arrange(alarms.orEmpty()) { it.group }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        LazyColumn(
            Modifier.weight(1f), contentPadding = PaddingValues(12.dp, 0.dp, 12.dp, 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                // The tall header keeps the list within reach of a thumb, as in Samsung's own apps.
                Column(
                    Modifier.fillMaxWidth().height(230.dp), Arrangement.Center, Alignment.CenterHorizontally,
                ) {
                    if (alarms != null) Text(
                        if (chosen != null) (if (chosen.isEmpty()) "Select alarms" else "${chosen.size} selected")
                        else if (next != null) untilText(next, now) else if (alarms.isEmpty()) "No alarms" else "All alarms are off",
                        textAlign = TextAlign.Center,
                        style = LocalTextStyle.current.copy(brush = accentText(), fontSize = 32.sp, lineHeight = 40.sp, fontWeight = FontWeight.Medium),
                    )
                    if (next != null && chosen == null) Text(
                        next.format(DateTimeFormatter.ofPattern("EEE, MMM d, ")) + formatTime(context, next.hour, next.minute),
                        Modifier.padding(top = 8.dp), fontSize = 15.sp, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item {
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), Arrangement.End, Alignment.CenterVertically) {
                    if (chosen != null) {
                        val all = chosen.size == alarms.orEmpty().size
                        TextButton({ picked = if (all) emptySet() else alarms.orEmpty().map { it.id }.toSet() }) { Text(if (all) "Select none" else "Select all", fontSize = 16.sp) }
                    } else {
                        IconAction(R.drawable.ic_add, "Add alarm") { onEdit(Alarm()) }
                        if (!alarms.isNullOrEmpty()) IconAction(R.drawable.ic_check, "Select alarms") { picked = emptySet() }
                        IconAction(R.drawable.ic_settings, "Settings", onSetup)
                    }
                }
            }
            if (problems > 0 && chosen == null) item {
                Group { GroupRow("Finish setting up", "$problems permission${if (problems == 1) "" else "s"} left. Alarms may not ring properly until then.", onSetup) }
            }
            items(loose, key = { it.id }) { a -> Group { Entry(a) } }
            items(groups, key = { it.first }) { (name, members) ->
                Group {
                    val ids = members.map { it.id }.toSet()
                    val on = members.count { it.enabled }
                    val whole = picked?.containsAll(ids)
                    GroupRow(name, Groups.summary(on, members.size), { picked = if (whole == true) picked.orEmpty() - ids else picked.orEmpty() + ids }) {
                        val inLine = Modifier.offset(x = 6.dp) // with the alarms' own switches below
                        if (whole != null) Checkbox(whole, null, inLine.minimumInteractiveComponentSize())
                        else Switch(on > 0, { app.scope.launch { app.scheduler.setGroupEnabled(name, it) } }, inLine.semantics { contentDescription = "Group $name" })
                    }
                    for (a in members) { GroupDivider(); Entry(a) }
                }
            }
        }
        if (chosen != null) Row(Modifier.fillMaxWidth().padding(8.dp)) {
            @Composable
            fun Action(text: String, enabled: Boolean = true, onClick: () -> Unit) =
                TextButton(onClick, Modifier.weight(1f).height(52.dp), enabled) { Text(text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
            Action("Cancel") { picked = null }
            Action("Group", chosen.isNotEmpty()) { grouping = true }
            Action("Delete", chosen.isNotEmpty()) { deleting = true }
        }
    }
    if (grouping && chosen != null) GroupDialog(chosen.map { it.group }.distinct().singleOrNull(), chosen.any { it.group != null }, alarms.orEmpty().groupNames(), { grouping = false }) { name ->
        app.scope.launch { app.scheduler.setGroup(chosen.map { it.id }, name) }
        grouping = false; picked = null
    }
    if (deleting && chosen != null) AlertDialog(
        { deleting = false },
        confirmButton = {
            TextButton({ app.scope.launch { app.scheduler.delete(chosen.map { it.id }) }; deleting = false; picked = null }) {
                Text("Delete", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = { TextButton({ deleting = false }) { Text("Keep") } },
        title = { Text(if (chosen.size == 1) "Delete this alarm?" else "Delete ${chosen.size} alarms?") },
    )
}

/** Asks for a group's name. [onPick] gets null for no group. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupDialog(current: String?, grouped: Boolean, existing: List<String>, onDismiss: () -> Unit, onPick: (String?) -> Unit) {
    var typed by remember { mutableStateOf(current.orEmpty()) }
    val name = Groups.clean(typed, existing)
    AlertDialog(
        onDismiss,
        confirmButton = { TextButton({ onPick(name) }, enabled = name != null) { Text("Save") } },
        dismissButton = {
            if (grouped) TextButton({ onPick(null) }) { Text("No group") }
            TextButton(onDismiss) { Text("Cancel") }
        },
        title = { Text("Group") },
        text = {
            Column {
                OutlinedTextField(typed, { typed = it.take(Groups.MAX_LENGTH) }, Modifier.fillMaxWidth(), label = { Text("Group name") }, singleLine = true)
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (g in existing) FilterChip(g == name, { typed = g }, { Text(g, Modifier.padding(vertical = 8.dp)) }, shape = CircleShape)
                }
            }
        },
    )
}

/** [picked] is null unless alarms are being picked; then a tick box takes the place of the switch. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AlarmRow(a: Alarm, picked: Boolean?, onClick: () -> Unit, onHold: () -> Unit, onToggle: (Boolean) -> Unit) {
    val context = LocalContext.current
    val strong = MaterialTheme.colorScheme.onSurface.copy(alpha = if (a.enabled) 1f else 0.45f)
    Row(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onHold, onLongClickLabel = "Select").padding(22.dp, 18.dp, 16.dp, 18.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            val (digits, half) = formatTime(context, a.hour, a.minute).split(" ").let { it[0] to it.getOrNull(1) }
            Row {
                Text(digits, Modifier.alignByBaseline(), fontSize = 38.sp, color = strong)
                if (half != null) Text(" $half", Modifier.alignByBaseline(), fontSize = 17.sp, color = strong)
            }
            Text(puzzleText(a), fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (a.days == 0 || a.days == 127) Text(daysText(a.days), fontSize = 14.sp, color = strong)
        else Row(Modifier.semantics(mergeDescendants = true) { contentDescription = daysText(a.days) }) {
            for (d in Days.WEEK) Text(
                d.getDisplayName(TextStyle.NARROW, LocalConfiguration.current.locales[0]), Modifier.width(15.dp).clearAndSetSemantics {},
                fontSize = 13.sp, textAlign = TextAlign.Center,
                fontWeight = if (Days.contains(a.days, d)) FontWeight.Bold else FontWeight.Normal,
                color = if (Days.contains(a.days, d) && a.enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = if (Days.contains(a.days, d)) 0.6f else 0.35f),
            )
        }
        Spacer(Modifier.width(14.dp))
        if (picked != null) Checkbox(picked, null, Modifier.minimumInteractiveComponentSize()) else Switch(a.enabled, onToggle)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditScreen(original: Alarm, groups: List<String>, onDone: () -> Unit) {
    val context = LocalContext.current
    val app = context.app
    val locale = LocalConfiguration.current.locales[0]
    var draft by remember { mutableStateOf(original) }
    var grouping by remember { mutableStateOf(false) }
    if (grouping) GroupDialog(draft.group, draft.group != null, groups, { grouping = false }) { draft = draft.copy(group = it); grouping = false }
    val is24 = remember { DateFormat.is24HourFormat(context) }
    BackHandler(onBack = onDone)
    val pickSound = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.data != null) {
            val uri = r.data?.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri::class.java)
            draft = draft.copy(sound = uri?.takeUnless { it == Settings.System.DEFAULT_ALARM_ALERT_URI }?.toString())
        }
    }
    val soundName = remember(draft.sound) {
        draft.sound?.let { runCatching { RingtoneManager.getRingtone(context, it.toUri())?.getTitle(context) }.getOrNull() }
            ?: "Phone's default alarm"
    }
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 20.dp), Arrangement.Center, Alignment.CenterVertically) {
            if (is24) {
                Wheel("Hour", (0..23).map { "%02d".format(it) }, original.hour, true) { draft = draft.copy(hour = it) }
            } else {
                Wheel("Hour", listOf("12") + (1..11).map(Int::toString), original.hour % 12, true) { draft = draft.copy(hour = draft.hour / 12 * 12 + it) }
            }
            Text(":", fontSize = 40.sp, fontWeight = FontWeight.Medium)
            Wheel("Minute", (0..59).map { "%02d".format(it) }, original.minute, true) { draft = draft.copy(minute = it) }
            if (!is24) Wheel("AM or PM", listOf("AM", "PM"), original.hour / 12, false) { draft = draft.copy(hour = it * 12 + draft.hour % 12) }
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Group {
                Text(daysText(draft.days), Modifier.padding(22.dp, 18.dp, 22.dp, 6.dp), fontSize = 17.sp)
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).padding(bottom = 12.dp), Arrangement.SpaceBetween) {
                    for (d in Days.WEEK) {
                        val on = Days.contains(draft.days, d)
                        Box(
                            Modifier.size(46.dp).clip(CircleShape)
                                .then(if (on) Modifier.border(1.5.dp, MaterialTheme.colorScheme.primary, CircleShape) else Modifier)
                                .toggleable(on, role = Role.Checkbox) { draft = draft.copy(days = Days.toggle(draft.days, d)) }
                                .semantics { contentDescription = d.getDisplayName(TextStyle.FULL, locale) },
                            Alignment.Center,
                        ) {
                            Text(
                                d.getDisplayName(TextStyle.NARROW, locale), Modifier.clearAndSetSemantics {}, fontSize = 16.sp,
                                color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
            Group {
                Choices("Puzzle after each walk", PuzzleType.entries, draft.puzzle, { if (it == PuzzleType.MATH) "Math" else "Memory tiles" }) { draft = draft.copy(puzzle = it) }
                if (draft.puzzle == PuzzleType.MATH) {
                    GroupDivider()
                    Choices("Difficulty", Difficulty.entries, draft.difficulty, { it.name.lowercase().replaceFirstChar(Char::uppercase) }) { draft = draft.copy(difficulty = it) }
                }
                GroupDivider()
                GroupRow("Alarm sound", soundName, onClick = {
                    pickSound.launch(
                        Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, Settings.System.DEFAULT_ALARM_ALERT_URI)
                            .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, draft.sound?.toUri() ?: Settings.System.DEFAULT_ALARM_ALERT_URI),
                    )
                })
                GroupDivider()
                GroupRow("Group", draft.group ?: "None", { grouping = true })
            }
            if (original.id != 0L) Group {
                Text(
                    "Delete alarm", Modifier.fillMaxWidth().clickable { app.scope.launch { app.scheduler.delete(original.id) }; onDone() }.padding(22.dp),
                    fontSize = 17.sp, color = MaterialTheme.colorScheme.error,
                )
            }
        }
        Row(Modifier.fillMaxWidth().padding(8.dp)) {
            TextButton(onDone, Modifier.weight(1f).height(52.dp)) { Text("Cancel", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
            TextButton({ app.scope.launch { app.scheduler.save(draft.copy(enabled = true)) }; onDone() }, Modifier.weight(1f).height(52.dp)) {
                Text("Save", fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(title: String, options: List<T>, picked: T, name: (T) -> String, onPick: (T) -> Unit) = Column(Modifier.padding(22.dp, 14.dp)) {
    Text(title, fontSize = 17.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (o in options) FilterChip(o == picked, { onPick(o) }, { Text(name(o), Modifier.padding(vertical = 8.dp)) }, shape = CircleShape)
    }
}

private class Check(val title: String, val why: String, val ok: Boolean, val permission: String? = null, val settings: Intent? = null)

@SuppressLint("BatteryLife") // sideloaded alarm app; being paused overnight would defeat it
private fun checks(c: Context): List<Check> {
    val pkg = "package:${c.packageName}".toUri()
    val nm = c.getSystemService(NotificationManager::class.java)
    return listOf(
        Check(
            "Notifications", "Needed to show the alarm.", nm.areNotificationsEnabled(),
            Manifest.permission.POST_NOTIFICATIONS,
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName),
        ),
        Check(
            "Full-screen alarms", "Lets the puzzle appear over the lock screen.", nm.canUseFullScreenIntent(),
            settings = Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, pkg),
        ),
        Check(
            "Unrestricted battery", "Stops the phone from pausing the app overnight.",
            c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName),
            settings = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg),
        ),
    )
}

/** Re-checked each time the user comes back from a settings page or permission dialog. */
@Composable
private fun rememberChecks(): List<Check> {
    val context = LocalContext.current
    var list by remember { mutableStateOf(checks(context)) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { list = checks(context) }
    return list
}

@Composable
private fun SetupScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val list = rememberChecks()
    var asked by remember { mutableStateOf<Check?>(null) }
    var lab by remember { mutableStateOf(false) }
    if (lab) return StepLabScreen { lab = false }
    BackHandler(onBack = onDone)
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        // Android stops showing the dialog after repeated refusals; settings is then the only way.
        if (!granted) asked?.settings?.let(context::startActivity)
    }
    Page("Settings", onDone) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(12.dp, 4.dp, 12.dp, 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Group {
                list.forEachIndexed { i, check ->
                    if (i > 0) GroupDivider()
                    val turnOn = {
                        asked = check
                        if (check.permission != null) ask.launch(check.permission) else check.settings?.let(context::startActivity) ?: Unit
                    }
                    GroupRow(check.title, check.why, if (check.ok) null else turnOn) {
                        Text(if (check.ok) "On" else "Turn on", Modifier.padding(start = 12.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                    }
                }
                GroupDivider()
                GroupRow(
                    "Samsung sleeping apps",
                    "In Settings, Battery, Background usage limits, make sure ${stringResource(R.string.app_name)} isn't under Sleeping apps or Deep sleeping apps. The app can't check this for you.",
                )
            }
            Group {
                GroupRow("Test alarm", "Rings at full volume right now. Only a test has an End button.", {
                    RingService.start(context, RingService.TEST); context.startActivity(Intent(context, RingActivity::class.java))
                })
                GroupDivider()
                GroupRow("Record steps", "For fixing step counting: records how you walk.", { lab = true })
            }
        }
    }
}
