package dev.lunar.launcher.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import dev.lunar.launcher.model.CardAspect
import dev.lunar.launcher.model.CardSize
import dev.lunar.launcher.model.MediaProgram
import dev.lunar.launcher.model.RowConfig
import dev.lunar.launcher.ui.theme.LunarColors
import dev.lunar.launcher.ui.theme.LunarFontFamily
import java.util.Locale

private val MediaTitleStyle = TextStyle(
    fontFamily = LunarFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 12.5.sp,
    lineHeight = 16.sp,
)

private val MediaSubtitleStyle = TextStyle(
    fontFamily = LunarFontFamily,
    fontWeight = FontWeight.Normal,
    fontSize = 11.sp,
    lineHeight = 14.sp,
)

private val BadgeTextStyle = TextStyle(
    fontFamily = LunarFontFamily,
    fontWeight = FontWeight.Medium,
    fontSize = 9.5.sp,
    lineHeight = 12.sp,
)

private val FallbackMonogramStyle = TextStyle(
    fontFamily = LunarFontFamily,
    fontWeight = FontWeight.SemiBold,
    fontSize = 30.sp,
    lineHeight = 34.sp,
)

private val FallbackPalette = listOf(
    Color(0xFF1B86C9),
    Color(0xFF7A5AF8),
    Color(0xFFC14B8A),
    Color(0xFFC07A2B),
    Color(0xFF1C8F77),
    Color(0xFF3A66D6),
)

private fun accentFor(program: MediaProgram): Color {
    val key = program.appLabel.ifBlank { program.packageName }.ifBlank { program.title }
    val index = (key.hashCode() and 0x7FFFFFFF) % FallbackPalette.size
    return FallbackPalette[index]
}

internal fun mediaCardDimensions(config: RowConfig, program: MediaProgram): Pair<Dp, Dp> {
    val resolvedAspect = when (config.cardAspect) {
        CardAspect.AUTO -> when (program.aspectRatio?.trim()) {
            "2:3" -> CardAspect.POSTER_2_3
            "1:1" -> CardAspect.SQUARE_1_1
            else -> CardAspect.LANDSCAPE_16_9
        }
        else -> config.cardAspect
    }
    val factor = when (config.cardSize) {
        CardSize.COMPACT -> 0.84f
        CardSize.MEDIUM -> 1f
        CardSize.LARGE -> 1.18f
    }
    val width = when (resolvedAspect) {
        CardAspect.LANDSCAPE_16_9 -> 176f * factor
        CardAspect.LUNAR_5_3 -> 164f * factor
        CardAspect.POSTER_2_3 -> 100f * factor
        CardAspect.SQUARE_1_1 -> 112f * factor
        CardAspect.AUTO -> 176f * factor
    }.dp
    val height = when (resolvedAspect) {
        CardAspect.LANDSCAPE_16_9 -> 99f * factor
        CardAspect.LUNAR_5_3 -> 98f * factor
        CardAspect.POSTER_2_3 -> 150f * factor
        CardAspect.SQUARE_1_1 -> 112f * factor
        CardAspect.AUTO -> 99f * factor
    }.dp
    return width to height
}

@Composable
fun MediaCard(
    program: MediaProgram,
    rowConfig: RowConfig,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    onFocused: () -> Unit = {},
    focusRequester: FocusRequester? = null,
) {
    val radius = 17.dp
    val (cardWidth, cardHeight) = mediaCardDimensions(rowConfig, program)
    val context = LocalContext.current
    val density = LocalDensity.current
    val widthPx = with(density) { cardWidth.roundToPx() }
    val heightPx = with(density) { cardHeight.roundToPx() }
    val posterUri = program.posterArtUri?.takeIf { it.isNotBlank() }
    val thumbnailUri = program.thumbnailUri?.takeIf { it.isNotBlank() }
        ?.takeIf { it != posterUri }
    var posterFailed by remember(program.id, posterUri, thumbnailUri) {
        mutableStateOf(false)
    }
    val usePoster = posterUri != null && !posterFailed
    val imageUri = if (usePoster) posterUri else thumbnailUri
    val activeUriRef = remember(program.id) { arrayOfNulls<String>(1) }
    activeUriRef[0] = imageUri
    val imageModel = remember(imageUri, context, widthPx, heightPx) {
        imageUri?.let { uri ->
            ImageRequest.Builder(context)
                .data(uri)
                .size(widthPx, heightPx)
                .build()
        }
    }
    var imageLoaded by remember(program.id, imageUri) { mutableStateOf(false) }
    var imageFailed by remember(program.id, imageUri) { mutableStateOf(false) }

    val cardShape = remember(radius) { RoundedCornerShape(radius) }
    val badgeShape = remember { RoundedCornerShape(8.dp) }
    val progressTrackShape = remember { RoundedCornerShape(2.dp) }
    val bottomShadeBrush = remember {
        Brush.verticalGradient(
            colors = listOf(
                Color.Black.copy(alpha = 0.06f),
                Color.Transparent,
                Color.Black.copy(alpha = 0.22f),
            ),
        )
    }
    val badgeBackground = remember { Color.Black.copy(alpha = 0.62f) }
    val badgeBorder = remember { Color.White.copy(alpha = 0.14f) }

    LunarInteractiveCard(
        onClick = onClick,
        modifier = modifier,
        shape = cardShape,
        mediaMode = true,
        tiltEnabled = true,
        onLongClick = onLongClick,
        onFocused = onFocused,
        focusRequester = focusRequester,
        face = {
            Box(
                modifier = Modifier
                    .size(cardWidth, cardHeight)
                    .clip(cardShape),
            ) {
                if (imageModel == null || imageFailed || !imageLoaded) {
                    FallbackMediaFace(program)
                }
                if (imageModel != null && !imageFailed) {
                    AsyncImage(
                        model = imageModel,
                        contentDescription = program.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                        onSuccess = {
                            if (activeUriRef[0] == imageUri) {
                                imageLoaded = true
                            }
                        },
                        onError = {
                            if (activeUriRef[0] == imageUri) {
                                imageLoaded = false
                                if (imageUri == posterUri && posterUri != null) {
                                    posterFailed = true
                                } else {
                                    imageFailed = true
                                }
                            }
                        },
                    )
                }

                // Bottom edge shading for legibility of progress/badges
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(bottomShadeBrush),
                )

                if (rowConfig.showProviderBadge && program.appLabel.isNotBlank()) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(7.dp)
                            .clip(badgeShape)
                            .background(badgeBackground)
                            .border(
                                width = 0.6.dp,
                                color = badgeBorder,
                                shape = badgeShape,
                            )
                            .padding(horizontal = 6.dp, vertical = 2.5.dp),
                    ) {
                        Text(
                            text = program.appLabel,
                            color = LunarColors.InkPrimary,
                            style = BadgeTextStyle,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.widthIn(max = 92.dp),
                        )
                    }
                }

                if (
                    rowConfig.showProgressBar &&
                    program.durationMillis > 0L &&
                    program.lastPlaybackPositionMillis > 0L
                ) {
                    val fraction = (program.lastPlaybackPositionMillis.toFloat() /
                        program.durationMillis.toFloat()).coerceIn(0f, 1f)
                    Box(
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 5.dp)
                            .height(3.5.dp)
                            .clip(progressTrackShape)
                            .background(LunarColors.CardTrack),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth(fraction)
                                .fillMaxHeight()
                                .background(LunarColors.AccentCyan),
                        )
                    }
                }
            }
        },
        below = {
            Column(
                modifier = Modifier
                    .width(cardWidth)
                    .padding(top = 5.dp, start = 2.dp, end = 2.dp),
            ) {
                Text(
                    text = program.title,
                    style = MediaTitleStyle,
                    color = LunarColors.InkPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (program.subtitle.isNotBlank() &&
                    !program.subtitle.trim().equals(program.title.trim(), ignoreCase = true)
                ) {
                    Text(
                        text = program.subtitle,
                        style = MediaSubtitleStyle,
                        color = LunarColors.InkSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 1.dp),
                    )
                } else {
                    Spacer(Modifier.height(15.dp))
                }
            }
        },
    )
}

@Composable
private fun FallbackMediaFace(program: MediaProgram) {
    val accent = accentFor(program)
    val baseBrush = remember(accent) {
        Brush.linearGradient(
            colors = listOf(
                accent.copy(alpha = 0.85f),
                accent.copy(alpha = 0.35f),
                Color(0xFF0A0F1E),
            ),
        )
    }
    val overlayBrush = remember {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.10f),
                Color.Transparent,
                Color.Black.copy(alpha = 0.25f),
            ),
        )
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(baseBrush),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(overlayBrush),
        )
        Text(
            text = run {
                val trimmed = program.title.trim()
                if (trimmed.isEmpty()) {
                    "?"
                } else {
                    String(Character.toChars(trimmed.codePointAt(0))).uppercase(Locale.getDefault())
                }
            },
            color = LunarColors.InkPrimary.copy(alpha = 0.92f),
            style = FallbackMonogramStyle,
        )
    }
}
