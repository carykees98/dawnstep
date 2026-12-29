package com.carykees.dawnstep.core

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sqrt

/**
 * Counts steps from the body's up-and-down bounce while the phone is held to be read.
 *
 * Phones' built-in detectors can miss steps in that pose. Tuned on recordings in src/test/resources:
 * - Walking holds the screen face up; lying on your back turns it face down, so face-down motion never counts.
 * - Walking sways the whole body sideways and forward; bouncing the phone by hand does not, so steps need [sway].
 */
class StepCounter(
    private val requireScreenUp: Boolean = true,
    /** A second opinion, such as the watch. Steps wait until it agrees. */
    private val confirmed: () -> Boolean = { true },
) {
    private var gx = 0.0; private var gy = 0.0; private var gz = 0.0
    private var gravity = 0.0
    private var lastNs = 0L
    private var low1 = 0.0; private var low2 = 0.0; private var slow = 0.0
    private var energy = 0.0
    private val sway1 = DoubleArray(3); private val sway2 = DoubleArray(3)
    private var sway = 0.0
    private var armed = true
    private var lastStepNs = 0L
    private var streak = 0

    /** Steps felt but not yet credited. Capped, so bouncing can't save up steps for one sway to release. */
    private var pending = 0

    /** True while something like walking is felt but not counted yet. */
    fun isDetecting(nowNs: Long) = pending > 0 && nowNs - lastStepNs < MAX_GAP_NS

    fun onGravity(x: Double, y: Double, z: Double) {
        gx = x; gy = y; gz = z
        gravity = sqrt(x * x + y * y + z * z)
    }

    /** Returns how many steps to credit now: usually 0 or 1, and up to [MIN_STREAK] when a walk is first recognised. */
    fun onAccelerometer(timeNs: Long, x: Double, y: Double, z: Double): Int {
        if (gravity < 1.0) return 0
        val dt = if (lastNs == 0L) 0.0 else ((timeNs - lastNs) / 1e9).coerceIn(0.0, 0.05)
        lastNs = timeNs

        val up = (x * gx + y * gy + z * gz) / gravity - gravity
        val smooth = blend(dt, HIGH_CUT_HZ)
        low1 += smooth * (up - low1)
        low2 += smooth * (low1 - low2)
        slow += blend(dt, LOW_CUT_HZ) * (low2 - slow)
        val bounce = low2 - slow

        val dx = x - gx; val dy = y - gy; val dz = z - gz
        energy += blend(dt, ENERGY_HZ) * (dx * dx + dy * dy + dz * dz - energy)

        val a = doubleArrayOf(x, y, z); val g = doubleArrayOf(gx, gy, gz)
        var swaySquared = 0.0
        for (i in 0..2) {
            val horizontal = a[i] - g[i] - up * g[i] / gravity
            sway1[i] += smooth * (horizontal - sway1[i])
            sway2[i] += smooth * (sway1[i] - sway2[i])
            swaySquared += sway2[i] * sway2[i]
        }
        sway += (1 - exp(-dt / SWAY_SECONDS)) * (swaySquared - sway)

        if (bounce < 0) armed = true
        if (!armed || bounce <= THRESHOLD) return 0
        val sinceNs = timeNs - lastStepNs
        if (lastStepNs != 0L && sinceNs < MIN_GAP_NS) return 0
        armed = false

        val plausible = energy < MAX_ENERGY && (!requireScreenUp || gz / gravity > MIN_SCREEN_UP)
        if (!plausible) { streak = 0; pending = 0; lastStepNs = timeNs; return 0 }
        streak = if (lastStepNs != 0L && sinceNs <= MAX_GAP_NS) streak + 1 else 1
        pending = if (streak == 1) 1 else (pending + 1).coerceAtMost(MIN_STREAK)
        lastStepNs = timeNs
        if (streak < MIN_STREAK || sway < MIN_SWAY * MIN_SWAY || !confirmed()) return 0
        return pending.also { pending = 0 }
    }

    private fun blend(dt: Double, hz: Double) = 1 - exp(-2 * PI * hz * dt)

    companion object {
        /** Steps in a row before any count, so single jolts don't. */
        const val MIN_STREAK = 4
        private const val HIGH_CUT_HZ = 2.0
        private const val LOW_CUT_HZ = 0.3
        private const val ENERGY_HZ = 0.3
        private const val THRESHOLD = 0.20 // m/s²; soft steps in socks need it this low
        private const val MAX_ENERGY = 16.0 // (4 m/s²)²: walking measured near 2, shaking 4 to 8
        private const val SWAY_SECONDS = 1.5
        private const val MIN_SWAY = 0.30 // m/s²: walking measured 0.33 and up, hand bouncing 0.20 and down
        private const val MIN_SCREEN_UP = 0.25 // 1 is flat on a table, 0 upright, -1 face down
        private const val MIN_GAP_NS = 500_000_000L
        private const val MAX_GAP_NS = 2_000_000_000L
    }
}
