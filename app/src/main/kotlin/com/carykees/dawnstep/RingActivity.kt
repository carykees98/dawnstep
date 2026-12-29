package com.carykees.dawnstep

import android.os.Bundle
import android.os.PowerManager
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.carykees.dawnstep.core.MathPuzzle
import com.carykees.dawnstep.core.MemoryPuzzle
import java.time.LocalTime
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

class RingActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        setContent {
            val ui by RingService.state.collectAsState()
            val ringing = ui != null
            LifecycleResumeEffect(ringing) {
                RingService.instance?.onScreen(true)
                // Not when the screen just goes dark: only leaving the puzzle should bring the pop-up back.
                onPauseOrDispose { if (getSystemService(PowerManager::class.java).isInteractive) RingService.instance?.onScreen(false) }
            }
            BackHandler {} // the only way out is through
            LaunchedEffect(Unit) {
                // The service may still be loading the alarm; after that, null means it was silenced.
                withTimeoutOrNull(5000) { RingService.state.first { it != null } }
                RingService.state.first { it == null }
                finishAndRemoveTask()
            }
            AppTheme { Backdrop { ui?.let { RingScreen(it) } } }
        }
    }
}

@Composable
private fun RingScreen(ui: RingUi) {
    val service = RingService.instance
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(clock(), style = LocalTextStyle.current.copy(brush = accentText(), fontSize = 56.sp, lineHeight = 64.sp))
        Row(
            Modifier.padding(top = 10.dp).clearAndSetSemantics { contentDescription = "Round ${ui.round + 1} of ${ui.rounds}" },
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            for (i in 0 until ui.rounds) Box(
                Modifier.size(if (i == ui.round) 26.dp else 8.dp, 8.dp).clip(CircleShape)
                    .background(if (i <= ui.round) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.2f)),
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            when (val p = ui.puzzle) {
                null -> Walk(ui)
                is MathPuzzle -> MathPad(p, ui.puzzleSerial, ui.wrongCount)
                is MemoryPuzzle -> Tiles(p, ui)
            }
        }
        if (ui.offerFallback) {
            OutlinedButton(onClick = { service?.useFallback() }) { Text("Motion sensor not working. Solve 10 problems") }
        }
        if (ui.test) TextButton(onClick = { service?.endTest() }) { Text("End test") }
    }
}

@Composable
private fun clock(): String {
    var now by remember { mutableStateOf(LocalTime.now()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = LocalTime.now() } }
    return formatTime(androidx.compose.ui.platform.LocalContext.current, now.hour, now.minute)
}

@Composable
private fun Walk(ui: RingUi) = Column(horizontalAlignment = Alignment.CenterHorizontally) {
    val left = ui.stepsNeeded - ui.steps
    val progress by animateFloatAsState(ui.steps / ui.stepsNeeded.toFloat(), label = "steps")
    Box(Modifier.size(290.dp), Alignment.Center) {
        CircularProgressIndicator(
            { progress }, Modifier.fillMaxSize(), strokeWidth = 14.dp, gapSize = 0.dp,
            trackColor = MaterialTheme.colorScheme.surfaceContainer,
        )
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("$left", style = LocalTextStyle.current.copy(brush = accentText(), fontSize = 116.sp, lineHeight = 116.sp, fontWeight = FontWeight.Normal))
            Text(if (left == 1) "step to go" else "steps to go", fontSize = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    Spacer(Modifier.height(28.dp))
    Text("Get up and walk", fontSize = 22.sp)
    Spacer(Modifier.height(8.dp))
    Text(
        when {
            ui.detecting && ui.watchStill -> "Your watch doesn't feel you walking."
            ui.detecting -> "Keep going, checking your steps…"
            else -> "" // keeps its line, so the count above doesn't jump
        },
        textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun MathPad(p: MathPuzzle, serial: Int, wrong: Int) {
    var entry by remember(serial) { mutableStateOf("") }
    val service = RingService.instance
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(p.text, fontSize = 42.sp)
        Text(entry.ifEmpty { "?" }, fontSize = 48.sp, color = MaterialTheme.colorScheme.primary)
        WrongNote(serial, wrong, "Not quite. Here's a new one.")
        Spacer(Modifier.height(8.dp))
        for (row in listOf("123", "456", "789", "⌫0✓")) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                for (key in row) {
                    FilledTonalButton(
                        onClick = {
                            service?.typed()
                            when (key) {
                                '⌫' -> entry = entry.dropLast(1)
                                '✓' -> entry.toIntOrNull()?.let { service?.answerMath(it) }
                                else -> if (entry.length < 5) entry += key
                            }
                        },
                        shape = CircleShape,
                        colors = ButtonDefaults.filledTonalButtonColors(
                            if (key == '✓') MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer,
                            if (key == '✓') MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface,
                        ),
                        modifier = Modifier.weight(1f).height(80.dp).padding(vertical = 5.dp).semantics {
                            contentDescription = when (key) { '⌫' -> "Delete"; '✓' -> "Submit"; else -> key.toString() }
                        },
                    ) {
                        when (key) {
                            '⌫' -> Icon(painterResource(R.drawable.ic_erase), null)
                            '✓' -> Icon(painterResource(R.drawable.ic_check), null)
                            else -> Text(key.toString(), fontSize = 26.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Tiles(p: MemoryPuzzle, ui: RingUi) {
    var lit by remember { mutableIntStateOf(-1) }
    var showing by remember { mutableStateOf(true) }
    var replay by remember(ui.puzzleSerial) { mutableIntStateOf(0) }
    LaunchedEffect(ui.puzzleSerial, replay) {
        showing = true; lit = -1
        delay(700)
        for (tile in p.sequence.take(ui.stage)) { lit = tile; delay(550); lit = -1; delay(200) }
        showing = false
    }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            if (showing) "Watch the pattern" else "Repeat it: ${ui.tapped} of ${ui.stage}",
            style = MaterialTheme.typography.headlineSmall,
        )
        WrongNote(ui.puzzleSerial, ui.wrongCount, "Not quite. Here's a new pattern.")
        Spacer(Modifier.height(16.dp))
        for (r in 0..2) Row(Modifier.fillMaxWidth()) {
            for (c in 0..2) {
                val i = r * 3 + c
                Box(
                    Modifier.weight(1f).aspectRatio(1f).padding(6.dp).clip(RoundedCornerShape(26.dp))
                        .background(if (lit == i) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainer)
                        .clickable(enabled = !showing, onClickLabel = "Tap") { RingService.instance?.tapTile(i) }
                        .semantics { contentDescription = "Tile ${i + 1}" },
                )
            }
        }
        // Only before the first tap, so a replay can't disagree with the count.
        TextButton(onClick = { replay++ }, enabled = !showing && ui.tapped == 0) { Text("Show it again") }
    }
}

@Composable
private fun WrongNote(serial: Int, wrong: Int, message: String) {
    var seen by remember { mutableIntStateOf(wrong) }
    var show by remember { mutableStateOf(false) }
    LaunchedEffect(serial, wrong) { show = wrong > seen; seen = wrong }
    Text(if (show) message else "", color = MaterialTheme.colorScheme.error, modifier = Modifier.heightIn(min = 24.dp))
}
