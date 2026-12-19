package dev.lunar.launcher.ui.glass

import android.os.SystemClock
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.lunar.launcher.model.GlassStyle
import dev.lunar.launcher.ui.theme.LunarColors
import kotlinx.coroutines.flow.first
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * Wraps the bitmaps from [BackdropBlurCache] as stable Compose [ImageBitmap]s once, so
 * glass surfaces never allocate a new wrapper on every draw frame.
 */
class BackdropSet(
    val wallpaper: ImageBitmap,
    val glass: ImageBitmap,
    val veil: ImageBitmap,
    val source: WallpaperBackdrops,
) {
    companion object {
        private val cache = WeakHashMap<WallpaperBackdrops, BackdropSet>()
        private val lock = Any()

        fun from(source: WallpaperBackdrops): BackdropSet = synchronized(lock) {
            cache.getOrPut(source) {
                BackdropSet(
                    wallpaper = source.wallpaper.asImageBitmap(),
                    glass = source.glassBackdrop.asImageBitmap(),
                    veil = source.veilBackdrop.asImageBitmap(),
                    source = source,
                )
            }
        }
    }
}

data class BackdropState(
    val backdrop: BackdropSet? = null,
    val rootSizePx: IntSize = IntSize.Zero,
    val glassStyle: GlassStyle = GlassStyle.LIQUID,
)

/**
 * Plain non-snapshot holder for the latest layout bounds. Updating it in
 * `onGloballyPositioned` never triggers recomposition or snapshot churn.
 */
class BoundsRef(var rect: Rect = Rect.Zero)

/**
 * Suppresses synthetic Enter events emitted by the cursor driver right after a wheel scroll,
 * unless the cursor genuinely moved more than a few pixels.
 */
class PointerGuard {
    var lastScrollTimeMs: Long = 0L
    var lastCursorPos: Offset = Offset.Zero
        private set
    private var lastPointerPos: Offset = Offset.Zero
    private var keyNavAnchor: Offset? = null
    private var pointerHidden: Boolean = false

    fun notifyScroll() {
        lastScrollTimeMs = SystemClock.uptimeMillis()
    }

    fun notifyScroll(cursorPos: Offset) {
        lastScrollTimeMs = SystemClock.uptimeMillis()
        lastCursorPos = cursorPos
    }

    /**
     * D-pad navigation updates focus without moving the pointer. Until the cursor actually
     * travels away from where it was left, ignore hover/enter events so a stale pointer wake
     * jitter cannot pull focus back to the last hovered tile.
     */
    fun notifyKeyNavigation() {
        keyNavAnchor = lastPointerPos
    }

    fun setPointerHidden(hidden: Boolean) {
        pointerHidden = hidden
    }

    fun isPointerHidden(): Boolean = pointerHidden

    fun onPointerMove(pos: Offset) {
        lastPointerPos = pos
        val now = SystemClock.uptimeMillis()
        if (now - lastScrollTimeMs >= SCROLL_SUPPRESS_MS || (pos - lastCursorPos).getDistance() > JITTER_PX) {
            lastCursorPos = pos
        }
    }

    fun shouldAcceptEnter(pos: Offset): Boolean {
        if (pointerHidden) return false
        val anchor = keyNavAnchor
        if (anchor != null) {
            if ((pos - anchor).getDistance() <= KEY_NAV_JITTER_PX) {
                return false
            }
            keyNavAnchor = null
        }
        val now = SystemClock.uptimeMillis()
        val inWindow = now - lastScrollTimeMs < SCROLL_SUPPRESS_MS
        return if (!inWindow || (pos - lastCursorPos).getDistance() > JITTER_PX) {
            lastCursorPos = pos
            true
        } else {
            false
        }
    }

    companion object {
        const val SCROLL_SUPPRESS_MS = 180L
        const val JITTER_PX = 4f
        const val KEY_NAV_JITTER_PX = 8f
    }
}

/**
 * Screen-level pointer holder read only in graphicsLayer / draw phases so nearby cards can
 * react magnetically to an approaching cursor without recomposing anything.
 */
@Stable
class HomePointerHolder {
    var rootPos: Offset? = null
    var active: Boolean = false
    val versionState = mutableIntStateOf(0)

    fun update(pos: Offset?, isActive: Boolean) {
        if (rootPos == pos && active == isActive) return
        rootPos = pos
        active = isActive
        versionState.intValue++
    }
}

val LocalBackdropState = compositionLocalOf { BackdropState() }
val LocalPointerGuard = compositionLocalOf { PointerGuard() }
val LocalHomePointer = staticCompositionLocalOf<HomePointerHolder?> { null }

private class GlassSurfaceCache {
    private var lastSize = Size.Unspecified
    private var lastShape: Shape? = null
    private var lastStyle: GlassStyle? = null
    private var lastDirection: LayoutDirection? = null

    var path: Path = Path()
    var isCircular = false
    var tintAlpha = 0.30f
    var sheenBrush: Brush? = null
    var bodyBrush: Brush? = null
    var rimBrush: Brush? = null
    var topLineBrush: Brush? = null
    var arcBrush: Brush? = null
    var cornerPx = 0f
    var minTopLinePx = 0f
    var shineWidthPx = 0
    var shineHeightPx = 0
    var shineBitmap: ImageBitmap? = null
    var dockClampPx = 0f
    var strokePx = 1f
    var topStrokePx = 1f
    var insetPx = 1f

    fun update(
        shape: Shape,
        style: GlassStyle,
        layoutDirection: LayoutDirection,
        size: Size,
        density: Density,
    ): GlassSurfaceCache {
        if (size == lastSize &&
            shape === lastShape &&
            style == lastStyle &&
            layoutDirection == lastDirection
        ) {
            return this
        }
        lastSize = size
        lastShape = shape
        lastStyle = style
        lastDirection = layoutDirection

        val outline = shape.createOutline(size, layoutDirection, density)
        val newPath = Path()
        when (outline) {
            is Outline.Rounded -> newPath.addRoundRect(outline.roundRect)
            is Outline.Generic -> newPath.addPath(outline.path)
            is Outline.Rectangle -> newPath.addRect(outline.rect)
        }
        path = newPath
        val minSide = size.minDimension
        val circleCorners = shape == CircleShape || when (outline) {
            is Outline.Rounded -> {
                val r = outline.roundRect
                val rx = maxOf(
                    r.topLeftCornerRadius.x,
                    r.topRightCornerRadius.x,
                    r.bottomLeftCornerRadius.x,
                    r.bottomRightCornerRadius.x,
                )
                val ry = maxOf(
                    r.topLeftCornerRadius.y,
                    r.topRightCornerRadius.y,
                    r.bottomLeftCornerRadius.y,
                    r.bottomRightCornerRadius.y,
                )
                rx >= minSide * 0.5f - 0.5f && ry >= minSide * 0.5f - 0.5f
            }
            is Outline.Rectangle -> false
            is Outline.Generic -> false
            else -> false
        }
        // Pills and capsules (wide rounded rects) are NOT circles; only true circular bounds qualify.
        isCircular = abs(size.width - size.height) <= 1f && circleCorners

        tintAlpha = when (style) {
            GlassStyle.LIQUID -> 0.30f
            GlassStyle.FROSTED -> 0.48f
            GlassStyle.MINIMAL -> 0.62f
        }
        val sheen = when (style) {
            GlassStyle.LIQUID -> 1f
            GlassStyle.FROSTED -> 0.8f
            GlassStyle.MINIMAL -> 0.55f
        }
        sheenBrush = Brush.linearGradient(
            colorStops = arrayOf(
                0f to Color.White.copy(alpha = 0.20f * sheen),
                0.28f to Color.Transparent,
                0.72f to Color.Transparent,
                1f to Color.White.copy(alpha = 0.075f * sheen),
            ),
            start = Offset(0f, 0f),
            end = Offset(size.width, size.height),
        )
        bodyBrush = Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.06f),
                Color.Transparent,
                Color.Black.copy(alpha = 0.10f),
            ),
        )
        rimBrush = Brush.linearGradient(
            colors = listOf(
                LunarColors.GlassRimBlue,
                Color.White.copy(alpha = 0.10f),
                LunarColors.GlassRimPink,
            ),
            start = Offset(0f, 0f),
            end = Offset(size.width, size.height),
        )
        cornerPx = with(density) { 18.dp.toPx() }
        minTopLinePx = with(density) { 12.dp.toPx() }
        val lineStart = cornerPx.coerceAtMost(size.width / 2f)
        val lineEnd = (size.width - cornerPx).coerceAtLeast(lineStart)
        topLineBrush = Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                Color.White.copy(alpha = 0.52f),
                Color.Transparent,
            ),
            startX = lineStart,
            endX = lineEnd,
        )
        arcBrush = Brush.horizontalGradient(
            colors = listOf(
                Color.Transparent,
                Color.White.copy(alpha = 0.46f),
                Color.Transparent,
            ),
            startX = 0f,
            endX = size.width.coerceAtLeast(1f),
        )

        shineWidthPx = with(density) { 130.dp.toPx() }.roundToInt().coerceAtLeast(1)
        shineHeightPx = with(density) { 14.dp.toPx() }.roundToInt().coerceAtLeast(1)
        shineBitmap = GlassImages.shine(shineWidthPx, shineHeightPx)
        dockClampPx = with(density) { 28.dp.toPx() }
        strokePx = with(density) { 1.dp.toPx() }
        topStrokePx = with(density) { 0.8.dp.toPx() }
        insetPx = with(density) { 0.8.dp.toPx() }
        return this
    }
}

/**
 * Screen-aligned Liquid Glass surface. Samples the pre-blurred backdrop bitmap at the exact
 * root position of this composable, then adds tint, sheen, chromatic rims and an optional
 * sliding dock shine. All paths and brushes are cached in `drawWithCache`.
 */
@Composable
fun LiquidGlassSurface(
    modifier: Modifier = Modifier,
    shape: Shape = androidx.compose.foundation.shape.RoundedCornerShape(18.dp),
    style: GlassStyle = LocalBackdropState.current.glassStyle,
    isDock: Boolean = false,
    shineProvider: (() -> Float)? = null,
    shineAlphaProvider: (() -> Float)? = null,
    rimStrength: Float = 1f,
    tintOverride: Color? = null,
    backdropRectProvider: (() -> Rect)? = null,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    contentAlignment: Alignment = Alignment.Center,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val backdropState = LocalBackdropState.current
    val boundsRef = remember { BoundsRef() }
    val drawCache = remember(shape, style) { GlassSurfaceCache() }

    Box(
        modifier = modifier
            .onGloballyPositioned { coords ->
                boundsRef.rect = coords.boundsInRoot()
            }
            .drawWithCache {
                val cache = drawCache.update(
                    shape = shape,
                    style = style,
                    layoutDirection = layoutDirection,
                    size = size,
                    density = this,
                )
                onDrawWithContent {
                    val contentScope = this
                    val bounds = backdropRectProvider?.invoke() ?: boundsRef.rect
                    val safeRim = rimStrength.coerceIn(0f, 1f)
                    clipPath(cache.path) {
                        val backdrop = backdropState.backdrop
                        val root = backdropState.rootSizePx
                        if (backdrop != null && root.width > 0 && root.height > 0 && bounds.width > 0f) {
                            val image = backdrop.glass
                            val sx = image.width.toFloat() / root.width.toFloat()
                            val sy = image.height.toFloat() / root.height.toFloat()
                            val left = (bounds.left * sx).roundToInt()
                                .coerceIn(0, (image.width - 1).coerceAtLeast(0))
                            val top = (bounds.top * sy).roundToInt()
                                .coerceIn(0, (image.height - 1).coerceAtLeast(0))
                            val right = (bounds.right * sx).roundToInt()
                                .coerceIn(left + 1, image.width)
                            val bottom = (bounds.bottom * sy).roundToInt()
                                .coerceIn(top + 1, image.height)
                            drawImage(
                                image = image,
                                srcOffset = IntOffset(left, top),
                                srcSize = IntSize(right - left, bottom - top),
                                dstOffset = IntOffset.Zero,
                                dstSize = IntSize(
                                    size.width.roundToInt().coerceAtLeast(1),
                                    size.height.roundToInt().coerceAtLeast(1),
                                ),
                                filterQuality = FilterQuality.Low,
                            )
                        } else {
                            drawRect(color = Color(0xFF121A2E))
                        }

                        drawRect(color = Color.Black.copy(alpha = cache.tintAlpha))
                        if (tintOverride != null) {
                            drawRect(color = tintOverride.copy(alpha = tintOverride.alpha.coerceIn(0f, 1f)))
                        }
                        if (style == GlassStyle.FROSTED) {
                            drawRect(color = Color.White.copy(alpha = 0.055f))
                        }
                        cache.sheenBrush?.let { drawRect(brush = it) }
                        cache.bodyBrush?.let { drawRect(brush = it) }

                        // Lunar SHINE_FRAGMENT dock lip — providers are read only here.
                        if (isDock && shineProvider != null && size.width > 0f) {
                            val alpha = (shineAlphaProvider?.invoke() ?: 1f).coerceIn(0f, 1f)
                            val shineBitmap = cache.shineBitmap
                            if (alpha > 0.002f && shineBitmap != null) {
                                val fraction = shineProvider().coerceIn(0f, 1f)
                                val boxW = cache.shineWidthPx.toFloat()
                                val maxLeft = (size.width - cache.dockClampPx - boxW)
                                    .coerceAtLeast(cache.dockClampPx)
                                val left = (fraction * size.width - boxW * 0.5f)
                                    .coerceIn(cache.dockClampPx, maxLeft)
                                drawImage(
                                    image = shineBitmap,
                                    srcOffset = IntOffset.Zero,
                                    srcSize = IntSize(shineBitmap.width, shineBitmap.height),
                                    dstOffset = IntOffset(left.roundToInt(), 0),
                                    dstSize = IntSize(cache.shineWidthPx, cache.shineHeightPx),
                                    alpha = alpha,
                                    filterQuality = FilterQuality.Low,
                                )
                            }
                        }
                    }

                    // Do not clip content to the glass shape: focused/held tiles scale
                    // slightly past their slot and must not be cropped by the dock surface.
                    contentScope.drawContent()

                    clipPath(cache.path) {
                        cache.rimBrush?.let { rim ->
                            drawPath(
                                path = cache.path,
                                brush = rim,
                                alpha = safeRim,
                                style = Stroke(width = cache.strokePx),
                            )
                        }
                        val corner = cache.cornerPx.coerceAtMost(size.width / 2f)
                        val lineStart = corner
                        val lineEnd = (size.width - corner).coerceAtLeast(lineStart)
                        if (!cache.isCircular && lineEnd - lineStart >= cache.minTopLinePx && cache.topLineBrush != null) {
                            drawLine(
                                brush = cache.topLineBrush!!,
                                start = Offset(lineStart, cache.insetPx),
                                end = Offset(lineEnd, cache.insetPx),
                                strokeWidth = cache.topStrokePx,
                                cap = StrokeCap.Round,
                                alpha = safeRim,
                            )
                        } else {
                            // Smooth top arc gradient for circular or small pills: never a 12 o'clock dot.
                            val inset = cache.insetPx
                            val arcSize = Size(
                                (size.width - inset * 2f).coerceAtLeast(1f),
                                (size.height - inset * 2f).coerceAtLeast(1f),
                            )
                            drawArc(
                                brush = cache.arcBrush ?: Brush.horizontalGradient(
                                    listOf(Color.Transparent, Color.White, Color.Transparent),
                                ),
                                startAngle = 200f,
                                sweepAngle = 140f,
                                useCenter = false,
                                topLeft = Offset(inset, inset),
                                size = arcSize,
                                alpha = safeRim,
                                style = Stroke(width = cache.topStrokePx, cap = StrokeCap.Round),
                            )
                        }
                    }
                }
            },
        contentAlignment = contentAlignment,
    ) {
        Box(modifier = Modifier.padding(contentPadding), contentAlignment = contentAlignment) {
            content()
        }
    }
}

/** Convenience helper for rounded-rect glass surfaces. */
fun glassShape(radius: Dp = 18.dp): Shape =
    androidx.compose.foundation.shape.RoundedCornerShape(radius)

/**
 * Smooth mouse-wheel scroll for smooth TV magic-remote wheels. Accumulates wheel deltas and
 * drains them over frames with exponential ease-out via raw deltas, avoiding janky per-notch
 * jumps. Uses the Initial pointer pass so ancestor scrollables get first priority.
 */
@Composable
fun Modifier.lunarWheelScroll(
    state: ScrollableState,
    orientation: Orientation,
    pointerGuard: PointerGuard,
    consumeOnlyIfCanScroll: Boolean = false,
    stepDp: Dp = 84.dp,
): Modifier {
    val pendingPx = remember(state) { FloatArray(1) }
    val wake = remember(state) { mutableIntStateOf(0) }
    val coordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }

    LaunchedEffect(state) {
        while (true) {
            if (abs(pendingPx[0]) < 0.5f) {
                pendingPx[0] = 0f
                val seenWake = wake.intValue
                snapshotFlow { wake.intValue }.first { it != seenWake }
            }
            var lastFrameNanos = 0L
            while (abs(pendingPx[0]) >= 0.5f) {
                withFrameNanos { frameNanos ->
                    if (lastFrameNanos == 0L) {
                        lastFrameNanos = frameNanos - 16_666_666L
                    }
                    val dt = ((frameNanos - lastFrameNanos) / 1_000_000_000.0)
                        .toFloat()
                        .coerceIn(0.001f, 0.05f)
                    lastFrameNanos = frameNanos
                    val factor = (1f - exp(-dt * 18f)).coerceIn(0.15f, 1f)
                    val pending = pendingPx[0]
                    if (abs(pending) < 0.5f) return@withFrameNanos
                    val step = pending * factor
                    val consumed = state.dispatchRawDelta(step)
                    pendingPx[0] -= consumed
                    if (abs(consumed) < 0.01f) pendingPx[0] = 0f
                }
            }
        }
    }

    return this
        .onGloballyPositioned { coordsRef[0] = it }
        .pointerInput(state, orientation, consumeOnlyIfCanScroll) {
            val stepPx = stepDp.toPx()
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type != PointerEventType.Scroll) continue
                    if (event.changes.all { it.isConsumed }) continue
                    val change = event.changes.firstOrNull { !it.isConsumed } ?: continue
                    var deltaX = 0f
                    var deltaY = 0f
                    for (c in event.changes) {
                        if (c.isConsumed) continue
                        deltaX += c.scrollDelta.x
                        deltaY += c.scrollDelta.y
                    }
                    val delta = if (orientation == Orientation.Vertical) {
                        deltaY
                    } else if (abs(deltaX) > 0.01f) {
                        deltaX
                    } else {
                        deltaY
                    }
                    if (abs(delta) <= 0.0001f) continue
                    if (consumeOnlyIfCanScroll) {
                        val canScroll = if (delta > 0f) {
                            state.canScrollForward
                        } else {
                            state.canScrollBackward
                        }
                        if (!canScroll) continue
                    }
                    val coords = coordsRef[0]
                    val rootPos = if (coords != null && coords.isAttached) {
                        coords.localToRoot(change.position)
                    } else {
                        change.position
                    }
                    pointerGuard.notifyScroll(rootPos)
                    for (c in event.changes) {
                        c.consume()
                    }
                    pendingPx[0] += delta * stepPx
                    wake.intValue++
                }
            }
        }
}
