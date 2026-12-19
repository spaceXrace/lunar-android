package dev.lunar.launcher.ui.components

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lunar.launcher.model.GlassStyle
import dev.lunar.launcher.ui.glass.BackdropSet
import dev.lunar.launcher.ui.glass.BoundsRef
import dev.lunar.launcher.ui.glass.HomePointerHolder
import dev.lunar.launcher.ui.glass.LocalBackdropState
import dev.lunar.launcher.ui.glass.LocalHomePointer
import dev.lunar.launcher.ui.glass.LocalPointerGuard
import dev.lunar.launcher.ui.motion.BeadMotionState
import dev.lunar.launcher.ui.motion.BeadRect
import dev.lunar.launcher.ui.motion.BridgeDropState
import dev.lunar.launcher.ui.motion.handOver
import dev.lunar.launcher.ui.motion.lunarNowSec
import dev.lunar.launcher.ui.motion.rememberFrameTimeSec
import dev.lunar.launcher.ui.theme.LunarColors
import dev.lunar.launcher.ui.theme.LunarFontFamily
import kotlinx.coroutines.coroutineScope
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

private val PillRadius = 19.dp
private val PillDiameter = 38.dp
private val PillGap = 14.dp
private val PillPad = 14.dp
private val PillStep = PillDiameter + PillGap
private val PillCanvasWidth = PillDiameter * 2 + PillGap + PillPad * 2
private val PillCanvasHeight = PillDiameter + PillPad * 2
private val PillLabelWidth = 90.dp
private val PillLabelTopGap = 3.dp

private fun smoothstep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

private inline fun clamp01(v: Float): Float = if (v < 0f) 0f else if (v > 1f) 1f else v

private inline fun clamp(v: Float, lo: Float, hi: Float): Float =
    if (v < lo) lo else if (v > hi) hi else v

private inline fun clamp(v: Int, lo: Int, hi: Int): Int =
    if (v < lo) lo else if (v > hi) hi else v

private inline fun fastExpNeg(u: Float): Float {
    val d = 1f + u * (1f + u * (0.5f + u * (0.16666667f + u * 0.041666668f)))
    return 1f / d
}

// Field-space constants in dp (the 114x62 logical field), scaled 2/3 from the
// original 171x93 (1.5 px/dp) Lunar 3.3 field. The bitmap is rendered at device
// pixel resolution so edges stay crisp instead of being upscaled from a 1x plate.
private const val MergeK = 8.2f
private const val TailSminK = 2.5f
private const val ShadowShiftY = 2
private const val ShadowOuter = 5.5f
private const val RefractScale = 7.0f
private const val BezelWidth = 11f
private const val AaHalfWidth = 0.5f
private const val ProximityCutoff = 140f
private const val ProximityCutoffSq = ProximityCutoff * ProximityCutoff
private const val AttractRadiusDp = 46f
private const val MagneticMaxDp = 1.6f
private const val MagneticTauSec = 0.055f
private const val RimSpotRadius = 73.333336f
private const val InvRimSpotRadiusSq = 1f / (RimSpotRadius * RimSpotRadius)

private fun uneven(qx: Float, qy: Float, r1: Float, r2: Float, h: Float): Float {
    if (h <= abs(r1 - r2) + 0.01f) {
        val d1 = sqrt(qx * qx + qy * qy) - r1
        val dy = qy - h
        val d2 = sqrt(qx * qx + dy * dy) - r2
        return minOf(d1, d2)
    }
    val px = abs(qx)
    val b = (r1 - r2) / h
    val a = sqrt((1f - b * b).coerceAtLeast(0f))
    val k = px * (-b) + qy * a
    if (k < 0f) return sqrt(px * px + qy * qy) - r1
    if (k > a * h) {
        val dy = qy - h
        return sqrt(px * px + dy * dy) - r2
    }
    return px * a + qy * b - r1
}

private fun smin(a: Float, b: Float, k: Float): Float {
    val h = (0.5f + 0.5f * (b - a) / k).coerceIn(0f, 1f)
    return b + (a - b) * h - k * h * (1f - h)
}

private fun lump(
    qx: Float,
    qy: Float,
    r: Float,
    cosA: Float,
    sinA: Float,
    tl: Float,
    pointy: Boolean,
): Float {
    val qtX = qx * sinA - qy * cosA
    val qtY = qx * cosA + qy * sinA
    return if (pointy) {
        val r1 = r * (1f - 0.1f * (tl / r).coerceIn(0f, 1f))
        val r2 = maxOf(r * (1f - 0.5f * (tl / (0.6f * r)).coerceIn(0f, 1f)), 2.2f)
        uneven(qtX, qtY, r1, r2, tl * 1.8f)
    } else {
        val r1 = r * (1f - 0.05f * (tl / r).coerceIn(0f, 1f))
        val r2 = r * (1f + 0.14f * (tl / r).coerceIn(0f, 1.5f))
        uneven(qtX, qtY, r1, r2, tl)
    }
}

/**
 * Exact 1:1 port of Lunar 3.3's `LIQUID_FRAGMENT` SDF field (`shaders.rs:505-640`)
 * evaluated in the fixed 114x62 (1.0 px/dp) buffer.
 */
private class LiquidSdfFrame {
    var c0x = 0f
    var c0y = 0f
    var r0 = 1f
    var c1x = 0f
    var c1y = 0f
    var r1 = 1f
    var lift0 = 0f
    var lift1 = 0f
    var tail0 = 0f
    var cosTail0 = 1f
    var sinTail0 = 0f
    var swell0 = 0f
    var cosSwell0 = 1f
    var sinSwell0 = 0f
    var tail1 = 0f
    var cosTail1 = 1f
    var sinTail1 = 0f
    var swell1 = 0f
    var cosSwell1 = 1f
    var sinSwell1 = 0f
    var tailK0 = 0f
    var swellK0 = 0f
    var tailK1 = 0f
    var swellK1 = 0f
    var dropX = 0f
    var dropY = 0f
    var dropR = 0f
    var ptrX = 0f
    var ptrY = 0f
    var pointerActive = false

    fun one0(px: Float, py: Float): Float {
        val qx = px - c0x
        val qy = py - c0y
        var d = sqrt(qx * qx + qy * qy) - r0
        if (tail0 > 0.02f) {
            val l = lump(qx, qy, r0, cosTail0, sinTail0, tail0, true)
            d = if (tailK0 > 0.001f) smin(d, l, tailK0) else minOf(d, l)
        }
        if (swell0 > 0.02f) {
            val l = lump(qx, qy, r0, cosSwell0, sinSwell0, swell0, false)
            d = if (swellK0 > 0.001f) smin(d, l, swellK0) else minOf(d, l)
        }
        return d
    }

    fun one1(px: Float, py: Float): Float {
        val qx = px - c1x
        val qy = py - c1y
        var d = sqrt(qx * qx + qy * qy) - r1
        if (tail1 > 0.02f) {
            val l = lump(qx, qy, r1, cosTail1, sinTail1, tail1, true)
            d = if (tailK1 > 0.001f) smin(d, l, tailK1) else minOf(d, l)
        }
        if (swell1 > 0.02f) {
            val l = lump(qx, qy, r1, cosSwell1, sinSwell1, swell1, false)
            d = if (swellK1 > 0.001f) smin(d, l, swellK1) else minOf(d, l)
        }
        return d
    }

    fun field(px: Float, py: Float): Float {
        var d = minOf(one0(px, py), one1(px, py))
        if (dropR > 0.05f) {
            val dx = px - dropX
            val dy = py - dropY
            val dropL = sqrt(dx * dx + dy * dy) - dropR
            val dropMergeK = MergeK * smoothstep(0.05f, 3.0f, dropR)
            d = if (dropMergeK > 0.001f) smin(d, dropL, dropMergeK) else minOf(d, dropL)
        }
        return d
    }
}

/** Pre-allocated buffers, worker pool and render signature for the liquid SDF bitmap. */
private class TopLiquidSdfCache(pxPerField: Float) {
    val pxPerField = pxPerField.coerceAtLeast(1f)
    val fieldPerPx = 1f / this.pxPerField
    val bufW = (PillCanvasWidth.value * this.pxPerField).roundToInt().coerceAtLeast(1)
    val bufH = (PillCanvasHeight.value * this.pxPerField).roundToInt().coerceAtLeast(1)
    val shadowShiftPx = (ShadowShiftY * this.pxPerField).roundToInt().coerceAtLeast(1)
    val pixels = IntArray(bufW * bufH)
    val distBuf = FloatArray(bufW * bufH)
    val focusBuf = FloatArray(bufW * bufH)
    val bitmap: Bitmap = Bitmap.createBitmap(bufW, bufH, Bitmap.Config.ARGB_8888)
    val imageBitmap = bitmap.asImageBitmap()
    val backdropPixels = IntArray(bufW * bufH)
    val backdropR = FloatArray(bufW * bufH)
    val backdropG = FloatArray(bufW * bufH)
    val backdropB = FloatArray(bufW * bufH)
    val backdropCropBmp: Bitmap = Bitmap.createBitmap(bufW, bufH, Bitmap.Config.ARGB_8888)
    val backdropCanvas = Canvas(backdropCropBmp)
    val backdropPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    val srcRect = Rect()
    val dstRect = Rect(0, 0, bufW, bufH)
    var lastBackdrop: BackdropSet? = null
    var lastRootW = -1
    var lastRootH = -1
    var lastBoundsLeft = Float.NaN
    var lastBoundsTop = Float.NaN
    var lastBoundsRight = Float.NaN
    var lastBoundsBottom = Float.NaN
    var backdropGen = 0
    val signature = FloatArray(21)
    val pendingSignature = FloatArray(21)
    var hasSignature = false
    var lastPointerActive = false
    var lastStyle: GlassStyle? = null
    var lastBackdropGen = -1
    val frame = LiquidSdfFrame()

    // Render parameters shared with the worker threads (written before startJob).
    var pTintMul = 0f
    var pSheenScale = 1f
    var pLdx0 = 0f
    var pLdy0 = 0f
    var pLdx1 = 0f
    var pLdy1 = 0f
    var pHoverHere0 = 0f
    var pHoverHere1 = 0f
    var pInvSpotR0Sq = 0f
    var pInvSpotR1Sq = 0f
    var pX0 = 0
    var pX1 = 0
    var pY0 = 0
    var pY1 = 0
    var pE0Sq = 0f
    var pE1Sq = 0f
    var pDropSq = 0f
    var pHasDrop = false
    val pFarDist = ShadowOuter + 10f

    private val lock = Object()
    private val workers: Array<SdfWorker>
    private var generation = 0
    private var doneCount = 0
    private var running = true

    init {
        val uiPriority = android.os.Process.getThreadPriority(android.os.Process.myTid())
        workers = Array(3) { i ->
            SdfWorker(this, i + 1, uiPriority).apply {
                isDaemon = true
                start()
            }
        }
    }

    fun startJob() {
        synchronized(lock) {
            doneCount = 0
            generation++
            lock.notifyAll()
        }
    }

    fun awaitWorkers() {
        synchronized(lock) {
            while (doneCount < 3) lock.wait()
        }
    }

    fun workerLoop(band: Int) {
        var seen = 0
        while (true) {
            synchronized(lock) {
                while (running && generation == seen) lock.wait()
                if (!running) return
                seen = generation
            }
            renderBand(this, band)
            synchronized(lock) {
                doneCount++
                if (doneCount == 3) lock.notifyAll()
            }
        }
    }

    fun shutdown() {
        synchronized(lock) {
            running = false
            lock.notifyAll()
        }
    }
}

private class SdfWorker(
    private val cache: TopLiquidSdfCache,
    private val band: Int,
    private val uiPriority: Int,
) : Thread("LunarTopSdf-$band") {
    override fun run() {
        android.os.Process.setThreadPriority(uiPriority)
        cache.workerLoop(band)
    }
}

private fun beadFieldExtent(r: Float, tail: Float, swell: Float, margin: Float): Float {
    var extent = r + margin
    if (tail > 0.02f) {
        val t = r + tail * 1.8f + margin + 1f
        if (t > extent) extent = t
    }
    if (swell > 0.02f) {
        val s = r * 1.25f + swell + margin + 1f
        if (s > extent) extent = s
    }
    return extent
}

private fun prepareBackdropColors(cache: TopLiquidSdfCache) {
    val src = cache.backdropPixels
    val rOut = cache.backdropR
    val gOut = cache.backdropG
    val bOut = cache.backdropB
    val scale = 1f / 255f
    for (i in src.indices) {
        val sp = src[i]
        val br = ((sp shr 16) and 0xFF) * scale
        val bg = ((sp shr 8) and 0xFF) * scale
        val bb = (sp and 0xFF) * scale
        val grey = 0.299f * br + 0.587f * bg + 0.114f * bb
        rOut[i] = ((grey + (br - grey) * 1.08f) * 1.08f).coerceIn(0f, 1f)
        gOut[i] = ((grey + (bg - grey) * 1.08f) * 1.08f).coerceIn(0f, 1f)
        bOut[i] = ((grey + (bb - grey) * 1.08f) * 1.08f).coerceIn(0f, 1f)
    }
}

private fun pass1Rows(cache: TopLiquidSdfCache, fromIn: Int, toIn: Int) {
    val frame = cache.frame
    val dist = cache.distBuf
    val focus = cache.focusBuf
    val w = cache.bufW
    val fieldPerPx = cache.fieldPerPx
    val farDist = cache.pFarDist
    val x0 = cache.pX0
    val x1 = cache.pX1
    val from = maxOf(fromIn, cache.pY0)
    val to = minOf(toIn, cache.pY1)
    if (to <= from || x1 <= x0) return
    val e0Sq = cache.pE0Sq
    val e1Sq = cache.pE1Sq
    val hasDrop = cache.pHasDrop
    val dropSq = cache.pDropSq
    val dropR = frame.dropR
    val dropX = frame.dropX
    val dropY = frame.dropY
    val dropMergeK = MergeK * smoothstep(0.05f, 3.0f, dropR)
    val dropAlpha = if (hasDrop) smoothstep(0.1f, 3.0f, dropR) else 0f
    val c0x = frame.c0x
    val c0y = frame.c0y
    val c1x = frame.c1x
    val c1y = frame.c1y
    val lift0 = frame.lift0
    val lift1 = frame.lift1
    val dropFocus = maxOf(lift0, lift1, 0.85f)
    for (y in from until to) {
        val py = (y + 0.5f) * fieldPerPx
        val row = y * w
        val dy0 = py - c0y
        val dy1 = py - c1y
        for (x in x0 until x1) {
            val px = (x + 0.5f) * fieldPerPx
            val dx0 = px - c0x
            val dx1 = px - c1x
            val in0 = dx0 * dx0 + dy0 * dy0 <= e0Sq
            val in1 = dx1 * dx1 + dy1 * dy1 <= e1Sq
            val d0 = if (in0) frame.one0(px, py) else farDist
            val d1 = if (in1) frame.one1(px, py) else farDist
            var d = if (d0 <= d1) d0 else d1
            var dDrop = farDist
            if (hasDrop) {
                val ddx = px - dropX
                val ddy = py - dropY
                val dropDistSq = ddx * ddx + ddy * ddy
                if (dropDistSq <= dropSq) {
                    val dropL = sqrt(dropDistSq) - dropR
                    dDrop = dropL
                    d = if (dropMergeK > 0.001f) smin(d, dropL, dropMergeK) else minOf(d, dropL)
                }
            }
            val idx = row + x
            dist[idx] = d
            if (in0 || in1 || (hasDrop && dDrop < farDist)) {
                val w0 = if (!in0) 0f else if (d0 <= 0f) 1f else fastExpNeg(d0 * 0.25f)
                val w1 = if (!in1) 0f else if (d1 <= 0f) 1f else fastExpNeg(d1 * 0.25f)
                val wDrop = if (dropAlpha > 0f && dDrop < farDist) {
                    (if (dDrop <= 0f) 1f else fastExpNeg(dDrop * 0.25f)) * dropAlpha
                } else {
                    0f
                }
                val ws = 1e-4f + w0 + w1 + wDrop
                focus[idx] = ((w0 * lift0 + w1 * lift1 + wDrop * dropFocus) / ws)
                    .coerceIn(0f, 1f)
            } else {
                focus[idx] = 0f
            }
        }
    }
}

private fun pass2Rows(cache: TopLiquidSdfCache, from: Int, to: Int) {
    val frame = cache.frame
    val pixels = cache.pixels
    val dist = cache.distBuf
    val focus = cache.focusBuf
    val backdropR = cache.backdropR
    val backdropG = cache.backdropG
    val backdropB = cache.backdropB
    val w = cache.bufW
    val h = cache.bufH
    val fieldPerPx = cache.fieldPerPx
    val pxPerField = cache.pxPerField
    val tintMul = cache.pTintMul
    val sheenScale = cache.pSheenScale
    val ldx0 = cache.pLdx0
    val ldy0 = cache.pLdy0
    val ldx1 = cache.pLdx1
    val ldy1 = cache.pLdy1
    val hover0 = cache.pHoverHere0
    val hover1 = cache.pHoverHere1
    val invSpotR0Sq = cache.pInvSpotR0Sq
    val invSpotR1Sq = cache.pInvSpotR1Sq
    val shadowShift = cache.shadowShiftPx
    val hf = PillCanvasHeight.value
    val shadowStride = shadowShift * w
    val pointerActive = frame.pointerActive
    val ptrX = frame.ptrX
    val ptrY = frame.ptrY
    val c0x = frame.c0x
    val c0y = frame.c0y
    val c1x = frame.c1x
    val c1y = frame.c1y
    val r0 = frame.r0
    val r1 = frame.r1
    val invR0Sq = 1f / (r0.coerceAtLeast(1f) * r0.coerceAtLeast(1f))
    val invR1Sq = 1f / (r1.coerceAtLeast(1f) * r1.coerceAtLeast(1f))
    val yStart = maxOf(from, cache.pY0)
    val yEnd = minOf(to, cache.pY1 + shadowShift)
    val xStart = maxOf(1, cache.pX0)
    val xEnd = minOf(w - 1, cache.pX1)
    if (yEnd <= yStart || xEnd <= xStart) return
    for (y in yStart until yEnd) {
        val py = (y + 0.5f) * fieldPerPx
        val bodyGradBase = 0.035f - 0.075f * (py / hf)
        val row = y * w
        for (x in xStart until xEnd) {
            val idx = row + x
            val d = dist[idx]
            val ds = dist[idx - shadowStride]
            if (d > 1f && ds > ShadowOuter) continue
            val shadowA = clamp(0.34f * (1f - smoothstep(-1.0f, 5.0f, ds)), 0f, 0.36f)
            val cov = clamp01(1f - smoothstep(-AaHalfWidth, AaHalfWidth, d))
            if (cov <= 0.002f) {
                val shadowAi = (shadowA * 255f + 0.5f).toInt().coerceIn(0, 255)
                pixels[idx] = shadowAi shl 24
                continue
            }

            val px = (x + 0.5f) * fieldPerPx
            val edgeDist = if (d < 0f) -d else 0f
            val edgeT = 1f - clamp01(edgeDist / BezelWidth)
            val refractFactor = edgeT * edgeT * RefractScale

            var nx = 0f
            var ny = 0f
            val sampleIdx: Int
            if (refractFactor > 0f) {
                val gx = dist[idx + 1] - dist[idx - 1]
                val gy = dist[idx + w] - dist[idx - w]
                val invLen = 1f / sqrt(gx * gx + gy * gy + 1e-6f)
                nx = gx * invLen
                ny = gy * invLen
                val sxf = (px - nx * refractFactor) * pxPerField
                val syf = (py - ny * refractFactor) * pxPerField
                val sbx = clamp(sxf.toInt(), 0, w - 1)
                val sby = clamp(syf.toInt(), 0, h - 1)
                sampleIdx = sby * w + sbx
            } else {
                sampleIdx = idx
            }
            var cr = backdropR[sampleIdx] * tintMul + bodyGradBase
            var cg = backdropG[sampleIdx] * tintMul + bodyGradBase
            var cb = backdropB[sampleIdx] * tintMul + bodyGradBase

            val focusF = focus[idx]

            val d0x = px - c0x
            val d0y = py - c0y
            val d1x = px - c1x
            val d1y = py - c1y
            // Smoothly blend both beads' lighting across the merged liquid so
            // the hover glow never switches along a hard Voronoi seam.
            val w1 = smoothstep(
                -2.5f,
                2.5f,
                (d0x * d0x + d0y * d0y) * invR0Sq - (d1x * d1x + d1y * d1y) * invR1Sq,
            )
            val w0 = 1f - w1
            val ccx = c0x * w0 + c1x * w1
            val ccy = c0y * w0 + c1y * w1
            val crr = (r0 * w0 + r1 * w1).coerceAtLeast(1f)
            val hoverHere = hover0 * w0 + hover1 * w1
            var ldx = ldx0 * w0 + ldx1 * w1
            var ldy = ldy0 * w0 + ldy1 * w1
            val ldl = sqrt(ldx * ldx + ldy * ldy) + 1e-5f
            ldx /= ldl
            ldy /= ldl
            val invSpotRSq = invSpotR0Sq * w0 + invSpotR1Sq * w1
            val g = (
                ((px - ccx) / crr) * 0.574f +
                    ((py - ccy) / crr) * 0.819f
                ) * 0.5f + 0.5f
            val gClamped = clamp01(g)
            val sheenProfile = if (gClamped < 0.42f) {
                0.13f + (0.03f - 0.13f) * (gClamped / 0.42f)
            } else {
                0.03f + (0.08f - 0.03f) * ((gClamped - 0.42f) / 0.58f)
            }
            val sheen = clamp01(sheenProfile * sheenScale * (1f + 1.2f * focusF))
            cr = cr * (1f - sheen) + sheen
            cg = cg * (1f - sheen) + sheen
            cb = cb * (1f - sheen) + sheen

            var cSpot = 0f
            var cRim = 0f
            if (pointerActive) {
                val pdx = px - ptrX
                val pdy = py - ptrY
                val cdist2 = pdx * pdx + pdy * pdy
                if (cdist2 < ProximityCutoffSq) {
                    val cdist = sqrt(cdist2)
                    val prox = 1f - smoothstep(0f, 133.33333f, cdist)
                    val spot = fastExpNeg(cdist2 * invSpotRSq)
                    cSpot = clamp(spot * 0.28f * hoverHere + spot * 0.06f * prox, 0f, 0.38f)
                    cRim = fastExpNeg(cdist2 * InvRimSpotRadiusSq) * (0.35f * prox + 0.65f * hoverHere)
                }
            }

            if (d > -2.8f && d < 0.26666668f) {
                val facing = clamp(nx * ldx + ny * ldy, -1f, 1f)
                val prism = smoothstep(-2.8f, -1.0666667f, d) *
                    (1f - smoothstep(-1.3333334f, -0.2f, d))
                val prismScale = 1f + 0.5f * cRim
                val blueW = clamp01(prism * 0.5f * smoothstep(0f, 0.5f, facing) * prismScale)
                val pinkW = clamp01(prism * 0.28f * smoothstep(0f, 0.5f, -facing) * prismScale)
                if (blueW > 0f) {
                    cr = cr * (1f - blueW) + 0.62f * blueW
                    cg = cg * (1f - blueW) + 0.82f * blueW
                    cb = cb * (1f - blueW) + 1.0f * blueW
                }
                if (pinkW > 0f) {
                    cr = cr * (1f - pinkW) + 1.0f * pinkW
                    cg = cg * (1f - pinkW) + 0.68f * pinkW
                    cb = cb * (1f - pinkW) + 0.86f * pinkW
                }

                val rim = smoothstep(-1.3333334f, -0.4f, d) *
                    (1f - smoothstep(-0.4f, 0.26666668f, d))
                val innerGlow = 1f - smoothstep(0f, 9.333333f, -d)
                val rimW = clamp01(
                    rim * (0.30f + 0.48f * maxOf(facing, 0f)) * (1f + 0.55f * focusF) +
                        cRim * (0.48f * rim + 0.14f * innerGlow),
                )
                if (rimW > 0f) {
                    cr = cr * (1f - rimW) + rimW
                    cg = cg * (1f - rimW) + rimW
                    cb = cb * (1f - rimW) + rimW
                }
            }

            if (d <= -2.8f && cRim > 0.001f) {
                val innerGlow = 1f - smoothstep(0f, 9.333333f, -d)
                val glowW = clamp01(cRim * 0.14f * innerGlow)
                if (glowW > 0.001f) {
                    cr = cr * (1f - glowW) + glowW
                    cg = cg * (1f - glowW) + glowW
                    cb = cb * (1f - glowW) + glowW
                }
            }

            if (cSpot > 0.001f) {
                val m = clamp01(cSpot * 2.4f)
                val spotRc = 0.76f + (1.0f - 0.76f) * m
                val spotGc = 0.90f + (0.99f - 0.90f) * m
                val spotBc = 1.0f + (0.97f - 1.0f) * m
                cr = cr * (1f - cSpot) + spotRc * cSpot
                cg = cg * (1f - cSpot) + spotGc * cSpot
                cb = cb * (1f - cSpot) + spotBc * cSpot
            }

            val outA = cov + shadowA * (1f - cov)
            if (outA <= 0f) {
                pixels[idx] = 0
                continue
            }
            val invA = 1f / outA
            val rOut = clamp01(cr * cov * invA)
            val gOut = clamp01(cg * cov * invA)
            val bOut = clamp01(cb * cov * invA)
            val ai = clamp((outA * 255f + 0.5f).toInt(), 0, 255)
            val ri = clamp((rOut * 255f + 0.5f).toInt(), 0, 255)
            val gi = clamp((gOut * 255f + 0.5f).toInt(), 0, 255)
            val bi = clamp((bOut * 255f + 0.5f).toInt(), 0, 255)
            pixels[idx] = (ai shl 24) or (ri shl 16) or (gi shl 8) or bi
        }
    }
}

private fun renderBand(cache: TopLiquidSdfCache, band: Int) {
    val shadowShift = cache.shadowShiftPx
    val yStart = maxOf(1, shadowShift)
    val total = (cache.bufH - 1) - yStart
    if (total <= 0) return
    val from = yStart + total * band / 4
    val to = yStart + total * (band + 1) / 4
    pass1Rows(cache, from - shadowShift - 1, to + 1)
    pass2Rows(cache, from, to)
}

private fun renderLiquidSdf(cache: TopLiquidSdfCache, style: GlassStyle) {
    val frame = cache.frame
    val pixels = cache.pixels
    val dist = cache.distBuf
    val w = cache.bufW
    val h = cache.bufH
    val tintAlpha = when (style) {
        GlassStyle.LIQUID -> 0.28f
        GlassStyle.FROSTED -> 0.46f
        GlassStyle.MINIMAL -> 0.60f
    }
    val sheenScale = when (style) {
        GlassStyle.LIQUID -> 1f
        GlassStyle.FROSTED -> 0.8f
        GlassStyle.MINIMAL -> 0.55f
    }
    val tintMul = 1f - tintAlpha

    val baseLdx = -0.574f
    val baseLdy = -0.819f
    var ldx0 = baseLdx
    var ldy0 = baseLdy
    var hover0 = 0f
    var ldx1 = baseLdx
    var ldy1 = baseLdy
    var hover1 = 0f
    if (frame.pointerActive) {
        val rx0 = frame.ptrX - frame.c0x
        val ry0 = frame.ptrY - frame.c0y
        val rl0 = sqrt(rx0 * rx0 + ry0 * ry0)
        hover0 = 1f - smoothstep(-5.3333335f, 32f, rl0 - frame.r0)
        if (rl0 > 1f && hover0 > 0.001f) {
            val mx = baseLdx + (rx0 / rl0 - baseLdx) * (hover0 * 0.6f)
            val my = baseLdy + (ry0 / rl0 - baseLdy) * (hover0 * 0.6f)
            val ml = sqrt(mx * mx + my * my) + 1e-5f
            ldx0 = mx / ml
            ldy0 = my / ml
        }
        val rx1 = frame.ptrX - frame.c1x
        val ry1 = frame.ptrY - frame.c1y
        val rl1 = sqrt(rx1 * rx1 + ry1 * ry1)
        hover1 = 1f - smoothstep(-5.3333335f, 32f, rl1 - frame.r1)
        if (rl1 > 1f && hover1 > 0.001f) {
            val mx = baseLdx + (rx1 / rl1 - baseLdx) * (hover1 * 0.6f)
            val my = baseLdy + (ry1 / rl1 - baseLdy) * (hover1 * 0.6f)
            val ml = sqrt(mx * mx + my * my) + 1e-5f
            ldx1 = mx / ml
            ldy1 = my / ml
        }
    }
    val spotR0 = maxOf(frame.r0 * 2.1f, 53.333336f)
    val spotR1 = maxOf(frame.r1 * 2.1f, 53.333336f)

    val pxPerField = cache.pxPerField
    val fieldPerPx = cache.fieldPerPx
    pixels.fill(0)
    dist.fill(cache.pFarDist)

    frame.tailK0 = if (frame.tail0 > 0.02f) TailSminK * smoothstep(0.02f, 4.0f, frame.tail0) else 0f
    frame.swellK0 = if (frame.swell0 > 0.02f) TailSminK * smoothstep(0.02f, 4.0f, frame.swell0) else 0f
    frame.tailK1 = if (frame.tail1 > 0.02f) TailSminK * smoothstep(0.02f, 4.0f, frame.tail1) else 0f
    frame.swellK1 = if (frame.swell1 > 0.02f) TailSminK * smoothstep(0.02f, 4.0f, frame.swell1) else 0f
    val margin = ShadowOuter + 3f
    val e0 = beadFieldExtent(frame.r0, frame.tail0, frame.swell0, margin)
    val e1 = beadFieldExtent(frame.r1, frame.tail1, frame.swell1, margin)
    var minXf = minOf(frame.c0x - e0, frame.c1x - e1)
    var maxXf = maxOf(frame.c0x + e0, frame.c1x + e1)
    var minYf = minOf(frame.c0y - e0, frame.c1y - e1)
    var maxYf = maxOf(frame.c0y + e0, frame.c1y + e1)
    val hasDrop = frame.dropR > 0.1f
    val dropSq: Float
    if (hasDrop) {
        val eDrop = frame.dropR + MergeK + margin
        minXf = minOf(minXf, frame.dropX - eDrop)
        maxXf = maxOf(maxXf, frame.dropX + eDrop)
        minYf = minOf(minYf, frame.dropY - eDrop)
        maxYf = maxOf(maxYf, frame.dropY + eDrop)
        dropSq = eDrop * eDrop
    } else {
        dropSq = 0f
    }
    val x0 = floor(minXf * pxPerField).toInt().coerceIn(0, w)
    val x1 = ceil(maxXf * pxPerField).toInt().coerceIn(0, w)
    val y0 = floor(minYf * pxPerField).toInt().coerceIn(0, h)
    val y1 = ceil(maxYf * pxPerField).toInt().coerceIn(0, h)

    cache.pTintMul = tintMul
    cache.pSheenScale = sheenScale
    cache.pLdx0 = ldx0
    cache.pLdy0 = ldy0
    cache.pLdx1 = ldx1
    cache.pLdy1 = ldy1
    cache.pHoverHere0 = hover0
    cache.pHoverHere1 = hover1
    cache.pInvSpotR0Sq = 1f / (spotR0 * spotR0)
    cache.pInvSpotR1Sq = 1f / (spotR1 * spotR1)
    cache.pX0 = x0
    cache.pX1 = x1
    cache.pY0 = y0
    cache.pY1 = y1
    cache.pE0Sq = e0 * e0
    cache.pE1Sq = e1 * e1
    cache.pHasDrop = hasDrop
    cache.pDropSq = dropSq

    cache.startJob()
    renderBand(cache, 0)
    cache.awaitWorkers()
    cache.bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
}

private class TopPointerHolder {
    var inBox = false
    var hoverIndex = -1
    var localPos = Offset.Zero
    val versionState = mutableIntStateOf(0)

    fun bump() {
        versionState.intValue++
    }

    fun clear() {
        if (!inBox && hoverIndex == -1) return
        inBox = false
        hoverIndex = -1
        localPos = Offset.Zero
        bump()
    }
}

private class TopPointerField {
    var active = false
    var x = 0f
    var y = 0f
}

private class TopMagneticState {
    var mag0x = 0f
    var mag0y = 0f
    var mag1x = 0f
    var mag1y = 0f
    var lastSec = 0.0
    var isBusy = false

    private var t0x = 0f
    private var t0y = 0f
    private var t1x = 0f
    private var t1y = 0f

    private fun computeTarget(
        ptrActive: Boolean,
        ptrX: Float,
        ptrY: Float,
        baseCx: Float,
        baseCy: Float,
        rBase: Float,
        first: Boolean,
    ) {
        var tx = 0f
        var ty = 0f
        if (ptrActive) {
            val dx = ptrX - baseCx
            val dy = ptrY - baseCy
            val dist = sqrt(dx * dx + dy * dy)
            if (dist >= 0.001f) {
                if (dist <= rBase) {
                    tx = dx / rBase * MagneticMaxDp
                    ty = dy / rBase * MagneticMaxDp
                } else {
                    val edgeDist = dist - rBase
                    if (edgeDist < AttractRadiusDp) {
                        val t = 1f - edgeDist / AttractRadiusDp
                        val prox = t * t * (3f - 2f * t)
                        tx = dx / dist * MagneticMaxDp * prox
                        ty = dy / dist * MagneticMaxDp * prox
                    }
                }
            }
        }
        if (first) {
            t0x = tx
            t0y = ty
        } else {
            t1x = tx
            t1y = ty
        }
    }

    private fun computeTargets(
        ptrActive: Boolean,
        ptrX: Float,
        ptrY: Float,
        baseC0x: Float,
        baseC0y: Float,
        baseC1x: Float,
        baseC1y: Float,
        rBase: Float,
    ) {
        computeTarget(ptrActive, ptrX, ptrY, baseC0x, baseC0y, rBase, true)
        computeTarget(ptrActive, ptrX, ptrY, baseC1x, baseC1y, rBase, false)
    }

    fun hasTargetDelta(
        ptrActive: Boolean,
        ptrX: Float,
        ptrY: Float,
        baseC0x: Float,
        baseC0y: Float,
        baseC1x: Float,
        baseC1y: Float,
        rBase: Float,
    ): Boolean {
        computeTargets(ptrActive, ptrX, ptrY, baseC0x, baseC0y, baseC1x, baseC1y, rBase)
        return abs(t0x - mag0x) > 0.005f ||
            abs(t0y - mag0y) > 0.005f ||
            abs(t1x - mag1x) > 0.005f ||
            abs(t1y - mag1y) > 0.005f
    }

    private fun approach(cur: Float, target: Float, alpha: Float): Float {
        if (abs(target - cur) < 0.005f) return target
        val next = cur + (target - cur) * alpha
        return if (abs(target - next) < 0.005f) target else next
    }

    fun step(
        nowSec: Double,
        ptrActive: Boolean,
        ptrX: Float,
        ptrY: Float,
        baseC0x: Float,
        baseC0y: Float,
        baseC1x: Float,
        baseC1y: Float,
        rBase: Float,
    ) {
        if (lastSec > 0.0 && nowSec <= lastSec) return
        computeTargets(ptrActive, ptrX, ptrY, baseC0x, baseC0y, baseC1x, baseC1y, rBase)
        val dt = if (lastSec <= 0.0) 1f / 60f else (nowSec - lastSec).toFloat().coerceIn(0f, 0.05f)
        lastSec = nowSec
        val alpha = 1f - exp(-dt / MagneticTauSec)
        mag0x = approach(mag0x, t0x, alpha)
        mag0y = approach(mag0y, t0y, alpha)
        mag1x = approach(mag1x, t1x, alpha)
        mag1y = approach(mag1y, t1y, alpha)
        isBusy = abs(t0x - mag0x) > 0.005f ||
            abs(t0y - mag0y) > 0.005f ||
            abs(t1x - mag1x) > 0.005f ||
            abs(t1y - mag1y) > 0.005f
    }
}

private class TopBridgeHolder {
    var bridge: BridgeDropState? = null
}

private val PillLabelStyle = TextStyle(
    fontFamily = LunarFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 11.sp,
    lineHeight = 13.sp,
    letterSpacing = 0.1.sp,
)

/**
 * Top-right liquid glass beads for All Apps and Settings, with Lunar's exact Bead / Bridge
 * handover motion. All animation is drawn from springs inside draw / graphicsLayer phases.
 */
@Composable
fun TopLiquidPills(
    onAllApps: () -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
    onFocusDown: (() -> Unit)? = null,
) {
    val density = LocalDensity.current
    val focusManager = LocalFocusManager.current
    val pointerGuard = LocalPointerGuard.current
    val backdropState = LocalBackdropState.current
    val homePointer = LocalHomePointer.current
    val densityScale = density.density

    val beads = remember { Array(2) { BeadMotionState(0f) } }
    val bridgeHolder = remember { TopBridgeHolder() }
    val pointerHolder = remember { TopPointerHolder() }
    val magState = remember { TopMagneticState() }
    val pointerField = remember { TopPointerField() }
    val boundsRef = remember { BoundsRef() }
    val sdfCache = remember(density) { TopLiquidSdfCache(density.density) }
    DisposableEffect(sdfCache) {
        onDispose { sdfCache.shutdown() }
    }
    val wake = remember { mutableIntStateOf(0) }

    val padPx = remember(density) { with(density) { PillPad.toPx() } }
    val rPx = remember(density) { with(density) { PillRadius.toPx() } }
    val stepPx = remember(density) { with(density) { PillStep.toPx() } }
    val center0 = remember(density) { Offset(padPx + rPx, padPx + rPx) }
    val center1 = remember(density) { Offset(padPx + rPx + stepPx, padPx + rPx) }
    val hitRadiusPx = remember(rPx) { rPx + with(density) { 4.dp.toPx() } }
    val fieldPerPxBase = 1f / densityScale
    val baseC0x = center0.x * fieldPerPxBase
    val baseC0y = center0.y * fieldPerPxBase
    val baseC1x = center1.x * fieldPerPxBase
    val baseC1y = center1.y * fieldPerPxBase

    fun resolveLocalPointer(): Offset? {
        if (pointerHolder.inBox) return pointerHolder.localPos
        val hp = homePointer
        if (hp != null && hp.active) {
            val rp = hp.rootPos
            val b = boundsRef.rect
            if (rp != null && b.width > 0f && b.height > 0f) {
                return Offset(rp.x - b.left, rp.y - b.top)
            }
        }
        return null
    }

    fun samplePointerField() {
        val raw = resolveLocalPointer()
        if (raw == null) {
            pointerField.active = false
            pointerField.x = 0f
            pointerField.y = 0f
            return
        }
        val px = raw.x * fieldPerPxBase
        val py = raw.y * fieldPerPxBase
        val dx0 = px - baseC0x
        val dy0 = py - baseC0y
        val dx1 = px - baseC1x
        val dy1 = py - baseC1y
        if (dx0 * dx0 + dy0 * dy0 <= ProximityCutoffSq ||
            dx1 * dx1 + dy1 * dy1 <= ProximityCutoffSq
        ) {
            pointerField.active = true
            pointerField.x = px
            pointerField.y = py
        } else {
            pointerField.active = false
            pointerField.x = 0f
            pointerField.y = 0f
        }
    }

    fun syncMagnetic(now: Double) {
        pointerHolder.versionState.intValue
        homePointer?.versionState?.intValue
        samplePointerField()
        magState.step(
            now,
            pointerField.active,
            pointerField.x,
            pointerField.y,
            baseC0x,
            baseC0y,
            baseC1x,
            baseC1y,
            PillRadius.value,
        )
    }

    val timeSec = rememberFrameTimeSec {
        wake.intValue
        pointerHolder.versionState.intValue
        homePointer?.versionState?.intValue
        val now = lunarNowSec()
        samplePointerField()
        beads[0].isBusy(now) ||
            beads[1].isBusy(now) ||
            (bridgeHolder.bridge?.isBusy(now) == true) ||
            magState.isBusy ||
            magState.hasTargetDelta(
                pointerField.active,
                pointerField.x,
                pointerField.y,
                baseC0x,
                baseC0y,
                baseC1x,
                baseC1y,
                PillRadius.value,
            )
    }

    val internalRequester = remember { FocusRequester() }
    val requester = focusRequester ?: internalRequester
    val focusRef = remember { booleanArrayOf(false) }
    val pointerFocusRef = remember { booleanArrayOf(false) }
    val selectedRef = remember { intArrayOf(0) }
    val activePillRef = remember { intArrayOf(-1) }
    val hoveredRef = remember { intArrayOf(-1) }
    val pressedIndexRef = remember { intArrayOf(-1) }
    val rootCoords = remember { arrayOfNulls<LayoutCoordinates>(1) }

    val latestOnAllApps = rememberUpdatedState(onAllApps)
    val latestOnSettings = rememberUpdatedState(onSettings)

    fun centerOf(index: Int): Offset = if (index == 0) center0 else center1
    fun rectOf(index: Int, lifted: Boolean): BeadRect {
        val c = centerOf(index)
        val now = lunarNowSec()
        val magX = if (index == 0) magState.mag0x else magState.mag1x
        val magY = if (index == 0) magState.mag0y else magState.mag1y
        val press = beads[index].press.value(now).coerceIn(0f, 1f)
        val radius = rPx * (if (lifted) 1.14f else 1f) * (1f - press * 0.45f)
        return BeadRect(c.x + magX * densityScale, c.y + magY * densityScale, radius, radius)
    }
    fun clickIndex(index: Int) {
        if (index == 0) latestOnAllApps.value() else latestOnSettings.value()
    }

    fun moveTo(index: Int) {
        val from = selectedRef[0]
        if (from == index) {
            activePillRef[0] = index
            return
        }
        selectedRef[0] = index
        val now = lunarNowSec()
        if (focusRef[0] || activePillRef[0] >= 0) {
            bridgeHolder.bridge = handOver(
                beads[from],
                beads[index],
                rectOf(from, lifted = true),
                rectOf(index, lifted = false),
                now,
            )
        }
        activePillRef[0] = index
        wake.intValue++
    }

    fun wakeSmooth() {
        wake.intValue++
    }

    fun settleWithoutFocus(now: Double) {
        hoveredRef[0] = -1
        pressedIndexRef[0] = -1
        activePillRef[0] = -1
        pointerHolder.clear()
        for (bead in beads) {
            bead.lift.clearPending(now)
            bead.tail.clearPending(now)
            bead.swell.clearPending(now)
            bead.lift.to(0f, 224f, 0f, now)
            bead.tail.to(0f, 180f, 0f, now)
            bead.swell.to(0f, 180f, 0f, now)
        }
        // Let any in-flight bridge finish crossing and fade naturally.
        wakeSmooth()
    }

    Box(
        modifier = modifier
            .offset(x = PillPad, y = -PillPad)
            .width(PillCanvasWidth)
            .height(PillCanvasHeight)
            .onGloballyPositioned { coords ->
                rootCoords[0] = coords
                boundsRef.rect = coords.boundsInRoot()
            }
            .focusRequester(requester)
            .onFocusChanged { state ->
                val focusedNow = state.isFocused
                if (focusedNow != focusRef[0]) {
                    focusRef[0] = focusedNow
                    val now = lunarNowSec()
                    if (focusedNow) {
                        val idx = selectedRef[0]
                        activePillRef[0] = idx
                        if (beads[idx].lift.target != 1f) {
                            beads[idx].lift.to(1f, 320f, 0.35f, now)
                        }
                        val other = 1 - idx
                        if (beads[other].lift.target != 0f) {
                            beads[other].lift.to(0f, 224f, 0f, now)
                        }
                    } else {
                        pointerFocusRef[0] = false
                        activePillRef[0] = -1
                        settleWithoutFocus(now)
                    }
                    wakeSmooth()
                }
            }
            .onPreviewKeyEvent { event ->
                val activateKey = event.key == Key.Enter || event.key == Key.DirectionCenter
                val handledKey = event.key == Key.DirectionLeft ||
                    event.key == Key.DirectionRight ||
                    event.key == Key.DirectionDown ||
                    activateKey
                if (event.type == KeyEventType.KeyDown && handledKey) {
                    // D-pad input takes over ownership from pointer hover.
                    pointerFocusRef[0] = false
                    hoveredRef[0] = -1
                    pointerHolder.clear()
                    homePointer?.update(null, false)
                }
                when (event.type) {
                    KeyEventType.KeyDown -> when (event.key) {
                        Key.DirectionLeft -> {
                            val idx = selectedRef[0]
                            if (idx > 0) {
                                moveTo(0)
                            } else {
                                beads[0].bump(PI.toFloat(), rPx, lunarNowSec())
                                wakeSmooth()
                            }
                            true
                        }

                        Key.DirectionRight -> {
                            val idx = selectedRef[0]
                            if (idx < 1) {
                                moveTo(1)
                            } else {
                                beads[1].bump(0f, rPx, lunarNowSec())
                                wakeSmooth()
                            }
                            true
                        }

                        Key.DirectionDown -> {
                            val downHandler = onFocusDown
                            if (downHandler != null) {
                                downHandler()
                                true
                            } else {
                                focusManager.moveFocus(FocusDirection.Down)
                            }
                        }

                        else -> if (activateKey) {
                            if (event.nativeKeyEvent.repeatCount == 0) {
                                val idx = selectedRef[0]
                                pressedIndexRef[0] = idx
                                beads[idx].pressed(lunarNowSec())
                                wakeSmooth()
                            }
                            true
                        } else {
                            false
                        }
                    }

                    KeyEventType.KeyUp -> if (activateKey) {
                        val idx = pressedIndexRef[0]
                        pressedIndexRef[0] = -1
                        if (idx >= 0) clickIndex(idx)
                        true
                    } else {
                        false
                    }

                    else -> false
                }
            }
            .pointerInput(Unit) {
                fun hitIndex(local: Offset): Int {
                    if ((local - center0).getDistance() <= hitRadiusPx) return 0
                    if ((local - center1).getDistance() <= hitRadiusPx) return 1
                    return -1
                }
                var pointerInsideControl = false
                fun updateHover(local: Offset) {
                    val idx = hitIndex(local)
                    pointerHolder.inBox = true
                    pointerHolder.localPos = local
                    pointerHolder.hoverIndex = idx
                    pointerHolder.bump()
                    if (idx >= 0) {
                        pointerInsideControl = true
                        if (idx != hoveredRef[0]) {
                            moveTo(idx)
                            hoveredRef[0] = idx
                            if (!focusRef[0]) {
                                pointerFocusRef[0] = true
                                runCatching { requester.requestFocus() }
                            }
                        }
                    } else {
                        hoveredRef[0] = -1
                    }
                }
                coroutineScope {
                    awaitPointerEventScope {
                        var pressStart: Offset? = null
                        var pressIdx = -1
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull() ?: continue
                            val local = change.position
                            val coords = rootCoords[0]
                            val rootPos = if (coords != null && coords.isAttached) {
                                coords.localToRoot(local)
                            } else {
                                local
                            }
                            if (pointerGuard.isPointerHidden()) {
                                pointerInsideControl = false
                                hoveredRef[0] = -1
                                if (pointerHolder.inBox || pointerHolder.hoverIndex != -1) pointerHolder.clear()
                                pressStart = null
                                pressIdx = -1
                                pressedIndexRef[0] = -1
                                continue
                            }
                            when (event.type) {
                                PointerEventType.Enter -> {
                                    if (pointerGuard.shouldAcceptEnter(rootPos)) {
                                        updateHover(local)
                                    }
                                }

                                PointerEventType.Move -> {
                                    pointerGuard.onPointerMove(rootPos)
                                    updateHover(local)
                                    val start = pressStart
                                    if (start != null && (local - start).getDistance() > 12f * density.density) {
                                        pressStart = null
                                        pressIdx = -1
                                    }
                                }

                                PointerEventType.Exit -> {
                                    val wasHovered = pointerInsideControl ||
                                        hoveredRef[0] != -1 ||
                                        pointerHolder.inBox
                                    pointerInsideControl = false
                                    hoveredRef[0] = -1
                                    pointerHolder.clear()
                                    pressStart = null
                                    pressIdx = -1
                                    pressedIndexRef[0] = -1
                                    if (wasHovered) {
                                        val now = lunarNowSec()
                                        if (focusRef[0]) {
                                            if (pointerFocusRef[0]) {
                                                // Focus was gained via pointer hover: clear it cleanly
                                                // and let onFocusChanged settle without double-calling.
                                                pointerFocusRef[0] = false
                                                focusManager.clearFocus(force = true)
                                            } else {
                                                // D-pad owns focus: keep the focused bead lifted,
                                                // only settle transient hover lobes.
                                                for (bead in beads) {
                                                    bead.tail.clearPending(now)
                                                    bead.swell.clearPending(now)
                                                    bead.tail.to(0f, 180f, 0f, now)
                                                    bead.swell.to(0f, 180f, 0f, now)
                                                }
                                                wakeSmooth()
                                            }
                                        } else {
                                            pointerFocusRef[0] = false
                                            settleWithoutFocus(now)
                                        }
                                    }
                                }

                                PointerEventType.Press -> {
                                    if (change.pressed) {
                                        val idx = hitIndex(local)
                                        if (idx >= 0) {
                                            pointerInsideControl = true
                                            if (idx != selectedRef[0]) {
                                                moveTo(idx)
                                            }
                                            pressedIndexRef[0] = idx
                                            beads[idx].pressed(lunarNowSec())
                                            wakeSmooth()
                                            if (!focusRef[0]) {
                                                pointerFocusRef[0] = true
                                                runCatching { requester.requestFocus() }
                                            }
                                            pressStart = local
                                            pressIdx = idx
                                        }
                                    }
                                }

                                PointerEventType.Release -> {
                                    val start = pressStart
                                    pressStart = null
                                    pressedIndexRef[0] = -1
                                    if (start != null &&
                                        pressIdx >= 0 &&
                                        (local - start).getDistance() <= 12f * density.density
                                    ) {
                                        clickIndex(pressIdx)
                                    }
                                    pressIdx = -1
                                }
                            }
                        }
                    }
                }
            }
            .focusable(),
    ) {
        // Cached 60 fps liquid-glass SDF canvas.
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawWithCache {
                    val dstSize = IntSize(
                        size.width.roundToInt().coerceAtLeast(1),
                        size.height.roundToInt().coerceAtLeast(1),
                    )
                    onDrawWithContent {
                        if (size.width <= 0f || size.height <= 0f) return@onDrawWithContent
                        pointerHolder.versionState.intValue
                        homePointer?.versionState?.intValue
                        val cache = sdfCache
                        val style = backdropState.glassStyle
                        val backdropSet = backdropState.backdrop
                        val root = backdropState.rootSizePx
                        val bounds = boundsRef.rect
                        if (backdropSet !== cache.lastBackdrop ||
                            root.width != cache.lastRootW ||
                            root.height != cache.lastRootH ||
                            bounds.left != cache.lastBoundsLeft ||
                            bounds.top != cache.lastBoundsTop ||
                            bounds.right != cache.lastBoundsRight ||
                            bounds.bottom != cache.lastBoundsBottom
                        ) {
                            cache.lastBackdrop = backdropSet
                            cache.lastRootW = root.width
                            cache.lastRootH = root.height
                            cache.lastBoundsLeft = bounds.left
                            cache.lastBoundsTop = bounds.top
                            cache.lastBoundsRight = bounds.right
                            cache.lastBoundsBottom = bounds.bottom
                            val image = backdropSet?.glass
                            if (image != null && root.width > 0 && root.height > 0 &&
                                bounds.width > 0f && bounds.height > 0f
                            ) {
                                val srcBitmap = image.asAndroidBitmap()
                                val sx = srcBitmap.width.toFloat() / root.width.toFloat()
                                val sy = srcBitmap.height.toFloat() / root.height.toFloat()
                                val left = (bounds.left * sx).roundToInt()
                                    .coerceIn(0, (srcBitmap.width - 1).coerceAtLeast(0))
                                val top = (bounds.top * sy).roundToInt()
                                    .coerceIn(0, (srcBitmap.height - 1).coerceAtLeast(0))
                                val right = (bounds.right * sx).roundToInt()
                                    .coerceIn(left + 1, srcBitmap.width)
                                val bottom = (bounds.bottom * sy).roundToInt()
                                    .coerceIn(top + 1, srcBitmap.height)
                                cache.srcRect.set(left, top, right, bottom)
                                cache.backdropCanvas.drawBitmap(
                                    srcBitmap,
                                    cache.srcRect,
                                    cache.dstRect,
                                    cache.backdropPaint,
                                )
                                cache.backdropCropBmp.getPixels(
                                    cache.backdropPixels,
                                    0,
                                    cache.bufW,
                                    0,
                                    0,
                                    cache.bufW,
                                    cache.bufH,
                                )
                            } else {
                                cache.backdropPixels.fill(0xFF121A2E.toInt())
                            }
                            prepareBackdropColors(cache)
                            cache.backdropGen++
                        }

                        val now = timeSec.value
                        syncMagnetic(now)
                        val fieldPerPx = PillCanvasWidth.value / size.width
                        val c0x = baseC0x + magState.mag0x
                        val c0y = baseC0y + magState.mag0y
                        val c1x = baseC1x + magState.mag1x
                        val c1y = baseC1y + magState.mag1y
                        val bead0 = beads[0]
                        val bead1 = beads[1]
                        val r0 = rPx * bead0.visualScale(now) * fieldPerPx
                        val r1 = rPx * bead1.visualScale(now) * fieldPerPx
                        val lift0 = bead0.lift.value(now).coerceIn(0f, 1f)
                        val lift1 = bead1.lift.value(now).coerceIn(0f, 1f)
                        val tail0 = bead0.tail.value(now).coerceAtLeast(0f) * fieldPerPx
                        val tail1 = bead1.tail.value(now).coerceAtLeast(0f) * fieldPerPx
                        val swell0 = bead0.swell.value(now).coerceAtLeast(0f) * fieldPerPx
                        val swell1 = bead1.swell.value(now).coerceAtLeast(0f) * fieldPerPx
                        val tailAng0 = bead0.tailAngle
                        val tailAng1 = bead1.tailAngle
                        val swellAng0 = bead0.swellAngle
                        val swellAng1 = bead1.swellAngle

                        val bridge = bridgeHolder.bridge
                        val drop = bridge?.dropAt(now)
                        val dropX = (drop?.x ?: 0f) * fieldPerPx
                        val dropY = (drop?.y ?: 0f) * fieldPerPx
                        val dropR = (drop?.r ?: 0f) * fieldPerPx
                        if (bridge != null && !bridge.isBusy(now)) {
                            bridgeHolder.bridge = null
                        }

                        val pointerActive = pointerField.active
                        val ptrX = if (pointerActive) pointerField.x else 0f
                        val ptrY = if (pointerActive) pointerField.y else 0f

                        val sig = cache.pendingSignature
                        sig[0] = r0
                        sig[1] = r1
                        sig[2] = lift0
                        sig[3] = lift1
                        sig[4] = tail0
                        sig[5] = tailAng0
                        sig[6] = swell0
                        sig[7] = swellAng0
                        sig[8] = tail1
                        sig[9] = tailAng1
                        sig[10] = swell1
                        sig[11] = swellAng1
                        sig[12] = dropX
                        sig[13] = dropY
                        sig[14] = dropR
                        sig[15] = ptrX
                        sig[16] = ptrY
                        sig[17] = c0x
                        sig[18] = c0y
                        sig[19] = c1x
                        sig[20] = c1y

                        var changed = !cache.hasSignature ||
                            cache.lastStyle != style ||
                            cache.lastBackdropGen != cache.backdropGen ||
                            cache.lastPointerActive != pointerActive
                        if (!changed) {
                            val prev = cache.signature
                            for (i in sig.indices) {
                                val eps = when (i) {
                                    2, 3 -> 0.004f
                                    4, 6, 8, 10, 12, 13, 14 -> 0.02f
                                    5, 7, 9, 11 -> 0.01f
                                    15, 16 -> 0.05f
                                    17, 18, 19, 20 -> 0.01f
                                    else -> 0.004f
                                }
                                if (abs(sig[i] - prev[i]) > eps) {
                                    changed = true
                                    break
                                }
                            }
                        }
                        if (changed) {
                            sig.copyInto(cache.signature)
                            cache.hasSignature = true
                            cache.lastStyle = style
                            cache.lastBackdropGen = cache.backdropGen
                            cache.lastPointerActive = pointerActive

                            val frame = cache.frame
                            frame.c0x = c0x
                            frame.c0y = c0y
                            frame.r0 = r0
                            frame.c1x = c1x
                            frame.c1y = c1y
                            frame.r1 = r1
                            frame.lift0 = lift0
                            frame.lift1 = lift1
                            frame.tail0 = tail0
                            frame.cosTail0 = cos(tailAng0.toDouble()).toFloat()
                            frame.sinTail0 = sin(tailAng0.toDouble()).toFloat()
                            frame.swell0 = swell0
                            frame.cosSwell0 = cos(swellAng0.toDouble()).toFloat()
                            frame.sinSwell0 = sin(swellAng0.toDouble()).toFloat()
                            frame.tail1 = tail1
                            frame.cosTail1 = cos(tailAng1.toDouble()).toFloat()
                            frame.sinTail1 = sin(tailAng1.toDouble()).toFloat()
                            frame.swell1 = swell1
                            frame.cosSwell1 = cos(swellAng1.toDouble()).toFloat()
                            frame.sinSwell1 = sin(swellAng1.toDouble()).toFloat()
                            frame.dropX = dropX
                            frame.dropY = dropY
                            frame.dropR = dropR
                            frame.ptrX = ptrX
                            frame.ptrY = ptrY
                            frame.pointerActive = pointerActive
                            renderLiquidSdf(cache, style)
                        }

                        drawImage(
                            image = cache.imageBitmap,
                            srcOffset = IntOffset.Zero,
                            srcSize = IntSize(cache.bufW, cache.bufH),
                            dstOffset = IntOffset.Zero,
                            dstSize = dstSize,
                            filterQuality = if (dstSize.width == cache.bufW && dstSize.height == cache.bufH) {
                                FilterQuality.None
                            } else {
                                FilterQuality.Low
                            },
                        )
                    }
                },
        )

        // Crisp icons that follow droplet deformation via ink_offset.
        BeadIcon(
            icon = Icons.Rounded.Apps,
            label = "All Apps",
            centerX = PillPad + PillRadius,
            centerY = PillPad + PillRadius,
            bead = beads[0],
            beadIndex = 0,
            timeSec = timeSec,
            magState = magState,
            pointerHolder = pointerHolder,
            homePointer = homePointer,
            densityScale = densityScale,
            syncMagnetic = { now -> syncMagnetic(now) },
        )
        BeadIcon(
            icon = Icons.Rounded.Tune,
            label = "Settings",
            centerX = PillPad + PillRadius + PillStep,
            centerY = PillPad + PillRadius,
            bead = beads[1],
            beadIndex = 1,
            timeSec = timeSec,
            magState = magState,
            pointerHolder = pointerHolder,
            homePointer = homePointer,
            densityScale = densityScale,
            syncMagnetic = { now -> syncMagnetic(now) },
        )

        // Hover / focus labels: centered on All Apps, right-aligned on Settings.
        Box(
            modifier = Modifier
                .offset(
                    x = PillPad + PillRadius - PillLabelWidth * 0.5f,
                    y = PillPad + PillDiameter + PillLabelTopGap,
                )
                .width(PillLabelWidth),
            contentAlignment = Alignment.TopCenter,
        ) {
            Text(
                text = "All Apps",
                color = LunarColors.InkPrimary,
                style = PillLabelStyle,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.graphicsLayer {
                    val now = timeSec.value
                    pointerHolder.versionState.intValue
                    homePointer?.versionState?.intValue
                    syncMagnetic(now)
                    val lift = beads[0].lift.value(now).coerceIn(0f, 1f)
                    alpha = lift
                    translationX = magState.mag0x * densityScale
                    translationY = (1f - lift) * 3.dp.toPx() + magState.mag0y * densityScale
                },
            )
        }
        Box(
            modifier = Modifier
                .offset(
                    x = PillPad + PillRadius + PillStep + PillRadius - PillLabelWidth,
                    y = PillPad + PillDiameter + PillLabelTopGap,
                )
                .width(PillLabelWidth),
            contentAlignment = Alignment.TopEnd,
        ) {
            Text(
                text = "Settings",
                color = LunarColors.InkPrimary,
                style = PillLabelStyle,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.graphicsLayer {
                    val now = timeSec.value
                    pointerHolder.versionState.intValue
                    homePointer?.versionState?.intValue
                    syncMagnetic(now)
                    val lift = beads[1].lift.value(now).coerceIn(0f, 1f)
                    alpha = lift
                    translationX = magState.mag1x * densityScale
                    translationY = (1f - lift) * 3.dp.toPx() + magState.mag1y * densityScale
                },
            )
        }
    }
}

@Composable
private fun BeadIcon(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    centerX: Dp,
    centerY: Dp,
    bead: BeadMotionState,
    beadIndex: Int,
    timeSec: androidx.compose.runtime.State<Double>,
    magState: TopMagneticState,
    pointerHolder: TopPointerHolder,
    homePointer: HomePointerHolder?,
    densityScale: Float,
    syncMagnetic: (Double) -> Unit,
) {
    Box(
        modifier = Modifier
            .offset(x = centerX - PillRadius, y = centerY - PillRadius)
            .size(PillDiameter),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = LunarColors.InkPrimary,
            modifier = Modifier
                .size(19.dp)
                .graphicsLayer {
                    val now = timeSec.value
                    pointerHolder.versionState.intValue
                    homePointer?.versionState?.intValue
                    syncMagnetic(now)
                    val magX = if (beadIndex == 0) magState.mag0x else magState.mag1x
                    val magY = if (beadIndex == 0) magState.mag0y else magState.mag1y
                    val scale = bead.visualScale(now)
                    val ink = bead.inkOffset(now)
                    scaleX = scale
                    scaleY = scale
                    translationX = ink.x + magX * densityScale
                    translationY = ink.y + magY * densityScale
                },
        )
    }
}
