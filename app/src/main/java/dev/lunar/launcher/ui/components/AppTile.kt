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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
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
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lunar.launcher.model.AppEntry
import dev.lunar.launcher.model.CardAspect
import dev.lunar.launcher.model.CardSize
import dev.lunar.launcher.model.FocusStrength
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

@Composable
fun AppTile(
    app: AppEntry,
    config: RowConfig,
    alwaysShowLabels: Boolean,
    focusStrength: FocusStrength,
    tiltEnabled: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    onFocused: () -> Unit = {},
    onDragStart: ((rootPos: androidx.compose.ui.geometry.Offset, grabOffset: androidx.compose.ui.geometry.Offset) -> Unit)? = null,
    onDrag: ((androidx.compose.ui.geometry.Offset) -> Unit)? = null,
    onDragEnd: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    tileWidthOverride: Dp? = null,
    showLabelUnderTile: Boolean = true,
    overlayLabelInBottomMargin: Boolean = false,
    labelFontSize: TextUnit = 11.5.sp,
    onDirectionArrival: ((horizontal: Boolean, toward: Int) -> Unit)? = null,
    onDirectionKey: ((horizontal: Boolean, toward: Int) -> Boolean)? = null,
    onHitRowEnd: ((horizontal: Boolean, toward: Int) -> Boolean)? = null,
    focusRequester: FocusRequester? = null,
    focusProperties: (FocusProperties.() -> Unit)? = null,
) {
    val radius = 17.dp
    val sizeFactor = when (config.cardSize) {
        CardSize.COMPACT -> 106f / 126f
        CardSize.MEDIUM -> 1f
        CardSize.LARGE -> 148f / 126f
    }
    val baseWidth = tileWidthOverride?.value ?: (126f * sizeFactor)
    val resolvedAspect = if (config.cardAspect == CardAspect.AUTO) {
        CardAspect.LUNAR_5_3
    } else {
        config.cardAspect
    }
    val tileWidth: Dp = baseWidth.dp
    val tileHeight: Dp = if (tileWidthOverride != null) {
        (baseWidth / resolvedAspect.ratio).dp
    } else if (resolvedAspect == CardAspect.LUNAR_5_3) {
        when (config.cardSize) {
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

    val cardShape = remember(radius) { RoundedCornerShape(radius) }
    val backgroundBrush = remember(app.accentColor) {
        Brush.linearGradient(
            colors = listOf(
                lerp(Color(app.accentColor), Color.White, 0.18f),
                lerp(Color(app.accentColor), Color.Black, 0.58f),
            ),
        )
    }
    val bannerShadeBrush = remember {
        Brush.verticalGradient(
            colors = listOf(
                Color.Transparent,
                Color.Black.copy(alpha = 0.16f),
            ),
        )
    }
    val placeholderOverlayBrush = remember {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.14f),
                Color.Transparent,
                Color.Black.copy(alpha = 0.26f),
            ),
        )
    }
    val labelStyle = remember(labelFontSize) {
        TileLabelStyle.copy(
            fontSize = labelFontSize,
            lineHeight = (labelFontSize.value * 1.15f).sp,
        )
    }

    val motion = remember { TileMotionState() }
    val wake = remember { mutableIntStateOf(0) }
    val timeSec = rememberFrameTimeSec {
        wake.intValue
        motion.isBusy(lunarNowSec())
    }

    val cardContent: @Composable (Modifier) -> Unit = { cardMod ->
        LunarInteractiveCard(
            onClick = onClick,
            modifier = cardMod,
            shape = cardShape,
            focusStrength = focusStrength,
            mediaMode = false,
            tiltEnabled = tiltEnabled,
            onLongClick = onLongClick,
            onFocused = onFocused,
            onDirectionArrival = onDirectionArrival,
            onDirectionKey = onDirectionKey,
            onHitRowEnd = onHitRowEnd,
            onDragStart = onDragStart,
            onDrag = onDrag,
            onDragEnd = onDragEnd,
            focusRequester = focusRequester,
            focusProperties = focusProperties,
            motionState = motion,
            frameTimeSec = timeSec,
            onWake = { wake.intValue++ },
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
            below = if (!showLabelUnderTile || overlayLabelInBottomMargin) {
                null
            } else {
                { _ ->
                    Box(
                        modifier = Modifier
                            .width(tileWidth)
                            .height(16.dp)
                            .padding(top = 2.dp),
                        contentAlignment = Alignment.TopCenter,
                    ) {
                        Text(
                            text = app.label,
                            style = labelStyle,
                            color = LunarColors.InkPrimary,
                            textAlign = TextAlign.Center,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .width(tileWidth)
                                .graphicsLayer {
                                    val lift = motion.lift.value(timeSec.value)
                                    alpha = if (alwaysShowLabels) 1f else lift.coerceIn(0f, 1f)
                                    translationY = if (alwaysShowLabels) {
                                        0f
                                    } else {
                                        (1f - lift.coerceIn(0f, 1f)) * 2.dp.toPx()
                                    }
                                },
                        )
                    }
                }
            },
        )
    }

    if (overlayLabelInBottomMargin) {
        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            cardContent(Modifier)
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .offset(y = 16.dp)
                    .width(tileWidth)
                    .graphicsLayer {
                        val clampedLift = motion.lift.value(timeSec.value).coerceIn(0f, 1f)
                        alpha = if (clampedLift < 0.01f) 0f else clampedLift
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = app.label,
                    style = labelStyle,
                    color = LunarColors.InkPrimary,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.width(tileWidth),
                )
            }
        }
    } else {
        cardContent(modifier)
    }
}

/** Shared helper for UI components that need a cached ImageBitmap from a drawable. */
internal fun ImageBitmap.asCached(): ImageBitmap = this
