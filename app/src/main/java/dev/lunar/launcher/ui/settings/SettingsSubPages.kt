@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package dev.lunar.launcher.ui.settings

import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import dev.lunar.launcher.ui.glass.GlassImages
import kotlin.math.roundToInt
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Accessibility
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.AspectRatio
import androidx.compose.material.icons.outlined.DateRange
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Reorder
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Tv
import androidx.compose.material.icons.outlined.ViewModule
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.Wallpaper
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusProperties
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.lunar.launcher.R
import dev.lunar.launcher.data.ConfigRepository
import dev.lunar.launcher.data.TvChannelRepository
import dev.lunar.launcher.model.AppEntry
import dev.lunar.launcher.model.CardAspect
import dev.lunar.launcher.model.CardSize
import dev.lunar.launcher.model.ChannelSource
import dev.lunar.launcher.model.FocusStrength
import dev.lunar.launcher.model.HomeConfig
import dev.lunar.launcher.model.MediaProgram
import dev.lunar.launcher.model.MergeStrategy
import dev.lunar.launcher.model.RowConfig
import dev.lunar.launcher.model.RowKind
import dev.lunar.launcher.model.TvChannelInfo
import dev.lunar.launcher.ui.components.LunarInteractiveCard
import dev.lunar.launcher.ui.components.LocalFocusTravel
import dev.lunar.launcher.ui.glass.LocalPointerGuard
import dev.lunar.launcher.ui.glass.lunarWheelScroll
import dev.lunar.launcher.ui.theme.LunarFontFamily
import kotlinx.coroutines.launch
import kotlin.math.abs

internal data class WallpaperOption(
    val id: String,
    val label: String,
    val drawableRes: Int? = null,
    val gradient: List<Color>? = null,
)

internal val WALLPAPER_OPTIONS = listOf(
    WallpaperOption("default_0", "Wallpaper 1", R.drawable.wallpaper_0),
    WallpaperOption("default_1", "Wallpaper 2", R.drawable.wallpaper_1),
    WallpaperOption("default_2", "Wallpaper 3", R.drawable.wallpaper_2),
    WallpaperOption("default_3", "Wallpaper 4", R.drawable.wallpaper_3),
    WallpaperOption("default_4", "Wallpaper 5", R.drawable.wallpaper_4),
    WallpaperOption(
        id = "ambient_dark",
        label = "Ambient Dark",
        gradient = listOf(Color(0xFF0A0F1E), Color(0xFF3749A8), Color(0xFF7A3BBE)),
    ),
    WallpaperOption(
        id = "ambient_midnight",
        label = "Midnight",
        gradient = listOf(Color(0xFF070B16), Color(0xFF2B47C7), Color(0xFF5A38B8)),
    ),
    WallpaperOption(
        id = "ambient_ocean",
        label = "Ocean",
        gradient = listOf(Color(0xFF05121A), Color(0xFF1183BF), Color(0xFF15A6A8)),
    ),
)

internal data class WallpaperCategory(
    val id: String,
    val label: String,
    val options: List<WallpaperOption>,
)

internal val WALLPAPER_CATEGORIES = listOf(
    WallpaperCategory("wallpapers", "Wallpapers", WALLPAPER_OPTIONS.filter { it.drawableRes != null }),
    WallpaperCategory("ambient", "Ambient", WALLPAPER_OPTIONS.filter { it.drawableRes == null }),
)

internal fun wallpaperMatches(currentId: String, optionId: String): Boolean {
    val normalized = currentId.trim().lowercase()
    return normalized == optionId || normalized == optionId.replace("default_", "wallpaper_")
}

internal fun wallpaperLabel(currentId: String): String =
    WALLPAPER_OPTIONS.firstOrNull { wallpaperMatches(currentId, it.id) }?.label ?: "Custom"

internal fun wallpaperIndex(currentId: String): Int =
    WALLPAPER_OPTIONS.indexOfFirst { wallpaperMatches(currentId, it.id) }.coerceAtLeast(0)

private data class DimOption(val label: String, val value: Float)

private val DIM_OPTIONS = listOf(
    DimOption("0%", 0f),
    DimOption("15%", 0.15f),
    DimOption("25%", 0.25f),
    DimOption("40%", 0.40f),
    DimOption("55%", 0.55f),
)

internal const val MAX_ITEMS_ALL = 500

internal data class SourceOption(
    val source: ChannelSource,
    val label: String,
    val group: String,
    val subtitle: String = "",
    val description: String = "",
    val count: Int = 0,
)

internal fun providerLabel(
    packageName: String,
    apps: List<AppEntry>,
    channels: List<TvChannelInfo> = emptyList(),
): String {
    if (packageName.isBlank()) return "Unknown"
    apps.firstOrNull { it.packageName == packageName }?.let { return it.label }
    channels.firstOrNull { it.packageName == packageName && it.appLabel.isNotBlank() }?.let { return it.appLabel }
    return when (packageName) {
        "org.jellyfin.androidtv" -> "Jellyfin"
        "org.smarttube.stable", "com.liskovsoft.smarttubetv" -> "SmartTube"
        "com.spotify.tv.android" -> "Spotify"
        "com.amazon.amazonvideo.livingroom" -> "Prime Video"
        "tv.twitch.android.app" -> "Twitch"
        "de.swr.avp.ard.tv" -> "ARD"
        "com.zdf.android.mediathek" -> "ZDF"
        "com.google.android.youtube.tv" -> "YouTube"
        "com.formulaone.production" -> "F1 TV"
        else -> packageName.substringAfterLast('.').ifBlank { packageName }
    }
}

internal fun friendlySourceName(
    source: ChannelSource,
    apps: List<AppEntry>,
    channels: List<TvChannelInfo>,
): String = when (source) {
    ChannelSource.WatchNextAll -> "Watch Next (All Providers)"
    is ChannelSource.ProviderContinueWatching -> {
        "${providerLabel(source.packageName, apps, channels)} · Continue Watching"
    }
    is ChannelSource.ProviderAllChannels -> {
        "${providerLabel(source.packageName, apps, channels)} · All Channels"
    }
    is ChannelSource.SpecificChannel -> {
        val channel = channels.firstOrNull { it.id == source.channelId && it.packageName == source.packageName }
            ?: channels.firstOrNull { it.id == source.channelId }
        if (channel != null) {
            val label = channel.appLabel.ifBlank { providerLabel(channel.packageName, apps, channels) }
            val name = channel.displayName.ifBlank { source.fallbackChannelName.ifBlank { "Channel ${channel.id}" } }
            if (label.isNotBlank() && !name.startsWith(label, ignoreCase = true)) "$label · $name" else name
        } else {
            val name = source.fallbackChannelName.ifBlank { "Channel ${source.channelId}" }
            val label = providerLabel(source.packageName, apps, channels)
            if (label.isNotBlank() && !name.startsWith(label, ignoreCase = true)) "$label · $name" else name
        }
    }
}

private fun sourceKey(source: ChannelSource): String = when (source) {
    ChannelSource.WatchNextAll -> "watch_next_all"
    is ChannelSource.ProviderContinueWatching -> "pwc:${source.packageName}"
    is ChannelSource.ProviderAllChannels -> "pac:${source.packageName}"
    is ChannelSource.SpecificChannel -> "chan:${source.packageName}:${source.channelId}"
}

private fun buildSourceOptions(
    apps: List<AppEntry>,
    channels: List<TvChannelInfo>,
    previewPrograms: List<MediaProgram>,
    watchNextPrograms: List<MediaProgram>,
    tvRepo: TvChannelRepository,
): List<SourceOption> {
    val options = ArrayList<SourceOption>()
    val allWatchNext = tvRepo.resolvePrograms(
        ChannelSource.WatchNextAll,
        channels,
        previewPrograms,
        watchNextPrograms,
    )
    options.add(
        SourceOption(
            source = ChannelSource.WatchNextAll,
            label = "Watch Next (All Providers)",
            group = "Watch Next",
            subtitle = "Merged across every provider",
            description = "Show content from every app's Watch Next list in one row, newest activity first.",
            count = allWatchNext.size,
        ),
    )

    val labelByPackage = LinkedHashMap<String, String>()
    apps.forEach { labelByPackage[it.packageName] = it.label }
    channels.forEach { if (it.packageName.isNotBlank()) labelByPackage.putIfAbsent(it.packageName, it.appLabel) }
    previewPrograms.forEach { if (it.packageName.isNotBlank()) labelByPackage.putIfAbsent(it.packageName, it.appLabel) }
    watchNextPrograms.forEach { if (it.packageName.isNotBlank()) labelByPackage.putIfAbsent(it.packageName, it.appLabel) }

    val providerPackages = LinkedHashSet<String>()
    apps.filter { it.isLeanback }.forEach { providerPackages.add(it.packageName) }
    channels.forEach { if (it.packageName.isNotBlank()) providerPackages.add(it.packageName) }
    previewPrograms.forEach { if (it.packageName.isNotBlank()) providerPackages.add(it.packageName) }
    watchNextPrograms.forEach { if (it.packageName.isNotBlank()) providerPackages.add(it.packageName) }

    providerPackages
        .sortedBy { (labelByPackage[it] ?: providerLabel(it, apps, channels)).lowercase() }
        .forEach { pkg ->
            val label = providerLabel(pkg, apps, channels)
            val source = ChannelSource.ProviderContinueWatching(pkg)
            val count = tvRepo.resolvePrograms(source, channels, previewPrograms, watchNextPrograms).size
            options.add(
                SourceOption(
                    source = source,
                    label = "$label · Continue Watching",
                    group = "Watch Next Providers",
                    subtitle = pkg,
                    description = "Show $label's Continue Watching and Watch Next queue in this row.",
                    count = count,
                ),
            )
        }

    val channelsByPackage = channels.groupBy { it.packageName.ifBlank { it.appLabel } }
    channelsByPackage
        .toList()
        .sortedBy { (_, list) -> (list.firstOrNull()?.appLabel ?: "").lowercase() }
        .forEach { (_, providerChannels) ->
            providerChannels
                .sortedBy { it.displayName.lowercase() }
                .forEach { channel ->
                    val source = ChannelSource.SpecificChannel(
                        channelId = channel.id,
                        packageName = channel.packageName,
                        fallbackChannelName = channel.displayName,
                    )
                    val count = tvRepo.resolvePrograms(source, channels, previewPrograms, watchNextPrograms).size
                    val appLabel = channel.appLabel.ifBlank { providerLabel(channel.packageName, apps, channels) }
                    val displayName = channel.displayName.ifBlank { "Channel ${channel.id}" }
                    val label = if (appLabel.isNotBlank() && !displayName.startsWith(appLabel, ignoreCase = true)) {
                        "$appLabel · $displayName"
                    } else {
                        displayName
                    }
                    options.add(
                        SourceOption(
                            source = source,
                            label = label,
                            group = appLabel.ifBlank { "Channels" },
                            subtitle = channel.packageName,
                            description = "Show programs from $label's Android TV channel in this row.",
                            count = count,
                        ),
                    )
                }
        }
    return options
}

internal fun rowKindLabel(row: RowConfig): String = when (val kind = row.kind) {
    is RowKind.AppsRow -> if (kind.useGlassDock) "Apps · Glass Dock" else "Apps Row"
    is RowKind.ChannelRow -> "Provider Channel"
    is RowKind.MixedRow -> "Mixed Suggestions Row"
}

internal fun rowKindSummary(
    row: RowConfig,
    apps: List<AppEntry>,
    channels: List<TvChannelInfo>,
): String = when (val kind = row.kind) {
    is RowKind.AppsRow -> buildString {
        if (kind.includeAllApps) append("All Apps") else append("${kind.appPackages.size} apps")
        if (kind.useGlassDock) append(" · Glass Dock")
    }
    is RowKind.ChannelRow -> friendlySourceName(kind.source, apps, channels)
    is RowKind.MixedRow -> "${kind.sources.size} sources · ${mergeStrategyLabel(kind.mergeStrategy)}"
}

private fun mergeStrategyLabel(strategy: MergeStrategy): String = when (strategy) {
    MergeStrategy.RECENT_FIRST -> "Recent"
    MergeStrategy.INTERLEAVED -> "Interleaved"
    MergeStrategy.GROUPED -> "Grouped"
}

private fun cardAspectLabel(aspect: CardAspect): String = when (aspect) {
    CardAspect.AUTO -> "Auto"
    CardAspect.LANDSCAPE_16_9 -> "16:9"
    CardAspect.LUNAR_5_3 -> "5:3"
    CardAspect.POSTER_2_3 -> "Poster 2:3"
    CardAspect.SQUARE_1_1 -> "Square"
}

private fun cardSizeLabel(size: CardSize): String = when (size) {
    CardSize.COMPACT -> "Compact"
    CardSize.MEDIUM -> "Medium"
    CardSize.LARGE -> "Large"
}

private fun iconForRow(row: RowConfig): ImageVector = when (row.kind) {
    is RowKind.AppsRow -> Icons.Outlined.Apps
    is RowKind.ChannelRow -> Icons.Outlined.PlayArrow
    is RowKind.MixedRow -> Icons.Outlined.Star
}

private fun iconForSource(source: ChannelSource): ImageVector = when (source) {
    ChannelSource.WatchNextAll -> Icons.Outlined.Star
    is ChannelSource.ProviderContinueWatching -> Icons.Outlined.PlayArrow
    is ChannelSource.ProviderAllChannels -> Icons.Outlined.Layers
    is ChannelSource.SpecificChannel -> Icons.Outlined.Tv
}

@Composable
internal fun SettingsPageContent(
    page: SettingsPage,
    config: HomeConfig,
    apps: List<AppEntry>,
    channels: List<TvChannelInfo>,
    previewPrograms: List<MediaProgram>,
    watchNextPrograms: List<MediaProgram>,
    hasTvPermission: Boolean,
    tvLoading: Boolean,
    tvRepo: TvChannelRepository,
    configRepo: ConfigRepository,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    onPush: (SettingsPage, Int) -> Unit,
    onPop: () -> Unit,
    onBack: () -> Unit,
    gridReordering: Boolean,
    onGridReorderingChange: (Boolean) -> Unit,
    heldAppKey: String?,
    onHeldAppKeyChange: (String?) -> Unit,
    onRequestTvPermission: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onUninstallApp: (AppEntry) -> Unit,
    onResetToDefaults: () -> Unit,
) {
    val pageKey = page.key()
    when (page) {
        SettingsPage.Root -> RootSettingsPage(
            config = config,
            apps = apps,
            channels = channels,
            focusedIndex = focusedIndex,
            onFocusChange = onFocusChange,
            onBack = onBack,
            onPush = onPush,
            pageKey = pageKey,
        )
        is SettingsPage.RowDetail -> RowDetailSettingsPage(
            rowId = page.rowId,
            config = config,
            apps = apps,
            channels = channels,
            previewPrograms = previewPrograms,
            watchNextPrograms = watchNextPrograms,
            tvRepo = tvRepo,
            configRepo = configRepo,
            focusedIndex = focusedIndex,
            onFocusChange = onFocusChange,
            onBack = onBack,
            onPush = onPush,
            pageKey = pageKey,
        )
        is SettingsPage.ChooseAppsGrid -> ChooseAppsGridSettingsPage(
            rowId = page.rowId,
            config = config,
            apps = apps,
            configRepo = configRepo,
            focusedIndex = focusedIndex,
            onFocusChange = onFocusChange,
            onBack = onBack,
            pageKey = pageKey,
            reordering = gridReordering,
            onReorderingChange = onGridReorderingChange,
            heldKey = heldAppKey,
            onHeldKeyChange = onHeldAppKeyChange,
        )
        is SettingsPage.ChannelSourcePicker -> ChannelSourcePickerSettingsPage(
            rowId = page.rowId,
            config = config,
            apps = apps,
            channels = channels,
            previewPrograms = previewPrograms,
            watchNextPrograms = watchNextPrograms,
            tvRepo = tvRepo,
            configRepo = configRepo,
            focusedIndex = focusedIndex,
            onFocusChange = onFocusChange,
            onPop = onPop,
            onBack = onBack,
            pageKey = pageKey,
        )
        is SettingsPage.MixedSourcesPicker -> MixedSourcesPickerSettingsPage(
            rowId = page.rowId,
            config = config,
            apps = apps,
            channels = channels,
            previewPrograms = previewPrograms,
            watchNextPrograms = watchNextPrograms,
            tvRepo = tvRepo,
            configRepo = configRepo,
            focusedIndex = focusedIndex,
            onFocusChange = onFocusChange,
            onBack = onBack,
            pageKey = pageKey,
        )
        SettingsPage.WallpaperGrid -> WallpaperGridSettingsPage(
            config = config,
            configRepo = configRepo,
            focusedIndex = focusedIndex,
            onFocusChange = onFocusChange,
            onBack = onBack,
            pageKey = pageKey,
        )
        SettingsPage.ClockGroup -> ClockGroupSettingsPage(
            config = config,
            configRepo = configRepo,
            focusedIndex = focusedIndex,
            onFocusChange = onFocusChange,
            onBack = onBack,
            pageKey = pageKey,
        )
        SettingsPage.SystemGroup -> SystemGroupSettingsPage(
            channels = channels,
            watchNextPrograms = watchNextPrograms,
            hasTvPermission = hasTvPermission,
            tvLoading = tvLoading,
            tvRepo = tvRepo,
            focusedIndex = focusedIndex,
            onFocusChange = onFocusChange,
            onBack = onBack,
            pageKey = pageKey,
            onRequestTvPermission = onRequestTvPermission,
            onOpenAccessibilitySettings = onOpenAccessibilitySettings,
            onResetToDefaults = onResetToDefaults,
        )
        SettingsPage.HiddenApps -> HiddenAppsSettingsPage(
            config = config,
            apps = apps,
            configRepo = configRepo,
            focusedIndex = focusedIndex,
            onFocusChange = onFocusChange,
            onBack = onBack,
            pageKey = pageKey,
        )
        SettingsPage.UninstallApps -> UninstallAppsSettingsPage(
            apps = apps,
            focusedIndex = focusedIndex,
            onFocusChange = onFocusChange,
            onBack = onBack,
            pageKey = pageKey,
            onUninstallApp = onUninstallApp,
        )
    }
}

@Composable
private fun RootSettingsPage(
    config: HomeConfig,
    apps: List<AppEntry>,
    channels: List<TvChannelInfo>,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    onBack: () -> Unit,
    onPush: (SettingsPage, Int) -> Unit,
    pageKey: String,
) {
    val appearance = config.appearance
    val contentRow = config.rows.firstOrNull { it.kind !is RowKind.AppsRow }

    val items = listOf(
        SettingsRowItem(
            key = "root_rows",
            title = "Content Suggestions",
            description = "Customize the content suggestions shown on Home.",
            icon = Icons.Outlined.FormatListBulleted,
            showChevron = true,
            onClick = {
                if (contentRow != null) onPush(SettingsPage.RowDetail(contentRow.id), 0)
            },
        ),
        SettingsRowItem(
            key = "root_hidden_apps",
            title = "Hidden Apps",
            description = "Non-TV apps start hidden by default. Enable or hide apps for Home and the app drawer here.",
            icon = Icons.Outlined.Visibility,
            showChevron = true,
            onClick = { onPush(SettingsPage.HiddenApps, 0) },
        ),
        SettingsRowItem(
            key = "root_uninstall_apps",
            title = "Uninstall Apps",
            description = "Remove installed apps that can be uninstalled. System apps and Lunar Settings cannot be removed.",
            icon = Icons.Outlined.Delete,
            showChevron = true,
            onClick = { onPush(SettingsPage.UninstallApps, 0) },
        ),
        SettingsRowItem(
            key = "root_wallpaper",
            title = "Wallpaper",
            description = "Choose the picture and wallpaper dimming behind Lunar. The blurred glass preview behind Settings updates live.",
            icon = Icons.Outlined.Wallpaper,
            showChevron = true,
            onClick = { onPush(SettingsPage.WallpaperGrid, wallpaperIndex(appearance.wallpaperId)) },
        ),
        SettingsRowItem(
            key = "root_clock",
            title = "Appearance",
            description = "Control the clock format, date visibility and whether app names always show in the Dock.",
            icon = Icons.Outlined.Schedule,
            showChevron = true,
            onClick = { onPush(SettingsPage.ClockGroup, 0) },
        ),
        SettingsRowItem(
            key = "root_system",
            title = "System & Launcher",
            description = "Manage TV listings access, refresh channels or reset Home.",
            icon = Icons.Outlined.Settings,
            showChevron = true,
            onClick = { onPush(SettingsPage.SystemGroup, 0) },
        ),
    )
    SettingsListPage(
        title = "Settings",
        subtitle = "Lunar Launcher",
        items = items,
        focusedIndex = focusedIndex,
        onFocusChange = onFocusChange,
        onBack = onBack,
        pageKey = pageKey,
        fallbackIcon = Icons.Outlined.Tune,
    )
}

@Composable
private fun RowDetailSettingsPage(
    rowId: String,
    config: HomeConfig,
    apps: List<AppEntry>,
    channels: List<TvChannelInfo>,
    previewPrograms: List<MediaProgram>,
    watchNextPrograms: List<MediaProgram>,
    tvRepo: TvChannelRepository,
    configRepo: ConfigRepository,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    onBack: () -> Unit,
    onPush: (SettingsPage, Int) -> Unit,
    pageKey: String,
) {
    val row = config.rows.firstOrNull { it.id == rowId }
    if (row == null) {
        LaunchedEffect(rowId) { onBack() }
        return
    }
    val items = buildList {
        val kind = row.kind
        if (kind is RowKind.AppsRow) {
            add(
                SettingsRowItem(
                    key = "row_choose_apps",
                    title = "Choose & Reorder Apps",
                    value = "${kind.appPackages.size} selected",
                    description = "Pick which apps appear in the 6-app Favorites dock and reorder them.",
                    icon = Icons.Outlined.GridView,
                    showChevron = true,
                    onClick = {
                        val firstPkg = kind.appPackages.firstOrNull()
                        val idx = if (firstPkg != null) {
                            apps.indexOfFirst { it.packageName == firstPkg }.coerceAtLeast(0)
                        } else {
                            0
                        }
                        onPush(SettingsPage.ChooseAppsGrid(rowId), idx)
                    },
                ),
            )
            return@buildList
        }
        add(
            SettingsRowItem(
                key = "row_visible",
                title = "Visible on Home",
                description = "Show or hide this row on the Home screen.",
                icon = Icons.Outlined.Visibility,
                toggle = row.visible,
                onClick = { configRepo.setRowVisibility(rowId, !row.visible) },
            ),
        )
        add(
            SettingsRowItem(
                key = "row_mode",
                title = "Suggestion Mode",
                value = if (kind is RowKind.MixedRow) "Mixed Suggestions" else "Single Channel",
                description = "Switch between a single provider channel or a mix of multiple channels.",
                icon = Icons.Outlined.Layers,
                onClick = {
                    when (kind) {
                        is RowKind.ChannelRow -> {
                            configRepo.setRowKind(
                                rowId,
                                RowKind.MixedRow(
                                    sources = listOf(kind.source),
                                    mergeStrategy = MergeStrategy.RECENT_FIRST,
                                ),
                            )
                        }
                        is RowKind.MixedRow -> {
                            val primary = kind.sources.firstOrNull() ?: ChannelSource.WatchNextAll
                            configRepo.setRowKind(rowId, RowKind.ChannelRow(primary))
                        }
                        is RowKind.AppsRow -> Unit
                    }
                },
            ),
        )
        when (kind) {
            is RowKind.AppsRow -> Unit
            is RowKind.ChannelRow -> {
                add(
                    SettingsRowItem(
                        key = "row_content_source",
                        title = "Content Source",
                        value = friendlySourceName(kind.source, apps, channels),
                        description = "Choose Watch Next, a provider's Continue Watching or any Android TV channel.",
                        icon = Icons.Outlined.Tv,
                        showChevron = true,
                        onClick = {
                            val options = buildSourceOptions(
                                apps,
                                channels,
                                previewPrograms,
                                watchNextPrograms,
                                tvRepo,
                            )
                            val idx = options.indexOfFirst { it.source == kind.source }.coerceAtLeast(0)
                            onPush(SettingsPage.ChannelSourcePicker(rowId), idx)
                        },
                    ),
                )
            }
            is RowKind.MixedRow -> {
                add(
                    SettingsRowItem(
                        key = "row_mixed_sources",
                        title = "Mixed Sources",
                        value = "${kind.sources.size} selected",
                        description = "Pick two or more providers and channels to blend into one row.",
                        icon = Icons.Outlined.Layers,
                        showChevron = true,
                        onClick = { onPush(SettingsPage.MixedSourcesPicker(rowId), 0) },
                    ),
                )
                add(
                    SettingsRowItem(
                        key = "row_merge_order",
                        title = "Merge Order",
                        value = mergeStrategyLabel(kind.mergeStrategy),
                        description = "Choose how items from different sources are ordered: newest first, interleaved or grouped by source.",
                        icon = Icons.Outlined.Reorder,
                        onClick = {
                            val order = listOf(
                                MergeStrategy.RECENT_FIRST,
                                MergeStrategy.INTERLEAVED,
                                MergeStrategy.GROUPED,
                            )
                            val next = order[(order.indexOf(kind.mergeStrategy) + 1).mod(order.size)]
                            configRepo.setRowKind(rowId, kind.copy(mergeStrategy = next))
                        },
                    ),
                )
                add(
                    SettingsRowItem(
                        key = "row_provider_badges",
                        title = "Show Provider Badges",
                        description = "Show a small app badge on cards in this row.",
                        icon = Icons.Outlined.Visibility,
                        toggle = row.showProviderBadge,
                        onClick = {
                            configRepo.updateRow(rowId) { it.copy(showProviderBadge = !it.showProviderBadge) }
                        },
                    ),
                )
            }
        }
        add(
            SettingsRowItem(
                key = "row_card_aspect",
                title = "Card Aspect",
                value = cardAspectLabel(row.cardAspect),
                description = "Change the shape of cards in this row.",
                icon = Icons.Outlined.AspectRatio,
                onClick = {
                    val order = listOf(
                        CardAspect.AUTO,
                        CardAspect.LANDSCAPE_16_9,
                        CardAspect.LUNAR_5_3,
                        CardAspect.POSTER_2_3,
                        CardAspect.SQUARE_1_1,
                    )
                    val next = order[(order.indexOf(row.cardAspect) + 1).mod(order.size)]
                    configRepo.updateRow(rowId) { it.copy(cardAspect = next) }
                },
            ),
        )
        add(
            SettingsRowItem(
                key = "row_card_size",
                title = "Card Size",
                value = cardSizeLabel(row.cardSize),
                description = "Make the cards in this row smaller or larger.",
                icon = Icons.Outlined.Tune,
                onClick = {
                    val order = listOf(CardSize.COMPACT, CardSize.MEDIUM, CardSize.LARGE)
                    val next = order[(order.indexOf(row.cardSize) + 1).mod(order.size)]
                    configRepo.updateRow(rowId) { it.copy(cardSize = next) }
                },
            ),
        )
        add(
            SettingsRowItem(
                key = "row_max_items",
                title = "Max Items",
                value = if (row.maxItems >= MAX_ITEMS_ALL) "All" else row.maxItems.toString(),
                description = "Limit how many cards this row shows on Home.",
                icon = Icons.Outlined.ViewModule,
                onClick = {
                    val options = listOf(8, 15, 25, MAX_ITEMS_ALL)
                    val next = when {
                        row.maxItems >= MAX_ITEMS_ALL -> 8
                        row.maxItems == 8 -> 15
                        row.maxItems == 15 -> 25
                        row.maxItems == 25 -> MAX_ITEMS_ALL
                        else -> options.firstOrNull { it > row.maxItems } ?: MAX_ITEMS_ALL
                    }
                    configRepo.updateRow(rowId) { it.copy(maxItems = next) }
                },
            ),
        )
        add(
            SettingsRowItem(
                key = "row_progress_bars",
                title = "Progress Bars",
                description = "Show watch progress along the bottom edge of cards.",
                icon = Icons.Outlined.PlayArrow,
                toggle = row.showProgressBar,
                onClick = {
                    configRepo.updateRow(rowId) { it.copy(showProgressBar = !it.showProgressBar) }
                },
            ),
        )
    }
    SettingsListPage(
        title = "Content Suggestions",
        subtitle = "Settings / Content Suggestions",
        items = items,
        focusedIndex = focusedIndex,
        onFocusChange = onFocusChange,
        onBack = onBack,
        pageKey = pageKey,
        fallbackIcon = Icons.Outlined.Tune,
    )
}

@Composable
private fun ChannelSourcePickerSettingsPage(
    rowId: String,
    config: HomeConfig,
    apps: List<AppEntry>,
    channels: List<TvChannelInfo>,
    previewPrograms: List<MediaProgram>,
    watchNextPrograms: List<MediaProgram>,
    tvRepo: TvChannelRepository,
    configRepo: ConfigRepository,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    onPop: () -> Unit,
    onBack: () -> Unit,
    pageKey: String,
) {
    val row = config.rows.firstOrNull { it.id == rowId }
    if (row == null) {
        LaunchedEffect(rowId) { onPop() }
        return
    }
    val kind = row.kind as? RowKind.ChannelRow
    val options = remember(apps, channels, previewPrograms, watchNextPrograms, tvRepo) {
        buildSourceOptions(apps, channels, previewPrograms, watchNextPrograms, tvRepo)
    }
    val items = options.map { option ->
        SettingsRowItem(
            key = "source_${sourceKey(option.source)}",
            title = option.label,
            value = "${option.count} ${if (option.count == 1) "item" else "items"}",
            description = option.description,
            icon = iconForSource(option.source),
            checked = kind?.source == option.source,
            onClick = {
                if (kind != null) {
                    configRepo.setRowKind(rowId, RowKind.ChannelRow(option.source))
                }
                onPop()
            },
        )
    }
    SettingsListPage(
        title = "Content Source",
        subtitle = "Settings / Content Suggestions",
        items = items,
        focusedIndex = focusedIndex,
        onFocusChange = onFocusChange,
        onBack = onBack,
        pageKey = pageKey,
        fallbackIcon = Icons.Outlined.Tv,
    )
}

@Composable
private fun MixedSourcesPickerSettingsPage(
    rowId: String,
    config: HomeConfig,
    apps: List<AppEntry>,
    channels: List<TvChannelInfo>,
    previewPrograms: List<MediaProgram>,
    watchNextPrograms: List<MediaProgram>,
    tvRepo: TvChannelRepository,
    configRepo: ConfigRepository,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    onBack: () -> Unit,
    pageKey: String,
) {
    val row = config.rows.firstOrNull { it.id == rowId }
    if (row == null) {
        LaunchedEffect(rowId) { onBack() }
        return
    }
    val kind = row.kind as? RowKind.MixedRow
    val options = remember(apps, channels, previewPrograms, watchNextPrograms, tvRepo) {
        buildSourceOptions(apps, channels, previewPrograms, watchNextPrograms, tvRepo)
    }
    val items = options.map { option ->
        val selected = kind?.sources?.contains(option.source) == true
        SettingsRowItem(
            key = "mixed_${sourceKey(option.source)}",
            title = option.label,
            value = "${option.count} ${if (option.count == 1) "item" else "items"}",
            description = option.description,
            icon = iconForSource(option.source),
            checked = selected,
            onClick = {
                if (kind != null) {
                    val next = if (option.source in kind.sources) {
                        kind.sources.filterNot { it == option.source }
                    } else {
                        kind.sources + option.source
                    }
                    configRepo.setRowKind(rowId, kind.copy(sources = next))
                }
            },
        )
    }
    SettingsListPage(
        title = "Mixed Sources",
        subtitle = "Settings / Content Suggestions",
        items = items,
        focusedIndex = focusedIndex,
        onFocusChange = onFocusChange,
        onBack = onBack,
        pageKey = pageKey,
        fallbackIcon = Icons.Outlined.Layers,
    )
}

@Composable
private fun WallpaperGridSettingsPage(
    config: HomeConfig,
    configRepo: ConfigRepository,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    onBack: () -> Unit,
    pageKey: String,
) {
    val pointerGuard = LocalPointerGuard.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val selectedWallpaperId = config.appearance.wallpaperId
    val selectedDim = DIM_OPTIONS.minByOrNull { abs(it.value - config.appearance.wallpaperDim) } ?: DIM_OPTIONS[2]
    val categories = WALLPAPER_CATEGORIES
    val initialCategory = remember {
        categories.indexOfFirst { cat -> cat.options.any { wallpaperMatches(selectedWallpaperId, it.id) } }
            .coerceAtLeast(0)
    }
    var categoryIndex by remember { mutableIntStateOf(initialCategory) }
    val options = categories[categoryIndex].options
    val initialIndex = remember(initialCategory) {
        categories[initialCategory].options.indexOfFirst { wallpaperMatches(selectedWallpaperId, it.id) }
            .coerceAtLeast(0)
    }
    var focusedItemIndex by remember { mutableIntStateOf(initialIndex.coerceIn(0, (options.size - 1).coerceAtLeast(0))) }
    var chipsFocused by remember { mutableStateOf(true) }
    val gridState = rememberLazyGridState()
    val chipsRequester = remember { FocusRequester() }
    val dimRequester = remember { FocusRequester() }
    val barCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val requesters = remember(categoryIndex) {
        options.associate { it.id to FocusRequester() }
    }

    val stepPx = with(density) { SettingsMetrics.WpStep.toPx() }
    val viewportPx = with(density) { SettingsMetrics.WpViewHeight.toPx() }

    fun currentScrollPx(): Float {
        val info = gridState.layoutInfo.visibleItemsInfo.minByOrNull { it.index } ?: return 0f
        return (info.index / 4) * stepPx - info.offset.y.toFloat()
    }

    fun targetScrollPx(index: Int, count: Int): Float {
        if (count <= 0) return 0f
        val total = ((count + 3) / 4) * stepPx
        if (total <= viewportPx) return 0f
        val row = index / 4
        return (row * stepPx - (viewportPx - stepPx) / 2f).coerceIn(0f, (total - viewportPx).coerceAtLeast(0f))
    }

    fun requestItemFocusWhenReady(id: String) {
        val immediate = requesters[id]?.let { runCatching { it.requestFocus() }.isSuccess } == true
        if (immediate) return
        scope.launch {
            var attempts = 0
            while (attempts < 30) {
                withFrameNanos {}
                val req = requesters[id]
                if (req != null && runCatching { req.requestFocus() }.isSuccess) break
                attempts++
            }
        }
    }

    fun moveItemFocus(target: Int) {
        if (options.isEmpty()) return
        val index = target.coerceIn(0, options.lastIndex)
        if (index != focusedItemIndex) {
            focusedItemIndex = index
            onFocusChange(index)
        }
        val delta = targetScrollPx(index, options.size) - currentScrollPx()
        if (abs(delta) > 0.5f) {
            scope.launch {
                runCatching {
                    gridState.animateScrollBy(
                        value = delta,
                        animationSpec = tween(durationMillis = 260, easing = dev.lunar.launcher.ui.theme.EaseScroll),
                    )
                }
            }
        }
        requestItemFocusWhenReady(options[index].id)
    }

    fun selectCategory(next: Int) {
        val index = next.coerceIn(0, categories.lastIndex)
        if (index == categoryIndex) return
        categoryIndex = index
        focusedItemIndex = 0
        onFocusChange(0)
        scope.launch {
            withFrameNanos {}
            runCatching { gridState.scrollToItem(0) }
        }
    }

    fun enterGrid() {
        if (options.isEmpty()) return
        val index = focusedItemIndex.coerceIn(0, options.lastIndex)
        chipsFocused = false
        onFocusChange(index)
        requestItemFocusWhenReady(options[index].id)
    }

    fun cycleWallpaperDim(delta: Int) {
        val current = DIM_OPTIONS.indexOf(selectedDim).coerceAtLeast(0)
        val next = DIM_OPTIONS[(current + delta).mod(DIM_OPTIONS.size)]
        configRepo.updateAppearance { it.copy(wallpaperDim = next.value) }
    }

    LaunchedEffect(pageKey) {
        var attempts = 0
        while (attempts < 24) {
            withFrameNanos {}
            if (runCatching { chipsRequester.requestFocus() }.isSuccess) break
            attempts++
        }
    }

    val barWidth = 820.dp
    val barHeight = SettingsMetrics.WpChipsHeight
    val slotWidth = (barWidth - 6.dp) / categories.size.toFloat()
    val pillAlpha by animateFloatAsState(
        targetValue = if (chipsFocused) 1f else 0.22f,
        animationSpec = tween(durationMillis = 160, easing = SettingsEaseOut),
        label = "wallpaperChipAlpha",
    )
    val pillOffsetPx by animateFloatAsState(
        targetValue = with(density) { slotWidth.toPx() } * categoryIndex,
        animationSpec = tween(durationMillis = 160, easing = dev.lunar.launcher.ui.theme.EaseScroll),
        label = "wallpaperChipOffset",
    )

    Box(modifier = Modifier.fillMaxSize()) {
        SettingsScreenHeader(
            title = "Wallpaper",
            hint = "Left/right change category · OK picks · Up adjusts dim · Back returns",
            left = SettingsMetrics.WpLeft,
        )
        LunarPillButton(
            text = "Dim ${selectedDim.label}",
            onClick = { cycleWallpaperDim(1) },
            onNavigateHorizontal = { delta -> cycleWallpaperDim(delta) },
            onNavigateDown = { runCatching { chipsRequester.requestFocus() } },
            focusRequester = dimRequester,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 91.dp, top = 45.dp),
        )

        Box(
            modifier = Modifier
                .offset(x = SettingsMetrics.WpLeft, y = SettingsMetrics.WpContentTop)
                .width(barWidth)
                .height(barHeight)
                .drawWithCache {
                    val w = size.width.coerceAtLeast(1f)
                    val h = size.height.coerceAtLeast(1f)
                    val radius = h / 2f
                    val shadow = GlassImages.softShadow(
                        widthPx = w.roundToInt(),
                        heightPx = h.roundToInt(),
                        cornerRadiusPx = radius,
                        blurRadiusPx = 15.dp.toPx(),
                    )
                    val shadowOffsetY = 7.5.dp.toPx()
                    val strokePx = 1.dp.toPx()
                    val rim = Brush.linearGradient(
                        colorStops = arrayOf(
                            0f to Color.White.copy(alpha = 0.42f),
                            0.4f to Color.White.copy(alpha = 0.08f),
                            1f to Color.Transparent,
                        ),
                        start = Offset.Zero,
                        end = Offset(w, h),
                    )
                    onDrawWithContent {
                        if (chipsFocused) {
                            drawImage(
                                image = shadow.image,
                                dstOffset = IntOffset(
                                    -shadow.padPx,
                                    (-shadow.padPx + shadowOffsetY).roundToInt(),
                                ),
                                dstSize = IntSize(
                                    (w + shadow.padPx * 2f).roundToInt().coerceAtLeast(1),
                                    (h + shadow.padPx * 2f).roundToInt().coerceAtLeast(1),
                                ),
                                alpha = 0.30f,
                                filterQuality = androidx.compose.ui.graphics.FilterQuality.Low,
                            )
                        }
                        drawRoundRect(
                            color = Color.White.copy(alpha = 0.10f),
                            cornerRadius = CornerRadius(radius),
                            size = androidx.compose.ui.geometry.Size(w, h),
                        )
                        drawRoundRect(
                            brush = rim,
                            cornerRadius = CornerRadius(radius),
                            size = androidx.compose.ui.geometry.Size(w, h),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = strokePx),
                        )
                        drawContent()
                    }
                }
                .onGloballyPositioned { barCoordsRef[0] = it }
                .focusRequester(chipsRequester)
                .focusProperties {
                    left = FocusRequester.Cancel
                    right = FocusRequester.Cancel
                    up = FocusRequester.Cancel
                    down = FocusRequester.Cancel
                }
                .onFocusChanged { chipsFocused = it.isFocused }
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown) {
                        when (event.key) {
                            Key.DirectionLeft -> {
                                if (event.nativeKeyEvent.repeatCount == 0) selectCategory(categoryIndex - 1)
                                true
                            }
                            Key.DirectionRight -> {
                                if (event.nativeKeyEvent.repeatCount == 0) selectCategory(categoryIndex + 1)
                                true
                            }
                            Key.DirectionDown -> {
                                if (event.nativeKeyEvent.repeatCount == 0) enterGrid()
                                true
                            }
                            Key.Enter, Key.DirectionCenter -> {
                                if (event.nativeKeyEvent.repeatCount == 0) enterGrid()
                                true
                            }
                            Key.DirectionUp -> {
                                if (event.nativeKeyEvent.repeatCount == 0) {
                                    runCatching { dimRequester.requestFocus() }
                                }
                                true
                            }
                            else -> false
                        }
                    } else {
                        event.key == Key.Enter || event.key == Key.DirectionCenter ||
                            event.key == Key.DirectionLeft || event.key == Key.DirectionRight ||
                            event.key == Key.DirectionDown || event.key == Key.DirectionUp
                    }
                }
                .pointerInput(categoryIndex, categories.size) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull() ?: continue
                            if (change.position.x !in 0f..size.width.toFloat()) continue
                            val coords = barCoordsRef[0]
                            val rootPos = if (coords != null && coords.isAttached) {
                                coords.localToRoot(change.position)
                            } else {
                                change.position
                            }
                            when (event.type) {
                                PointerEventType.Enter -> {
                                    if (!pointerGuard.shouldAcceptEnter(rootPos)) continue
                                }
                                PointerEventType.Move -> pointerGuard.onPointerMove(rootPos)
                                PointerEventType.Press -> {
                                    if (!change.pressed) continue
                                }
                                else -> continue
                            }
                            val idx = ((change.position.x / size.width) * categories.size)
                                .toInt()
                                .coerceIn(0, categories.lastIndex)
                            if (!chipsFocused) {
                                chipsFocused = true
                                runCatching { chipsRequester.requestFocus() }
                            }
                            if (idx != categoryIndex) selectCategory(idx)
                        }
                    }
                }
                .focusable(),
        ) {
            Box(
                modifier = Modifier
                    .offset(x = 3.dp, y = 3.dp)
                    .width(slotWidth)
                    .height(25.2.dp)
                    .graphicsLayer {
                        translationX = pillOffsetPx
                        alpha = pillAlpha
                    }
                    .background(Color.White, RoundedCornerShape(50)),
            )
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                categories.forEachIndexed { i, category ->
                    val on = i == categoryIndex
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = category.label,
                            color = when {
                                !on -> Color.White.copy(alpha = 0.75f)
                                chipsFocused -> Color(0xFF111111)
                                else -> Color(0xFFEEEEEE)
                            },
                            style = SettingsHintStyle.copy(
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                                letterSpacing = 0.sp,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .offset(
                    x = SettingsMetrics.WpLeft,
                    y = SettingsMetrics.WpGridTop,
                )
                .width(820.dp)
                .height(SettingsMetrics.WpViewHeight)
                .clipToBounds(),
        ) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(4),
                state = gridState,
                modifier = Modifier
                    .fillMaxSize()
                    .lunarWheelScroll(
                        state = gridState,
                        orientation = Orientation.Vertical,
                        pointerGuard = pointerGuard,
                        consumeOnlyIfCanScroll = false,
                        stepDp = 102.dp,
                    ),
                contentPadding = PaddingValues(0.dp),
                horizontalArrangement = Arrangement.spacedBy(SettingsMetrics.WpGap),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                itemsIndexed(
                    items = options,
                    key = { _, option -> "${categoryIndex}_${option.id}" },
                ) { index, option ->
                    val last = options.lastIndex
                    val selected = wallpaperMatches(selectedWallpaperId, option.id)
                    val shape = remember { RoundedCornerShape(11.dp) }
                    val gradient = remember(option.id) {
                        Brush.linearGradient(
                            option.gradient ?: listOf(Color(0xFF0A0F1E), Color(0xFF182033)),
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(SettingsMetrics.WpStep),
                    ) {
                        LunarInteractiveCard(
                            onClick = { configRepo.setWallpaper(option.id) },
                            modifier = Modifier.fillMaxWidth(),
                            shape = shape,
                            focusStrength = FocusStrength.LUNAR,
                            mediaMode = false,
                            tiltEnabled = false,
                            focusRequester = requesters[option.id],
                            focusProperties = {
                                left = FocusRequester.Cancel
                                right = FocusRequester.Cancel
                                up = FocusRequester.Cancel
                                down = FocusRequester.Cancel
                            },
                            onFocused = {
                                chipsFocused = false
                                if (focusedItemIndex != index) {
                                    focusedItemIndex = index
                                    onFocusChange(index)
                                }
                            },
                            onDirectionKey = { horizontal, toward ->
                                when {
                                    horizontal && toward < 0 -> {
                                        if (index % 4 != 0) moveItemFocus(index - 1)
                                        true
                                    }
                                    horizontal && toward > 0 -> {
                                        if (index % 4 != 3 && index + 1 <= last) moveItemFocus(index + 1)
                                        true
                                    }
                                    !horizontal && toward < 0 -> {
                                        if (index < 4) {
                                            runCatching { chipsRequester.requestFocus() }
                                        } else {
                                            moveItemFocus(index - 4)
                                        }
                                        true
                                    }
                                    else -> {
                                        if (index + 4 <= last) moveItemFocus(index + 4)
                                        true
                                    }
                                }
                            },
                            face = {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .aspectRatio(360f / 203f)
                                        .clip(shape),
                                ) {
                                    if (option.drawableRes != null) {
                                        Image(
                                            painter = painterResource(option.drawableRes),
                                            contentDescription = option.label,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .background(gradient),
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .background(
                                                Brush.verticalGradient(
                                                    listOf(
                                                        Color.White.copy(alpha = 0.06f),
                                                        Color.Transparent,
                                                        Color.Black.copy(alpha = 0.18f),
                                                    ),
                                                ),
                                            ),
                                    )
                                    if (selected) {
                                        Box(
                                            modifier = Modifier
                                                .align(Alignment.TopEnd)
                                                .padding(6.dp)
                                                .size(19.dp)
                                                .background(Color.White, CircleShape),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Check,
                                                contentDescription = "Selected",
                                                tint = Color(0xFF0F121C),
                                                modifier = Modifier.size(12.dp),
                                            )
                                        }
                                    }
                                }
                            },
                            below = { interaction ->
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(35.dp)
                                        .padding(top = 6.dp),
                                ) {
                                    Text(
                                        text = option.label,
                                        color = if (interaction.isActive) {
                                            Color(0xFFEEEEEE)
                                        } else {
                                            Color(0xFFAAAAAA)
                                        },
                                        style = TextStyle(
                                            fontFamily = LunarFontFamily,
                                            fontWeight = FontWeight.Normal,
                                            fontSize = 11.sp,
                                            lineHeight = 13.2.sp,
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

private fun gridDestination(
    index: Int,
    total: Int,
    columns: Int,
    horizontal: Boolean,
    toward: Int,
): Int? {
    if (index !in 0 until total) return null
    return if (horizontal) {
        val col = index % columns
        val nextCol = col + toward
        if (nextCol !in 0 until columns) null else (index + toward).takeIf { it in 0 until total }
    } else {
        (index + toward * columns).takeIf { it in 0 until total }
    }
}

@Composable
private fun ChooseAppsGridSettingsPage(
    rowId: String,
    config: HomeConfig,
    apps: List<AppEntry>,
    configRepo: ConfigRepository,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    onBack: () -> Unit,
    pageKey: String,
    reordering: Boolean,
    onReorderingChange: (Boolean) -> Unit,
    heldKey: String?,
    onHeldKeyChange: (String?) -> Unit,
) {
    val row = config.rows.firstOrNull { it.id == rowId }
    if (row == null) {
        LaunchedEffect(rowId) { onBack() }
        return
    }
    val kind = row.kind as? RowKind.AppsRow
    val selectedPackages = kind?.appPackages.orEmpty()
    val hiddenPackageSet = remember(config.hiddenApps) { config.hiddenApps.toSet() }
    val availableApps = remember(apps, hiddenPackageSet) {
        if (hiddenPackageSet.isEmpty()) apps else apps.filterNot { it.packageName in hiddenPackageSet }
    }
    val selectedApps = remember(selectedPackages, availableApps) {
        val byPackage = availableApps.associateBy { it.packageName }
        selectedPackages.mapNotNull { byPackage[it] }
    }
    val items = if (reordering) selectedApps else availableApps

    val density = LocalDensity.current
    val pointerGuard = LocalPointerGuard.current
    val scope = rememberCoroutineScope()
    val gridState = rememberLazyGridState()
    val travelTracker = LocalFocusTravel.current
    val requesters = remember(pageKey) { mutableMapOf<String, FocusRequester>() }
    items.forEach { app ->
        requesters.getOrPut(app.packageName) { FocusRequester() }
    }
    val buttonRequester = remember { FocusRequester() }
    var buttonFocused by remember { mutableStateOf(false) }
    var lastFocusedKey by remember(rowId) { mutableStateOf<String?>(null) }
    var heldOriginal by remember(rowId) { mutableStateOf<List<String>?>(null) }
    val tileBounds = remember(pageKey) { mutableMapOf<String, Rect>() }
    val draggingKeyRef = remember(pageKey) { arrayOfNulls<String>(1) }
    val dragOrderRef = remember(pageKey) { arrayOfNulls<MutableList<String>>(1) }
    val dragOriginalRef = remember(pageKey) { arrayOfNulls<List<String>>(1) }

    val columns = 6
    val stepPx = with(density) { SettingsMetrics.GridStep.toPx() }
    val viewportPx = with(density) { SettingsMetrics.GridViewHeight.toPx() }
    val endRoomPx = with(density) { SettingsMetrics.GridEndRoom.toPx() }
    val gridTopPadPx = with(density) { 8.dp.toPx() }

    fun currentScrollPx(): Float {
        val info = gridState.layoutInfo.visibleItemsInfo.minByOrNull { it.index } ?: return 0f
        return (info.index / columns) * stepPx + gridTopPadPx - info.offset.y.toFloat()
    }

    fun targetScrollPx(index: Int, count: Int): Float {
        if (count <= 0) return 0f
        val total = ((count + columns - 1) / columns) * stepPx
        if (total <= viewportPx) return 0f
        val row = index / columns
        return (row * stepPx - (viewportPx - stepPx) / 2f)
            .coerceIn(0f, (total - viewportPx + endRoomPx).coerceAtLeast(0f))
    }

    fun requestFocusWhenReady(pkg: String) {
        val immediate = requesters[pkg]?.let { runCatching { it.requestFocus() }.isSuccess } == true
        if (immediate) return
        scope.launch {
            var attempts = 0
            while (attempts < 30) {
                withFrameNanos {}
                val req = requesters[pkg]
                if (req != null && runCatching { req.requestFocus() }.isSuccess) break
                attempts++
            }
        }
    }

    fun scrollToIndex(index: Int, count: Int) {
        val delta = targetScrollPx(index, count) - currentScrollPx()
        if (abs(delta) <= 0.5f) return
        scope.launch {
            runCatching {
                gridState.animateScrollBy(
                    value = delta,
                    animationSpec = tween(durationMillis = 260, easing = dev.lunar.launcher.ui.theme.EaseScroll),
                )
            }
        }
    }

    fun focusItem(target: Int) {
        if (items.isEmpty()) return
        val index = target.coerceIn(0, items.lastIndex)
        onFocusChange(index)
        val pkg = items[index].packageName
        lastFocusedKey = pkg
        scrollToIndex(index, items.size)
        requestFocusWhenReady(pkg)
    }

    fun focusGridFromButton() {
        if (items.isEmpty()) return
        val index = focusedIndex.coerceIn(0, items.lastIndex)
        focusItem(index)
    }

    fun toggleReorderMode(pickKey: String? = null) {
        if (reordering) {
            onHeldKeyChange(null)
            heldOriginal = null
            draggingKeyRef[0] = null
            dragOrderRef[0] = null
            dragOriginalRef[0] = null
            onReorderingChange(false)
            val targetList = availableApps
            val targetKey = lastFocusedKey?.takeIf { key -> targetList.any { it.packageName == key } }
                ?: targetList.firstOrNull()?.packageName
            val targetIndex = if (targetKey != null) {
                targetList.indexOfFirst { it.packageName == targetKey }.coerceAtLeast(0)
            } else {
                0
            }
            onFocusChange(targetIndex)
            if (targetKey != null) lastFocusedKey = targetKey
        } else {
            if (pickKey != null) {
                heldOriginal = selectedPackages
                onHeldKeyChange(pickKey)
            } else {
                onHeldKeyChange(null)
                heldOriginal = null
            }
            onReorderingChange(true)
            val targetKey = pickKey
                ?: lastFocusedKey?.takeIf { key -> selectedApps.any { it.packageName == key } }
                ?: selectedApps.firstOrNull()?.packageName
            val targetIndex = if (targetKey != null) {
                selectedApps.indexOfFirst { it.packageName == targetKey }.coerceAtLeast(0)
            } else {
                0
            }
            onFocusChange(targetIndex)
            if (targetKey != null) lastFocusedKey = targetKey
        }
    }

    fun startMouseDrag(pkg: String, index: Int) {
        draggingKeyRef[0] = pkg
        if (heldKey == null) {
            heldOriginal = selectedPackages
            dragOriginalRef[0] = selectedPackages
        }
        onHeldKeyChange(pkg)
        lastFocusedKey = pkg
        val visibleOrder = items.map { it.packageName }
        dragOrderRef[0] = (visibleOrder + selectedPackages.filterNot { it in visibleOrder }).toMutableList()
        onFocusChange(index)
    }

    fun updateMouseDrag(rootPos: Offset) {
        val draggedPkg = draggingKeyRef[0] ?: return
        val order = dragOrderRef[0] ?: return
        val targetPkg = tileBounds.entries.firstOrNull { (key, rect) ->
            key != draggedPkg && key in order && rect.contains(rootPos)
        }?.key ?: return
        val from = order.indexOf(draggedPkg)
        val to = order.indexOf(targetPkg)
        if (from < 0 || to < 0 || from == to) return
        val moved = order.removeAt(from)
        order.add(to, moved)
        configRepo.setRowApps(rowId, order.toList())
        onFocusChange(to.coerceAtLeast(0))
        lastFocusedKey = draggedPkg
    }

    fun endMouseDrag() {
        draggingKeyRef[0] = null
        dragOrderRef[0] = null
        dragOriginalRef[0] = null
        onHeldKeyChange(null)
        heldOriginal = null
    }

    BackHandler(enabled = reordering || heldKey != null) {
        if (heldKey != null) {
            val original = heldOriginal
            if (original != null) configRepo.setRowApps(rowId, original)
            val restoreIndex = original?.indexOf(heldKey) ?: 0
            draggingKeyRef[0] = null
            dragOrderRef[0] = null
            dragOriginalRef[0] = null
            onHeldKeyChange(null)
            heldOriginal = null
            if (original != null && restoreIndex >= 0) onFocusChange(restoreIndex)
        } else if (reordering) {
            onReorderingChange(false)
            onHeldKeyChange(null)
            heldOriginal = null
        }
    }

    LaunchedEffect(pageKey, reordering, items.size) {
        withFrameNanos {}
        if (items.isEmpty()) {
            if (reordering || availableApps.isEmpty()) {
                runCatching { buttonRequester.requestFocus() }
            }
            return@LaunchedEffect
        }
        if (buttonFocused) return@LaunchedEffect
        val targetKey = lastFocusedKey?.takeIf { key -> items.any { it.packageName == key } }
        val target = if (targetKey != null) {
            items.indexOfFirst { it.packageName == targetKey }.coerceAtLeast(0)
        } else {
            focusedIndex.coerceIn(0, items.lastIndex)
        }
        if (target != focusedIndex) onFocusChange(target)
        val pkg = items[target].packageName
        lastFocusedKey = pkg
        scrollToIndex(target, items.size)
        requestFocusWhenReady(pkg)
    }

    val hint = when {
        heldKey != null -> "Arrows move held app · OK puts it down · Back cancels"
        reordering -> "Hold OK to pick up · Drag with mouse · OK puts down · Back exits"
        else -> "OK adds or removes · Hold OK to re-order · Back returns"
    }

    Box(modifier = Modifier.fillMaxSize()) {
        SettingsScreenHeader(title = "Apps", hint = hint, left = SettingsMetrics.GridLeft)
        LunarPillButton(
            text = if (reordering) "Done" else "Re-order apps",
            onClick = { toggleReorderMode() },
            onLongClick = { toggleReorderMode() },
            selected = reordering,
            focusRequester = buttonRequester,
            focusProperties = {
                left = FocusRequester.Cancel
                right = FocusRequester.Cancel
                up = FocusRequester.Cancel
                down = FocusRequester.Cancel
            },
            onNavigateDown = { focusGridFromButton() },
            onFocusState = { buttonFocused = it },
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(end = 91.dp, top = 45.dp),
        )
        Box(
            modifier = Modifier
                .offset(x = SettingsMetrics.GridLeft, y = SettingsMetrics.GridContentTop)
                .width(SettingsMetrics.GridRight - SettingsMetrics.GridLeft)
                .height(SettingsMetrics.GridViewHeight)
                .clipToBounds(),
        ) {
            if (items.isEmpty()) {
                Text(
                    text = if (reordering) "Nothing on the home screen yet." else "No installed apps found.",
                    color = Color.White.copy(alpha = 0.55f),
                    style = SettingsHintStyle,
                    modifier = Modifier.padding(top = 8.dp),
                )
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columns),
                    state = gridState,
                    modifier = Modifier
                        .fillMaxSize()
                        .lunarWheelScroll(
                            state = gridState,
                            orientation = Orientation.Vertical,
                            pointerGuard = pointerGuard,
                            consumeOnlyIfCanScroll = false,
                            stepDp = 92.7.dp,
                        ),
                    contentPadding = PaddingValues(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(SettingsMetrics.GridGap),
                    verticalArrangement = Arrangement.spacedBy(0.dp),
                ) {
                    itemsIndexed(
                        items = items,
                        key = { _, app -> app.packageName },
                    ) { index, app ->
                        val pkg = app.packageName
                        val requester = requesters.getOrPut(pkg) { FocusRequester() }
                        val included = pkg in selectedPackages
                        val held = reordering && heldKey == pkg
                        val shape = remember { RoundedCornerShape(17.dp) }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(SettingsMetrics.GridStep)
                                .animateItem(
                                    fadeInSpec = null,
                                    fadeOutSpec = null,
                                    placementSpec = spring(dampingRatio = 0.78f, stiffness = 420f),
                                ),
                        ) {
                            AppGridTile(
                                app = app,
                                shape = shape,
                                requester = requester,
                                focusProperties = {
                                    left = FocusRequester.Cancel
                                    right = FocusRequester.Cancel
                                    up = FocusRequester.Cancel
                                    down = FocusRequester.Cancel
                                },
                                onLongClick = {
                                    when {
                                        !reordering -> toggleReorderMode(
                                            pickKey = pkg.takeIf { it in selectedPackages },
                                        )
                                        heldKey == null -> {
                                            heldOriginal = selectedPackages
                                            onHeldKeyChange(pkg)
                                            lastFocusedKey = pkg
                                        }
                                        heldKey == pkg -> {
                                            onHeldKeyChange(null)
                                            heldOriginal = null
                                        }
                                        else -> {
                                            heldOriginal = selectedPackages
                                            onHeldKeyChange(pkg)
                                            lastFocusedKey = pkg
                                        }
                                    }
                                },
                                onDirectionKey = { horizontal, toward ->
                                    if (reordering && heldKey != null) {
                                        val heldIdx = items.indexOfFirst { it.packageName == heldKey }
                                        if (heldIdx >= 0) {
                                            val dest = gridDestination(heldIdx, items.size, columns, horizontal, toward)
                                            if (dest != null && dest != heldIdx) {
                                                val order = items.map { it.packageName }.toMutableList()
                                                val moved = order.removeAt(heldIdx)
                                                order.add(dest, moved)
                                                configRepo.setRowApps(rowId, order)
                                                onFocusChange(dest)
                                                lastFocusedKey = heldKey
                                                requestFocusWhenReady(heldKey)
                                            }
                                        }
                                        true
                                    } else if (!horizontal && toward < 0 && index < columns) {
                                        runCatching { buttonRequester.requestFocus() }
                                        true
                                    } else {
                                        val dest = gridDestination(index, items.size, columns, horizontal, toward)
                                        if (dest != null) {
                                            travelTracker.noteDirection(horizontal, toward)
                                            focusItem(dest)
                                        }
                                        true
                                    }
                                },
                                onFocused = {
                                    lastFocusedKey = pkg
                                    if (focusedIndex != index) onFocusChange(index)
                                },
                                onClick = {
                                    if (reordering) {
                                        lastFocusedKey = pkg
                                        if (heldKey == pkg) {
                                            onHeldKeyChange(null)
                                            heldOriginal = null
                                        } else {
                                            if (heldKey == null) heldOriginal = selectedPackages
                                            onHeldKeyChange(pkg)
                                        }
                                    } else {
                                        if (pkg in selectedPackages) {
                                            configRepo.removeAppFromRow(rowId, pkg)
                                        } else {
                                            configRepo.addAppToRow(rowId, pkg)
                                        }
                                    }
                                },
                                included = included,
                                reorderMode = reordering,
                                held = held,
                                focusStrength = FocusStrength.STRONG,
                                tiltEnabled = false,
                                modifier = Modifier.onGloballyPositioned { coords ->
                                    tileBounds[pkg] = coords.boundsInRoot()
                                },
                                onDragStart = if (reordering) {
                                    { startMouseDrag(pkg, index) }
                                } else {
                                    null
                                },
                                onDrag = if (reordering) {
                                    { position -> updateMouseDrag(position) }
                                } else {
                                    null
                                },
                                onDragEnd = if (reordering) {
                                    { endMouseDrag() }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}

private val SettingsGreyscaleFilter = ColorFilter.colorMatrix(
    ColorMatrix(
        floatArrayOf(
            0.213f, 0.715f, 0.072f, 0f, 0f,
            0.213f, 0.715f, 0.072f, 0f, 0f,
            0.213f, 0.715f, 0.072f, 0f, 0f,
            0f, 0f, 0f, 1f, 0f,
        ),
    ),
)

@Composable
private fun AppGridTile(
    app: AppEntry,
    shape: Shape,
    requester: FocusRequester,
    focusProperties: (FocusProperties.() -> Unit),
    onLongClick: () -> Unit,
    onDirectionKey: (Boolean, Int) -> Boolean,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    included: Boolean,
    reorderMode: Boolean,
    held: Boolean,
    focusStrength: FocusStrength,
    tiltEnabled: Boolean,
    modifier: Modifier = Modifier,
    onDragStart: (() -> Unit)? = null,
    onDrag: ((Offset) -> Unit)? = null,
    onDragEnd: (() -> Unit)? = null,
) {
    val grey = !reorderMode && !included
    val greyAccent = remember(app.accentColor) {
        val c = Color(app.accentColor)
        val g = (0.299f * c.red + 0.587f * c.green + 0.114f * c.blue).coerceIn(0f, 1f)
        Color(g, g, g, 1f)
    }
    val backgroundBrush = remember(app.accentColor) {
        Brush.linearGradient(
            colors = listOf(
                lerp(Color(app.accentColor), Color.White, 0.18f),
                lerp(Color(app.accentColor), Color.Black, 0.58f),
            ),
        )
    }
    val greyBackgroundBrush = remember(greyAccent) {
        Brush.linearGradient(
            colors = listOf(
                lerp(greyAccent, Color.White, 0.18f),
                lerp(greyAccent, Color.Black, 0.58f),
            ),
        )
    }
    val overlayBrush = remember {
        Brush.verticalGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.10f),
                Color.Transparent,
                Color.Black.copy(alpha = 0.22f),
            ),
        )
    }
    LunarInteractiveCard(
        onClick = onClick,
        onLongClick = onLongClick,
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        focusStrength = focusStrength,
        mediaMode = false,
        tiltEnabled = tiltEnabled,
        focusRequester = requester,
        focusProperties = focusProperties,
        onFocused = onFocused,
        onDirectionKey = onDirectionKey,
        onDragStart = onDragStart?.let { cb -> { _, _ -> cb() } },
        onDrag = onDrag,
        onDragEnd = onDragEnd,
        face = {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(236f / 142f),
            ) {
                if (held) {
                    Box(
                        modifier = Modifier
                            .matchParentSize()
                            .graphicsLayer {
                                scaleX = 1.12f
                                scaleY = 1.12f
                            }
                            .background(Color(0xFFEEEEEE), RoundedCornerShape(20.dp)),
                    )
                }
                Box(
                    modifier = Modifier
                        .matchParentSize()
                        .graphicsLayer {
                            alpha = if (grey) 0.75f else 1f
                            val s = if (held) 1.05f else 1f
                            scaleX = s
                            scaleY = s
                        }
                        .clip(shape)
                        .background(if (grey) greyBackgroundBrush else backgroundBrush),
                ) {
                    val banner = app.bannerBitmap
                    val icon = app.iconBitmap
                    val imageFilter = if (grey) SettingsGreyscaleFilter else null
                    when {
                    banner != null -> {
                        Image(
                            bitmap = banner,
                            contentDescription = app.label,
                            contentScale = ContentScale.Crop,
                            colorFilter = imageFilter,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    icon != null -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(42.dp)
                                    .background(Color.Black.copy(alpha = 0.16f), RoundedCornerShape(12.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                Image(
                                    bitmap = icon,
                                    contentDescription = app.label,
                                    contentScale = ContentScale.Fit,
                                    colorFilter = imageFilter,
                                    modifier = Modifier.size(32.dp),
                                )
                            }
                        }
                    }
                    else -> {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = app.label.firstOrNull()?.uppercase() ?: "?",
                                color = Color(0xFFEEEEEE),
                                style = TextStyle(
                                    fontFamily = LunarFontFamily,
                                    fontWeight = FontWeight.SemiBold,
                                    fontSize = 28.sp,
                                    lineHeight = 32.sp,
                                ),
                            )
                        }
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(overlayBrush),
                )
                    if (!reorderMode && included) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(6.dp)
                                .size(17.dp)
                                .background(Color(0xFFEEEEEE), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = "Included",
                                tint = Color(0xFF0F121C),
                                modifier = Modifier.size(10.dp),
                            )
                        }
                    }
                }
            }
        },
        below = { interaction ->
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(52.6.dp),
                contentAlignment = Alignment.TopCenter,
            ) {
                if (interaction.isActive || held) {
                    Text(
                        text = app.label,
                        color = Color(0xFFEEEEEE),
                        style = TextStyle(
                            fontFamily = LunarFontFamily,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 9.sp,
                            lineHeight = 10.35.sp,
                            letterSpacing = (-0.135).sp,
                            textAlign = TextAlign.Center,
                            shadow = Shadow(
                                color = Color.Black.copy(alpha = 0.55f),
                                offset = Offset(0f, 1f),
                                blurRadius = 7f,
                            ),
                        ),
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 11.dp),
                    )
                }
            }
        },
    )
}

@Composable
private fun ClockGroupSettingsPage(
    config: HomeConfig,
    configRepo: ConfigRepository,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    onBack: () -> Unit,
    pageKey: String,
) {
    val appearance = config.appearance
    val items = listOf(
        SettingsRowItem(
            key = "clock_show",
            title = "Show Clock",
            description = "Show the time in the top-left corner of Home.",
            icon = Icons.Outlined.Schedule,
            toggle = appearance.showClock,
            onClick = {
                configRepo.updateAppearance { it.copy(showClock = !it.showClock) }
            },
        ),
        SettingsRowItem(
            key = "clock_24h",
            title = "24-Hour Clock",
            description = "Use 24-hour time instead of AM/PM.",
            icon = Icons.Outlined.Schedule,
            toggle = appearance.use24HourClock,
            onClick = {
                configRepo.updateAppearance { it.copy(use24HourClock = !it.use24HourClock) }
            },
        ),
        SettingsRowItem(
            key = "clock_date",
            title = "Show Date",
            description = "Show today's date below the clock.",
            icon = Icons.Outlined.DateRange,
            toggle = appearance.showDate,
            onClick = {
                configRepo.updateAppearance { it.copy(showDate = !it.showDate) }
            },
        ),
        SettingsRowItem(
            key = "clock_labels",
            title = "Always show app names in Dock",
            description = "Keep app names visible under every Dock tile, even when not focused.",
            icon = Icons.Outlined.Visibility,
            toggle = appearance.alwaysShowLabels,
            onClick = {
                configRepo.updateAppearance { it.copy(alwaysShowLabels = !it.alwaysShowLabels) }
            },
        ),
    )
    SettingsListPage(
        title = "Appearance",
        subtitle = "Settings / Appearance",
        items = items,
        focusedIndex = focusedIndex,
        onFocusChange = onFocusChange,
        onBack = onBack,
        pageKey = pageKey,
        fallbackIcon = Icons.Outlined.Schedule,
    )
}

@Composable
private fun SystemGroupSettingsPage(
    channels: List<TvChannelInfo>,
    watchNextPrograms: List<MediaProgram>,
    hasTvPermission: Boolean,
    tvLoading: Boolean,
    tvRepo: TvChannelRepository,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    onBack: () -> Unit,
    pageKey: String,
    onRequestTvPermission: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onResetToDefaults: () -> Unit,
) {
    var resetConfirm by remember { mutableStateOf(false) }
    LaunchedEffect(resetConfirm) {
        if (resetConfirm) {
            kotlinx.coroutines.delay(4000)
            resetConfirm = false
        }
    }
    val channelWord = if (channels.size == 1) "channel" else "channels"
    val watchWord = if (watchNextPrograms.size == 1) "watch next" else "watch next"
    val refreshValue = if (tvLoading) {
        "Refreshing…"
    } else {
        "${channels.size} $channelWord · ${watchNextPrograms.size} $watchWord"
    }
    val context = LocalContext.current
    val isDefaultHome = remember(context) {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == context.packageName
    }
    val items = buildList {
        add(SettingsRowItem(
            key = "system_permission",
            title = "TV Listings Permission",
            value = if (hasTvPermission) "Granted" else "Tap to Grant",
            description = "Allow Lunar to read Android TV channels and Watch Next programs (READ_TV_LISTINGS).",
            icon = Icons.Outlined.Tv,
            showChevron = !hasTvPermission,
            onClick = {
                if (!hasTvPermission) {
                    onRequestTvPermission()
                } else {
                    tvRepo.updatePermissionState()
                    tvRepo.refresh()
                }
            },
        ))
        add(SettingsRowItem(
            key = "system_refresh",
            title = "Refresh Channels Now",
            value = refreshValue,
            description = "Query Android's TV provider again for fresh channels, programs and watch progress.",
            icon = Icons.Outlined.Refresh,
            onClick = {
                tvRepo.updatePermissionState()
                tvRepo.refresh()
            },
        ))
        if (!isDefaultHome) {
            add(SettingsRowItem(
                key = "system_accessibility",
                title = "Home Button Override (Accessibility)",
                value = "Open Settings",
                description = "Only needed for APK installs where Lunar cannot be set as the default Home app (no ADB). Not needed after the adb installer script.",
                icon = Icons.Outlined.Accessibility,
                showChevron = true,
                onClick = onOpenAccessibilitySettings,
            ))
        }
        add(SettingsRowItem(
            key = "system_reset",
            title = if (resetConfirm) "Click again to confirm reset" else "Reset Home to Defaults",
            value = if (resetConfirm) "Press again" else null,
            description = if (resetConfirm) {
                "This restores the bottom Favorites glass dock, Android TV Watch Next row and default look. Press again to reset."
            } else {
                "Restore the bottom Favorites glass dock, Android TV Watch Next row and look settings."
            },
            icon = Icons.Outlined.Refresh,
            danger = true,
            onClick = {
                if (resetConfirm) {
                    resetConfirm = false
                    onResetToDefaults()
                } else {
                    resetConfirm = true
                }
            },
        ))
    }
    SettingsListPage(
        title = "System & Launcher",
        subtitle = "Settings / System & Launcher",
        items = items,
        focusedIndex = focusedIndex,
        onFocusChange = onFocusChange,
        onBack = onBack,
        pageKey = pageKey,
        fallbackIcon = Icons.Outlined.Settings,
    )
}

@Composable
private fun HiddenAppsSettingsPage(
    config: HomeConfig,
    apps: List<AppEntry>,
    configRepo: ConfigRepository,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    onBack: () -> Unit,
    pageKey: String,
) {
    val hidden = config.hiddenApps.toSet()
    val sortedApps = remember(apps) {
        apps.filterNot { it.isSettingsEntry }
            .sortedBy { it.label.lowercase() }
    }
    val items = sortedApps.map { app ->
        val isHidden = app.packageName in hidden
        SettingsRowItem(
            key = "hidden_app:${app.packageName}",
            title = app.label.ifBlank { app.packageName },
            value = if (isHidden) "Hidden" else "Visible",
            description = if (isHidden) "Hidden on Home Screen" else "Visible on Home Screen",
            icon = Icons.Outlined.Apps,
            toggle = !isHidden,
            onClick = { configRepo.setAppHidden(app.packageName, !isHidden) },
        )
    }
    SettingsListPage(
        title = "Hidden Apps",
        subtitle = "Settings / Hidden Apps",
        items = items,
        focusedIndex = focusedIndex,
        onFocusChange = onFocusChange,
        onBack = onBack,
        pageKey = pageKey,
        fallbackIcon = Icons.Outlined.Visibility,
    )
}

@Composable
private fun UninstallAppsSettingsPage(
    apps: List<AppEntry>,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    onBack: () -> Unit,
    pageKey: String,
    onUninstallApp: (AppEntry) -> Unit,
) {
    val uninstallable = remember(apps) {
        apps.filter { it.isUninstallable && !it.isSettingsEntry }
            .sortedBy { it.label.lowercase() }
    }
    val items = uninstallable.map { app ->
        SettingsRowItem(
            key = "uninstall_app:${app.packageName}",
            title = app.label.ifBlank { app.packageName },
            value = "Uninstall",
            description = "Uninstall ${app.label.ifBlank { app.packageName }}",
            icon = Icons.Outlined.Delete,
            danger = true,
            onClick = { onUninstallApp(app) },
        )
    }
    SettingsListPage(
        title = "Uninstall Apps",
        subtitle = "Settings / Uninstall Apps",
        items = items,
        focusedIndex = focusedIndex,
        onFocusChange = onFocusChange,
        onBack = onBack,
        pageKey = pageKey,
        fallbackIcon = Icons.Outlined.Delete,
    )
}
