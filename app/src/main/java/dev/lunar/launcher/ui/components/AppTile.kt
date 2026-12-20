package dev.lunar.launcher.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lunar.launcher.model.AppEntry
import dev.lunar.launcher.model.CardAspect
import dev.lunar.launcher.model.CardSize
import dev.lunar.launcher.model.RowConfig
import dev.lunar.launcher.ui.motion.TileMotionState
import dev.lunar.launcher.ui.motion.lunarNowSec
import dev.lunar.launcher.ui.motion.rememberFrameTimeSec
import dev.lunar.launcher.ui.theme.LunarColors
import dev.lunar.launcher.ui.theme.LunarFontFamily

private val TileLabelStyle = TextStyle(
    fontFamily = LunarFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 11.5.sp,
    lineHeight = 14.sp,
    letterSpacing = 0.1.sp,
)

private val DefaultTileShape = RoundedCornerShape(17.dp)

private val BannerShadeBrush = Brush.verticalGradient(
    colors = listOf(
        Color.Transparent,
        Color.Black.copy(alpha = 0.16f),
    ),
)

private val PlaceholderOverlayBrush = Brush.verticalGradient(
    colors = listOf(
        Color.White.copy(alpha = 0.14f),
        Color.Transparent,
        Color.Black.copy(alpha = 0.26f),
    ),
)

@Composable
fun AppTile(
    app: AppEntry,
    rowConfig: RowConfig,
    alwaysShowLabels: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    focusScale: Float = 1.11f,
    onFocused: () -> Unit = {},
    focusRequester: FocusRequester? = null,
    overlayLabelInBottomMargin: Boolean = false,
    isHeld: Boolean = false,
    onDragStart: ((rootPos: Offset, grabOffset: Offset) -> Unit)? = null,
    onDragMove: ((Offset) -> Unit)? = null,
    onDragEnd: (() -> Unit)? = null,
    motionState: TileMotionState? = null,
    frameTimeSec: State<Double>? = null,
    onMotionWake: (() -> Unit)? = null,
    tileWidthOverride: Dp? = null,
    focusProperties: (FocusProperties.() -> Unit)? = null,
) {
    val radius = 17.dp
    val sizeFactor = when (rowConfig.cardSize) {
        CardSize.COMPACT -> 106f / 126f
        CardSize.MEDIUM -> 1f
        CardSize.LARGE -> 148f / 126f
    }
    val baseWidth = tileWidthOverride?.value ?: (126f * sizeFactor)
    val resolvedAspect = if (rowConfig.cardAspect == CardAspect.AUTO) {
        CardAspect.LUNAR_5_3
    } else {
        rowConfig.cardAspect
    }
    val tileWidth: Dp = tileWidthOverride ?: baseWidth.dp
    val tileHeight: Dp = if (tileWidthOverride != null) {
        (baseWidth / resolvedAspect.ratio).dp
    } else if (resolvedAspect == CardAspect.LUNAR_5_3) {
        when (rowConfig.cardSize) {
            CardSize.COMPACT -> 64.dp
            CardSize.MEDIUM -> 76.dp
            CardSize.LARGE -> 88.dp
        }
    } else {
        (baseWidth / resolvedAspect.ratio).dp
    }

    // Artwork is decoded once on Dispatchers.IO inside AppRepository.
    val bannerImage = app.bannerBitmap
    val iconImage = app.iconBitmap

    val cardShape = if (radius == 17.dp) DefaultTileShape else remember(radius) { RoundedCornerShape(radius) }
    val backgroundBrush = remember(app.accentColor) {
        Brush.linearGradient(
            colors = listOf(
                lerp(Color(app.accentColor), Color.White, 0.18f),
                lerp(Color(app.accentColor), Color.Black, 0.58f),
            ),
        )
    }
    val bannerShadeBrush = BannerShadeBrush
    val placeholderOverlayBrush = PlaceholderOverlayBrush

    val latestOnMotionWake = rememberUpdatedState(onMotionWake)
    val motion: TileMotionState
    val timeSec: State<Double>
    val wakeMotion: () -> Unit
    if (motionState != null && frameTimeSec != null) {
        motion = motionState
        timeSec = frameTimeSec
        wakeMotion = { latestOnMotionWake.value?.invoke() }
    } else {
        val fallbackMotion = remember { motionState ?: TileMotionState() }
        val fallbackWake = remember { mutableIntStateOf(0) }
        val fallbackTime = rememberFrameTimeSec {
            fallbackWake.intValue
            fallbackMotion.isBusy(lunarNowSec())
        }
        motion = motionState ?: fallbackMotion
        timeSec = frameTimeSec ?: fallbackTime
        wakeMotion = {
            val callback = latestOnMotionWake.value
            if (callback != null) callback() else fallbackWake.intValue++
        }
    }

    Box(
        modifier = modifier,
        contentAlignment = Alignment.Center,
    ) {
        LunarInteractiveCard(
            onClick = onClick,
            modifier = Modifier,
            shape = cardShape,
            mediaMode = false,
            focusScale = focusScale,
            tiltEnabled = true,
            onLongClick = onLongClick,
            onFocused = onFocused,
            onDragStart = onDragStart,
            onDrag = onDragMove,
            onDragEnd = onDragEnd,
            focusRequester = focusRequester,
            focusProperties = focusProperties,
            motionState = motion,
            frameTimeSec = timeSec,
            onWake = wakeMotion,
            face = {
                Box(
                    modifier = Modifier
                        .size(tileWidth, tileHeight)
                        // Clip in the draw phase instead of a layout clip layer so the
                        // scaled/lifted tile is never cropped to its unscaled slot bounds.
                        .drawWithCache {
                            val outline = cardShape.createOutline(size, layoutDirection, this)
                            val clip = Path().apply {
                                when (outline) {
                                    is Outline.Rounded -> addRoundRect(outline.roundRect)
                                    is Outline.Generic -> addPath(outline.path)
                                    is Outline.Rectangle -> addRect(outline.rect)
                                }
                            }
                            onDrawWithContent {
                                clipPath(clip) { this@onDrawWithContent.drawContent() }
                            }
                        }
                        .background(backgroundBrush),
                ) {
                    if (bannerImage != null) {
                        Image(
                            bitmap = bannerImage,
                            contentDescription = app.label,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(bannerShadeBrush),
                        )
                    } else {
                        // Glossy highlight
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(placeholderOverlayBrush),
                        )
                        if (iconImage != null) {
                            Image(
                                bitmap = iconImage,
                                contentDescription = app.label,
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(46.dp)
                                    .align(Alignment.Center),
                            )
                        } else {
                            Text(
                                text = app.label.take(1).uppercase(),
                                color = LunarColors.InkPrimary,
                                fontFamily = LunarFontFamily,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 26.sp,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.align(Alignment.Center),
                            )
                        }
                    }
                }
            },
            below = if (overlayLabelInBottomMargin) {
                null
            } else {
                { _ ->
                    TileLabel(
                        label = app.label,
                        style = TileLabelStyle,
                        width = tileWidth,
                        alwaysShowLabels = alwaysShowLabels,
                        motion = motion,
                        timeSec = timeSec,
                    )
                }
            },
        )
        if (overlayLabelInBottomMargin) {
            TileLabel(
                label = app.label,
                style = TileLabelStyle,
                width = tileWidth,
                alwaysShowLabels = alwaysShowLabels,
                motion = motion,
                timeSec = timeSec,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = 16.dp),
            )
        }
    }
}

@Composable
private fun TileLabel(
    label: String,
    style: TextStyle,
    width: Dp,
    alwaysShowLabels: Boolean,
    motion: TileMotionState,
    timeSec: State<Double>,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .width(width)
            .height(16.dp)
            .padding(top = 2.dp),
        contentAlignment = Alignment.TopCenter,
    ) {
        Text(
            text = label,
            style = style,
            color = LunarColors.InkPrimary,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .width(width)
                .graphicsLayer {
                    val lift = motion.lift.value(timeSec.value).coerceIn(0f, 1f)
                    alpha = if (alwaysShowLabels) 1f else lift
                    translationY = if (alwaysShowLabels) 0f else (1f - lift) * 2.dp.toPx()
                },
        )
    }
}
