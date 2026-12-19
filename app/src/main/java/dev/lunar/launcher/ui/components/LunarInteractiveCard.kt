package dev.lunar.launcher.ui.components

import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import dev.lunar.launcher.model.FocusStrength
import dev.lunar.launcher.ui.glass.GlassImages
import dev.lunar.launcher.ui.glass.LocalHomePointer
import dev.lunar.launcher.ui.glass.LocalPointerGuard
import dev.lunar.launcher.ui.motion.TileMotionState
import dev.lunar.launcher.ui.motion.lunarNowSec
import dev.lunar.launcher.ui.motion.rememberFrameTimeSec
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.roundToInt

data class CardInteractionState(
    val isFocused: Boolean,
    val isHovered: Boolean,
    val isPressed: Boolean,
) {
    val isActive: Boolean get() = isFocused || isHovered
}

/**
 * Tiny per-row tracker that lets the arriving tile know which direction focus came from,
 * for both D-pad moves and mouse hover across tiles.
 */
@Stable
class FocusTravelTracker {
    var horizontal: Boolean = true
        private set
    var toward: Int = 1
        private set
    private var pending = false
    private var lastHoverCenter: Offset? = null

    fun noteDirection(horizontal: Boolean, toward: Int) {
        this.horizontal = horizontal
        this.toward = if (toward >= 0) 1 else -1
        pending = true
    }

    fun noteHoverEnter(center: Offset) {
        val previous = lastHoverCenter
        if (previous != null) {
            val dx = center.x - previous.x
            val dy = center.y - previous.y
            if (abs(dx) > 2f || abs(dy) > 2f) {
                if (abs(dx) >= abs(dy)) {
                    horizontal = true
                    toward = if (dx >= 0f) 1 else -1
                } else {
                    horizontal = false
                    toward = if (dy >= 0f) 1 else -1
                }
                pending = true
            }
        }
        lastHoverCenter = center
    }

    fun consume(): Pair<Boolean, Int>? {
        if (!pending) return null
        pending = false
        return horizontal to toward
    }
}

val LocalFocusTravel = compositionLocalOf { FocusTravelTracker() }

/** Single lightweight pointer state read only in draw / graphicsLayer phases. */
data class PointerGlowState(
    val localPos: Offset = Offset.Zero,
    val nx: Float = 0f,
    val ny: Float = 0f,
    val isHovered: Boolean = false,
)

private class CardDrawCache {
    private var lastSize = Size.Unspecified
    private var lastShape: Shape? = null
    private var lastDirection: LayoutDirection? = null

    var path = Path()
    var cornerPx = 0f
    var restLightBrush: Brush? = null
    var bottomShadeBrush: Brush? = null
    var focusSheenBrush: Brush? = null
    var rimStrokeBrush: Brush? = null

    fun update(
        shape: Shape,
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density,
    ): CardDrawCache {
        if (size == lastSize && shape === lastShape && layoutDirection == lastDirection) return this
        lastSize = size
        lastShape = shape
        lastDirection = layoutDirection
        val outline = shape.createOutline(size, layoutDirection, density)
        val nextPath = Path()
        var corner = with(density) { 17.dp.toPx() }
        when (outline) {
            is Outline.Rounded -> {
                nextPath.addRoundRect(outline.roundRect)
                corner = outline.roundRect.topLeftCornerRadius.x
            }
            is Outline.Generic -> nextPath.addPath(outline.path)
            is Outline.Rectangle -> nextPath.addRect(outline.rect)
        }
        path = nextPath
        cornerPx = corner

        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        val center = Offset(w * 0.5f, h * 0.5f)

        // Rest top-left light: g = dot(p, (0.342, 0.94)) / (w*0.342 + h*0.94) + 0.5
        val l1 = w * 0.342f + h * 0.940f
        val d1 = Offset(0.342f * l1, 0.940f * l1)
        val start1 = center - d1 * 0.5f
        val end1 = center + d1 * 0.5f
        restLightBrush = Brush.linearGradient(
            colorStops = arrayOf(
                0f to Color.White.copy(alpha = 0.20f),
                0.30f to Color.White.copy(alpha = 0.06f),
                0.55f to Color.Transparent,
                1f to Color.Transparent,
            ),
            start = start1,
            end = end1,
        )
        bottomShadeBrush = Brush.linearGradient(
            colorStops = arrayOf(
                0f to Color.Transparent,
                0.55f to Color.Transparent,
                1f to Color.Black.copy(alpha = 0.08f),
            ),
            start = start1,
            end = end1,
        )

        // Focus lift diagonal gloss: f = dot(p, (0.906, 0.423)) / (...) + 0.5
        val l2 = w * 0.906f + h * 0.423f
        val d2 = Offset(0.906f * l2, 0.423f * l2)
        focusSheenBrush = Brush.linearGradient(
            colorStops = arrayOf(
                0f to Color.White.copy(alpha = 0.32f),
                0.28f to Color.White.copy(alpha = 0.08f),
                0.46f to Color.Transparent,
                1f to Color.Transparent,
            ),
            start = center - d2 * 0.5f,
            end = center + d2 * 0.5f,
        )

        rimStrokeBrush = Brush.verticalGradient(
            colorStops = arrayOf(
                0f to Color.White.copy(alpha = 0.45f),
                0.32f to Color.Transparent,
                0.68f to Color.Transparent,
                1f to Color.Black.copy(alpha = 0.18f),
            ),
            startY = 0f,
            endY = h,
        )
        return this
    }
}

/**
 * Plain non-snapshot holder for damped hover / tilt / magnetic-attraction values.
 * Mutated only inside graphicsLayer / draw lambdas, so it never triggers recomposition.
 */
private class HoverDynamics {
    var hoverAmt = 0f
    var smoothNx = 0f
    var smoothNy = 0f
    var magX = 0f
    var magY = 0f
    var spotX = 0f
    var spotY = 0f
    var hasSpot = false
    var lastStepSec = 0.0
    var isSettled = true
}

/** Advances [dyn] toward the given targets and returns true when the ticker must wake. */
private fun advanceHover(
    dyn: HoverDynamics,
    targetHover: Float,
    targetNx: Float,
    targetNy: Float,
    targetMagX: Float,
    targetMagY: Float,
    targetSpotX: Float,
    targetSpotY: Float,
    nowSec: Double,
): Boolean {
    val wasSettled = dyn.isSettled
    val dt = if (wasSettled) {
        1f / 60f
    } else {
        (nowSec - dyn.lastStepSec).coerceIn(0.001, 0.05).toFloat()
    }
    dyn.lastStepSec = nowSec
    val k = 1f - exp(-dt * 15f)
    val ks = 1f - exp(-dt * 26f)
    dyn.hoverAmt += (targetHover - dyn.hoverAmt) * k
    dyn.smoothNx += (targetNx - dyn.smoothNx) * k
    dyn.smoothNy += (targetNy - dyn.smoothNy) * k
    dyn.magX += (targetMagX - dyn.magX) * k
    dyn.magY += (targetMagY - dyn.magY) * k
    if (!dyn.hasSpot && targetHover > 0.01f) {
        dyn.spotX = targetSpotX
        dyn.spotY = targetSpotY
        dyn.hasSpot = true
    } else if (dyn.hasSpot) {
        dyn.spotX += (targetSpotX - dyn.spotX) * ks
        dyn.spotY += (targetSpotY - dyn.spotY) * ks
    }
    val maxDelta = maxOf(
        abs(targetHover - dyn.hoverAmt),
        abs(targetNx - dyn.smoothNx),
        abs(targetNy - dyn.smoothNy),
        abs(targetMagX - dyn.magX),
        abs(targetMagY - dyn.magY),
        if (dyn.hasSpot) abs(targetSpotX - dyn.spotX) else 0f,
        if (dyn.hasSpot) abs(targetSpotY - dyn.spotY) else 0f,
    )
    if (maxDelta > 0.002f) {
        dyn.isSettled = false
    } else {
        dyn.hoverAmt = targetHover
        dyn.smoothNx = targetNx
        dyn.smoothNy = targetNy
        dyn.magX = targetMagX
        dyn.magY = targetMagY
        if (dyn.hasSpot) {
            dyn.spotX = targetSpotX
            dyn.spotY = targetSpotY
        }
        if (targetHover <= 0.01f) {
            dyn.hasSpot = false
        }
        dyn.isSettled = true
    }
    return wasSettled && !dyn.isSettled
}

private fun keyDirection(key: Key): Pair<Boolean, Int>? = when (key) {
    Key.DirectionLeft -> true to -1
    Key.DirectionRight -> true to 1
    Key.DirectionUp -> false to -1
    Key.DirectionDown -> false to 1
    else -> null
}

/**
 * Mouse + D-pad interactive card driven by Lunar 3.3's damped spring / stretch / press
 * physics and per-pixel-style tile lighting. Animation and pointer movement never recompose.
 */
@Composable
fun LunarInteractiveCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = remember { RoundedCornerShape(17.dp) },
    focusStrength: FocusStrength = FocusStrength.LUNAR,
    mediaMode: Boolean = false,
    tiltEnabled: Boolean = true,
    onLongClick: (() -> Unit)? = null,
    onFocused: () -> Unit = {},
    onDirectionArrival: ((horizontal: Boolean, toward: Int) -> Unit)? = null,
    onHitRowEnd: ((horizontal: Boolean, toward: Int) -> Boolean)? = null,
    focusRequester: FocusRequester? = null,
    focusProperties: (FocusProperties.() -> Unit)? = null,
    onDirectionKey: ((horizontal: Boolean, toward: Int) -> Boolean)? = null,
    onDragStart: ((rootPos: Offset, grabOffset: Offset) -> Unit)? = null,
    onDrag: ((Offset) -> Unit)? = null,
    onDragEnd: (() -> Unit)? = null,
    motionState: TileMotionState? = null,
    frameTimeSec: State<Double>? = null,
    onWake: (() -> Unit)? = null,
    face: @Composable (CardInteractionState) -> Unit,
    below: (@Composable (CardInteractionState) -> Unit)? = null,
) {
    val pointerGuard = LocalPointerGuard.current
    val travelTracker = LocalFocusTravel.current
    val homePointer = LocalHomePointer.current
    val density = LocalDensity.current
    val densityScale = density.density
    val scope = rememberCoroutineScope()
    val internalRequester = remember { FocusRequester() }
    val resolvedRequester = focusRequester ?: internalRequester

    val latestOnClick = rememberUpdatedState(onClick)
    val latestOnLongClick = rememberUpdatedState(onLongClick)
    val latestOnFocused = rememberUpdatedState(onFocused)
    val latestOnDirectionArrival = rememberUpdatedState(onDirectionArrival)
    val latestOnHitRowEnd = rememberUpdatedState(onHitRowEnd)
    val latestOnDirectionKey = rememberUpdatedState(onDirectionKey)
    val latestOnDragStart = rememberUpdatedState(onDragStart)
    val latestOnDrag = rememberUpdatedState(onDrag)
    val latestOnDragEnd = rememberUpdatedState(onDragEnd)

    var isFocused by remember { mutableStateOf(false) }
    var isHovered by remember { mutableStateOf(false) }
    var isPressed by remember { mutableStateOf(false) }
    val pointerState = remember { mutableStateOf(PointerGlowState()) }
    val coordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }

    val fallbackMotion = remember { TileMotionState() }
    val motion = motionState ?: fallbackMotion
    val fallbackWake = remember { mutableIntStateOf(0) }
    val fallbackTime = rememberFrameTimeSec {
        fallbackWake.intValue
        fallbackMotion.isBusy(lunarNowSec())
    }
    val timeSec = frameTimeSec ?: fallbackTime
    val wakeMotion: () -> Unit = {
        if (onWake != null) onWake() else fallbackWake.intValue++
    }
    val hoverDynamics = remember { HoverDynamics() }
    val hoverWake = remember { mutableIntStateOf(0) }
    val hoverTimeSec = rememberFrameTimeSec {
        hoverWake.intValue
        !hoverDynamics.isSettled
    }
    val attractRadiusPx = with(density) { 58.dp.toPx() }
    val magMaxX = with(density) { 3.2.dp.toPx() }
    val magMaxY = with(density) { 2.4.dp.toPx() }

    var keyPressJob by remember { mutableStateOf<Job?>(null) }
    var keyLongFired by remember { mutableStateOf(false) }

    val focusScale = when (focusStrength) {
        FocusStrength.SUBTLE -> 1.06f
        FocusStrength.LUNAR -> if (mediaMode) 1.08f else 1.11f
        FocusStrength.STRONG -> 1.15f
    }
    val risePerUnitPx = with(density) { 4.dp.toPx() }

    val interaction = CardInteractionState(
        isFocused = isFocused,
        isHovered = isHovered,
        isPressed = isPressed,
    )

    val drawCache = remember(shape) { CardDrawCache() }

    Column(modifier = modifier.zIndex(if (isFocused || isHovered) 10f else 0f)) {
        Box(
            modifier = Modifier
                .graphicsLayer {
                    val now = timeSec.value
                    val hoverNow = hoverTimeSec.value
                    if (homePointer != null) homePointer.versionState.intValue
                    val t = motion.transform(now, liftRisePerUnitPx = -risePerUnitPx)
                    val ps = pointerState.value
                    val w = size.width
                    val h = size.height

                    var targetHover = 0f
                    var targetNx = 0f
                    var targetNy = 0f
                    var targetMagX = 0f
                    var targetMagY = 0f
                    var targetSpotX = hoverDynamics.spotX
                    var targetSpotY = hoverDynamics.spotY

                    if (ps.isHovered) {
                        targetHover = 1f
                        targetNx = ps.nx
                        targetNy = ps.ny
                        targetSpotX = ps.localPos.x.coerceIn(0f, w)
                        targetSpotY = ps.localPos.y.coerceIn(0f, h)
                    } else if (homePointer != null && homePointer.active) {
                        val p = homePointer.rootPos
                        val coords = coordsRef[0]
                        if (p != null && coords != null && coords.isAttached && w > 0f && h > 0f) {
                            val rootPos = coords.positionInRoot()
                            val left = rootPos.x
                            val top = rootPos.y
                            val right = left + coords.size.width.toFloat()
                            val bottom = top + coords.size.height.toFloat()
                            val cx = p.x.coerceIn(left, right)
                            val cy = p.y.coerceIn(top, bottom)
                            val dist = hypot(p.x - cx, p.y - cy)
                            if (dist < attractRadiusPx) {
                                val tProx = (1f - dist / attractRadiusPx).coerceIn(0f, 1f)
                                val prox = tProx * tProx * (3f - 2f * tProx)
                                val bcx = (left + right) * 0.5f
                                val bcy = (top + bottom) * 0.5f
                                val vx = p.x - bcx
                                val vy = p.y - bcy
                                val len = hypot(vx, vy)
                                val nxNear = if (len > 0.001f) (vx / len).coerceIn(-1f, 1f) else 0f
                                val nyNear = if (len > 0.001f) (vy / len).coerceIn(-1f, 1f) else 0f
                                targetMagX = nxNear * magMaxX * prox
                                targetMagY = nyNear * magMaxY * prox
                                targetNx = nxNear * 0.48f * prox
                                targetNy = nyNear * 0.48f * prox
                                targetHover = prox * 0.52f
                                targetSpotX = cx - left
                                targetSpotY = cy - top
                            }
                        }
                    }
                    if (
                        advanceHover(
                            dyn = hoverDynamics,
                            targetHover = targetHover,
                            targetNx = targetNx,
                            targetNy = targetNy,
                            targetMagX = targetMagX,
                            targetMagY = targetMagY,
                            targetSpotX = targetSpotX,
                            targetSpotY = targetSpotY,
                            nowSec = hoverNow,
                        )
                    ) {
                        hoverWake.intValue++
                    }

                    val lift = t.lift.coerceAtLeast(0f)
                    val baseScale = 1f + (focusScale - 1f) * lift
                    scaleX = t.scaleX * baseScale
                    scaleY = t.scaleY * baseScale
                    transformOrigin = TransformOrigin.Center
                    translationX = (0.5f - t.pivotX) * (t.scaleX - 1f) * size.width * baseScale +
                        hoverDynamics.magX
                    translationY = t.risePx + (0.5f - t.pivotY) * (t.scaleY - 1f) * size.height * baseScale +
                        hoverDynamics.magY
                    rotationX = if (tiltEnabled) -hoverDynamics.smoothNy * 6.5f else 0f
                    rotationY = if (tiltEnabled) hoverDynamics.smoothNx * 8.5f else 0f
                    cameraDistance = 16f * densityScale
                    clip = false
                }
                .onGloballyPositioned { coordsRef[0] = it }
                .drawWithCache {
                    val cache = drawCache.update(shape, size, layoutDirection, this)
                    val threeDp = 3.dp.toPx()
                    val fourDp = 4.dp.toPx()
                    val spotlight = GlassImages.spotlight()
                    val shadow = GlassImages.softShadow(
                        widthPx = size.width.roundToInt(),
                        heightPx = size.height.roundToInt(),
                        cornerRadiusPx = cache.cornerPx,
                        blurRadiusPx = 14.dp.toPx(),
                    )
                    val rimStrokePx = 1.dp.toPx()
                    val hoverStrokePx = 1.1.dp.toPx()
                    onDrawWithContent {
                        val contentScope = this
                        val now = timeSec.value
                        hoverTimeSec.value
                        if (homePointer != null) homePointer.versionState.intValue
                        val t = motion.transform(now, liftRisePerUnitPx = -risePerUnitPx)
                        val hoverHere = hoverDynamics.hoverAmt.coerceIn(0f, 1f)
                        val lift = t.lift.coerceAtLeast(0f)
                        val w = size.width
                        val h = size.height

                        // Cached Gaussian soft drop-shadow, zero per-frame allocation.
                        val shadowAlpha = (0.28f + 0.24f * lift).coerceIn(0f, 0.56f)
                        val shiftY = threeDp + fourDp * lift
                        drawImage(
                            image = shadow.image,
                            dstOffset = IntOffset(-shadow.padPx, (-shadow.padPx + shiftY).roundToInt()),
                            dstSize = IntSize(
                                (w + shadow.padPx * 2f).roundToInt(),
                                (h + shadow.padPx * 2f).roundToInt(),
                            ),
                            alpha = shadowAlpha,
                            filterQuality = FilterQuality.Low,
                        )

                        // Draw the face unclipped by the card's layout-sized path: the face
                        // already clips itself to the rounded shape. Clipping it here as well
                        // can crop the scaled/lifted tile on its left/top/right edges.
                        contentScope.drawContent()

                        clipPath(cache.path) {
                            // 1. Rest top-left light + bottom-right shade.
                            cache.restLightBrush?.let { drawRect(brush = it) }
                            cache.bottomShadeBrush?.let { drawRect(brush = it) }

                            // 2. Focus lift diagonal sheen scaled by lift.
                            cache.focusSheenBrush?.let { brush ->
                                drawRect(
                                    brush = brush,
                                    alpha = (lift * (1f - 0.5f * hoverHere)).coerceIn(0f, 1f),
                                )
                            }

                            // 3. Cursor spotlight + core following the smoothed pointer position.
                            if (hoverHere > 0.002f && hoverDynamics.hasSpot && w > 0f && h > 0f) {
                                val cx = hoverDynamics.spotX.coerceIn(0f, w)
                                val cy = hoverDynamics.spotY.coerceIn(0f, h)
                                val radius = maxOf(minOf(w, h) * 0.95f, 110f)
                                val diameter = (radius * 2f).roundToInt().coerceAtLeast(1)
                                drawImage(
                                    image = spotlight,
                                    srcOffset = IntOffset.Zero,
                                    srcSize = IntSize(spotlight.width, spotlight.height),
                                    dstOffset = IntOffset(
                                        (cx - radius).roundToInt(),
                                        (cy - radius).roundToInt(),
                                    ),
                                    dstSize = IntSize(diameter, diameter),
                                    alpha = hoverHere.coerceIn(0f, 1f),
                                    filterQuality = FilterQuality.Low,
                                )
                            }

                            // Continuous crisp perimeter rim inset cleanly inside the card bounds.
                            val rimHalf = rimStrokePx * 0.5f
                            cache.rimStrokeBrush?.let { brush ->
                                drawRoundRect(
                                    brush = brush,
                                    topLeft = Offset(rimHalf, rimHalf),
                                    size = Size(
                                        (w - rimStrokePx).coerceAtLeast(0f),
                                        (h - rimStrokePx).coerceAtLeast(0f),
                                    ),
                                    cornerRadius = CornerRadius(
                                        (cache.cornerPx - rimHalf).coerceAtLeast(0f),
                                    ),
                                    style = Stroke(width = rimStrokePx),
                                )
                            }
                            if (hoverHere > 0.002f) {
                                val hoverHalf = hoverStrokePx * 0.5f
                                drawRoundRect(
                                    color = Color.White.copy(
                                        alpha = (0.18f * hoverHere).coerceIn(0f, 1f),
                                    ),
                                    topLeft = Offset(hoverHalf, hoverHalf),
                                    size = Size(
                                        (w - hoverStrokePx).coerceAtLeast(0f),
                                        (h - hoverStrokePx).coerceAtLeast(0f),
                                    ),
                                    cornerRadius = CornerRadius(
                                        (cache.cornerPx - hoverHalf).coerceAtLeast(0f),
                                    ),
                                    style = Stroke(width = hoverStrokePx),
                                )
                            }
                        }
                    }
                }
                .focusRequester(resolvedRequester)
                .then(
                    if (focusProperties != null) {
                        Modifier.focusProperties(focusProperties)
                    } else {
                        Modifier
                    },
                )
                .onFocusChanged { state ->
                    val focusedNow = state.isFocused
                    if (focusedNow != isFocused) {
                        isFocused = focusedNow
                        val now = lunarNowSec()
                        if (!focusedNow) {
                            // Focus moved elsewhere: clear any hover so the card never stays lifted/labeled.
                            isHovered = false
                            pointerState.value = PointerGlowState()
                            isPressed = false
                            motion.setFocus(false, now)
                        } else {
                            motion.setFocus(true, now)
                            val direction = travelTracker.consume()
                            if (direction != null) {
                                motion.arrived(direction.first, direction.second, now)
                                latestOnDirectionArrival.value?.invoke(direction.first, direction.second)
                            }
                            latestOnFocused.value()
                        }
                        wakeMotion()
                    }
                }
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown) {
                        val dir = keyDirection(event.key)
                        if (dir != null) {
                            if (latestOnDirectionKey.value?.invoke(dir.first, dir.second) == true) {
                                return@onPreviewKeyEvent true
                            }
                            if (latestOnHitRowEnd.value?.invoke(dir.first, dir.second) == true) {
                                motion.hitEnd(dir.first, dir.second, lunarNowSec())
                                wakeMotion()
                                return@onPreviewKeyEvent true
                            }
                            travelTracker.noteDirection(dir.first, dir.second)
                        }
                    }
                    false
                }
                .onKeyEvent { event ->
                    val activateKey = event.key == Key.Enter || event.key == Key.DirectionCenter
                    if (!activateKey) return@onKeyEvent false
                    when (event.type) {
                        KeyEventType.KeyDown -> {
                            if (event.nativeKeyEvent.repeatCount == 0) {
                                isPressed = true
                                motion.pressed(lunarNowSec())
                                wakeMotion()
                                keyLongFired = false
                                keyPressJob?.cancel()
                                if (latestOnLongClick.value != null) {
                                    keyPressJob = scope.launch {
                                        delay(LONG_PRESS_MS)
                                        if (isPressed && !keyLongFired) {
                                            keyLongFired = true
                                            isPressed = false
                                            latestOnLongClick.value?.invoke()
                                        }
                                    }
                                }
                            }
                            true
                        }

                        KeyEventType.KeyUp -> {
                            keyPressJob?.cancel()
                            keyPressJob = null
                            val wasPressed = isPressed
                            isPressed = false
                            if (!keyLongFired && wasPressed) {
                                latestOnClick.value()
                            }
                            keyLongFired = false
                            true
                        }

                        else -> false
                    }
                }
                .pointerInput(Unit) {
                    val nodeWidth = size.width.toFloat().coerceAtLeast(1f)
                    val nodeHeight = size.height.toFloat().coerceAtLeast(1f)
                    fun updatePointer(local: Offset) {
                        val nx = ((local.x / nodeWidth) * 2f - 1f).coerceIn(-1f, 1f)
                        val ny = ((local.y / nodeHeight) * 2f - 1f).coerceIn(-1f, 1f)
                        pointerState.value = PointerGlowState(
                            localPos = local,
                            nx = nx,
                            ny = ny,
                            isHovered = true,
                        )
                    }
                    fun setInactivePointer() {
                        pointerState.value = PointerGlowState()
                    }
                    coroutineScope {
                        awaitPointerEventScope {
                            var pressStart: Offset? = null
                            var longFired = false
                            var dragging = false
                            var pressJob: Job? = null
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull() ?: continue
                                val localPos = change.position
                                val coords = coordsRef[0]
                                val rootPos = if (coords != null && coords.isAttached) {
                                    coords.localToRoot(localPos)
                                } else {
                                    localPos
                                }
                                if (pointerGuard.isPointerHidden()) {
                                    if (isHovered) {
                                        isHovered = false
                                        setInactivePointer()
                                        val now = lunarNowSec()
                                        motion.setFocus(isFocused, now)
                                        wakeMotion()
                                    }
                                    if (dragging) {
                                        latestOnDragEnd.value?.invoke()
                                        dragging = false
                                    }
                                    pressJob?.cancel()
                                    pressJob = null
                                    pressStart = null
                                    isPressed = false
                                    continue
                                }
                                when (event.type) {
                                    PointerEventType.Enter -> {
                                        if (pointerGuard.shouldAcceptEnter(rootPos)) {
                                            if (coords != null && coords.isAttached) {
                                                travelTracker.noteHoverEnter(coords.boundsInRoot().center)
                                            }
                                            isHovered = true
                                            updatePointer(localPos)
                                            val now = lunarNowSec()
                                            motion.setFocus(true, now)
                                            wakeMotion()
                                            if (isFocused) {
                                                latestOnFocused.value()
                                            } else {
                                                runCatching { resolvedRequester.requestFocus() }
                                            }
                                        }
                                    }

                                    PointerEventType.Move -> {
                                        if (!isHovered) {
                                            // Recover hover after scrolling once the cursor is accepted again.
                                            if (pointerGuard.shouldAcceptEnter(rootPos)) {
                                                if (coords != null && coords.isAttached) {
                                                    travelTracker.noteHoverEnter(coords.boundsInRoot().center)
                                                }
                                                isHovered = true
                                                updatePointer(localPos)
                                                val now = lunarNowSec()
                                                motion.setFocus(true, now)
                                                wakeMotion()
                                                if (!isFocused) {
                                                    runCatching { resolvedRequester.requestFocus() }
                                                }
                                            }
                                        } else {
                                            pointerGuard.onPointerMove(rootPos)
                                            updatePointer(localPos)
                                        }
                                        val primaryDown = change.pressed ||
                                            event.buttons.isPrimaryPressed
                                        val start = pressStart
                                        if (start != null) {
                                            val drag = (localPos - start).getDistance()
                                            if (drag > DRAG_CANCEL_PX * densityScale) {
                                                pressJob?.cancel()
                                                pressJob = null
                                                pressStart = null
                                                isPressed = false
                                                if (latestOnDragStart.value != null) {
                                                    dragging = true
                                                    val grabOffset = Offset(
                                                        localPos.x - nodeWidth * 0.5f,
                                                        localPos.y - nodeHeight * 0.5f,
                                                    )
                                                    latestOnDragStart.value?.invoke(rootPos, grabOffset)
                                                }
                                            }
                                        } else if (longFired && primaryDown && !dragging && latestOnDragStart.value != null) {
                                            dragging = true
                                            val grabOffset = Offset(
                                                localPos.x - nodeWidth * 0.5f,
                                                localPos.y - nodeHeight * 0.5f,
                                            )
                                            latestOnDragStart.value?.invoke(rootPos, grabOffset)
                                        }
                                        if (dragging) {
                                            if (!primaryDown) {
                                                dragging = false
                                                longFired = false
                                                latestOnDragEnd.value?.invoke()
                                            } else {
                                                latestOnDrag.value?.invoke(rootPos)
                                            }
                                        }
                                    }

                                    PointerEventType.Exit -> {
                                        if (isHovered) {
                                            isHovered = false
                                            setInactivePointer()
                                            val now = lunarNowSec()
                                            motion.setFocus(isFocused, now)
                                            wakeMotion()
                                        }
                                        if (!dragging) {
                                            pressJob?.cancel()
                                            pressJob = null
                                            pressStart = null
                                            isPressed = false
                                        }
                                    }

                                    PointerEventType.Press -> {
                                        if (change.pressed) {
                                            isPressed = true
                                            dragging = false
                                            motion.pressed(lunarNowSec())
                                            wakeMotion()
                                            pressStart = localPos
                                            longFired = false
                                            runCatching { resolvedRequester.requestFocus() }
                                            pressJob?.cancel()
                                            if (latestOnLongClick.value != null) {
                                                pressJob = launch {
                                                    delay(LONG_PRESS_MS)
                                                    if (pressStart != null && !longFired) {
                                                        longFired = true
                                                        pressStart = null
                                                        isPressed = false
                                                        latestOnLongClick.value?.invoke()
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    PointerEventType.Release -> {
                                        val start = pressStart
                                        pressJob?.cancel()
                                        pressJob = null
                                        isPressed = false
                                        if (dragging) {
                                            dragging = false
                                            pressStart = null
                                            longFired = false
                                            latestOnDragEnd.value?.invoke()
                                        } else {
                                            if (start != null && !longFired) {
                                                val drag = (localPos - start).getDistance()
                                                if (drag <= DRAG_CANCEL_PX * densityScale) {
                                                    latestOnClick.value()
                                                }
                                            }
                                            pressStart = null
                                            longFired = false
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                .focusable(),
        ) {
            face(interaction)
        }

        if (below != null) {
            below(interaction)
        }
    }
}

const val LONG_PRESS_MS = 450L
const val DRAG_CANCEL_PX = 14f
