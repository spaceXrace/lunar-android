@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package dev.lunar.launcher.ui.settings

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.FormatListBulleted
import androidx.compose.material.icons.outlined.*
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.focus.*
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import dev.lunar.launcher.R
import dev.lunar.launcher.data.ConfigRepository
import dev.lunar.launcher.data.TvChannelRepository
import dev.lunar.launcher.model.*
import dev.lunar.launcher.ui.components.*
import dev.lunar.launcher.ui.glass.*
import dev.lunar.launcher.ui.motion.gridDestination
import dev.lunar.launcher.ui.theme.EaseScroll
import dev.lunar.launcher.ui.theme.LunarFontFamily
import kotlinx.coroutines.*
import kotlin.math.*

internal data class WallpaperOption(
    val id: String,
    val label: String,
    val drawableRes: Int? = null,
    val gradient: List<Color>? = null,
)

internal val WALLPAPER_OPTIONS = listOf(
    WallpaperOption("default_0", "Lunar 1", R.drawable.wallpaper_0),
    WallpaperOption("default_1", "Lunar 2", R.drawable.wallpaper_1),
    WallpaperOption("default_2", "Lunar 3", R.drawable.wallpaper_2),
    WallpaperOption("default_3", "Lunar 4", R.drawable.wallpaper_3),
    WallpaperOption("default_4", "Lunar 5", R.drawable.wallpaper_4),
    WallpaperOption("ambient_dark", "Dark", gradient = listOf(Color(0xFF0A0F1E), Color(0xFF3749A8), Color(0xFF7A3BBE))),
    WallpaperOption("ambient_midnight", "Midnight", gradient = listOf(Color(0xFF070B16), Color(0xFF2B47C7), Color(0xFF5A38B8))),
    WallpaperOption("ambient_ocean", "Ocean", gradient = listOf(Color(0xFF05121A), Color(0xFF1183BF), Color(0xFF15A6A8))),
)

internal data class WallpaperCategory(val id: String, val label: String, val options: List<WallpaperOption>)

internal val WALLPAPER_CATEGORIES = listOf(
    WallpaperCategory("ambient", "Ambient", WALLPAPER_OPTIONS.filter { it.drawableRes == null }),
    WallpaperCategory("lunar", "Lunar", WALLPAPER_OPTIONS.filter { it.drawableRes != null }),
)

internal fun wallpaperMatches(currentId: String, optionId: String): Boolean {
    val normalized = currentId.trim().lowercase()
    return normalized == optionId || normalized == optionId.replace("default_", "wallpaper_")
}

private data class DimOption(val label: String, val value: Float)

private val DIM_OPTIONS = listOf(
    DimOption("0%", 0f), DimOption("15%", 0.15f), DimOption("25%", 0.25f),
    DimOption("40%", 0.40f), DimOption("55%", 0.55f),
)

internal const val MAX_ITEMS_ALL = 500

internal data class SourceOption(
    val source: ChannelSource,
    val label: String,
    val description: String,
    val count: Int = 0,
)

internal fun providerLabel(packageName: String, apps: List<AppEntry>, channels: List<TvChannelInfo> = emptyList()): String {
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

internal fun friendlySourceName(source: ChannelSource, apps: List<AppEntry>, channels: List<TvChannelInfo>): String =
    when (source) {
        ChannelSource.WatchNextAll -> "Watch Next (All Providers)"
        is ChannelSource.ProviderContinueWatching ->
            "${providerLabel(source.packageName, apps, channels)} · Continue Watching"
        is ChannelSource.ProviderAllChannels ->
            "${providerLabel(source.packageName, apps, channels)} · All Channels"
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
    selectedSources: Set<ChannelSource> = emptySet(),
): List<SourceOption> {
    val options = ArrayList<SourceOption>()
    val allWatchNext = tvRepo.resolvePrograms(ChannelSource.WatchNextAll, channels, previewPrograms, watchNextPrograms)
    options.add(
        SourceOption(
            source = ChannelSource.WatchNextAll,
            label = "Watch Next (All Providers)",
            description = "Newest items from every app’s Watch Next queue.",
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
            if (count > 0 || source in selectedSources) {
                options.add(
                    SourceOption(
                        source = source,
                        label = "$label · Continue Watching",
                        description = "Continue Watching and Watch Next items from $label.",
                        count = count,
                    ),
                )
            }
        }
    channels.groupBy { it.packageName.ifBlank { it.appLabel } }
        .toList()
        .sortedBy { (_, list) -> (list.firstOrNull()?.appLabel ?: "").lowercase() }
        .forEach { (_, providerChannels) ->
            providerChannels.sortedBy { it.displayName.lowercase() }.forEach { channel ->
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
                } else displayName
                options.add(
                    SourceOption(
                        source = source,
                        label = label,
                        description = "Programs from $label.",
                        count = count,
                    ),
                )
            }
        }
    return options
}

private fun mergeStrategyLabel(strategy: MergeStrategy): String = when (strategy) {
    MergeStrategy.RECENT_FIRST -> "Newest First"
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
    onRequestTvPermission: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onUninstallApp: (AppEntry) -> Unit,
    onUninstallSelf: () -> Unit,
    onResetToDefaults: () -> Unit,
) {
    val pageKey = page.key()
    when (page) {
        SettingsPage.Root -> RootSettingsPage(config, focusedIndex, onFocusChange, onPush, pageKey)
        is SettingsPage.RowDetail -> RowDetailSettingsPage(
            page.rowId, config, apps, channels, previewPrograms, watchNextPrograms, tvRepo, configRepo,
            focusedIndex, onFocusChange, onBack, onPush, pageKey,
        )
        is SettingsPage.ChannelSourcePicker -> ChannelSourcePickerSettingsPage(
            page.rowId, config, apps, channels, previewPrograms, watchNextPrograms, tvRepo,
            configRepo, focusedIndex, onFocusChange, onPop, pageKey,
        )
        is SettingsPage.MixedSourcesPicker -> MixedSourcesPickerSettingsPage(
            page.rowId, config, apps, channels, previewPrograms, watchNextPrograms, tvRepo,
            configRepo, focusedIndex, onFocusChange, onBack, pageKey,
        )
        SettingsPage.WallpaperGrid -> WallpaperGridSettingsPage(config, configRepo, onFocusChange, onBack, pageKey)
        SettingsPage.ClockGroup -> ClockGroupSettingsPage(config, configRepo, focusedIndex, onFocusChange, pageKey)
        SettingsPage.AppsGroup -> AppsGroupSettingsPage(config, apps, focusedIndex, onFocusChange, onPush, pageKey)
        SettingsPage.SystemGroup -> SystemGroupSettingsPage(
            channels, watchNextPrograms, hasTvPermission, tvLoading, tvRepo, focusedIndex,
            onFocusChange, pageKey, onRequestTvPermission, onOpenAccessibilitySettings,
            onUninstallSelf, onResetToDefaults,
        )
        SettingsPage.HiddenApps -> HiddenAppsSettingsPage(config, apps, configRepo, focusedIndex, onFocusChange, pageKey)
        SettingsPage.UninstallApps -> UninstallAppsSettingsPage(apps, focusedIndex, onFocusChange, pageKey, onUninstallApp)
    }
}

@Composable
private fun RootSettingsPage(
    config: HomeConfig,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    onPush: (SettingsPage, Int) -> Unit,
    pageKey: String,
) {
    val latestOnPush = rememberUpdatedState(onPush)
    val suggestionsId = remember(config) {
        config.rows.firstOrNull { it.kind is RowKind.ChannelRow || it.kind is RowKind.MixedRow }?.id
            ?: ConfigRepository.ROW_ID_ANDROID_TV
    }
    val items = remember(suggestionsId) {
        listOf(
            SettingsRowItem(
                key = "root_wallpaper", title = "Wallpaper",
                description = "Choose a background and adjust its dimming.",
                icon = Icons.Outlined.Wallpaper, showChevron = true,
                onClick = { latestOnPush.value(SettingsPage.WallpaperGrid, 0) },
            ),
            SettingsRowItem(
                key = "root_clock", title = "Appearance",
                description = "Configure the clock, date and Dock labels.",
                icon = Icons.Outlined.Schedule, showChevron = true,
                onClick = { latestOnPush.value(SettingsPage.ClockGroup, 0) },
            ),
            SettingsRowItem(
                key = "root_rows", title = "Content Suggestions",
                description = "Choose what shows above the Dock and how cards look.",
                icon = Icons.AutoMirrored.Outlined.FormatListBulleted, showChevron = true,
                onClick = { latestOnPush.value(SettingsPage.RowDetail(suggestionsId), 0) },
            ),
            SettingsRowItem(
                key = "root_apps", title = "Apps",
                description = "Hide apps from Home and All Apps, or uninstall apps.",
                icon = Icons.Outlined.Apps, showChevron = true,
                onClick = { latestOnPush.value(SettingsPage.AppsGroup, 0) },
            ),
            SettingsRowItem(
                key = "root_system", title = "System",
                description = "TV channel access, refresh and reset.",
                icon = Icons.Outlined.Settings, showChevron = true,
                onClick = { latestOnPush.value(SettingsPage.SystemGroup, 0) },
            ),
        )
    }
    SettingsListPage("Settings", items, focusedIndex, onFocusChange, pageKey, Icons.Outlined.Tune)
}

@Composable
private fun RowDetailSettingsPage(
    rowId: String, config: HomeConfig, apps: List<AppEntry>, channels: List<TvChannelInfo>,
    previewPrograms: List<MediaProgram>, watchNextPrograms: List<MediaProgram>,
    tvRepo: TvChannelRepository, configRepo: ConfigRepository, focusedIndex: Int,
    onFocusChange: (Int) -> Unit, onBack: () -> Unit, onPush: (SettingsPage, Int) -> Unit, pageKey: String,
) {
    val row = config.rows.firstOrNull { it.id == rowId }
    if (row == null) {
        LaunchedEffect(rowId) { onBack() }
        return
    }
    val latestOnPush = rememberUpdatedState(onPush)
    val savedMixedSources = remember(rowId) { mutableStateOf<List<ChannelSource>?>(null) }
    val items = remember(row, apps, channels, previewPrograms, watchNextPrograms) {
        buildList {
            add(SettingsRowItem(
                key = "row_visible", title = "Show on Home",
                description = "Display content suggestions above the Dock.",
                icon = Icons.Outlined.Visibility, toggle = row.visible,
                onClick = { configRepo.setRowVisibility(rowId, !row.visible) },
            ))
            if (!row.visible) return@buildList
            val kind = row.kind
            if (kind is RowKind.AppsRow) return@buildList
            add(SettingsRowItem(
                key = "row_mode", title = "Mode",
                value = if (kind is RowKind.MixedRow) "Mixed Sources" else "Single Source",
                description = "Show one channel or blend several sources.",
                icon = Icons.Outlined.Layers,
                onClick = {
                    when (kind) {
                        is RowKind.ChannelRow -> {
                            val restored = savedMixedSources.value?.takeIf { it.isNotEmpty() } ?: listOf(kind.source)
                            configRepo.setRowKind(rowId, RowKind.MixedRow(restored, MergeStrategy.RECENT_FIRST))
                        }
                        is RowKind.MixedRow -> {
                            savedMixedSources.value = kind.sources
                            configRepo.setRowKind(rowId, RowKind.ChannelRow(kind.sources.firstOrNull() ?: ChannelSource.WatchNextAll))
                        }
                        is RowKind.AppsRow -> Unit
                    }
                },
            ))
            when (kind) {
                is RowKind.AppsRow -> Unit
                is RowKind.ChannelRow -> add(SettingsRowItem(
                    key = "row_content_source", title = "Source",
                    value = friendlySourceName(kind.source, apps, channels),
                    description = "Choose Watch Next, a provider’s Continue Watching or any TV channel.",
                    icon = Icons.Outlined.Tv, showChevron = true,
                    onClick = {
                        val options = buildSourceOptions(
                            apps, channels, previewPrograms, watchNextPrograms, tvRepo,
                            selectedSources = setOf(kind.source),
                        )
                        latestOnPush.value(
                            SettingsPage.ChannelSourcePicker(rowId),
                            options.indexOfFirst { it.source == kind.source }.coerceAtLeast(0),
                        )
                    },
                ))
                is RowKind.MixedRow -> {
                    add(SettingsRowItem(
                        key = "row_mixed_sources", title = "Sources", value = "${kind.sources.size} selected",
                        description = "Combine multiple providers and channels in one row.",
                        icon = Icons.Outlined.Layers, showChevron = true,
                        onClick = { latestOnPush.value(SettingsPage.MixedSourcesPicker(rowId), 0) },
                    ))
                    add(SettingsRowItem(
                        key = "row_merge_order", title = "Sort Order",
                        value = mergeStrategyLabel(kind.mergeStrategy),
                        description = "Arrange blended items by newest activity, interleaved or grouped.",
                        icon = Icons.Outlined.Reorder,
                        onClick = {
                            val order = listOf(MergeStrategy.RECENT_FIRST, MergeStrategy.INTERLEAVED, MergeStrategy.GROUPED)
                            configRepo.setRowKind(rowId, kind.copy(mergeStrategy = order[(order.indexOf(kind.mergeStrategy) + 1).mod(order.size)]))
                        },
                    ))
                    add(SettingsRowItem(
                        key = "row_provider_badges", title = "App Badges",
                        description = "Show the source app name on each card.",
                        icon = Icons.Outlined.Visibility, toggle = row.showProviderBadge,
                        onClick = { configRepo.updateRow(rowId) { it.copy(showProviderBadge = !it.showProviderBadge) } },
                    ))
                }
            }
            add(SettingsRowItem(
                key = "row_card_aspect", title = "Card Shape", value = cardAspectLabel(row.cardAspect),
                description = "Set the aspect ratio of suggestion cards.", icon = Icons.Outlined.AspectRatio,
                onClick = {
                    val order = listOf(
                        CardAspect.AUTO, CardAspect.LANDSCAPE_16_9, CardAspect.LUNAR_5_3,
                        CardAspect.POSTER_2_3, CardAspect.SQUARE_1_1,
                    )
                    configRepo.updateRow(rowId) { it.copy(cardAspect = order[(order.indexOf(row.cardAspect) + 1).mod(order.size)]) }
                },
            ))
            add(SettingsRowItem(
                key = "row_card_size", title = "Card Size", value = cardSizeLabel(row.cardSize),
                description = "Adjust how large suggestion cards appear.", icon = Icons.Outlined.Tune,
                onClick = {
                    val order = listOf(CardSize.COMPACT, CardSize.MEDIUM, CardSize.LARGE)
                    configRepo.updateRow(rowId) { it.copy(cardSize = order[(order.indexOf(row.cardSize) + 1).mod(order.size)]) }
                },
            ))
            add(SettingsRowItem(
                key = "row_max_items", title = "Max Items",
                value = if (row.maxItems >= MAX_ITEMS_ALL) "All" else row.maxItems.toString(),
                description = "Limit how many cards load in this row.", icon = Icons.Outlined.ViewModule,
                onClick = {
                    val options = listOf(8, 15, 25, MAX_ITEMS_ALL)
                    configRepo.updateRow(rowId) { it.copy(maxItems = options.firstOrNull { n -> n > row.maxItems } ?: options.first()) }
                },
            ))
            add(SettingsRowItem(
                key = "row_progress_bars", title = "Watch Progress",
                description = "Show playback progress along the bottom of cards.",
                icon = Icons.Outlined.PlayArrow, toggle = row.showProgressBar,
                onClick = { configRepo.updateRow(rowId) { it.copy(showProgressBar = !it.showProgressBar) } },
            ))
        }
    }
    SettingsListPage("Content Suggestions", items, focusedIndex, onFocusChange, pageKey, Icons.Outlined.Tune)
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
    pageKey: String,
) {
    val row = config.rows.firstOrNull { it.id == rowId }
    if (row == null) {
        LaunchedEffect(rowId) { onPop() }
        return
    }
    val currentSource = (row.kind as? RowKind.ChannelRow)?.source
    val options = remember(apps, channels, previewPrograms, watchNextPrograms, currentSource) {
        buildSourceOptions(
            apps, channels, previewPrograms, watchNextPrograms, tvRepo,
            selectedSources = currentSource?.let { setOf(it) } ?: emptySet(),
        )
    }
    val latestOnPop = rememberUpdatedState(onPop)
    val items = remember(options, currentSource) {
        options.map { option ->
            SettingsRowItem(
                key = "source_${sourceKey(option.source)}", title = option.label,
                value = "${option.count} ${if (option.count == 1) "item" else "items"}",
                description = option.description, icon = iconForSource(option.source),
                checked = currentSource == option.source,
                onClick = {
                    configRepo.setRowKind(rowId, RowKind.ChannelRow(option.source))
                    latestOnPop.value()
                },
            )
        }
    }
    SettingsListPage(
        "Content Source", items, focusedIndex, onFocusChange, pageKey, Icons.Outlined.Tv,
        emptyMessage = "No TV channels or Watch Next items found.",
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
    val selected = (row.kind as? RowKind.MixedRow)?.sources.orEmpty()
    val options = remember(apps, channels, previewPrograms, watchNextPrograms, selected) {
        buildSourceOptions(
            apps, channels, previewPrograms, watchNextPrograms, tvRepo,
            selectedSources = selected.toSet(),
        )
    }
    val items = remember(options, selected) {
        options.map { option ->
            val isSelected = option.source in selected
            SettingsRowItem(
                key = "mixed_${sourceKey(option.source)}", title = option.label,
                value = "${option.count} ${if (option.count == 1) "item" else "items"}",
                description = option.description, icon = iconForSource(option.source),
                checked = isSelected,
                onClick = {
                    val current = config.rows.firstOrNull { it.id == rowId }?.kind as? RowKind.MixedRow
                    if (current != null) {
                        if (isSelected) {
                            if (current.sources.size > 1) {
                                configRepo.setRowKind(
                                    rowId,
                                    current.copy(sources = current.sources.filterNot { it == option.source }),
                                )
                            }
                        } else {
                            configRepo.setRowKind(rowId, current.copy(sources = current.sources + option.source))
                        }
                    }
                },
            )
        }
    }
    SettingsListPage(
        "Mixed Sources", items, focusedIndex, onFocusChange, pageKey, Icons.Outlined.Layers,
        emptyMessage = "No TV channels or Watch Next items found.",
    )
}

@Composable
private fun AppsGroupSettingsPage(
    config: HomeConfig,
    apps: List<AppEntry>,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    onPush: (SettingsPage, Int) -> Unit,
    pageKey: String,
) {
    val latestOnPush = rememberUpdatedState(onPush)
    val hiddenCount = remember(config) { config.hiddenApps.size }
    val uninstallCount = remember(apps) { apps.count { it.isUninstallable && !it.isSettingsEntry } }
    val items = remember(hiddenCount, uninstallCount) {
        listOf(
            SettingsRowItem(
                key = "apps_hidden", title = "Hidden Apps", value = "$hiddenCount hidden",
                description = "Hide apps from Home and All Apps. Non-TV apps start hidden.",
                icon = Icons.Outlined.VisibilityOff, showChevron = true,
                onClick = { latestOnPush.value(SettingsPage.HiddenApps, 0) },
            ),
            SettingsRowItem(
                key = "apps_uninstall", title = "Uninstall Apps", value = "$uninstallCount apps",
                description = "Open Android’s uninstaller for installed apps.",
                icon = Icons.Outlined.Delete, showChevron = true,
                onClick = { latestOnPush.value(SettingsPage.UninstallApps, 0) },
            ),
        )
    }
    SettingsListPage("Apps", items, focusedIndex, onFocusChange, pageKey, Icons.Outlined.Apps)
}

@Composable
private fun WallpaperGridSettingsPage(
    config: HomeConfig, configRepo: ConfigRepository, onFocusChange: (Int) -> Unit,
    onBack: () -> Unit, pageKey: String,
) {
    val pointerGuard = LocalPointerGuard.current
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val controller = remember(pageKey) { ScrollFocusController() }
    val latestOnBack = rememberUpdatedState(onBack)
    val selectedWallpaperId = config.appearance.wallpaperId
    val selectedDim = DIM_OPTIONS.minByOrNull { abs(it.value - config.appearance.wallpaperDim) } ?: DIM_OPTIONS[2]
    val categories = WALLPAPER_CATEGORIES
    val initialCategory = remember {
        categories.indexOfFirst { cat -> cat.options.any { wallpaperMatches(selectedWallpaperId, it.id) } }.coerceAtLeast(0)
    }
    var categoryIndex by remember { mutableIntStateOf(initialCategory) }
    val options = categories[categoryIndex].options
    val initialIndex = remember(initialCategory) {
        categories[initialCategory].options.indexOfFirst { wallpaperMatches(selectedWallpaperId, it.id) }.coerceAtLeast(0)
    }
    var focusedItemIndex by remember { mutableIntStateOf(initialIndex.coerceIn(0, (options.size - 1).coerceAtLeast(0))) }
    var chipsFocused by remember { mutableStateOf(true) }
    val gridState = rememberLazyGridState()
    val chipsRequester = remember { FocusRequester() }
    val dimRequester = remember { FocusRequester() }
    val barCoordsRef = remember { arrayOfNulls<LayoutCoordinates>(1) }
    val requesters = remember(categoryIndex) { options.associate { it.id to FocusRequester() } }
    val stepPx = with(density) { SettingsMetrics.WpStep.toPx() }
    val viewportPx = with(density) { SettingsMetrics.WpViewHeight.toPx() }
    val wpPadX = 24.dp
    val wpPadTop = 20.dp
    val wpPadBottom = 16.dp
    val wpPadTopPx = with(density) { wpPadTop.toPx() }
    val logicalItemRef = remember(categoryIndex) { intArrayOf(focusedItemIndex) }
    val pendingFocusIdRef = remember(categoryIndex) { arrayOfNulls<String>(1) }
    fun currentScrollPx(): Float {
        val info = gridState.layoutInfo.visibleItemsInfo.minByOrNull { it.index } ?: return 0f
        return (info.index / 4) * stepPx - (info.offset.y.toFloat() - wpPadTopPx)
    }
    fun targetScrollPx(index: Int, count: Int): Float {
        if (count <= 0) return 0f
        val total = ((count + 3) / 4) * stepPx
        if (total <= viewportPx) return 0f
        return (index / 4 * stepPx - (viewportPx - stepPx) / 2f).coerceIn(0f, (total - viewportPx).coerceAtLeast(0f))
    }
    fun moveItemFocus(target: Int, isRepeat: Boolean = false) {
        if (options.isEmpty()) return
        val index = target.coerceIn(0, options.lastIndex)
        logicalItemRef[0] = index
        pendingFocusIdRef[0] = options[index].id
        if (index != focusedItemIndex) { focusedItemIndex = index; onFocusChange(index) }
        val delta = targetScrollPx(index, options.size) - currentScrollPx()
        val durationMs = if (isRepeat) 100 else 190
        controller.scroll(scope, delta, durationMs) { value, spec -> gridState.animateScrollBy(value, spec) }
        controller.focus(scope) { requesters[options[index].id] }
    }
    fun selectCategory(next: Int) {
        val index = next.coerceIn(0, categories.lastIndex)
        if (index == categoryIndex) return
        controller.cancelAll(); categoryIndex = index; focusedItemIndex = 0; onFocusChange(0)
        scope.launch { withFrameNanos {}; runCatching { gridState.scrollToItem(0) } }
    }
    fun enterGrid() {
        if (options.isEmpty()) return
        val index = logicalItemRef[0].coerceIn(0, options.lastIndex)
        logicalItemRef[0] = index
        pendingFocusIdRef[0] = options[index].id
        chipsFocused = false; onFocusChange(index)
        controller.focus(scope) { requesters[options[index].id] }
    }
    fun cycleWallpaperDim(delta: Int) {
        val next = DIM_OPTIONS[(DIM_OPTIONS.indexOf(selectedDim).coerceAtLeast(0) + delta).mod(DIM_OPTIONS.size)]
        configRepo.updateAppearance { it.copy(wallpaperDim = next.value) }
    }
    LaunchedEffect(pageKey) { controller.focus(scope, 24) { chipsRequester } }
    val barWidth = 820.dp
    val slotWidth = (barWidth - 6.dp) / categories.size.toFloat()
    val pillAlpha by animateFloatAsState(
        if (chipsFocused) 1f else 0.22f, tween(160, easing = SettingsEaseOut), label = "wallpaperChipAlpha",
    )
    val pillOffsetPx by animateFloatAsState(
        with(density) { slotWidth.toPx() } * categoryIndex, tween(160, easing = EaseScroll), label = "wallpaperChipOffset",
    )
    Box(modifier = Modifier.fillMaxSize()) {
        SettingsScreenHeader("Wallpaper", "Left/Right category · Up adjusts dim · Down browses", SettingsMetrics.WpLeft)
        LunarPillButton(
            text = "Dim ${selectedDim.label}",
            onClick = { cycleWallpaperDim(1) },
            onNavigateHorizontal = { delta -> cycleWallpaperDim(delta) },
            onNavigateDown = { runCatching { chipsRequester.requestFocus() } },
            focusRequester = dimRequester,
            modifier = Modifier.align(Alignment.TopEnd).padding(end = 91.dp, top = 45.dp),
        )
        Box(
            modifier = Modifier.offset(x = SettingsMetrics.WpLeft, y = SettingsMetrics.WpContentTop)
                .width(barWidth).height(SettingsMetrics.WpChipsHeight)
                .drawWithCache {
                    val w = size.width.coerceAtLeast(1f); val h = size.height.coerceAtLeast(1f); val radius = h / 2f
                    val shadow = GlassImages.softShadow(w.roundToInt(), h.roundToInt(), radius, 15.dp.toPx())
                    val offsetY = 7.5.dp.toPx(); val strokePx = 1.dp.toPx()
                    val rim = Brush.linearGradient(
                        0f to Color.White.copy(alpha = 0.42f), 0.4f to Color.White.copy(alpha = 0.08f),
                        1f to Color.Transparent, start = Offset.Zero, end = Offset(w, h),
                    )
                    onDrawWithContent {
                        if (chipsFocused) drawSoftShadow(shadow, w, h, offsetY)
                        drawRoundRect(Color.White.copy(alpha = 0.10f), cornerRadius = CornerRadius(radius), size = Size(w, h))
                        drawRoundRect(rim, cornerRadius = CornerRadius(radius), size = Size(w, h), style = Stroke(width = strokePx))
                        drawContent()
                    }
                }
                .onGloballyPositioned { barCoordsRef[0] = it }
                .focusRequester(chipsRequester)
                .focusProperties {
                    left = FocusRequester.Cancel; right = FocusRequester.Cancel
                    up = FocusRequester.Cancel; down = FocusRequester.Cancel
                }
                .onFocusChanged { chipsFocused = it.isFocused }
                .onPreviewKeyEvent { event ->
                    if (event.type == KeyEventType.KeyDown) {
                        when (event.key) {
                            Key.DirectionLeft -> { selectCategory(categoryIndex - 1); true }
                            Key.DirectionRight -> { selectCategory(categoryIndex + 1); true }
                            Key.DirectionDown -> { if (event.nativeKeyEvent.repeatCount == 0) enterGrid(); true }
                            Key.Enter, Key.DirectionCenter -> { if (event.nativeKeyEvent.repeatCount == 0) enterGrid(); true }
                            Key.DirectionUp -> {
                                if (event.nativeKeyEvent.repeatCount == 0) runCatching { dimRequester.requestFocus() }
                                true
                            }
                            else -> false
                        }
                    } else {
                        event.key == Key.Enter || event.key == Key.DirectionCenter || event.key == Key.DirectionLeft ||
                            event.key == Key.DirectionRight || event.key == Key.DirectionDown || event.key == Key.DirectionUp
                    }
                }
                .pointerInput(categories.size) {
                    awaitPointerEventScope {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            val change = event.changes.firstOrNull() ?: continue
                            if (change.position.x !in 0f..size.width.toFloat()) continue
                            val coords = barCoordsRef[0]
                            val rootPos = if (coords != null && coords.isAttached) coords.localToRoot(change.position) else change.position
                            when (event.type) {
                                PointerEventType.Press -> {
                                    if (!change.pressed || pointerGuard.isPointerHidden()) continue
                                    pointerGuard.onPointerMove(rootPos)
                                    if (!chipsFocused) { chipsFocused = true; runCatching { chipsRequester.requestFocus() } }
                                    selectCategory(((change.position.x / size.width) * categories.size).toInt().coerceIn(0, categories.lastIndex))
                                }
                                PointerEventType.Move -> pointerGuard.onPointerMove(rootPos)
                                else -> Unit
                            }
                        }
                    }
                }
                .focusable(),
        ) {
            Box(
                modifier = Modifier.offset(x = 3.dp, y = 3.dp).width(slotWidth).height(25.2.dp)
                    .graphicsLayer { translationX = pillOffsetPx; alpha = pillAlpha }
                    .background(Color.White, RoundedCornerShape(50)),
            )
            Row(modifier = Modifier.fillMaxSize().padding(horizontal = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                categories.forEachIndexed { i, category ->
                    val on = i == categoryIndex
                    Box(modifier = Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
                        Text(
                            category.label,
                            color = when {
                                !on -> Color.White.copy(alpha = 0.75f)
                                chipsFocused -> Color(0xFF111111)
                                else -> Color(0xFFEEEEEE)
                            },
                            style = SettingsHintStyle.copy(
                                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, letterSpacing = 0.sp,
                            ),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Box(
            modifier = Modifier.offset(x = SettingsMetrics.WpLeft - wpPadX, y = SettingsMetrics.WpGridTop - wpPadTop)
                .width(820.dp + wpPadX * 2).height(SettingsMetrics.WpViewHeight + wpPadTop + wpPadBottom)
                .clipToBounds()
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown || chipsFocused || options.isEmpty()) return@onPreviewKeyEvent false
                    val isRepeat = event.nativeKeyEvent.repeatCount > 0
                    val cur = logicalItemRef[0].coerceIn(0, options.lastIndex)
                    when (event.key) {
                        Key.DirectionLeft -> {
                            if (cur % 4 == 0) {
                                if (!isRepeat) latestOnBack.value()
                            } else {
                                gridDestination(cur, options.size, 4, 0, -1)?.let { moveItemFocus(it, isRepeat) }
                            }
                            true
                        }
                        Key.DirectionRight -> {
                            gridDestination(cur, options.size, 4, 0, 1)?.let { moveItemFocus(it, isRepeat) }
                            true
                        }
                        Key.DirectionUp -> {
                            if (cur < 4) {
                                if (!isRepeat) {
                                    pendingFocusIdRef[0] = null
                                    runCatching { chipsRequester.requestFocus() }
                                }
                            } else {
                                gridDestination(cur, options.size, 4, -1, 0)?.let { moveItemFocus(it, isRepeat) }
                            }
                            true
                        }
                        Key.DirectionDown -> {
                            gridDestination(cur, options.size, 4, 1, 0)?.let { moveItemFocus(it, isRepeat) }
                            true
                        }
                        else -> false
                    }
                },
        ) {
            LazyVerticalGrid(
                columns = GridCells.Fixed(4), state = gridState,
                modifier = Modifier.fillMaxSize().lunarWheelScroll(
                    state = gridState, orientation = Orientation.Vertical,
                    pointerGuard = pointerGuard, consumeOnlyIfCanScroll = false, stepDp = 102.dp,
                ),
                contentPadding = PaddingValues(start = wpPadX, end = wpPadX, top = wpPadTop, bottom = wpPadBottom),
                horizontalArrangement = Arrangement.spacedBy(SettingsMetrics.WpGap),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                itemsIndexed(items = options, key = { _, option -> "${categoryIndex}_${option.id}" }) { index, option ->
                    val selected = wallpaperMatches(selectedWallpaperId, option.id)
                    val shape = remember { RoundedCornerShape(11.dp) }
                    val gradient = remember(option.id) {
                        Brush.linearGradient(option.gradient ?: listOf(Color(0xFF0A0F1E), Color(0xFF182033)))
                    }
                    Column(modifier = Modifier.fillMaxWidth().height(SettingsMetrics.WpStep)) {
                        LunarInteractiveCard(
                            onClick = { configRepo.setWallpaper(option.id) },
                            modifier = Modifier.fillMaxWidth(), shape = shape, focusScale = 1.11f,
                            mediaMode = false, tiltEnabled = false,
                            focusRequester = requesters[option.id],
                            focusProperties = {
                                left = FocusRequester.Cancel; right = FocusRequester.Cancel
                                up = FocusRequester.Cancel; down = FocusRequester.Cancel
                            },
                            onFocused = {
                                chipsFocused = false
                                val pending = pendingFocusIdRef[0]
                                if (pending != null && pending != option.id) {
                                    // Ignore stale intermediate focus while a newer target is in flight.
                                } else {
                                    pendingFocusIdRef[0] = null
                                    logicalItemRef[0] = index
                                    if (focusedItemIndex != index) { focusedItemIndex = index; onFocusChange(index) }
                                }
                            },
                            onDirectionKey = null,
                            face = {
                                Box(modifier = Modifier.fillMaxWidth().aspectRatio(360f / 203f).clip(shape)) {
                                    if (option.drawableRes != null) {
                                        Image(painterResource(option.drawableRes), option.label, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                    } else Box(modifier = Modifier.fillMaxSize().background(gradient))
                                    Box(
                                        modifier = Modifier.fillMaxSize().background(
                                            Brush.verticalGradient(
                                                listOf(Color.White.copy(alpha = 0.06f), Color.Transparent, Color.Black.copy(alpha = 0.18f)),
                                            ),
                                        ),
                                    )
                                    if (selected) {
                                        Box(
                                            modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(19.dp)
                                                .background(Color.White, CircleShape),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(Icons.Rounded.Check, "Selected", tint = Color(0xFF0F121C), modifier = Modifier.size(12.dp))
                                        }
                                    }
                                }
                            },
                            below = { interaction ->
                                Box(modifier = Modifier.fillMaxWidth().height(35.dp).padding(top = 6.dp)) {
                                    Text(
                                        option.label,
                                        color = if (interaction.isActive) Color(0xFFEEEEEE) else Color(0xFFAAAAAA),
                                        style = TextStyle(
                                            fontFamily = LunarFontFamily, fontWeight = FontWeight.Normal,
                                            fontSize = 11.sp, lineHeight = 13.2.sp,
                                        ),
                                        maxLines = 1, overflow = TextOverflow.Ellipsis,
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

@Composable
private fun ClockGroupSettingsPage(
    config: HomeConfig,
    configRepo: ConfigRepository,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    pageKey: String,
) {
    val appearance = config.appearance
    val items = remember(appearance) {
        buildList {
            add(
                SettingsRowItem(
                    key = "clock_show", title = "Show Clock",
                    description = "Show the time in the top-left corner.",
                    icon = Icons.Outlined.Schedule, toggle = appearance.showClock,
                    onClick = { configRepo.updateAppearance { it.copy(showClock = !it.showClock) } },
                ),
            )
            if (appearance.showClock) {
                add(
                    SettingsRowItem(
                        key = "clock_24h", title = "24-Hour Time",
                        description = "Use 24-hour time instead of AM/PM.",
                        icon = Icons.Outlined.Schedule, toggle = appearance.use24HourClock,
                        onClick = { configRepo.updateAppearance { it.copy(use24HourClock = !it.use24HourClock) } },
                    ),
                )
            }
            add(
                SettingsRowItem(
                    key = "clock_date", title = "Show Date",
                    description = "Show today’s date in the top-left corner.",
                    icon = Icons.Outlined.DateRange, toggle = appearance.showDate,
                    onClick = { configRepo.updateAppearance { it.copy(showDate = !it.showDate) } },
                ),
            )
            add(
                SettingsRowItem(
                    key = "clock_labels", title = "Always Show Dock Labels",
                    description = "Keep app names visible below Dock icons.",
                    icon = Icons.Outlined.Visibility, toggle = appearance.alwaysShowLabels,
                    onClick = { configRepo.updateAppearance { it.copy(alwaysShowLabels = !it.alwaysShowLabels) } },
                ),
            )
        }
    }
    SettingsListPage("Appearance", items, focusedIndex, onFocusChange, pageKey, Icons.Outlined.Schedule)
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
    pageKey: String,
    onRequestTvPermission: () -> Unit,
    onOpenAccessibilitySettings: () -> Unit,
    onUninstallSelf: () -> Unit,
    onResetToDefaults: () -> Unit,
) {
    var resetConfirm by remember { mutableStateOf(false) }
    var uninstallConfirm by remember { mutableStateOf(false) }
    LaunchedEffect(resetConfirm) {
        if (resetConfirm) {
            delay(4000)
            resetConfirm = false
        }
    }
    LaunchedEffect(uninstallConfirm) {
        if (uninstallConfirm) {
            delay(4000)
            uninstallConfirm = false
        }
    }
    val latestOnRequestTvPermission = rememberUpdatedState(onRequestTvPermission)
    val latestOnOpenAccessibility = rememberUpdatedState(onOpenAccessibilitySettings)
    val latestOnUninstallSelf = rememberUpdatedState(onUninstallSelf)
    val latestOnReset = rememberUpdatedState(onResetToDefaults)
    val channelCount = channels.size
    val watchCount = watchNextPrograms.size
    val refreshValue = if (tvLoading) "Refreshing…" else {
        "$channelCount ${if (channelCount == 1) "channel" else "channels"} · " +
            "$watchCount ${if (watchCount == 1) "item" else "items"}"
    }
    val context = LocalContext.current
    val isDefaultHome = remember(context) {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        context.packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            ?.activityInfo?.packageName == context.packageName
    }
    val hasAlternateHome = remember(context) { hasAlternativeHomeLauncher(context) }
    val items = remember(
        hasTvPermission, tvLoading, refreshValue, isDefaultHome, resetConfirm,
        uninstallConfirm, hasAlternateHome,
    ) {
        buildList {
            if (!hasTvPermission) {
                add(
                    SettingsRowItem(
                        key = "system_permission", title = "TV Channel Access",
                        value = "Needed",
                        description = "Allow Lunar to read Android TV channels and Watch Next.",
                        icon = Icons.Outlined.Tv, showChevron = true,
                        onClick = { latestOnRequestTvPermission.value() },
                    ),
                )
            }
            add(
                SettingsRowItem(
                    key = "system_refresh", title = "Refresh Channels", value = refreshValue,
                    description = "Reload channels, programs and watch progress from Android TV.",
                    icon = Icons.Outlined.Refresh,
                    onClick = {
                        if (!tvLoading) {
                            tvRepo.updatePermissionState()
                            tvRepo.refresh()
                        }
                    },
                ),
            )
            if (!isDefaultHome) {
                add(
                    SettingsRowItem(
                        key = "system_accessibility", title = "Home Button", value = "Open Settings",
                        description = "Enable Lunar in Accessibility settings so the Home button returns here.",
                        icon = Icons.Outlined.Accessibility, showChevron = true,
                        onClick = { latestOnOpenAccessibility.value() },
                    ),
                )
            }
            add(
                SettingsRowItem(
                    key = "system_uninstall",
                    title = if (uninstallConfirm) "Select again to uninstall" else "Uninstall Lunar Launcher",
                    value = when {
                        uninstallConfirm -> "Confirm"
                        !hasAlternateHome -> "Backup Home needed"
                        else -> null
                    },
                    description = when {
                        !hasAlternateHome ->
                            "Enable another Home launcher (like Android TV Home) in Android Settings first — otherwise uninstalling would leave the Home screen blank."
                        uninstallConfirm ->
                            "Opens Android’s uninstaller. Home returns to your other launcher."
                        else ->
                            "Opens Android’s uninstaller and returns Home to your other launcher."
                    },
                    icon = Icons.Outlined.Delete, showChevron = true, danger = true,
                    onClick = {
                        if (!hasAlternateHome) {
                            val opened = runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }.isSuccess
                            if (opened) {
                                Toast.makeText(
                                    context,
                                    "Enable another Home launcher (Android TV Home) first",
                                    Toast.LENGTH_LONG,
                                ).show()
                            } else {
                                Toast.makeText(
                                    context,
                                    "Open Settings > Apps and enable another Home launcher first",
                                    Toast.LENGTH_LONG,
                                ).show()
                            }
                        } else if (uninstallConfirm) {
                            uninstallConfirm = false
                            latestOnUninstallSelf.value()
                        } else {
                            uninstallConfirm = true
                        }
                    },
                ),
            )
            add(
                SettingsRowItem(
                    key = "system_reset",
                    title = if (resetConfirm) "Select again to reset" else "Reset Home",
                    value = if (resetConfirm) "Confirm" else null,
                    description = if (resetConfirm) {
                        "Select again to reset everything to defaults."
                    } else "Restore default rows, wallpaper, clock, labels and hidden apps.",
                    icon = Icons.Outlined.Refresh, danger = true,
                    onClick = {
                        if (resetConfirm) {
                            resetConfirm = false
                            latestOnReset.value()
                        } else resetConfirm = true
                    },
                ),
            )
        }
    }
    SettingsListPage("System", items, focusedIndex, onFocusChange, pageKey, Icons.Outlined.Settings)
}

private fun hasAlternativeHomeLauncher(context: Context): Boolean {
    val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    val resolved = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.queryIntentActivities(
                homeIntent,
                PackageManager.ResolveInfoFlags.of(0L),
            )
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.queryIntentActivities(homeIntent, 0)
        }
    }.getOrNull().orEmpty()
    return resolved.any { resolveInfo ->
        val info = resolveInfo.activityInfo ?: return@any false
        val pkg = info.packageName ?: return@any false
        pkg != context.packageName &&
            info.name?.contains("FallbackHome") != true &&
            info.enabled &&
            (info.applicationInfo?.enabled ?: true)
    }
}

@Composable
private fun HiddenAppsSettingsPage(
    config: HomeConfig,
    apps: List<AppEntry>,
    configRepo: ConfigRepository,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    pageKey: String,
) {
    val hidden = remember(config.hiddenApps) { config.hiddenApps.toSet() }
    val sortedApps = remember(apps) { apps.filterNot { it.isSettingsEntry }.sortedBy { it.label.lowercase() } }
    val items = remember(sortedApps, hidden) {
        sortedApps.map { app ->
            val isHidden = app.packageName in hidden
            SettingsRowItem(
                key = "hidden_app:${app.packageName}",
                title = app.label.ifBlank { app.packageName },
                value = if (isHidden) "Hidden" else "Visible",
                description = if (isHidden) "Hidden from Home and All Apps." else "Shown on Home and in All Apps.",
                icon = Icons.Outlined.Apps,
                toggle = isHidden,
                onClick = { configRepo.setAppHidden(app.packageName, !isHidden) },
            )
        }
    }
    SettingsListPage(
        "Hidden Apps", items, focusedIndex, onFocusChange, pageKey, Icons.Outlined.VisibilityOff,
        emptyMessage = "No apps installed.",
    )
}

@Composable
private fun UninstallAppsSettingsPage(
    apps: List<AppEntry>,
    focusedIndex: Int,
    onFocusChange: (Int) -> Unit,
    pageKey: String,
    onUninstallApp: (AppEntry) -> Unit,
) {
    val uninstallable = remember(apps) {
        apps.filter { it.isUninstallable && !it.isSettingsEntry }.sortedBy { it.label.lowercase() }
    }
    val latestOnUninstall = rememberUpdatedState(onUninstallApp)
    val items = remember(uninstallable) {
        uninstallable.map { app ->
            val label = app.label.ifBlank { app.packageName }
            SettingsRowItem(
                key = "uninstall_app:${app.packageName}", title = label,
                description = "Open Android’s uninstaller for $label.",
                icon = Icons.Outlined.Delete, danger = true,
                onClick = { latestOnUninstall.value(app) },
            )
        }
    }
    SettingsListPage(
        "Uninstall Apps", items, focusedIndex, onFocusChange, pageKey, Icons.Outlined.Delete,
        emptyMessage = "No uninstallable apps found.",
    )
}
