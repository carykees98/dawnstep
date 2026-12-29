package com.carykees.dawnstep.core

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sqrt

/** Whether the watch arm is moving as it does in a walk, from the up-and-down motion of the wrist. */
class WristMotion {
    private var gx = 0.0; private var gy = 0.0; private var gz = 0.0
    private var gravity = 0.0
    private var lastNs = 0L
    private var low1 = 0.0; private var low2 = 0.0; private var slow = 0.0
    private var power = 0.0

    val moving get() = power > MIN_BOUNCE * MIN_BOUNCE

    fun onGravity(x: Double, y: Double, z: Double) {
        gx = x; gy = y; gz = z
        gravity = sqrt(x * x + y * y + z * z)
    }

    fun onAccelerometer(timeNs: Long, x: Double, y: Double, z: Double) {
        if (gravity < 1.0) return
        val dt = if (lastNs == 0L) 0.0 else ((timeNs - lastNs) / 1e9).coerceIn(0.0, 0.05)
        lastNs = timeNs
        val up = (x * gx + y * gy + z * gz) / gravity - gravity
        val smooth = 1 - exp(-2 * PI * 2.0 * dt)
        low1 += smooth * (up - low1)
        low2 += smooth * (low1 - low2)
        slow += (1 - exp(-2 * PI * 0.3 * dt)) * (low2 - slow)
        val bounce = low2 - slow
        power += (1 - exp(-dt / 1.5)) * (bounce * bounce - power)
    }

    private companion object {
        const val MIN_BOUNCE = 0.09 // m/s²: soft walking measured 0.15 and up, a resting arm 0.05 and down
    }
}

/** After an alarm is solved: watches for someone who went back to bed. */
class StayUp(startMs: Long, private val durationMs: Long = 15 * 60_000L, private val windowMs: Long = 5 * 60_000L) {
    enum class Verdict { WATCHING, ASLEEP, DONE }

    private val endMs = startMs + durationMs
    private var windowStart = startMs
    private var last = startMs
    /** Recent moments of movement, as (time, length). */
    private val active = ArrayDeque<Pair<Long, Long>>()

    fun update(nowMs: Long, moving: Boolean): Verdict {
        if (moving) active += nowMs to (nowMs - last).coerceIn(0, 5_000)
        last = nowMs
        while (active.isNotEmpty() && active.first().first < nowMs - windowMs) active.removeFirst()
        return when {
            nowMs - windowStart >= windowMs && active.sumOf { it.second } < MIN_ACTIVE_MS -> Verdict.ASLEEP
            nowMs >= endMs -> Verdict.DONE
            else -> Verdict.WATCHING
        }
    }

    private companion object {
        /** Someone up and about moves far more than this in five minutes; turning over in bed is less. */
        const val MIN_ACTIVE_MS = 15_000L
    }
}
