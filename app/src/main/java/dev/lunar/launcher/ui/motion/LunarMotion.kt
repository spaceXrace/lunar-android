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
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.flow.first
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val TAU = (PI * 2.0).toFloat()

/** Monotonic clock shared with [android.view.Choreographer] frame times. */
fun lunarNowSec(): Double = System.nanoTime() / 1_000_000_000.0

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

private fun cubicBezierEased(
    x1: Float,
    y1: Float,
    x2: Float,
    y2: Float,
    x: Float,
): Float {
    if (x <= 0f) return 0f
    if (x >= 1f) return 1f
    fun bezier(a: Float, b: Float, t: Float): Float {
        val u = 1f - t
        return 3f * u * u * t * a + 3f * u * t * t * b + t * t * t
    }
    var lo = 0f
    var hi = 1f
    var t = x
    repeat(20) {
        if (bezier(x1, x2, t) < x) lo = t else hi = t
        t = (lo + hi) * 0.5f
    }
    return bezier(y1, y2, t)
}

/**
 * Exact port of Lunar 3.3's analytical damped harmonic oscillator (`anim.rs::Spring`).
 * Retargets preserve position and velocity, and delayed steps are queued in order.
 */
@Stable
class LunarSpring private constructor(
    private var swing: Swing,
    private var next: MutableList<Step>,
) {
    private data class Swing(
        var startSec: Double,
        var from: Float,
        var speed: Float,
        var toFloat: Float,
    ) {
        var omega: Float = 0f
        var zeta: Float = 1f

        fun state(nowSec: Double): Pair<Float, Float> {
            val t = max(0.0, nowSec - startSec).toFloat()
            if (omega <= 0f) return toFloat to 0f
            val w = omega
            val z = zeta
            val e0 = from - toFloat
            val v0 = speed
            return if (z < 0.999f) {
                val wd = w * sqrt(1f - z * z)
                val a = e0
                val b = (v0 + z * w * e0) / wd
                val fade = exp((-z * w * t).toDouble()).toFloat()
                val c = cos((wd * t).toDouble()).toFloat()
                val s = sin((wd * t).toDouble()).toFloat()
                val e = fade * (a * c + b * s)
                val v = fade * ((b * wd - z * w * a) * c - (a * wd + z * w * b) * s)
                (toFloat + e) to v
            } else {
                val a = e0
                val b = v0 + w * e0
                val fade = exp((-w * t).toDouble()).toFloat()
                val e = (a + b * t) * fade
                val v = (b - w * (a + b * t)) * fade
                (toFloat + e) to v
            }
        }

        fun after(nowSec: Double, target: Float, ms: Float, bounce: Float): Swing {
            val (fromNow, speedNow) = state(nowSec)
            return Swing(
                startSec = nowSec,
                from = fromNow,
                speed = speedNow,
                toFloat = target,
            ).also {
                it.omega = TAU / (max(ms, 1f) / 1000f)
                it.zeta = 1f - bounce.coerceIn(0f, 0.95f)
            }
        }

        fun stillAt(nowSec: Double): Boolean {
            val (x, v) = state(nowSec)
            val reach = max(
                abs(from - toFloat),
                abs(speed) / max(omega, 1f),
            ).coerceAtLeast(1e-3f)
            return abs(x - toFloat) < reach * 2e-3f &&
                abs(v) < reach * max(omega, 1f) * 2e-3f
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
            for (step in next) {
                if (!step.kick) last = step.target
            }
            return last ?: swing.toFloat
        }

    fun value(nowSec: Double): Float {
        val s = swingAt(nowSec)
        // A retarget starts in the future relative to a stale frame timestamp.
        // Return the initial `from` value for any time at or before the swing starts
        // so a newly retargeted spring never flashes its target for a frame.
        if (nowSec <= s.startSec) {
            return s.from
        }
        if (next.isEmpty() && swing.stillAt(nowSec)) {
            return swing.toFloat
        }
        return s.state(nowSec).first
    }

    fun velocity(nowSec: Double): Float = swingAt(nowSec).state(nowSec).second

    fun isSettled(nowSec: Double): Boolean {
        if (next.any { it.atSec > nowSec }) return false
        return swingAt(nowSec).stillAt(nowSec)
    }

    fun isBusy(nowSec: Double): Boolean = !isSettled(nowSec)

    fun to(target: Float, ms: Float, bounce: Float, nowSec: Double) {
        tidy(nowSec)
        next.clear()
        swing = swing.after(nowSec, target, ms, bounce)
    }

    fun toAfter(waitMs: Float, target: Float, ms: Float, bounce: Float, nowSec: Double) {
        if (waitMs <= 0f) {
            to(target, ms, bounce, nowSec)
            return
        }
        tidy(nowSec)
        queue(Step(nowSec + waitMs / 1000.0, target, ms, bounce, kick = false))
    }

    fun kick(amount: Float, ms: Float, bounce: Float, nowSec: Double) {
        kickAfter(0f, amount, ms, bounce, nowSec)
    }

    fun kickAfter(waitMs: Float, amount: Float, ms: Float, bounce: Float, nowSec: Double) {
        tidy(nowSec)
        val step = Step(nowSec + max(waitMs, 0f) / 1000.0, amount, ms, bounce, kick = true)
        if (waitMs <= 0f) {
            swing = apply(swing, step)
        } else {
            queue(step)
        }
    }

    fun clearPending(nowSec: Double) {
        tidy(nowSec)
        next.clear()
    }

    fun set(value: Float) {
        swing = Swing.resting(value)
        next.clear()
    }

    private fun swingAt(nowSec: Double): Swing {
        var s = swing
        for (step in next) {
            if (step.atSec > nowSec) break
            s = apply(s, step)
        }
        return s
    }

    private fun apply(s: Swing, step: Step): Swing {
        return if (step.kick) {
            val updated = s.after(step.atSec, s.toFloat, step.ms, step.bounce)
            updated.speed += step.target * updated.omega * 1.6f
            updated
        } else {
            s.after(step.atSec, step.target, step.ms, step.bounce)
        }
    }

    private fun tidy(nowSec: Double) {
        swing = swingAt(nowSec)
        next.removeAll { it.atSec <= nowSec }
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
        val alongPivot = when {
            toward > 0 -> 1f
            toward < 0 -> 0f
            else -> 0.5f
        }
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

data class BeadRect(
    val cx: Float,
    val cy: Float,
    val hw: Float,
    val hh: Float,
)

data class BridgeDrop(
    val x: Float,
    val y: Float,
    val r: Float,
)

/** Port of `liquid.rs::Bridge`. */
@Stable
class BridgeDropState(
    val startSec: Double,
    val durSec: Double,
    val fromX: Float,
    val fromY: Float,
    val toX: Float,
    val toY: Float,
    val size: Float,
) {
    fun dropAt(nowSec: Double): BridgeDrop {
        val t = ((nowSec - startSec) / durSec).toFloat()
        if (t < 0f || t > 1f) return BridgeDrop(0f, 0f, 0f)
        val e = cubicBezierEased(0.45f, 0f, 0.55f, 1f, t)
        val x = fromX + (toX - fromX) * e
        val y = fromY + (toY - fromY) * e
        val r = size * sin((PI * t).toDouble()).toFloat().coerceAtLeast(0f).pow(0.8f)
        return BridgeDrop(x, y, r)
    }

    fun isBusy(nowSec: Double): Boolean = nowSec - startSec <= durSec
}

/** Port of `liquid.rs::Bead` used by the top-right liquid glass pills. */
@Stable
class BeadMotionState(initialLift: Float = 0f) {
    val lift: LunarSpring = LunarSpring.still(initialLift)
    val press: LunarSpring = LunarSpring.still(0f)
    val tail: LunarSpring = LunarSpring.still(0f)
    val swell: LunarSpring = LunarSpring.still(0f)

    var tailAngle: Float = 0f
    var swellAngle: Float = 0f

    fun pressed(nowSec: Double) {
        press.kick(0.20f, 380f, 0.45f, nowSec)
    }

    fun bump(angle: Float, radius: Float, nowSec: Double) {
        swellAngle = angle
        swell.to(0.30f * 0.8f * radius, 110f, 0f, nowSec)
        swell.toAfter(110f, 0f, 340f * 1.4f, 0.18f, nowSec)
    }

    fun inkOffset(nowSec: Double): Offset {
        val t = tail.value(nowSec)
        val s = swell.value(nowSec)
        return Offset(
            x = cos(tailAngle.toDouble()).toFloat() * t * 0.18f +
                cos(swellAngle.toDouble()).toFloat() * s * 0.3f,
            y = sin(tailAngle.toDouble()).toFloat() * t * 0.18f +
                sin(swellAngle.toDouble()).toFloat() * s * 0.3f,
        )
    }

    fun visualScale(nowSec: Double, liftScale: Float = 0.14f): Float {
        val l = lift.value(nowSec)
        val p = press.value(nowSec)
        return (1f + liftScale * l) * (1f - p * 0.6f)
    }

    fun isBusy(nowSec: Double): Boolean =
        !lift.isSettled(nowSec) ||
            !press.isSettled(nowSec) ||
            !tail.isSettled(nowSec) ||
            !swell.isSettled(nowSec)
}

private fun beadEdge(r: BeadRect, ex: Float, ey: Float): Float =
    abs(ex) * r.hw + abs(ey) * r.hh

/**
 * Exact port of `liquid.rs::hand_over`: leaving bead stretches a tail, arriving bead
 * reaches back, swells on impact and bounces its lift while a bridge droplet crosses.
 */
fun handOver(
    leaving: BeadMotionState,
    arriving: BeadMotionState,
    ra: BeadRect,
    rb: BeadRect,
    nowSec: Double,
): BridgeDropState? {
    val d = 340f
    val dx = rb.cx - ra.cx
    val dy = rb.cy - ra.cy
    val length = max(sqrt(dx * dx + dy * dy), 1f)
    val ex = dx / length
    val ey = dy / length
    val rA = min(ra.hw, ra.hh)
    val rB = min(rb.hw, rb.hh)
    val ahead = atan2(ey.toDouble(), ex.toDouble()).toFloat()

    leaving.tail.clearPending(nowSec)
    leaving.swell.clearPending(nowSec)
    leaving.lift.clearPending(nowSec)
    arriving.tail.clearPending(nowSec)
    arriving.swell.clearPending(nowSec)
    arriving.lift.clearPending(nowSec)

    // Leaving bead reaches out briefly, then lets go early while the arriving
    // bead's own reach is still overlapping it, so the stretched neck stays
    // attached to the arriving side instead of snapping back to the old pill.
    leaving.tailAngle = ahead
    leaving.tail.to(0.6f * rA, d * 0.42f, 0f, nowSec)
    leaving.tail.toAfter(d * 0.36f, 0f, d * 0.42f, 0f, nowSec)
    leaving.swell.to(0f, d * 0.42f, 0f, nowSec)
    leaving.lift.to(0f, d * 0.9f, 0f, nowSec)

    // Arriving (newly focused) bead reaches across, holds through the bridge
    // crossing, then swallows the extension with a gulp swell.
    arriving.tailAngle = atan2(-ey.toDouble(), -ex.toDouble()).toFloat()
    arriving.tail.toAfter(d * 0.10f, 0.60f * rB, d * 0.30f, 0f, nowSec)
    arriving.tail.toAfter(d * 0.62f, 0f, d * 0.42f, 0f, nowSec)
    arriving.swellAngle = ahead
    arriving.swell.toAfter(d * 0.68f, 0.48f * rB, d * 0.30f, 0f, nowSec)
    arriving.swell.toAfter(d * 1.00f, 0f, d * 1.45f, 0.18f, nowSec)
    arriving.lift.toAfter(d * 0.56f, 1f, 310f, 0.44f, nowSec)

    val insetA = 0.27f * rA
    val insetB = 0.48f * rB
    val edgeA = beadEdge(ra, ex, ey) - insetA
    val edgeB = beadEdge(rb, ex, ey) - insetB
    val size = 0.58f * min(rA, rB)
    return BridgeDropState(
        startSec = nowSec + (d * 0.1f) / 1000.0,
        durSec = (d * 0.68f) / 1000.0,
        fromX = ra.cx + ex * edgeA,
        fromY = ra.cy + ey * edgeA,
        toX = rb.cx - ex * edgeB,
        toY = rb.cy - ey * edgeB,
        size = size,
    )
}
