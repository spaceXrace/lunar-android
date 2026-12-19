package dev.lunar.launcher.ui.theme

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Lunar 3.3 dark palette tokens. */
object LunarColors {
    val InkPrimary = Color(0xFFEEEEEE)
    val InkSecondary = Color(0xFFB8C0CC)
    val InkMuted = Color(0xFF7A8090)
    val AccentCyan = Color(0xFF40C4FF)
    val DangerRed = Color(0xFFE0564F)
    val StarGold = Color(0xFFFFD60A)

    val SurfaceDeep = Color(0xFF0A0F1E)
    val SurfacePanel = Color(0xFF111827)
    val SurfaceRaised = Color(0xFF182033)

    val GlassTintDark = Color(0x4D000000) // rgba(0, 0, 0, 0.30)
    val GlassRimBlue = Color(0x4D60BCFF) // rgba(96, 188, 255, 0.30)
    val GlassRimPink = Color(0x38FF82C3) // rgba(255, 130, 195, 0.22)

    val Scrim = Color(0xB3070B16)
    val CardTrack = Color(0x8C000000) // rgba(0, 0, 0, 0.55)
}

/** Shared Lunar motion curves. */
val EaseScroll = CubicBezierEasing(0.2f, 0.7f, 0.2f, 1f)
val EaseVeil = CubicBezierEasing(0.45f, 0f, 0.55f, 1f)

private val LunarDarkColorScheme = darkColorScheme(
    primary = LunarColors.AccentCyan,
    onPrimary = Color(0xFF03131E),
    primaryContainer = Color(0xFF12374D),
    onPrimaryContainer = LunarColors.InkPrimary,
    secondary = Color(0xFF8FB8FF),
    onSecondary = Color(0xFF06162E),
    tertiary = Color(0xFFFF82C3),
    onTertiary = Color(0xFF2A0A1B),
    background = LunarColors.SurfaceDeep,
    onBackground = LunarColors.InkPrimary,
    surface = LunarColors.SurfacePanel,
    onSurface = LunarColors.InkPrimary,
    surfaceVariant = LunarColors.SurfaceRaised,
    onSurfaceVariant = LunarColors.InkSecondary,
    outline = LunarColors.InkMuted,
    error = LunarColors.DangerRed,
    onError = Color.White,
)

@Composable
fun LunarTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = LunarDarkColorScheme,
        typography = LunarTypography,
        content = content,
    )
}
