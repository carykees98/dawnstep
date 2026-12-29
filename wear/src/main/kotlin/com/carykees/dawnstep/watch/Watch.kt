package com.carykees.dawnstep.watch

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.Wearable
import com.google.android.gms.wearable.WearableListenerService
import com.carykees.dawnstep.core.StayUp
import com.carykees.dawnstep.core.WatchProtocol
import com.carykees.dawnstep.core.WristMotion
import java.io.File
import java.io.PrintWriter

private const val TAG = "DawnstepWatch"

class PhoneListener : WearableListenerService() {
    override fun onMessageReceived(event: MessageEvent) {
        if (event.path == WatchProtocol.EDITED) return // the open app listens for these itself
        // Stopping needs no new service; don't start one just to stop it.
        if (event.path in setOf(WatchProtocol.RING_STOP, WatchProtocol.RECORD_STOP) && !WatchService.running) return
        try {
            startForegroundService(
                Intent(this, WatchService::class.java).setAction(event.path)
                    .putExtra("data", String(event.data)).putExtra("node", event.sourceNodeId),
            )
        } catch (e: IllegalStateException) { // Android refused a start from the background
            Log.e(TAG, "Couldn't start for ${event.path}", e)
        }
    }
}

/**
 * While the phone rings: buzzes, and reports whether the wrist is moving. Afterwards: checks the wearer stays up.
 * Also records motion when asked. Stops itself when there is nothing to do.
 */
class WatchService : Service(), SensorEventListener {
    private val handler = Handler(Looper.getMainLooper())
    private val vibrator by lazy { getSystemService(VibratorManager::class.java).defaultVibrator }
    private val sensors by lazy { getSystemService(SensorManager::class.java) }
    private var wakeLock: PowerManager.WakeLock? = null
    private var ringing = false
    internal var buzzing = false; private set
    private var out: PrintWriter? = null
    private var sensing = false
    private var wrist = WristMotion()
    private var worn = true
    private var lastReading = 0L
    private var stayUp: StayUp? = null
    private var phone: String? = null
    private val report = object : Runnable {
        override fun run() {
            onTick()
            if (ringing || stayUp != null) handler.postDelayed(this, WatchProtocol.MOTION_MS)
        }
    }
    private val phoneLost = Runnable { Log.w(TAG, "Phone went silent"); stopRinging() }
    private val recordingTooLong = Runnable { stopRecording() }

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onCreate() { super.onCreate(); instance = this }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(1, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dawnstep:watch").apply { acquire(2 * 60 * 60 * 1000L) }
        }
        val data = intent?.getStringExtra("data").orEmpty()
        intent?.getStringExtra("node")?.let { phone = it }
        when (intent?.action) {
            WatchProtocol.RING -> {
                ringing = true
                stayUp = null
                startTicking()
                handler.removeCallbacks(phoneLost)
                handler.postDelayed(phoneLost, WatchProtocol.LOST_MS)
                buzz(data != WatchProtocol.QUIET)
            }
            WatchProtocol.RING_STOP -> stopRinging()
            WatchProtocol.STAY_UP -> { stayUp = StayUp(SystemClock.elapsedRealtime()); startTicking() }
            WatchProtocol.RECORD -> startRecording(data)
            WatchProtocol.RECORD_STOP -> stopRecording()
        }
        stopIfIdle()
        return START_NOT_STICKY // the phone's next heartbeat starts us again
    }

    private fun startTicking() {
        startSensing()
        handler.removeCallbacks(report)
        handler.post(report)
    }

    private fun onTick() {
        val now = SystemClock.elapsedRealtime()
        val known = worn && now - lastReading < 2_000
        if (ringing) {
            send(WatchProtocol.MOTION, if (!known) WatchProtocol.UNKNOWN else if (wrist.moving) WatchProtocol.MOVING else WatchProtocol.STILL)
        }
        val check = stayUp ?: return
        // A watch taken off, say for a shower, says nothing about being asleep: count it as moving.
        when (check.update(now, !known || wrist.moving)) {
            StayUp.Verdict.WATCHING -> return
            StayUp.Verdict.ASLEEP -> { Log.i(TAG, "Back in bed"); send(WatchProtocol.ASLEEP, "") }
            StayUp.Verdict.DONE -> Log.i(TAG, "Stayed up")
        }
        stayUp = null
        stopIfIdle()
    }

    private fun send(path: String, data: String) {
        val node = phone ?: return
        Wearable.getMessageClient(this).sendMessage(node, path, data.toByteArray())
            .addOnFailureListener { Log.w(TAG, "Phone didn't get $path: ${it.message}") }
    }

    private fun startSensing() {
        if (sensing) return
        sensing = true
        wrist = WristMotion()
        worn = true // the detector reports the truth as soon as it is registered
        for (type in listOf(Sensor.TYPE_GRAVITY, Sensor.TYPE_ACCELEROMETER, Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT)) {
            sensors.getDefaultSensor(type)?.let { sensors.registerListener(this, it, 20_000, 0) }
        }
    }

    private fun buzz(on: Boolean) {
        if (on == buzzing) return
        buzzing = on
        if (!on) return vibrator.cancel()
        vibrator.vibrate(
            VibrationEffect.createWaveform(longArrayOf(0, 700, 300), 0),
            VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM),
        )
    }

    private fun stopRinging() {
        ringing = false
        handler.removeCallbacks(phoneLost)
        buzz(false)
        stopIfIdle()
    }

    private fun startRecording(name: String) {
        closeRecording()
        val file = File(getExternalFilesDir(null), "${name.filter { it.isLetterOrDigit() || it == '_' }}.csv")
        out = PrintWriter(file.bufferedWriter()).apply { println("sensor,t_ns,x,y,z") }
        startSensing()
        handler.postDelayed(recordingTooLong, 150_000)
        send(WatchProtocol.RECORDING, name)
    }

    private fun closeRecording() {
        handler.removeCallbacks(recordingTooLong)
        out?.close(); out = null
    }

    private fun stopRecording() { closeRecording(); stopIfIdle() }

    private fun stopIfIdle() {
        if (ringing || out != null || stayUp != null) return
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onSensorChanged(e: SensorEvent) {
        if (e.sensor.type == Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT) { worn = e.values[0] > 0.5f; return }
        val (x, y, z) = e.values
        out?.println("${e.sensor.type},${e.timestamp},$x,$y,$z")
        if (e.sensor.type == Sensor.TYPE_GRAVITY) return wrist.onGravity(x.toDouble(), y.toDouble(), z.toDouble())
        lastReading = SystemClock.elapsedRealtime()
        wrist.onAccelerometer(e.timestamp, x.toDouble(), y.toDouble(), z.toDouble())
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onDestroy() {
        instance = null
        handler.removeCallbacksAndMessages(null)
        closeRecording()
        sensors.unregisterListener(this)
        vibrator.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("alarm", "Alarm", NotificationManager.IMPORTANCE_LOW),
        )
        return Notification.Builder(this, "alarm")
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle(getString(R.string.app_name)).setContentText(if (ringing || stayUp == null) "Finish the alarm on your phone" else "Checking you stay up")
            .setCategory(Notification.CATEGORY_ALARM).setOngoing(true).build()
    }

    companion object {
        @Volatile internal var instance: WatchService? = null; private set
        val running get() = instance != null
    }
}
