package dev.lunar.launcher.ui.motion

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt

private const val TAU = (PI * 2.0).toFloat()

/** Monotonic clock shared with [android.view.Choreographer] frame times. */
fun lunarNowSec(): Double = System.nanoTime() / 1_000_000_000.0

/**
 * Shared cubic smoothstep used by shaders and glass highlight drawing.
 */
fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    if (edge1 <= edge0) return if (x < edge0) 0f else 1f
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * Shared grid navigation helper for D-pad / stick movement across a [columns]-wide grid.
 * Returns the destination index or null when the move would leave the grid bounds.
 */
fun gridDestination(index: Int, count: Int, columns: Int, dRow: Int, dCol: Int): Int? {
    if (count <= 0 || columns <= 0 || index < 0 || index >= count) return null
    val col = index % columns
    val row = index / columns
    val nextCol = col + dCol
    val nextRow = row + dRow
    if (nextCol < 0 || nextCol >= columns || nextRow < 0) return null
    val destination = nextRow * columns + nextCol
    return if (destination in 0 until count) destination else null
}

/**
 * Frame-time ticker that only runs `withFrameNanos` while [active] reports true.
 * Once every spring and bridge is settled the coroutine parks on a snapshot-flow
 * wait, so the launcher uses 0 CPU while idle.
 */
@Composable
fun rememberFrameTimeSec(active: () -> Boolean): State<Double> {
    val time = remember { mutableStateOf(lunarNowSec()) }
    val latestActive = rememberUpdatedState(active)
    LaunchedEffect(Unit) {
        var wasActive = false
        while (true) {
            val activeNow = latestActive.value()
            if (!activeNow) {
                if (wasActive) {
                    // Render one final settled frame after the last spring comes to rest.
                    withFrameNanos { frameNanos ->
                        time.value = frameNanos / 1_000_000_000.0
                    }
                    wasActive = false
                }
                snapshotFlow { latestActive.value() }.first { it }
            }
            wasActive = true
            withFrameNanos { frameNanos ->
                time.value = frameNanos / 1_000_000_000.0
            }
        }
    }
    return time
}

/**
 * Exact port of Lunar 3.3's analytical damped harmonic oscillator (`anim.rs::Spring`).
 * Retargets preserve position and velocity, and delayed steps are queued in order.
 * Reading [value] / [isSettled] commits elapsed queued steps in place and samples
 * without allocating, so per-frame evaluation is allocation-free.
 */
@Stable
class LunarSpring private constructor(
    private var swing: Swing,
    private val next: MutableList<Step>,
) {
    private class Swing(
        var startSec: Double,
        var from: Float,
        var speed: Float,
        var toFloat: Float,
    ) {
        var omega: Float = 0f
        var zeta: Float = 1f

        /** Last sampled position; written by [sample] to avoid per-frame boxing. */
        var position: Float = from
            private set

        /** Last sampled velocity; written by [sample] to avoid per-frame boxing. */
        var velocity: Float = 0f
            private set

        fun sample(nowSec: Double) {
            if (omega <= 0f) {
                position = toFloat
                velocity = 0f
                return
            }
            val t = max(0.0, nowSec - startSec).toFloat()
            val w = omega
            val z = zeta
            val e0 = from - toFloat
            val v0 = speed
            if (z < 0.999f) {
                val wd = w * sqrt(1f - z * z)
                val a = e0
                val b = (v0 + z * w * e0) / wd
                val fade = exp(-z * w * t)
                val c = cos(wd * t)
                val s = sin(wd * t)
                val e = fade * (a * c + b * s)
                position = toFloat + e
                velocity = fade * ((b * wd - z * w * a) * c - (a * wd + z * w * b) * s)
            } else {
                val a = e0
                val b = v0 + w * e0
                val fade = exp(-w * t)
                val e = (a + b * t) * fade
                position = toFloat + e
                velocity = (b - w * (a + b * t)) * fade
            }
        }

        fun after(nowSec: Double, target: Float, ms: Float, bounce: Float): Swing {
            sample(nowSec)
            return Swing(
                startSec = nowSec,
                from = position,
                speed = velocity,
                toFloat = target,
            ).also {
                it.omega = TAU / (max(ms, 1f) / 1000f)
                it.zeta = 1f - bounce.coerceIn(0f, 0.95f)
            }
        }

        fun stillAt(nowSec: Double): Boolean {
            sample(nowSec)
            return isStillSampled()
        }

        fun isStillSampled(): Boolean {
            val reach = max(
                abs(from - toFloat),
                abs(speed) / max(omega, 1f),
            ).coerceAtLeast(1e-3f)
            return abs(position - toFloat) < reach * 2e-3f &&
                abs(velocity) < reach * max(omega, 1f) * 2e-3f
        }

        companion object {
            fun resting(value: Float) = Swing(
                startSec = 0.0,
                from = value,
                speed = 0f,
                toFloat = value,
            )
        }
    }

    private data class Step(
        val atSec: Double,
        val target: Float,
        val ms: Float,
        val bounce: Float,
        val kick: Boolean,
    )

    val target: Float
        get() {
            var last: Float? = null
            var i = 0
            while (i < next.size) {
                val step = next[i]
                if (!step.kick) last = step.target
                i++
            }
            return last ?: swing.toFloat
        }

    fun value(nowSec: Double): Float {
        advanceTo(nowSec)
        val s = swing
        // A retarget starts in the future relative to a stale frame timestamp.
        // Return the initial `from` value for any time at or before the swing starts
        // so a newly retargeted spring never flashes its target for a frame.
        if (nowSec <= s.startSec) {
            return s.from
        }
        s.sample(nowSec)
        if (next.isEmpty() && s.isStillSampled()) {
            return s.toFloat
        }
        return s.position
    }

    fun isSettled(nowSec: Double): Boolean {
        advanceTo(nowSec)
        if (next.isNotEmpty()) return false
        return swing.stillAt(nowSec)
    }

    fun isBusy(nowSec: Double): Boolean = !isSettled(nowSec)

    fun to(target: Float, ms: Float, bounce: Float, nowSec: Double) {
        advanceTo(nowSec)
        next.clear()
        swing = swing.after(nowSec, target, ms, bounce)
    }

    fun toAfter(waitMs: Float, target: Float, ms: Float, bounce: Float, nowSec: Double) {
        if (waitMs <= 0f) {
            to(target, ms, bounce, nowSec)
            return
        }
        advanceTo(nowSec)
        queue(Step(nowSec + waitMs / 1000.0, target, ms, bounce, kick = false))
    }

    fun kick(amount: Float, ms: Float, bounce: Float, nowSec: Double) {
        kickAfter(0f, amount, ms, bounce, nowSec)
    }

    fun kickAfter(waitMs: Float, amount: Float, ms: Float, bounce: Float, nowSec: Double) {
        advanceTo(nowSec)
        val step = Step(nowSec + max(waitMs, 0f) / 1000.0, amount, ms, bounce, kick = true)
        if (waitMs <= 0f) {
            applyStep(step)
        } else {
            queue(step)
        }
    }

    fun clearPending(nowSec: Double) {
        advanceTo(nowSec)
        next.clear()
    }

    fun set(value: Float) {
        swing = Swing.resting(value)
        next.clear()
    }

    /** Applies and removes every queued step whose start time has elapsed. */
    private fun advanceTo(nowSec: Double) {
        if (next.isEmpty()) return
        var elapsed = 0
        while (elapsed < next.size && next[elapsed].atSec <= nowSec) {
            applyStep(next[elapsed])
            elapsed++
        }
        if (elapsed > 0) {
            next.subList(0, elapsed).clear()
        }
    }

    private fun applyStep(step: Step) {
        val s = swing
        if (step.kick) {
            val updated = s.after(step.atSec, s.toFloat, step.ms, step.bounce)
            updated.speed += step.target * updated.omega * 1.6f
            swing = updated
        } else {
            swing = s.after(step.atSec, step.target, step.ms, step.bounce)
        }
    }

    private fun queue(step: Step) {
        next.add(step)
        next.sortBy { it.atSec }
        while (next.size > STEPS) {
            next.removeAt(0)
        }
    }

    companion object {
        private const val STEPS = 4

        fun still(value: Float): LunarSpring =
            LunarSpring(Swing.resting(value), ArrayList(STEPS))
    }
}

/** Exact Lunar transform derived from the tile's stretch and press springs. */
data class LunarTransform(
    val scaleX: Float,
    val scaleY: Float,
    val pivotX: Float,
    val pivotY: Float,
    val risePx: Float,
    val lift: Float,
)

/** Port of `tile_motion.rs::TileMotion`. */
@Stable
class TileMotionState {
    val lift: LunarSpring = LunarSpring.still(0f)
    val stretch: LunarSpring = LunarSpring.still(0f)
    val press: LunarSpring = LunarSpring.still(0f)

    var axisHorizontal: Boolean = true
        private set
    var toward: Int = 1
        private set

    fun setFocus(focused: Boolean, nowSec: Double) {
        val want = if (focused) 1f else 0f
        if (lift.target == want) return
        if (want > 0f) {
            lift.to(1f, 320f, 0.35f, nowSec)
        } else {
            lift.to(0f, 224f, 0f, nowSec)
        }
    }

    fun arrived(horizontal: Boolean, toward: Int, nowSec: Double) {
        axisHorizontal = horizontal
        this.toward = if (toward >= 0) 1 else -1
        stretch.kick(0.20f, 420f, 0.30f, nowSec)
    }

    fun hitEnd(horizontal: Boolean, toward: Int, nowSec: Double) {
        axisHorizontal = horizontal
        this.toward = if (toward >= 0) -1 else 1
        stretch.kick(-0.16f, 420f, 0.35f, nowSec)
    }

    fun pressed(nowSec: Double) {
        press.kick(0.20f, 380f, 0.45f, nowSec)
    }

    fun isBusy(nowSec: Double): Boolean =
        !lift.isSettled(nowSec) || !stretch.isSettled(nowSec) || !press.isSettled(nowSec)

    fun transform(nowSec: Double, liftRisePerUnitPx: Float = 0f): LunarTransform {
        val st = stretch.value(nowSec)
        val p = press.value(nowSec)
        val along = 1f + st
        val side = 1f - 0.55f * st
        val sx = (if (axisHorizontal) along else side) * (1f + 0.45f * p)
        val sy = (if (axisHorizontal) side else along) * (1f - p)
        val alongPivot = if (toward > 0) 1f else 0f
        val pivotX = if (axisHorizontal) alongPivot else 0.5f
        val pivotY = if (axisHorizontal) 0.5f else alongPivot
        val liftValue = lift.value(nowSec)
        return LunarTransform(
            scaleX = sx,
            scaleY = sy,
            pivotX = pivotX,
            pivotY = pivotY,
            risePx = liftValue * liftRisePerUnitPx,
            lift = liftValue,
        )
    }
}
