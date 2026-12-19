package dev.lunar.launcher.model

import android.graphics.drawable.Drawable
import androidx.compose.ui.graphics.ImageBitmap
import kotlinx.serialization.Serializable

@Serializable
enum class GlassStyle {
    LIQUID,
    FROSTED,
    MINIMAL,
}

@Serializable
enum class FocusStrength {
    SUBTLE,
    LUNAR,
    STRONG,
}

@Serializable
enum class CardAspect(val ratio: Float) {
    AUTO(0f),
    LUNAR_5_3(5f / 3f),
    LANDSCAPE_16_9(16f / 9f),
    POSTER_2_3(2f / 3f),
    SQUARE_1_1(1f),
}

@Serializable
enum class CardSize {
    COMPACT,
    MEDIUM,
    LARGE,
}

@Serializable
enum class MergeStrategy {
    RECENT_FIRST,
    INTERLEAVED,
    GROUPED,
}

@Serializable
sealed class ChannelSource {
    @Serializable
    data object WatchNextAll : ChannelSource()

    @Serializable
    data class ProviderContinueWatching(val packageName: String) : ChannelSource()

    @Serializable
    data class SpecificChannel(
        val channelId: Long,
        val packageName: String,
        val fallbackChannelName: String = "",
    ) : ChannelSource()

    @Serializable
    data class ProviderAllChannels(val packageName: String) : ChannelSource()
}

@Serializable
sealed class RowKind {
    @Serializable
    data class AppsRow(
        val appPackages: List<String> = emptyList(),
        val includeAllApps: Boolean = false,
        val useGlassDock: Boolean = false,
    ) : RowKind()

    @Serializable
    data class ChannelRow(val source: ChannelSource) : RowKind()

    @Serializable
    data class MixedRow(
        val sources: List<ChannelSource> = emptyList(),
        val mergeStrategy: MergeStrategy = MergeStrategy.RECENT_FIRST,
    ) : RowKind()
}

@Serializable
data class RowConfig(
    val id: String,
    val title: String,
    val showTitle: Boolean = false,
    val visible: Boolean = true,
    val kind: RowKind,
    val cardAspect: CardAspect = CardAspect.AUTO,
    val cardSize: CardSize = CardSize.MEDIUM,
    val maxItems: Int = 20,
    val showProgressBar: Boolean = true,
    val showProviderBadge: Boolean = true,
)

@Serializable
data class AppearanceConfig(
    val wallpaperId: String = "ambient_dark",
    val wallpaperDim: Float = 0f,
    val favoriteDockCount: Int = 6,
    val showClock: Boolean = true,
    val use24HourClock: Boolean = true,
    val showDate: Boolean = true,
    val alwaysShowLabels: Boolean = false,
)

@Serializable
data class HomeConfig(
    val version: Int = 3,
    val rows: List<RowConfig> = emptyList(),
    val appearance: AppearanceConfig = AppearanceConfig(),
    val hiddenApps: List<String> = emptyList(),
    val trackedNonTvApps: List<String> = emptyList(),
    val tvAppOrder: List<String> = emptyList(),
)

// ---------------------------------------------------------------------------
// Runtime models (not serialized; drawables are resolved at runtime)
// ---------------------------------------------------------------------------

data class AppEntry(
    val packageName: String,
    val label: String,
    val componentName: String,
    val isLeanback: Boolean,
    val bannerDrawable: Drawable? = null,
    val iconDrawable: Drawable? = null,
    val bannerBitmap: ImageBitmap? = null,
    val iconBitmap: ImageBitmap? = null,
    val accentColor: Int = DEFAULT_ACCENT,
    val isUninstallable: Boolean = false,
    val isSettingsEntry: Boolean = false,
) {
    companion object {
        const val DEFAULT_ACCENT: Int = 0xFF2A3550.toInt()
    }
}

data class TvChannelInfo(
    val id: Long,
    val packageName: String,
    val appLabel: String,
    val displayName: String,
    val description: String = "",
    val browsable: Boolean = true,
    val programCount: Int = 0,
)

data class MediaProgram(
    val id: Long,
    val channelId: Long,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val subtitle: String = "",
    val description: String = "",
    val posterArtUri: String? = null,
    val thumbnailUri: String? = null,
    val aspectRatio: String? = null,
    val intentUri: String? = null,
    val durationMillis: Long = 0L,
    val lastPlaybackPositionMillis: Long = 0L,
    val watchNextType: Int = 0,
    val lastEngagementTimeUtcMillis: Long = 0L,
    val isWatchNext: Boolean = false,
)
