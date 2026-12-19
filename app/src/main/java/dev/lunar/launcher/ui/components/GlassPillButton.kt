package dev.lunar.launcher.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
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
 * Reusable glass circular/pill button with hover lift, press squash, pointer-tracked
 * inner spotlight/rim, and mouse + D-pad interaction.
 */
@Composable
fun GlassPillButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    label: String? = null,
    contentDescription: String? = null,
    enabled: Boolean = true,
    focusRequester: FocusRequester? = null,
    size: Dp = 44.dp,
    fillWidth: Boolean = false,
) {
    val pointerGuard = LocalPointerGuard.current
    val density = LocalDensity.current
    val densityScale = density.density
    val focusManager = LocalFocusManager.current
    val internalRequester = remember { FocusRequester() }
    val requester = focusRequester ?: internalRequester

    val latestOnClick = rememberUpdatedState(onClick)
    val latestRequester = rememberUpdatedState(requester)

    var isFocused by remember { mutableStateOf(false) }
    var isHovered by remember { mutableStateOf(false) }
    var isPressed by remember { mutableStateOf(false) }
    val coordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val pointerState = remember { PointerGlowHolder() }
    val pointerAcquiredFocus = remember { BooleanArray(1) }

    LaunchedEffect(enabled) {
        if (!enabled) {
            isPressed = false
            isFocused = false
            isHovered = false
            pointerState.clear()
            pointerAcquiredFocus[0] = false
        }
    }

    val active = enabled && (isFocused || isHovered)
    val scale by animateFloatAsState(
        targetValue = when {
            !enabled -> 1f
            isPressed -> 0.93f
            active -> 1.07f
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

    val shape: Shape = CircleShape
    val surfaceSizeModifier = if (fillWidth) {
        Modifier.height(size).fillMaxWidth()
    } else {
        Modifier.size(size)
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassSurface(
            modifier = Modifier
                .then(surfaceSizeModifier)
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
                        pointerState.version.intValue
                        drawContent()
                        if (enabled && active) {
                            val w = this.size.width
                            val h = this.size.height
                            if (w > 0f && h > 0f) {
                                val hasPointer = pointerState.active
                                val cx = (if (hasPointer) pointerState.posX else w * 0.32f).coerceIn(0f, w)
                                val cy = (if (hasPointer) pointerState.posY else h * 0.20f).coerceIn(0f, h)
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
                        pointerAcquiredFocus[0] = false
                        if (isHovered) isHovered = false
                        if (isPressed) isPressed = false
                        if (pointerState.active) pointerState.clear()
                    }
                    if (focusedNow != isFocused) {
                        isFocused = focusedNow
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
                    awaitPointerEventScope {
                        fun updatePointer(local: Offset) {
                            pointerState.moveTo(local.x, local.y)
                        }
                        fun enterHover(local: Offset) {
                            isHovered = true
                            updatePointer(local)
                            if (!isFocused) {
                                pointerAcquiredFocus[0] = true
                                runCatching { latestRequester.value.requestFocus() }
                            }
                        }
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
                                if (pointerState.active) pointerState.clear()
                                downPos = null
                                isPressed = false
                                if (pointerAcquiredFocus[0]) {
                                    pointerAcquiredFocus[0] = false
                                    focusManager.clearFocus(force = false)
                                }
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
                                    pointerState.clear()
                                    downPos = null
                                    isPressed = false
                                    if (pointerAcquiredFocus[0]) {
                                        pointerAcquiredFocus[0] = false
                                        focusManager.clearFocus(force = false)
                                    }
                                }

                                PointerEventType.Press -> {
                                    if (change.pressed) {
                                        isPressed = true
                                        downPos = localPos
                                        if (!isFocused) {
                                            pointerAcquiredFocus[0] = true
                                            runCatching { latestRequester.value.requestFocus() }
                                        }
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
            rimStrength = if (active) 1.75f else 1f,
        ) {
            if (enabled && active) {
                // Cursor-following cool spotlight inside the clipped capsule, behind content.
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .drawWithCache {
                            val coolSpotlight = GlassImages.coolSpotlight()
                            onDrawWithContent {
                                pointerState.version.intValue
                                val w = this.size.width
                                val h = this.size.height
                                if (w > 0f && h > 0f) {
                                    val hasPointer = pointerState.active
                                    val cx = if (hasPointer) pointerState.posX else w * 0.32f
                                    val cy = if (hasPointer) pointerState.posY else h * 0.20f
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
            if (icon != null || label != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(
                        if (icon != null && label != null) 6.dp else 0.dp,
                        Alignment.CenterHorizontally,
                    ),
                    modifier = Modifier.padding(horizontal = if (label != null) 10.dp else 0.dp),
                ) {
                    if (icon != null) {
                        Icon(
                            imageVector = icon,
                            contentDescription = contentDescription ?: label,
                            tint = LunarColors.InkPrimary,
                            modifier = Modifier.size(
                                if (label != null) 16.dp else (size * 0.46f).coerceAtLeast(10.dp),
                            ),
                        )
                    }
                    if (label != null) {
                        Text(
                            text = label,
                            color = LunarColors.InkPrimary,
                            style = TextStyle(
                                fontFamily = LunarFontFamily,
                                fontWeight = FontWeight.Medium,
                                fontSize = 12.sp,
                                lineHeight = 14.sp,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
