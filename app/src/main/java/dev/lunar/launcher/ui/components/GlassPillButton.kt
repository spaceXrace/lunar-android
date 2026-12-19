package dev.lunar.launcher.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lunar.launcher.ui.glass.GlassImages
import dev.lunar.launcher.ui.glass.LiquidGlassSurface
import dev.lunar.launcher.ui.glass.LocalPointerGuard
import dev.lunar.launcher.ui.theme.LunarColors
import dev.lunar.launcher.ui.theme.LunarFontFamily
import kotlin.math.roundToInt

/**
 * Reusable glass pill / circular button with hover-lift, focus highlight, optional hover label,
 * and full mouse + D-pad interaction.
 */
@Composable
fun GlassPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    shape: Shape = CircleShape,
    size: Dp? = null,
    height: Dp = 36.dp,
    fillWidth: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    contentAlignment: Alignment = Alignment.Center,
    hoverLabel: String? = null,
    selected: Boolean = false,
    enabled: Boolean = true,
    hoverScale: Float = 1.07f,
    focusRequester: FocusRequester? = null,
    onFocused: () -> Unit = {},
    content: @Composable BoxScope.() -> Unit,
) {
    val pointerGuard = LocalPointerGuard.current
    val density = LocalDensity.current
    val densityScale = density.density
    val layoutDirection = LocalLayoutDirection.current
    val padLeftPx = with(density) { contentPadding.calculateLeftPadding(layoutDirection).toPx() }
    val padTopPx = with(density) { contentPadding.calculateTopPadding().toPx() }
    val internalRequester = remember { FocusRequester() }
    val requester = focusRequester ?: internalRequester

    val latestOnClick = rememberUpdatedState(onClick)
    val latestOnFocused = rememberUpdatedState(onFocused)

    var isFocused by remember { mutableStateOf(false) }
    var isHovered by remember { mutableStateOf(false) }
    var isPressed by remember { mutableStateOf(false) }
    val coordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val pointerState = remember { mutableStateOf(PointerGlowState()) }

    val active = enabled && (isFocused || isHovered)
    val scale by animateFloatAsState(
        targetValue = when {
            !enabled -> 1f
            isPressed -> 0.93f
            active -> hoverScale
            else -> 1f
        },
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 400f),
        label = "pillScale",
    )
    val liftDp by animateDpAsState(
        targetValue = if (active) (-1.5).dp else 0.dp,
        animationSpec = spring(dampingRatio = 0.68f, stiffness = 400f),
        label = "pillLift",
    )
    val labelAlpha by animateFloatAsState(
        targetValue = if (active && hoverLabel != null) 1f else 0f,
        animationSpec = tween(durationMillis = 140),
        label = "pillLabelAlpha",
    )

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassSurface(
            modifier = Modifier
                .then(
                    if (size != null) Modifier.size(size) else Modifier.height(height),
                )
                .then(if (fillWidth) Modifier.fillMaxWidth() else Modifier)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                    translationY = liftDp.toPx()
                    alpha = if (enabled) 1f else 0.42f
                    shadowElevation = if (active) 10.dp.toPx() else 0f
                    this.shape = shape
                    clip = false
                }
                .drawWithCache {
                    val path = Path()
                    when (val outline = shape.createOutline(this.size, layoutDirection, this)) {
                        is Outline.Rounded -> path.addRoundRect(outline.roundRect)
                        is Outline.Generic -> path.addPath(outline.path)
                        is Outline.Rectangle -> path.addRect(outline.rect)
                    }
                    val strokePx = 1.2.dp.toPx()
                    val rimRadius = maxOf(this.size.width * 0.52f, this.size.height * 1.5f).coerceAtLeast(1f)
                    val rimShader = android.graphics.RadialGradient(
                        0f,
                        0f,
                        rimRadius,
                        intArrayOf(
                            android.graphics.Color.argb(255, 255, 255, 255),
                            android.graphics.Color.argb(155, 208, 236, 255),
                            android.graphics.Color.argb(44, 208, 236, 255),
                            android.graphics.Color.argb(0, 208, 236, 255),
                        ),
                        floatArrayOf(0f, 0.32f, 0.70f, 1f),
                        android.graphics.Shader.TileMode.CLAMP,
                    )
                    val rimMatrix = android.graphics.Matrix()
                    val rimPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                        style = android.graphics.Paint.Style.STROKE
                        strokeWidth = strokePx
                        strokeCap = android.graphics.Paint.Cap.ROUND
                        strokeJoin = android.graphics.Paint.Join.ROUND
                        isDither = true
                    }
                    val androidPath = path.asAndroidPath()
                    onDrawWithContent {
                        drawContent()
                        if (enabled && active) {
                            val ps = pointerState.value
                            val w = this.size.width
                            val h = this.size.height
                            if (w > 0f && h > 0f) {
                                val hasPointer = ps.isHovered
                                val cx = (if (hasPointer) ps.localPos.x else w * 0.32f).coerceIn(0f, w)
                                val cy = (if (hasPointer) ps.localPos.y else h * 0.20f).coerceIn(0f, h)
                                val strength = (if (hasPointer) 0.84f else 0.48f).coerceIn(0f, 1f)
                                rimMatrix.setTranslate(cx, cy)
                                rimShader.setLocalMatrix(rimMatrix)
                                rimPaint.alpha = (255f * strength).roundToInt().coerceIn(0, 255)
                                drawIntoCanvas { canvas ->
                                    canvas.nativeCanvas.drawPath(androidPath, rimPaint)
                                }
                            }
                        }
                    }
                }
                .onGloballyPositioned { coordsRef[0] = it }
                .focusRequester(requester)
                .onFocusChanged { state ->
                    val focusedNow = state.isFocused
                    if (!focusedNow) {
                        if (isHovered) isHovered = false
                        if (pointerState.value.isHovered) pointerState.value = PointerGlowState()
                    }
                    if (focusedNow != isFocused) {
                        isFocused = focusedNow
                        if (focusedNow && enabled) latestOnFocused.value()
                    }
                }
                .onKeyEvent { event ->
                    if (!enabled) return@onKeyEvent false
                    val activateKey = event.key == Key.Enter || event.key == Key.DirectionCenter
                    if (!activateKey) return@onKeyEvent false
                    when (event.type) {
                        KeyEventType.KeyDown -> {
                            if (event.nativeKeyEvent.repeatCount == 0) {
                                isPressed = true
                            }
                            true
                        }

                        KeyEventType.KeyUp -> {
                            val wasPressed = isPressed
                            isPressed = false
                            if (wasPressed) latestOnClick.value()
                            true
                        }

                        else -> false
                    }
                }
                .pointerInput(enabled) {
                    if (!enabled) return@pointerInput
                    val nodeWidth = this.size.width.toFloat().coerceAtLeast(1f)
                    val nodeHeight = this.size.height.toFloat().coerceAtLeast(1f)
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
                    fun enterHover(local: Offset) {
                        isHovered = true
                        updatePointer(local)
                        if (isFocused) {
                            latestOnFocused.value()
                        } else {
                            runCatching { requester.requestFocus() }
                        }
                    }
                    awaitPointerEventScope {
                        var downPos: Offset? = null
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
                                if (isHovered) isHovered = false
                                if (pointerState.value.isHovered) pointerState.value = PointerGlowState()
                                downPos = null
                                isPressed = false
                                continue
                            }
                            when (event.type) {
                                PointerEventType.Enter -> {
                                    if (pointerGuard.shouldAcceptEnter(rootPos)) {
                                        enterHover(localPos)
                                    }
                                }

                                PointerEventType.Move -> {
                                    pointerGuard.onPointerMove(rootPos)
                                    if (!isHovered) {
                                        if (pointerGuard.shouldAcceptEnter(rootPos)) {
                                            enterHover(localPos)
                                        }
                                    } else {
                                        updatePointer(localPos)
                                    }
                                    val start = downPos
                                    if (start != null && (localPos - start).getDistance() > 12f * densityScale) {
                                        downPos = null
                                        isPressed = false
                                    }
                                }

                                PointerEventType.Exit -> {
                                    isHovered = false
                                    pointerState.value = PointerGlowState()
                                    downPos = null
                                    isPressed = false
                                }

                                PointerEventType.Press -> {
                                    if (change.pressed) {
                                        isPressed = true
                                        downPos = localPos
                                        runCatching { requester.requestFocus() }
                                    }
                                }

                                PointerEventType.Release -> {
                                    val start = downPos
                                    downPos = null
                                    isPressed = false
                                    if (start != null && (localPos - start).getDistance() <= 12f * densityScale) {
                                        latestOnClick.value()
                                    }
                                }
                            }
                        }
                    }
                }
                .focusable(enabled = enabled),
            shape = shape,
            isDock = false,
            rimStrength = if (selected || active) 1.75f else 1f,
            tintOverride = if (selected) LunarColors.AccentCyan.copy(alpha = 0.14f) else null,
            contentPadding = contentPadding,
            contentAlignment = contentAlignment,
        ) {
            if (enabled && active) {
                // Cursor-following cool spotlight inside the clipped capsule, behind content.
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .drawWithCache {
                            val coolSpotlight = GlassImages.coolSpotlight()
                            onDrawWithContent {
                                val ps = pointerState.value
                                val w = this.size.width
                                val h = this.size.height
                                if (w > 0f && h > 0f) {
                                    val hasPointer = ps.isHovered
                                    val cx = if (hasPointer) ps.localPos.x - padLeftPx else w * 0.32f
                                    val cy = if (hasPointer) ps.localPos.y - padTopPx else h * 0.20f
                                    val strength = (if (hasPointer) 0.84f else 0.48f).coerceIn(0f, 1f)
                                    val radius = maxOf(w * 0.56f, h * 1.55f).coerceAtLeast(1f)
                                    val diameter = (radius * 2f).roundToInt().coerceAtLeast(1)
                                    drawImage(
                                        image = coolSpotlight,
                                        srcOffset = IntOffset.Zero,
                                        srcSize = IntSize(coolSpotlight.width, coolSpotlight.height),
                                        dstOffset = IntOffset(
                                            (cx - radius).roundToInt(),
                                            (cy - radius).roundToInt(),
                                        ),
                                        dstSize = IntSize(diameter, diameter),
                                        alpha = strength.coerceIn(0f, 1f),
                                        filterQuality = FilterQuality.Low,
                                    )
                                }
                            }
                        },
                )
            }
            content()
        }

        if (hoverLabel != null) {
            val gapPx = with(density) { 6.dp.roundToPx() }
            val maxLabelWidthPx = with(density) { 220.dp.roundToPx() }
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .layout { measurable, _ ->
                        val placeable = measurable.measure(
                            Constraints(maxWidth = maxLabelWidthPx),
                        )
                        layout(0, 0) {
                            placeable.place(
                                x = -placeable.width / 2,
                                y = gapPx,
                            )
                        }
                    }
                    .graphicsLayer {
                        alpha = labelAlpha
                        translationY = (1f - labelAlpha) * 4f
                    }
                    .clip(RoundedCornerShape(9.dp))
                    .background(Color(0xD90A0F1E))
                    .border(
                        width = 0.7.dp,
                        color = Color.White.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(9.dp),
                    )
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = hoverLabel,
                    color = LunarColors.InkPrimary,
                    style = TextStyle(
                        fontFamily = LunarFontFamily,
                        fontWeight = FontWeight.Medium,
                        fontSize = 10.5.sp,
                        lineHeight = 13.sp,
                    ),
                    maxLines = 1,
                )
            }
        }
    }
}
