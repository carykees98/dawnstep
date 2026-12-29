package com.carykees.dawnstep

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.VibrationEffect
import android.os.VibratorManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import com.carykees.dawnstep.core.WatchProtocol
import java.io.File
import java.io.PrintWriter
import kotlinx.coroutines.delay

private class Take(val file: String, val title: String, val how: String, val seconds: Int?)

private val TAKES = listOf(
    Take("w_walk", "1. Walk normally", "Hold the phone as you would to turn off an alarm. Walk exactly 30 steps, stop, then tap Stop.", null),
    Take("w_soft", "2. Walk softly", "Barefoot or in socks. Exactly 30 steps, stop, then tap Stop.", null),
    Take("w_cheat_hand", "3. Cheat with the phone hand", "Stay in one place and use the trick that worked, up, down and sideways. Stops by itself after 20 seconds.", 20),
    Take("w_cheat_both", "4. Cheat with both arms", "In bed, move the phone and your watch arm however you think will fool it. Stops by itself after 20 seconds.", 20),
)

/** Records raw motion to CSV files, so step counting can be tuned on how this person really walks. */
private class Recorder(context: Context, name: String) : SensorEventListener {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val out = PrintWriter(File(context.getExternalFilesDir(null), "$name.csv").bufferedWriter())

    init {
        out.println("sensor,t_ns,x,y,z")
        for (type in listOf(Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_GRAVITY, Sensor.TYPE_GYROSCOPE)) {
            sensors.getDefaultSensor(type)?.let { sensors.registerListener(this, it, 20_000, 0) }
        }
    }

    override fun onSensorChanged(e: SensorEvent) {
        out.println("${e.sensor.type},${e.timestamp}," + (0..2).joinToString(",") { "${e.values.getOrElse(it) { 0f }}" })
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
    fun stop() { sensors.unregisterListener(this); out.close() }
}

@Composable
fun StepLabScreen(onDone: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    var active by remember { mutableStateOf<Take?>(null) }
    var countdown by remember { mutableIntStateOf(0) }
    val finished = remember { mutableStateListOf<String>() }
    var watchRecording by remember { mutableStateOf(false) }
    var watchMissed by remember { mutableStateOf(false) }
    BackHandler(onBack = onDone)
    DisposableEffect(Unit) {
        val client = Wearable.getMessageClient(context)
        val listener = MessageClient.OnMessageReceivedListener { if (it.path == WatchProtocol.RECORDING) { watchRecording = true; watchMissed = false } }
        client.addListener(listener)
        onDispose { client.removeListener(listener) }
    }
    DisposableEffect(Unit) { view.keepScreenOn = true; onDispose { view.keepScreenOn = false } }
    LaunchedEffect(active) {
        val take = active ?: return@LaunchedEffect
        val vibrator = context.getSystemService(VibratorManager::class.java).defaultVibrator
        for (i in 3 downTo 1) { countdown = i; delay(1000) }
        countdown = 0
        vibrator.vibrate(VibrationEffect.createOneShot(200, 255))
        delay(400) // keep the buzz out of the recording
        watchRecording = false
        WatchLink.send(context, WatchProtocol.RECORD, take.file)
        val recorder = Recorder(context, take.file)
        try {
            delay((take.seconds ?: 120) * 1000L)
            active = null
        } finally {
            recorder.stop()
            WatchLink.send(context, WatchProtocol.RECORD_STOP)
            if (!watchRecording) watchMissed = true
            if (take.file !in finished) finished += take.file
            vibrator.vibrate(VibrationEffect.createOneShot(400, 255))
        }
    }
    Page("Record steps", onDone) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Wear your watch. Each recording starts after a 3 second countdown and a buzz.")
            if (watchMissed) Text(
                "The watch didn't record that one. Open the app on the watch, check it says connected, and record it again.",
                color = MaterialTheme.colorScheme.error,
            )
            for (take in TAKES) Group {
                Column(Modifier.fillMaxWidth().padding(16.dp)) {
                    Text(take.title, style = MaterialTheme.typography.titleMedium)
                    Text(take.how, style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(8.dp))
                    if (active == take) Button({ active = null }, Modifier.fillMaxWidth().height(72.dp), enabled = countdown == 0) {
                        Text(if (countdown > 0) "Starting in $countdown" else if (watchRecording) "Recording on phone and watch. Tap to stop" else "Recording on phone. Tap to stop")
                    } else OutlinedButton({ active = take }, Modifier.fillMaxWidth(), enabled = active == null) {
                        Text(if (take.file in finished) "Recorded. Do it again" else "Record")
                    }
                }
            }
        }
    }
}
