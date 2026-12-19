package dev.lunar.launcher.data

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.tvprovider.media.tv.TvContractCompat
import dev.lunar.launcher.model.ChannelSource
import dev.lunar.launcher.model.MediaProgram
import dev.lunar.launcher.model.MergeStrategy
import dev.lunar.launcher.model.TvChannelInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Reads channels and programs from Android's TvProvider and turns them into rows for Lunar Launcher.
 *
 * Important: non-privileged apps must always pass `selection = null` and
 * `selectionArgs = null` to TvProvider; passing a selection throws SecurityException.
 */
class TvChannelRepository(context: Context) {

    private val appContext = context.applicationContext
    private val packageManager: PackageManager = appContext.packageManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val labelCache = HashMap<String, String>()

    private val _hasPermission = MutableStateFlow(checkPermission())
    val hasPermission: StateFlow<Boolean> = _hasPermission.asStateFlow()

    private val _channels = MutableStateFlow<List<TvChannelInfo>>(emptyList())
    val channels: StateFlow<List<TvChannelInfo>> = _channels.asStateFlow()

    private val _previewPrograms = MutableStateFlow<List<MediaProgram>>(emptyList())
    val previewPrograms: StateFlow<List<MediaProgram>> = _previewPrograms.asStateFlow()

    private val _watchNextPrograms = MutableStateFlow<List<MediaProgram>>(emptyList())
    val watchNextPrograms: StateFlow<List<MediaProgram>> = _watchNextPrograms.asStateFlow()

    private val _loading = MutableStateFlow(false)
    val loading: StateFlow<Boolean> = _loading.asStateFlow()

    @Volatile
    private var debounceJob: Job? = null
    private var observerRegistered = false

    private val contentObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean, uri: Uri?) {
            scheduleDebouncedRefresh()
        }
    }

    init {
        registerContentObserver()
        refresh()
    }

    /** Timed so bursts of provider updates trigger one query. */
    private fun scheduleDebouncedRefresh() {
        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(DEBOUNCE_MS)
            refreshNow()
        }
    }

    /** Refreshes permission state and queries TvProvider on a background thread. */
    fun refresh() {
        debounceJob?.cancel()
        scope.launch {
            refreshNow()
        }
    }

    /** Re-evaluates READ_TV_LISTINGS without querying yet (e.g. when returning from settings). */
    fun updatePermissionState() {
        _hasPermission.value = checkPermission()
    }

    private fun checkPermission(): Boolean = runCatching {
        ContextCompat.checkSelfPermission(
            appContext,
            TvContractCompat.PERMISSION_READ_TV_LISTINGS,
        ) == PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    private suspend fun refreshNow() {
        val granted = checkPermission()
        _hasPermission.value = granted
        if (!granted) {
            _channels.value = emptyList()
            _previewPrograms.value = emptyList()
            _watchNextPrograms.value = emptyList()
            Log.i(TAG, "READ_TV_LISTINGS not granted: channels=0, previewPrograms=0, watchNext=0")
            return
        }

        _loading.value = true
        try {
            val previews = queryPrograms(
                uri = TvContractCompat.PreviewPrograms.CONTENT_URI,
                isWatchNext = false,
            )
            val watchNext = queryPrograms(
                uri = TvContractCompat.WatchNextPrograms.CONTENT_URI,
                isWatchNext = true,
            )
            val channelList = queryChannels(previews)

            _channels.value = channelList
            _previewPrograms.value = previews
            _watchNextPrograms.value = watchNext
            logSummary(channelList, previews, watchNext)
        } catch (t: Throwable) {
            Log.w(TAG, "TvProvider refresh failed: ${t.javaClass.simpleName}: ${t.message}")
        } finally {
            _loading.value = false
        }
    }

    // -----------------------------------------------------------------------
    // TvProvider queries
    // -----------------------------------------------------------------------

    private fun queryChannels(previews: List<MediaProgram>): List<TvChannelInfo> {
        val result = ArrayList<TvChannelInfo>()
        val countByChannel = HashMap<Long, Int>()
        for (program in previews) {
            if (program.channelId >= 0L) {
                countByChannel[program.channelId] = (countByChannel[program.channelId] ?: 0) + 1
            }
        }

        val cursor = try {
            appContext.contentResolver.query(
                TvContractCompat.Channels.CONTENT_URI,
                /* projection = */ null,
                /* selection = */ null,
                /* selectionArgs = */ null,
                /* sortOrder = */ null,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Channels query failed: ${t.javaClass.simpleName}: ${t.message}")
            null
        } ?: return result

        try {
            cursor.use { c ->
                val idIdx = c.getColumnIndex(COL_ID)
                val pkgIdx = c.getColumnIndex(COL_PACKAGE_NAME)
                val nameIdx = c.getColumnIndex(COL_DISPLAY_NAME)
                val descIdx = c.getColumnIndex(COL_DESCRIPTION)
                val browsableIdx = c.getColumnIndex(COL_BROWSABLE)

                while (c.moveToNext()) {
                    if (idIdx < 0) continue
                    val id = c.longAt(idIdx)
                    val pkg = c.stringAt(pkgIdx).orEmpty()
                    val name = c.stringAt(nameIdx).orEmpty().ifBlank { pkg.ifBlank { "Channel $id" } }
                    val desc = c.stringAt(descIdx).orEmpty()
                    val browsable = if (browsableIdx >= 0) c.intAt(browsableIdx) != 0 else true
                    result.add(
                        TvChannelInfo(
                            id = id,
                            packageName = pkg,
                            appLabel = resolveAppLabel(pkg),
                            displayName = name,
                            description = desc,
                            browsable = browsable,
                            programCount = countByChannel[id] ?: 0,
                        ),
                    )
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Channels parse failed: ${t.javaClass.simpleName}: ${t.message}")
        }
        return result
    }

    private fun queryPrograms(uri: Uri, isWatchNext: Boolean): List<MediaProgram> {
        val result = ArrayList<MediaProgram>()
        val cursor = try {
            appContext.contentResolver.query(
                uri,
                /* projection = */ null,
                /* selection = */ null,
                /* selectionArgs = */ null,
                /* sortOrder = */ null,
            )
        } catch (t: Throwable) {
            Log.w(TAG, "Programs query failed for $uri: ${t.javaClass.simpleName}: ${t.message}")
            null
        } ?: return result

        try {
            cursor.use { c ->
                val idIdx = c.getColumnIndex(COL_ID)
                val channelIdx = c.getColumnIndex(COL_CHANNEL_ID)
                val pkgIdx = c.getColumnIndex(COL_PACKAGE_NAME)
                val titleIdx = c.getColumnIndex(COL_TITLE)
                val episodeTitleIdx = c.getColumnIndex(COL_EPISODE_TITLE)
                val shortDescIdx = c.getColumnIndex(COL_SHORT_DESCRIPTION)
                val longDescIdx = c.getColumnIndex(COL_LONG_DESCRIPTION)
                val seasonIdx = c.getColumnIndex(COL_SEASON_NUMBER)
                val episodeIdx = c.getColumnIndex(COL_EPISODE_NUMBER)
                val posterIdx = c.getColumnIndex(COL_POSTER_ART_URI)
                val thumbIdx = c.getColumnIndex(COL_THUMBNAIL_URI)
                val aspectIdx = c.getColumnIndex(COL_POSTER_ART_ASPECT_RATIO)
                val intentIdx = c.getColumnIndex(COL_INTENT_URI)
                val durationIdx = c.getColumnIndex(COL_DURATION_MILLIS)
                val positionIdx = c.getColumnIndex(COL_LAST_PLAYBACK_POSITION_MILLIS)
                val watchNextTypeIdx = c.getColumnIndex(COL_WATCH_NEXT_TYPE)
                val engagementIdx = c.getColumnIndex(COL_LAST_ENGAGEMENT_TIME_UTC_MILLIS)

                while (c.moveToNext()) {
                    if (idIdx < 0) continue
                    val id = c.longAt(idIdx)
                    val pkg = c.stringAt(pkgIdx).orEmpty()
                    val episodeTitle = c.stringAt(episodeTitleIdx).orEmpty().trim()
                    val shortDesc = c.stringAt(shortDescIdx).orEmpty().trim()
                    val longDesc = c.stringAt(longDescIdx).orEmpty().trim()
                    val title = c.stringAt(titleIdx).orEmpty().trim()
                        .ifBlank { episodeTitle }
                        .ifBlank { "Untitled" }
                    val season = c.intAt(seasonIdx)
                    val episode = c.intAt(episodeIdx)
                    val subtitle = buildSubtitle(season, episode, episodeTitle, shortDesc)
                    val description = longDesc.ifBlank { shortDesc }
                    val poster = c.stringAt(posterIdx)?.trim()?.takeIf { it.isNotEmpty() }
                    val thumbnail = c.stringAt(thumbIdx)?.trim()?.takeIf { it.isNotEmpty() }
                    val intentUri = c.stringAt(intentIdx)?.trim()?.takeIf { it.isNotEmpty() }
                    val aspectRatio = if (aspectIdx >= 0) {
                        aspectRatioLabel(c.intAt(aspectIdx))
                    } else {
                        null
                    }

                    result.add(
                        MediaProgram(
                            id = id,
                            channelId = if (channelIdx >= 0 && !c.isNull(channelIdx)) c.longAt(channelIdx) else -1L,
                            packageName = pkg,
                            appLabel = resolveAppLabel(pkg),
                            title = title,
                            subtitle = subtitle,
                            description = description,
                            posterArtUri = poster,
                            thumbnailUri = thumbnail,
                            aspectRatio = aspectRatio,
                            intentUri = intentUri,
                            durationMillis = c.longAt(durationIdx),
                            lastPlaybackPositionMillis = c.longAt(positionIdx),
                            watchNextType = c.intAt(watchNextTypeIdx),
                            lastEngagementTimeUtcMillis = c.longAt(engagementIdx),
                            isWatchNext = isWatchNext,
                        ),
                    )
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Programs parse failed for $uri: ${t.javaClass.simpleName}: ${t.message}")
        }
        return result
    }

    private fun buildSubtitle(
        season: Int,
        episode: Int,
        episodeTitle: String,
        shortDescription: String,
    ): String {
        val parts = ArrayList<String>(2)
        when {
            season > 0 && episode > 0 -> parts.add(
                String.format(Locale.US, "S%02dE%02d", season, episode),
            )
            season > 0 -> parts.add(String.format(Locale.US, "S%02d", season))
            episode > 0 -> parts.add(String.format(Locale.US, "E%02d", episode))
        }
        if (episodeTitle.isNotEmpty()) {
            parts.add(episodeTitle)
        } else if (parts.isEmpty() && shortDescription.isNotEmpty()) {
            parts.add(shortDescription)
        }
        return parts.joinToString(" · ")
    }

    private fun aspectRatioLabel(value: Int): String? = when (value) {
        0 -> "16:9"
        1 -> "3:2"
        2 -> "4:3"
        3 -> "1:1"
        4, 5 -> "2:3"
        else -> null
    }

    private fun resolveAppLabel(packageName: String): String {
        if (packageName.isEmpty()) return "Unknown"
        labelCache[packageName]?.let { return it }
        val label = try {
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.getApplicationInfo(
                    packageName,
                    PackageManager.ApplicationInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.getApplicationInfo(packageName, 0)
            }
            packageManager.getApplicationLabel(appInfo).toString().trim()
        } catch (_: Throwable) {
            ""
        }.ifBlank { packageName }
        labelCache[packageName] = label
        return label
    }

    private fun logSummary(
        channelList: List<TvChannelInfo>,
        previews: List<MediaProgram>,
        watchNext: List<MediaProgram>,
    ) {
        Log.i(
            TAG,
            "channels=${channelList.size}, previewPrograms=${previews.size}, watchNext=${watchNext.size}",
        )
        val jellyfinContinue = resolvePrograms(
            ChannelSource.ProviderContinueWatching(JELLYFIN_PACKAGE),
            channelList,
            previews,
            watchNext,
        )
        if (jellyfinContinue.isNotEmpty()) {
            Log.i(TAG, "jellyfinContinue=${jellyfinContinue.size}")
            jellyfinContinue.take(10).forEachIndexed { index, item ->
                Log.i(
                    TAG,
                    "jellyfin[$index] title=${item.title} poster=${item.posterArtUri} " +
                        "thumb=${item.thumbnailUri} dur=${item.durationMillis} " +
                        "pos=${item.lastPlaybackPositionMillis}",
                )
            }
        }
        if (channelList.isEmpty() && watchNext.isEmpty()) return
        val channelSummary = channelList.joinToString(", ") {
            "${it.id}:${it.packageName}:${it.displayName}:${it.programCount}"
        }
        val watchNextPackages = watchNext.map { it.packageName }
            .filter { it.isNotEmpty() }
            .distinct()
            .joinToString(", ")
        Log.i(
            TAG,
            "channels=[$channelSummary] watchNextPackages=[$watchNextPackages]",
        )
    }

    // -----------------------------------------------------------------------
    // ContentObserver / lifecycle
    // -----------------------------------------------------------------------

    private fun registerContentObserver() {
        if (observerRegistered) return
        val uris = listOf(
            TvContractCompat.Channels.CONTENT_URI,
            TvContractCompat.PreviewPrograms.CONTENT_URI,
            TvContractCompat.WatchNextPrograms.CONTENT_URI,
        )
        for (uri in uris) {
            try {
                appContext.contentResolver.registerContentObserver(uri, true, contentObserver)
                observerRegistered = true
            } catch (t: Throwable) {
                Log.w(TAG, "Could not observe $uri: ${t.message}")
            }
        }
    }

    /** Unregisters the observer and cancels pending refreshes. */
    fun cleanup() {
        debounceJob?.cancel()
        debounceJob = null
        if (observerRegistered) {
            try {
                appContext.contentResolver.unregisterContentObserver(contentObserver)
            } catch (_: Throwable) {
                // Already unregistered.
            }
            observerRegistered = false
        }
        scope.cancel()
    }

    // -----------------------------------------------------------------------
    // Resolving row sources into programs
    // -----------------------------------------------------------------------

    fun resolvePrograms(
        source: ChannelSource,
        channels: List<TvChannelInfo>,
        previews: List<MediaProgram>,
        watchNext: List<MediaProgram>,
    ): List<MediaProgram> {
        return when (source) {
            is ChannelSource.WatchNextAll -> {
                dedupePrograms(
                    watchNext.sortedByDescending { it.lastEngagementTimeUtcMillis },
                )
            }

            is ChannelSource.ProviderContinueWatching -> {
                val fromWatchNext = watchNext.filter { it.packageName == source.packageName }
                val continueChannelIds = channels.asSequence()
                    .filter { it.packageName == source.packageName }
                    .filter { channel ->
                        val name = channel.displayName.lowercase(Locale.US)
                        CONTINUE_KEYWORDS.any { keyword -> name.contains(keyword) }
                    }
                    .map { it.id }
                    .toSet()
                val fromPreviewChannels = if (continueChannelIds.isEmpty()) {
                    emptyList()
                } else {
                    previews.filter { it.channelId in continueChannelIds }
                }
                val merged = dedupePrograms(fromWatchNext + fromPreviewChannels)
                merged.sortedByDescending { it.lastEngagementTimeUtcMillis }
            }

            is ChannelSource.SpecificChannel -> {
                resolveSpecificChannel(source, channels, previews)
            }

            is ChannelSource.ProviderAllChannels -> {
                dedupePrograms(previews.filter { it.packageName == source.packageName })
            }
        }
    }

    private fun resolveSpecificChannel(
        source: ChannelSource.SpecificChannel,
        channels: List<TvChannelInfo>,
        previews: List<MediaProgram>,
    ): List<MediaProgram> {
        val direct = previews.filter { program ->
            program.channelId == source.channelId &&
                (source.packageName.isEmpty() || program.packageName == source.packageName)
        }
        if (direct.isNotEmpty()) return dedupePrograms(direct)

        val fallbackName = source.fallbackChannelName.trim().lowercase(Locale.US)
        val channelExists = channels.any { channel ->
            channel.id == source.channelId &&
                (source.packageName.isEmpty() || channel.packageName == source.packageName)
        }
        if (fallbackName.isEmpty()) {
            return if (channelExists) emptyList() else dedupePrograms(direct)
        }

        val fallbackIds = channels.asSequence()
            .filter { source.packageName.isEmpty() || it.packageName == source.packageName }
            .filter { channel ->
                val name = channel.displayName.lowercase(Locale.US)
                name == fallbackName || name.contains(fallbackName)
            }
            .map { it.id }
            .toSet()
        if (fallbackIds.isEmpty()) return emptyList()
        return dedupePrograms(previews.filter { it.channelId in fallbackIds })
    }

    fun resolveMixedPrograms(
        sources: List<ChannelSource>,
        strategy: MergeStrategy,
        channels: List<TvChannelInfo>,
        previews: List<MediaProgram>,
        watchNext: List<MediaProgram>,
    ): List<MediaProgram> {
        if (sources.isEmpty()) return emptyList()
        val groups = sources.map { resolvePrograms(it, channels, previews, watchNext) }
        val interleaved = interleave(groups)
        val ordered = when (strategy) {
            MergeStrategy.GROUPED -> groups.flatten()

            // Interleaving first gives ties (often zero engagement times) fair top billing;
            // the stable sort then puts the most recently engaged items first.
            MergeStrategy.RECENT_FIRST -> interleaved.sortedByDescending {
                it.lastEngagementTimeUtcMillis
            }

            MergeStrategy.INTERLEAVED -> interleaved
        }
        return dedupePrograms(ordered)
    }

    private fun interleave(groups: List<List<MediaProgram>>): List<MediaProgram> {
        val total = groups.sumOf { it.size }
        if (total == 0) return emptyList()
        val out = ArrayList<MediaProgram>(total)
        val maxSize = groups.maxOfOrNull { it.size } ?: 0
        for (index in 0 until maxSize) {
            for (group in groups) {
                if (index < group.size) out.add(group[index])
            }
        }
        return out
    }

    private fun dedupePrograms(programs: List<MediaProgram>): List<MediaProgram> {
        if (programs.size <= 1) return programs
        val out = ArrayList<MediaProgram>(programs.size)
        val seenUris = HashSet<String>()
        val seenTitles = HashSet<String>()
        for (program in programs) {
            val uri = program.intentUri?.trim().orEmpty()
            if (uri.isNotEmpty() && !seenUris.add(uri)) continue
            val titleKey = titleKey(program)
            if (titleKey != null && !seenTitles.add(titleKey)) continue
            out.add(program)
        }
        return out
    }

    private fun titleKey(program: MediaProgram): String? {
        val title = program.title.trim().lowercase(Locale.US)
        if (title.isEmpty() || title == "untitled") return null
        val subtitle = program.subtitle.trim().lowercase(Locale.US)
        return "$title|$subtitle"
    }

    /** Opens the provider's deep link, falling back to the provider app's launcher activity. */
    fun launchProgram(
        context: Context,
        program: MediaProgram,
        appLauncher: ((String) -> Boolean)? = null,
    ): Boolean {
        val uri = program.intentUri?.trim().orEmpty()
        if (uri.isNotEmpty()) {
            try {
                val intent = Intent.parseUri(uri, Intent.URI_INTENT_SCHEME)
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return true
            } catch (_: Throwable) {
                // Fall back to launching the app itself.
            }
        }
        if (appLauncher != null) {
            return appLauncher(program.packageName)
        }
        return launchAppFallback(context, program.packageName)
    }

    private fun launchAppFallback(context: Context, packageName: String): Boolean {
        if (packageName.isEmpty()) return false
        val pm = context.packageManager
        val candidates = listOfNotNull(
            runCatching { pm.getLeanbackLaunchIntentForPackage(packageName) }.getOrNull(),
            runCatching { pm.getLaunchIntentForPackage(packageName) }.getOrNull(),
        )
        for (intent in candidates) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return true
            } catch (_: Throwable) {
                // Try the next intent.
            }
        }
        return false
    }

    companion object {
        private const val TAG = "LunarTvRepo"
        private const val DEBOUNCE_MS = 400L
        private const val JELLYFIN_PACKAGE = "org.jellyfin.androidtv"

        private const val COL_ID = "_id"
        private const val COL_PACKAGE_NAME = "package_name"
        private const val COL_DISPLAY_NAME = "display_name"
        private const val COL_DESCRIPTION = "description"
        private const val COL_BROWSABLE = "browsable"
        private const val COL_CHANNEL_ID = "channel_id"
        private const val COL_TITLE = "title"
        private const val COL_EPISODE_TITLE = "episode_title"
        private const val COL_SHORT_DESCRIPTION = "short_description"
        private const val COL_LONG_DESCRIPTION = "long_description"
        private const val COL_SEASON_NUMBER = "season_number"
        private const val COL_EPISODE_NUMBER = "episode_number"
        private const val COL_POSTER_ART_URI = "poster_art_uri"
        private const val COL_THUMBNAIL_URI = "thumbnail_uri"
        private const val COL_POSTER_ART_ASPECT_RATIO = "poster_art_aspect_ratio"
        private const val COL_INTENT_URI = "intent_uri"
        private const val COL_DURATION_MILLIS = "duration_millis"
        private const val COL_LAST_PLAYBACK_POSITION_MILLIS = "last_playback_position_millis"
        private const val COL_WATCH_NEXT_TYPE = "watch_next_type"
        private const val COL_LAST_ENGAGEMENT_TIME_UTC_MILLIS = "last_engagement_time_utc_millis"

        private val CONTINUE_KEYWORDS = listOf(
            "next up",
            "continue",
            "watching",
            "resume",
            "als nächstes",
            "weiterschauen",
            "fortsetzen",
            "aktuell",
            "jetzt",
        )
    }
}

private fun Cursor.stringAt(index: Int): String? {
    if (index < 0) return null
    return try {
        if (isNull(index)) null else getString(index)
    } catch (_: Throwable) {
        null
    }
}

private fun Cursor.longAt(index: Int): Long {
    if (index < 0) return 0L
    return try {
        if (isNull(index)) 0L else getLong(index)
    } catch (_: Throwable) {
        try {
            if (isNull(index)) 0L else getString(index)?.toLongOrNull() ?: 0L
        } catch (_: Throwable) {
            0L
        }
    }
}

private fun Cursor.intAt(index: Int): Int {
    if (index < 0) return 0
    return try {
        if (isNull(index)) 0 else getInt(index)
    } catch (_: Throwable) {
        try {
            if (isNull(index)) 0 else getString(index)?.toIntOrNull() ?: 0
        } catch (_: Throwable) {
            0
        }
    }
}
