package com.carykees.dawnstep

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.google.android.gms.wearable.MessageClient
import com.google.android.gms.wearable.Wearable
import com.carykees.dawnstep.core.Answer
import com.carykees.dawnstep.core.Challenge
import com.carykees.dawnstep.core.Difficulty
import com.carykees.dawnstep.core.Progress
import com.carykees.dawnstep.core.Puzzle
import com.carykees.dawnstep.core.PuzzleType
import com.carykees.dawnstep.core.StepCounter
import com.carykees.dawnstep.core.WakeSession
import com.carykees.dawnstep.core.WatchProtocol
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Everything the ringing screen draws. */
data class RingUi(
    val test: Boolean,
    val round: Int,
    val rounds: Int,
    val steps: Int,
    val stepsNeeded: Int,
    val puzzle: Puzzle?,
    val stage: Int,
    val tapped: Int,
    val puzzleSerial: Int,
    val wrongCount: Int,
    val offerFallback: Boolean,
    /** Movement is felt but no steps have counted yet. */
    val detecting: Boolean,
    /** The watch says its arm is not walking, so steps are on hold. */
    val watchStill: Boolean,
)

/** An alarm in progress, kept on disk so a crash or restart can't silence it. */
data class RingRecord(
    val alarmId: Long,
    val challenge: Challenge,
    val sound: String?,
    val progress: Progress,
    val test: Boolean,
    val startedAt: Long,
)

class RingStore(app: App) {
    private val prefs = app.early.getSharedPreferences("ringing", Context.MODE_PRIVATE)

    fun load(): RingRecord? {
        val started = prefs.getLong("started", 0)
        if (started == 0L || System.currentTimeMillis() - started > MAX_AGE_MS) return null
        return RingRecord(
            prefs.getLong("alarm", 0),
            Challenge(
                PuzzleType.valueOf(prefs.getString("type", null) ?: return null),
                Difficulty.valueOf(prefs.getString("difficulty", null) ?: return null),
                prefs.getInt("rounds", Challenge.ROUNDS),
                prefs.getInt("steps", Challenge.STEPS_PER_ROUND),
            ),
            prefs.getString("sound", null),
            Progress(prefs.getInt("round", 0), prefs.getBoolean("walked", false)),
            prefs.getBoolean("test", false),
            started,
        )
    }

    fun save(r: RingRecord) = prefs.edit(commit = true) {
        putLong("alarm", r.alarmId); putLong("started", r.startedAt)
        putString("type", r.challenge.type.name); putString("difficulty", r.challenge.difficulty.name)
        putInt("rounds", r.challenge.rounds); putInt("steps", r.challenge.stepsPerRound)
        putString("sound", r.sound); putBoolean("test", r.test)
        putInt("round", r.progress.round); putBoolean("walked", r.progress.walked)
    }

    /** Ends the alarm. If [stayUp], it can still be rung again by [takeStayUp] for a while. */
    fun clear(stayUp: Boolean) = prefs.edit(commit = true) {
        remove("started")
        putLong("stayUpUntil", if (stayUp) System.currentTimeMillis() + STAY_UP_MS else 0)
    }

    /** The alarm just solved, to start over, if the watch's report is recent enough to be about it. */
    fun takeStayUp(): RingRecord? {
        val now = System.currentTimeMillis()
        if (prefs.getLong("stayUpUntil", 0) - now !in 1..STAY_UP_MS) return null
        prefs.edit(commit = true) { putLong("stayUpUntil", 0); putLong("started", now); putInt("round", 0); putBoolean("walked", false) }
        return load()
    }

    companion object {
        const val MAX_AGE_MS = 2 * 60 * 60 * 1000L
        /** The watch checks for 15 minutes; allow for a late message. */
        const val STAY_UP_MS = 17 * 60_000L
    }
}

fun canCountSteps(context: Context): Boolean = context.getSystemService(SensorManager::class.java).let {
    it.getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null && it.getDefaultSensor(Sensor.TYPE_GRAVITY) != null
}

class RingService : Service(), SensorEventListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val store by lazy { RingStore(app) }
    private val audio by lazy { getSystemService(AudioManager::class.java) }
    private val sensors by lazy { getSystemService(SensorManager::class.java) }
    private val vibrator by lazy { getSystemService(VibratorManager::class.java).defaultVibrator }

    private var wakeLock: PowerManager.WakeLock? = null
    private var player: MediaPlayer? = null
    private var session: WakeSession? = null
    private var record: RingRecord? = null
    private var starting = false
    private val counter = StepCounter(confirmed = ::watchAgrees)
    private var watchHeardAt = 0L
    private var watchMovedAt = 0L
    private val watchListener = MessageClient.OnMessageReceivedListener { if (it.path == WatchProtocol.MOTION) onWatchMotion(String(it.data)) }
    private var lastMotion = 0L
    private var wrongCount = 0
    private var lastActive: Long? = null
    private var quiet = false
    private var savedVolume = -1
    private var watchToldAt = 0L
    private var minVolume = 0
    private var emulatorSteps: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(NOTIFICATION, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        if (wakeLock == null) {
            wakeLock = getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dawnstep:ringing").apply { acquire(RingStore.MAX_AGE_MS) }
        }
        val id = intent?.getLongExtra(Scheduler.EXTRA_ID, RESUME) ?: RESUME // null: Android restarted us
        scope.launch { begin(id) }
        return START_STICKY
    }

    private suspend fun begin(id: Long) {
        val alarm = if (id > 0) app.db.alarms().get(id) else null
        if (alarm != null) app.scheduler.onFired(alarm)
        val busy = session != null || starting
        if (busy) {
            // A real alarm must not be swallowed by a test the user can simply end.
            if (alarm != null && record?.test == true) {
                record = record?.copy(test = false)?.also(store::save)
                publish()
            }
            return
        }
        starting = true
        val rec = when {
            id == RESUME -> store.load()
            id == BACK_IN_BED -> store.takeStayUp()
            id == TEST -> RingRecord(TEST, Alarm().challenge, null, Progress(), true, System.currentTimeMillis())
            // If the row is somehow missing, ring anyway: silence is the worst outcome.
            else -> (alarm ?: Alarm()).let {
                RingRecord(id, it.challenge, it.sound, Progress(), false, System.currentTimeMillis())
            }
        }
        starting = false
        if (rec == null) { stopForeground(STOP_FOREGROUND_REMOVE); return stopSelf() }

        val challenge = if (rec.challenge.stepsPerRound > 0 && !canCountSteps(this)) Challenge.FALLBACK else rec.challenge
        val s = WakeSession(challenge, if (challenge == rec.challenge) rec.progress else Progress())
        if (s.done) return finish()
        session = s
        record = rec.copy(challenge = challenge, progress = s.progress).also(store::save)
        lastMotion = SystemClock.elapsedRealtime()
        startNoise(rec.sound)
        startSteps()
        runCatching { Wearable.getMessageClient(this).addListener(watchListener) }
        publish()
        scope.launch { while (isActive) { tick(); delay(500) } }
    }

    // region Input from the screen

    fun typed() { lastActive = SystemClock.elapsedRealtime(); applyLoudness() }

    fun answerMath(value: Int) = answered { it.answerMath(value) }

    fun tapTile(tile: Int) = answered { it.tapTile(tile) }

    private fun answered(action: (WakeSession) -> Answer) {
        val s = session ?: return
        typed()
        if (action(s) == Answer.WRONG) wrongCount++
        advance()
    }

    /** The motion sensor has gone silent, so walking can't be counted: swap to the long math set. */
    fun useFallback() {
        if (!fallbackAllowed()) return
        session = WakeSession(Challenge.FALLBACK)
        record = record?.copy(challenge = Challenge.FALLBACK)
        advance()
    }

    fun endTest() { if (record?.test == true) finish() }

    // endregion

    private fun fallbackAllowed() = session.let { it != null && it.challenge.stepsPerRound > 0 && it.puzzle == null } &&
        SystemClock.elapsedRealtime() - lastMotion > sensorDeadMs

    // Sensor timestamps use the same clock as elapsedRealtimeNanos.
    private fun detecting() = counter.isDetecting(SystemClock.elapsedRealtimeNanos())

    private fun advance() {
        val s = session ?: return
        if (s.done) return finish()
        val updated = record?.copy(progress = s.progress)
        if (updated != null && updated != record) store.save(updated)
        record = updated
        publish()
    }

    private fun publish() {
        val s = session ?: return
        state.value = RingUi(
            record?.test == true, s.round, s.challenge.rounds, s.steps, s.challenge.stepsPerRound, s.puzzle,
            s.stage, s.tapped, s.puzzleSerial, wrongCount, fallbackAllowed(), detecting(), !watchAgrees(),
        )
    }

    private fun tick() {
        applyLoudness()
        if (SystemClock.elapsedRealtime() - watchToldAt >= WatchProtocol.HEARTBEAT_MS) tellWatch()
        if (audio.getStreamVolume(AudioManager.STREAM_ALARM) < minVolume) {
            runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, minVolume, 0) }
        }
        if (state.value?.let { it.offerFallback != fallbackAllowed() || it.detecting != detecting() || it.watchStill == watchAgrees() } == true) {
            if (state.value?.detecting != detecting()) tellWatch()
            publish()
        }
    }

    // region Sound and vibration

    private fun startNoise(sound: String?) {
        savedVolume = audio.getStreamVolume(AudioManager.STREAM_ALARM)
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_ALARM)
        minVolume = maxOf(savedVolume, kotlin.math.ceil(max * 0.7f).toInt())
        runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, minVolume, 0) }
        val candidates = listOfNotNull(
            sound?.let(Uri::parse),
            RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM),
            bundledSound(),
        )
        play(candidates)
        vibrate()
    }

    private fun bundledSound() = Uri.parse("android.resource://$packageName/${R.raw.fallback_alarm}")

    /** Tries each sound in turn; a chosen file may be deleted, or unreadable before the first unlock. */
    private fun play(candidates: List<Uri>) {
        player?.release(); player = null
        for ((i, uri) in candidates.withIndex()) {
            val p = MediaPlayer()
            try {
                p.setAudioAttributes(
                    AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build(),
                )
                p.setDataSource(this, uri)
                p.isLooping = true
                p.setOnErrorListener { _, what, extra ->
                    Log.w(TAG, "Sound failed: $what/$extra")
                    play(candidates.drop(i + 1).ifEmpty { listOf(bundledSound()) }); true
                }
                p.prepare()
                p.start()
                player = p
                quiet = false
                return
            } catch (e: Exception) {
                Log.w(TAG, "Can't play $uri", e)
                p.release()
            }
        }
    }

    private fun vibrate() = vibrator.vibrate(
        VibrationEffect.createWaveform(longArrayOf(0, 600, 400), 0),
        VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ALARM),
    )

    /** Softer while the user is walking or solving, full again once they stop. */
    private fun applyLoudness() {
        val wantQuiet = lastActive.let { it != null && SystemClock.elapsedRealtime() - it < IDLE_MS }
        if (wantQuiet == quiet) return
        quiet = wantQuiet
        val v = if (quiet) 0.15f else 1f
        player?.setVolume(v, v)
        if (quiet) vibrator.cancel() else vibrate()
        tellWatch()
    }

    private fun tellWatch() {
        if (session == null) return
        watchToldAt = SystemClock.elapsedRealtime()
        WatchLink.send(this, WatchProtocol.RING, if (quiet || detecting()) WatchProtocol.QUIET else WatchProtocol.LOUD)
    }

    // endregion

    // region Steps

    private fun startSteps() {
        if (session?.challenge?.stepsPerRound == 0) return
        for (type in listOf(Sensor.TYPE_GRAVITY, Sensor.TYPE_ACCELEROMETER)) {
            sensors.getDefaultSensor(type)?.let { sensors.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME, 0) }
        }
        // Emulators can't walk, so there a broadcast stands in for a step. Real phones never match this.
        if (Build.HARDWARE == "ranchu") {
            emulatorSteps = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) = onStep()
            }.also { ContextCompat.registerReceiver(this, it, IntentFilter("com.carykees.dawnstep.STEP"), ContextCompat.RECEIVER_EXPORTED) }
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val (x, y, z) = event.values.map(Float::toDouble)
        onReading(event.sensor.type, event.timestamp, x, y, z)
    }

    /** One sensor reading. Tests replay recorded walks through here. */
    internal fun onReading(type: Int, timeNs: Long, x: Double, y: Double, z: Double) {
        if (type == Sensor.TYPE_GRAVITY) return counter.onGravity(x, y, z)
        lastMotion = SystemClock.elapsedRealtime()
        repeat(counter.onAccelerometer(timeNs, x, y, z)) { onStep() }
    }
    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    internal fun onWatchMotion(said: String) {
        val now = SystemClock.elapsedRealtime()
        watchHeardAt = if (said == WatchProtocol.UNKNOWN) 0 else now
        if (said == WatchProtocol.MOVING) watchMovedAt = now
    }

    /** False only when a worn, connected watch says that arm is not moving. */
    private fun watchAgrees(): Boolean {
        val now = SystemClock.elapsedRealtime()
        return watchHeardAt == 0L || now - watchHeardAt > WATCH_FRESH_MS || (watchMovedAt > 0 && now - watchMovedAt < WATCH_MOVED_MS)
    }

    private fun onStep() {
        if (session?.step() == true) { typed(); advance() }
    }

    // endregion

    private fun finish() {
        val solved = session?.done == true && record?.test == false
        store.clear(stayUp = solved)
        if (solved) WatchLink.send(this, WatchProtocol.STAY_UP)
        session = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        state.value = null
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    override fun onDestroy() {
        instance = null
        if (watchToldAt > 0) WatchLink.send(this, WatchProtocol.RING_STOP)
        state.value = null
        scope.cancel()
        sensors.unregisterListener(this)
        runCatching { Wearable.getMessageClient(this).removeListener(watchListener) }
        emulatorSteps?.let(::unregisterReceiver)
        player?.release()
        vibrator.cancel()
        if (savedVolume >= 0) runCatching { audio.setStreamVolume(AudioManager.STREAM_ALARM, savedVolume, 0) }
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    /** A pop-up over the puzzle would only be in the way, so it is quiet while the puzzle shows and loud once it doesn't. */
    fun onScreen(visible: Boolean) {
        if (session == null) return
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION, notification(if (visible) App.QUIET_CHANNEL else App.CHANNEL))
    }

    private fun notification(channel: String = App.CHANNEL): Notification {
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, RingActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, channel)
            .setSmallIcon(R.drawable.ic_alarm)
            .setContentTitle("Time to get up")
            .setContentText("Tap to walk and solve")
            .setCategory(Notification.CATEGORY_ALARM)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setContentIntent(open)
            .apply { if (channel == App.CHANNEL) setFullScreenIntent(open, true) }
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        const val RESUME = -1L
        const val TEST = -2L
        const val BACK_IN_BED = -3L
        private const val WATCH_FRESH_MS = 5_000L
        private const val WATCH_MOVED_MS = 3_000L
        private const val NOTIFICATION = 1
        private const val IDLE_MS = 20_000L
        /** A working sensor reports many times a second, even lying still. */
        internal var sensorDeadMs = 60_000L // only tests change it
        private const val TAG = "Dawnstep"

        val state = MutableStateFlow<RingUi?>(null)
        var instance: RingService? = null; private set

        fun start(context: Context, id: Long) {
            context.startForegroundService(Intent(context, RingService::class.java).putExtra(Scheduler.EXTRA_ID, id))
        }
    }
}
