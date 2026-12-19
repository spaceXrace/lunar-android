package dev.lunar.launcher.data

import android.content.Context
import android.util.AtomicFile
import android.util.Log
import dev.lunar.launcher.model.AppEntry
import dev.lunar.launcher.model.AppearanceConfig
import dev.lunar.launcher.model.CardAspect
import dev.lunar.launcher.model.CardSize
import dev.lunar.launcher.model.ChannelSource
import dev.lunar.launcher.model.HomeConfig
import dev.lunar.launcher.model.RowConfig
import dev.lunar.launcher.model.RowKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/**
 * Stores the user's home layout and appearance as JSON in app files.
 *
 * All mutations update [config] immediately and persist atomically in the background.
 */
class ConfigRepository(
    context: Context,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val appContext = context.applicationContext
    private val configFile = File(appContext.filesDir, CONFIG_FILE_NAME)
    private val atomicFile = AtomicFile(configFile)
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = true
    }

    private val stateLock = Any()
    private val writeMutex = Mutex()

    private val _config = MutableStateFlow(HomeConfig())
    val config: StateFlow<HomeConfig> = _config.asStateFlow()

    @Volatile
    private var configReady = false

    @Volatile
    private var knownApps: List<AppEntry> = emptyList()

    init {
        val loaded = readFromDisk()
        if (loaded != null) {
            val normalized = normalize(loaded)
            _config.value = normalized
            configReady = true
            if (normalized != loaded) persistAsync()
        }
    }

    // -----------------------------------------------------------------------
    // Persistence
    // -----------------------------------------------------------------------

    private fun readFromDisk(): HomeConfig? {
        if (!configFile.exists()) return null
        return try {
            val bytes = atomicFile.readFully()
            json.decodeFromString(
                HomeConfig.serializer(),
                String(bytes, Charsets.UTF_8),
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Could not read saved config: ${t.message}")
            null
        }
    }

    private fun writeToDisk(snapshot: HomeConfig) {
        try {
            val bytes = json.encodeToString(HomeConfig.serializer(), snapshot)
                .toByteArray(Charsets.UTF_8)
            val stream = atomicFile.startWrite()
            try {
                stream.write(bytes)
                stream.flush()
                atomicFile.finishWrite(stream)
            } catch (t: Throwable) {
                atomicFile.failWrite(stream)
                throw t
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not save config: ${t.message}")
        }
    }

    private fun persistAsync() {
        scope.launch {
            writeMutex.withLock {
                writeToDisk(_config.value)
            }
        }
    }

    /** Enforces the fixed 2-row layout (bottom 6-app Favorites dock + top suggestions row). */
    private fun normalize(config: HomeConfig): HomeConfig {
        val existingFav = config.rows.firstOrNull {
            it.id == ROW_ID_FAVORITES && it.kind is RowKind.AppsRow
        } ?: config.rows.firstOrNull { it.kind is RowKind.AppsRow }
        val favKind = (existingFav?.kind as? RowKind.AppsRow)
            ?.copy(includeAllApps = false, useGlassDock = true)
            ?: RowKind.AppsRow(appPackages = emptyList(), includeAllApps = false, useGlassDock = true)
        val favoritesRow = (existingFav ?: RowConfig(
            id = ROW_ID_FAVORITES,
            title = "Favorites",
            kind = favKind,
        )).copy(
            id = ROW_ID_FAVORITES,
            title = "Favorites",
            showTitle = false,
            visible = true,
            kind = favKind,
            cardAspect = CardAspect.LUNAR_5_3,
            cardSize = CardSize.MEDIUM,
            maxItems = 6,
            showProgressBar = false,
            showProviderBadge = false,
        )

        val suggestionsRow = config.rows.firstOrNull {
            it.kind is RowKind.ChannelRow || it.kind is RowKind.MixedRow
        }?.let { row ->
            val id = if (row.id.isBlank() || row.id == ROW_ID_FAVORITES) ROW_ID_ANDROID_TV else row.id
            row.copy(
                id = id,
                title = CONTENT_SUGGESTIONS_TITLE,
                showTitle = false,
            )
        } ?: RowConfig(
            id = ROW_ID_ANDROID_TV,
            title = CONTENT_SUGGESTIONS_TITLE,
            showTitle = false,
            visible = true,
            kind = RowKind.ChannelRow(ChannelSource.WatchNextAll),
            cardAspect = CardAspect.LANDSCAPE_16_9,
            cardSize = CardSize.MEDIUM,
            maxItems = 20,
            showProgressBar = true,
            showProviderBadge = true,
        )

        val rows = listOf(favoritesRow, suggestionsRow)
        val version = if (config.version < 2) 2 else config.version
        val appearance = if (config.appearance.favoriteDockCount != 6) {
            config.appearance.copy(favoriteDockCount = 6)
        } else {
            config.appearance
        }
        val hiddenApps = config.hiddenApps.filterNot { it == SELF_PACKAGE }.distinct()
        val trackedNonTvApps = config.trackedNonTvApps.distinct()
        val tvAppOrder = config.tvAppOrder.distinct()
        return if (
            rows == config.rows &&
            version == config.version &&
            appearance == config.appearance &&
            hiddenApps == config.hiddenApps &&
            trackedNonTvApps == config.trackedNonTvApps &&
            tvAppOrder == config.tvAppOrder
        ) {
            config
        } else {
            config.copy(
                version = version,
                rows = rows,
                appearance = appearance,
                hiddenApps = hiddenApps,
                trackedNonTvApps = trackedNonTvApps,
                tvAppOrder = tvAppOrder,
            )
        }
    }

    // -----------------------------------------------------------------------
    // Defaults
    // -----------------------------------------------------------------------

    /**
     * Default home screen: a bottom Favorites glass dock plus Android TV's aggregated
     * Watch Next collection on top. Rows gracefully show empty state until TvProvider data arrives.
     */
    fun buildDefaultConfig(apps: List<AppEntry>): HomeConfig {
        return HomeConfig(
            version = 3,
            rows = listOf(
                RowConfig(
                    id = ROW_ID_FAVORITES,
                    title = "Favorites",
                    showTitle = false,
                    visible = true,
                    kind = RowKind.AppsRow(
                        appPackages = smartDefaultFavorites(apps),
                        includeAllApps = false,
                        useGlassDock = true,
                    ),
                    cardAspect = CardAspect.LUNAR_5_3,
                    cardSize = CardSize.MEDIUM,
                    maxItems = 6,
                    showProgressBar = false,
                    showProviderBadge = false,
                ),
                RowConfig(
                    id = ROW_ID_ANDROID_TV,
                    title = CONTENT_SUGGESTIONS_TITLE,
                    showTitle = false,
                    visible = true,
                    kind = RowKind.ChannelRow(ChannelSource.WatchNextAll),
                    cardAspect = CardAspect.LANDSCAPE_16_9,
                    cardSize = CardSize.MEDIUM,
                    maxItems = 20,
                    showProgressBar = true,
                    showProviderBadge = true,
                ),
            ),
            appearance = AppearanceConfig(),
            hiddenApps = defaultHiddenNonTvApps(apps),
            trackedNonTvApps = defaultHiddenNonTvApps(apps),
        )
    }

    private fun defaultHiddenNonTvApps(apps: List<AppEntry>): List<String> {
        return apps.asSequence()
            .filter { !it.isLeanback && !it.isSettingsEntry && it.packageName != SELF_PACKAGE }
            .map { it.packageName }
            .distinct()
            .toList()
    }

    fun smartDefaultFavorites(apps: List<AppEntry>): List<String> {
        if (apps.isEmpty()) return emptyList()
        val available = apps.map { it.packageName }.toSet()
        val excluded = AppRepository.EXCLUDED_FROM_FAVORITES
        val favorites = ArrayList<String>(MAX_DEFAULT_FAVORITES)

        for (pkg in FAVORITE_PRIORITY) {
            if (favorites.size >= MAX_DEFAULT_FAVORITES) break
            if (pkg in available && pkg !in excluded && pkg !in favorites) {
                favorites.add(pkg)
            }
        }

        if (favorites.size < MAX_DEFAULT_FAVORITES) {
            for (app in apps) {
                if (favorites.size >= MAX_DEFAULT_FAVORITES) break
                if (app.isLeanback && app.packageName !in excluded && app.packageName !in favorites) {
                    favorites.add(app.packageName)
                }
            }
        }
        return favorites
    }

    fun setKnownApps(apps: List<AppEntry>) {
        knownApps = apps
    }

    /**
     * Applies the default layout once on first run (after apps have been discovered).
     * Never overwrites a saved config, even one where the user removed every row.
     */
    fun ensureInitialized(apps: List<AppEntry>) {
        if (apps.isNotEmpty()) knownApps = apps
        if (apps.isEmpty()) return
        var changed = false
        synchronized(stateLock) {
            var current = _config.value
            if (!configReady) {
                if (current.rows.isEmpty()) {
                    current = buildDefaultConfig(apps)
                    changed = true
                }
                _config.value = current
                configReady = true
            }
            current = _config.value
            if (current.version < 3) {
                val nonTv = defaultHiddenNonTvApps(apps)
                val hidden = (current.hiddenApps + nonTv)
                    .filterNot { it == SELF_PACKAGE }
                    .distinct()
                _config.value = current.copy(
                    version = 3,
                    hiddenApps = hidden,
                    trackedNonTvApps = (current.trackedNonTvApps + nonTv).distinct(),
                    rows = current.rows.map { it.copy(showTitle = false) },
                )
                changed = true
            }
            current = _config.value
            val detectedNonTv = defaultHiddenNonTvApps(apps)
            val newlySeenNonTv = detectedNonTv.filterNot { it in current.trackedNonTvApps }
            if (newlySeenNonTv.isNotEmpty()) {
                _config.value = current.copy(
                    hiddenApps = (current.hiddenApps + newlySeenNonTv).distinct(),
                    trackedNonTvApps = (current.trackedNonTvApps + newlySeenNonTv).distinct(),
                )
                changed = true
            }
        }
        if (changed) persistAsync()
    }

    /** Rebuilds the default layout for the given (or last known) apps. */
    fun resetToDefaults(apps: List<AppEntry> = knownApps) {
        if (apps.isNotEmpty()) knownApps = apps
        val targetApps = apps.ifEmpty { knownApps }
        synchronized(stateLock) {
            _config.value = buildDefaultConfig(targetApps)
            configReady = true
        }
        persistAsync()
    }

    // -----------------------------------------------------------------------
    // Generic mutation
    // -----------------------------------------------------------------------

    private fun mutate(transform: (HomeConfig) -> HomeConfig) {
        var changed = false
        synchronized(stateLock) {
            val current = _config.value
            val next = transform(current)
            if (next != current) {
                _config.value = next
                changed = true
            }
        }
        if (changed) persistAsync()
    }

    fun updateConfig(transform: (HomeConfig) -> HomeConfig) {
        mutate(transform)
    }

    // -----------------------------------------------------------------------
    // Appearance
    // -----------------------------------------------------------------------

    fun updateAppearance(transform: (AppearanceConfig) -> AppearanceConfig) {
        mutate { current ->
            val nextAppearance = transform(current.appearance)
            if (nextAppearance == current.appearance) {
                current
            } else {
                current.copy(appearance = nextAppearance)
            }
        }
    }

    fun setAppearance(appearance: AppearanceConfig) {
        mutate { current ->
            if (current.appearance == appearance) current else current.copy(appearance = appearance)
        }
    }

    fun setWallpaper(wallpaperId: String) {
        updateAppearance { if (it.wallpaperId == wallpaperId) it else it.copy(wallpaperId = wallpaperId) }
    }

    // -----------------------------------------------------------------------
    // Rows
    // -----------------------------------------------------------------------

    fun generateRowId(prefix: String = "row"): String =
        "${prefix}_${UUID.randomUUID().toString().replace("-", "").take(8)}"

    fun addRow(row: RowConfig, index: Int = -1) {
        mutate { current ->
            if (current.rows.any { it.id == row.id }) return@mutate current
            val rows = current.rows.toMutableList()
            val target = if (index in 0..rows.size) index else rows.size
            rows.add(target, row)
            current.copy(rows = rows)
        }
    }

    fun removeRow(rowId: String) {
        mutate { current ->
            if (current.rows.none { it.id == rowId }) return@mutate current
            current.copy(rows = current.rows.filterNot { it.id == rowId })
        }
    }

    fun reorderRows(fromIndex: Int, toIndex: Int) {
        mutate { current ->
            val rows = current.rows.toMutableList()
            if (fromIndex !in rows.indices || toIndex !in rows.indices || fromIndex == toIndex) {
                return@mutate current
            }
            val moved = rows.removeAt(fromIndex)
            rows.add(toIndex, moved)
            current.copy(rows = rows)
        }
    }

    /** Reorders rows to match [rowIds]; any rows not listed keep their relative order at the end. */
    fun setRowOrder(rowIds: List<String>) {
        mutate { current ->
            val byId = current.rows.associateBy { it.id }
            val ordered = rowIds.mapNotNull { byId[it] }.toMutableList()
            val included = ordered.map { it.id }.toSet()
            current.rows.filterTo(ordered) { it.id !in included }
            if (ordered == current.rows) current else current.copy(rows = ordered)
        }
    }

    fun updateRow(rowId: String, transform: (RowConfig) -> RowConfig) {
        mutate { current ->
            var changed = false
            val rows = current.rows.map { row ->
                if (row.id == rowId) {
                    val updated = transform(row)
                    if (updated != row) changed = true
                    updated
                } else {
                    row
                }
            }
            if (changed) current.copy(rows = rows) else current
        }
    }

    fun replaceRow(row: RowConfig) {
        updateRow(row.id) { row }
    }

    fun setRowVisibility(rowId: String, visible: Boolean) {
        updateRow(rowId) { if (it.visible == visible) it else it.copy(visible = visible) }
    }

    fun toggleRowVisibility(rowId: String) {
        updateRow(rowId) { it.copy(visible = !it.visible) }
    }

    fun setRowKind(rowId: String, kind: RowKind) {
        updateRow(rowId) { if (it.kind == kind) it else it.copy(kind = kind) }
    }

    fun setRowTitle(rowId: String, title: String) {
        updateRow(rowId) { if (it.title == title) it else it.copy(title = title) }
    }

    // -----------------------------------------------------------------------
    // Apps inside an AppsRow
    // -----------------------------------------------------------------------

    fun addAppToRow(rowId: String, packageName: String, index: Int = -1) {
        if (packageName.isEmpty()) return
        updateRow(rowId) { row ->
            val kind = row.kind
            if (kind !is RowKind.AppsRow || packageName in kind.appPackages) return@updateRow row
            val apps = kind.appPackages.toMutableList()
            val target = if (index in 0..apps.size) index else apps.size
            apps.add(target, packageName)
            row.copy(kind = kind.copy(appPackages = apps))
        }
    }

    fun removeAppFromRow(rowId: String, packageName: String) {
        updateRow(rowId) { row ->
            val kind = row.kind
            if (kind !is RowKind.AppsRow || packageName !in kind.appPackages) return@updateRow row
            row.copy(
                kind = kind.copy(
                    appPackages = kind.appPackages.filterNot { it == packageName },
                ),
            )
        }
    }

    fun reorderAppsInRow(rowId: String, fromIndex: Int, toIndex: Int) {
        updateRow(rowId) { row ->
            val kind = row.kind
            if (kind !is RowKind.AppsRow) return@updateRow row
            val apps = kind.appPackages.toMutableList()
            if (fromIndex !in apps.indices || toIndex !in apps.indices || fromIndex == toIndex) {
                return@updateRow row
            }
            val moved = apps.removeAt(fromIndex)
            apps.add(toIndex, moved)
            row.copy(kind = kind.copy(appPackages = apps))
        }
    }

    fun setRowApps(rowId: String, appPackages: List<String>) {
        updateRow(rowId) { row ->
            val kind = row.kind
            if (kind !is RowKind.AppsRow) return@updateRow row
            val distinct = appPackages.distinct()
            if (distinct == kind.appPackages) return@updateRow row
            row.copy(kind = kind.copy(appPackages = distinct))
        }
    }

    // -----------------------------------------------------------------------
    // Hidden apps
    // -----------------------------------------------------------------------

    fun setAppHidden(packageName: String, hidden: Boolean) {
        if (packageName.isBlank() || packageName == SELF_PACKAGE) return
        mutate { current ->
            val isHidden = packageName in current.hiddenApps
            if (isHidden == hidden) return@mutate current
            val next = if (hidden) {
                current.hiddenApps + packageName
            } else {
                current.hiddenApps.filterNot { it == packageName }
            }
            current.copy(hiddenApps = next.distinct())
        }
    }

    fun toggleAppHidden(packageName: String) {
        val hidden = packageName in _config.value.hiddenApps
        setAppHidden(packageName, !hidden)
    }

    // -----------------------------------------------------------------------
    // TV apps grid order
    // -----------------------------------------------------------------------

    fun setTvAppOrder(packageNames: List<String>) {
        val distinct = packageNames.distinct()
        mutate { current ->
            if (distinct == current.tvAppOrder) current else current.copy(tvAppOrder = distinct)
        }
    }

    /** Cancels pending writes; call when the repository's owner is torn down. */
    fun cleanup() {
        scope.cancel()
    }

    companion object {
        private const val TAG = "LunarConfig"
        const val CONFIG_FILE_NAME = "lunar_launcher_config.json"
        const val SELF_PACKAGE = "dev.lunar.launcher"
        const val CONTENT_SUGGESTIONS_TITLE = "Content Suggestions"
        const val ROW_ID_FAVORITES = "favorites"
        const val ROW_ID_JELLYFIN_CONTINUE = "jellyfin_continue"
        const val ROW_ID_ANDROID_TV = "android_tv_watch_next"
        const val JELLYFIN_PACKAGE = "org.jellyfin.androidtv"
        const val MAX_DEFAULT_FAVORITES = 6

        val FAVORITE_PRIORITY: List<String> = listOf(
            "org.jellyfin.androidtv",
            "org.smarttube.stable",
            "com.spotify.tv.android",
            "com.amazon.amazonvideo.livingroom",
            "com.formulaone.production",
            "ar.tvplayer.tv",
            "tv.twitch.android.app",
            "de.swr.avp.ard.tv",
            "com.zdf.android.mediathek",
            "com.google.android.youtube.tv",
        )
    }
}
