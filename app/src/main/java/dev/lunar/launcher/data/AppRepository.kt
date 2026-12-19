package dev.lunar.launcher.data

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.content.ContextCompat
import androidx.palette.graphics.Palette
import dev.lunar.launcher.R
import dev.lunar.launcher.model.AppEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Discovers launchable TV and standard apps, resolves their banner/icon drawables and
 * accent colours, and launches/manages them. Re-scans whenever packages change.
 */
class AppRepository(context: Context) {

    private val appContext = context.applicationContext
    private val packageManager: PackageManager = appContext.packageManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _apps = MutableStateFlow<List<AppEntry>>(emptyList())
    val apps: StateFlow<List<AppEntry>> = _apps.asStateFlow()

    private val refreshLock = Any()
    private var refreshJob: Job? = null
    private var receiverRegistered = false

    private val packageReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_PACKAGE_ADDED,
                Intent.ACTION_PACKAGE_REMOVED,
                Intent.ACTION_PACKAGE_REPLACED,
                Intent.ACTION_PACKAGE_CHANGED,
                -> refresh()
            }
        }
    }

    init {
        registerPackageReceiver()
        refresh()
    }

    fun registerPackageReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_PACKAGE_ADDED)
            addAction(Intent.ACTION_PACKAGE_REMOVED)
            addAction(Intent.ACTION_PACKAGE_REPLACED)
            addAction(Intent.ACTION_PACKAGE_CHANGED)
            addDataScheme("package")
        }
        try {
            ContextCompat.registerReceiver(
                appContext,
                packageReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            receiverRegistered = true
        } catch (_: Throwable) {
            receiverRegistered = false
        }
    }

    fun refresh() {
        synchronized(refreshLock) {
            refreshJob?.cancel()
            refreshJob = scope.launch {
                try {
                    val loaded = loadApps()
                    ensureActive()
                    _apps.value = loaded
                } catch (c: CancellationException) {
                    throw c
                } catch (_: Throwable) {
                    ensureActive()
                    _apps.value = emptyList()
                }
            }
        }
    }

    fun findApp(packageName: String): AppEntry? =
        _apps.value.firstOrNull { it.packageName == packageName }

    private fun loadApps(): List<AppEntry> {
        val byPackage = LinkedHashMap<String, Pair<ResolveInfo, Boolean>>()

        // Leanback activities take priority when a package has both kinds of entry point.
        queryActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER),
        ).forEach { resolveInfo ->
            val info = resolveInfo.activityInfo ?: return@forEach
            val pkg = info.packageName ?: return@forEach
            if (pkg == appContext.packageName) return@forEach
            if (!isEnabled(resolveInfo) || info.name.isNullOrBlank()) return@forEach
            if (!byPackage.containsKey(pkg)) {
                byPackage[pkg] = resolveInfo to true
            }
        }

        queryActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
        ).forEach { resolveInfo ->
            val info = resolveInfo.activityInfo ?: return@forEach
            val pkg = info.packageName ?: return@forEach
            if (pkg == appContext.packageName) return@forEach
            if (!isEnabled(resolveInfo) || info.name.isNullOrBlank()) return@forEach
            if (!byPackage.containsKey(pkg)) {
                byPackage[pkg] = resolveInfo to false
            }
        }

        val entries = byPackage.map { (_, pair) ->
            buildEntry(pair.first, pair.second)
        }.toMutableList()
        entries.add(buildSettingsEntry())
        return entries.sortedBy { it.label.lowercase(Locale.US) }
    }

    private fun buildSettingsEntry(): AppEntry {
        val pkg = appContext.packageName
        val icon = runCatching { ContextCompat.getDrawable(appContext, R.drawable.ic_lunar_settings) }.getOrNull()
        val iconBitmapRaw = icon?.let { drawableToBitmap(it, maxWidth = 128, maxHeight = 128) }
        val accent = extractAccent(iconBitmapRaw)
        val iconBitmap = iconBitmapRaw
            ?.let { runCatching { it.asImageBitmap() }.getOrNull() }
        return AppEntry(
            packageName = pkg,
            label = "Lunar Settings",
            componentName = ComponentName(pkg, "${pkg}.MainActivity").flattenToString(),
            isLeanback = true,
            bannerBitmap = null,
            iconBitmap = iconBitmap,
            accentColor = accent,
            isUninstallable = false,
            isSettingsEntry = true,
        )
    }

    private fun buildEntry(resolveInfo: ResolveInfo, isLeanback: Boolean): AppEntry {
        val info = resolveInfo.activityInfo
        val pkg = info.packageName
        val label = runCatching { resolveInfo.loadLabel(packageManager).toString().trim() }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
            ?: pkg

        val appInfo = runCatching { info.applicationInfo }.getOrNull()
        val displayLabel = runCatching {
            appInfo?.let { packageManager.getApplicationLabel(it).toString().trim() }
        }.getOrNull()?.takeIf { it.isNotEmpty() } ?: label

        val banner = runCatching { info.loadBanner(packageManager) }.getOrNull()
            ?: runCatching { info.loadLogo(packageManager) }.getOrNull()
        val icon = runCatching { resolveInfo.loadIcon(packageManager) }.getOrNull()
            ?: runCatching { info.loadIcon(packageManager) }.getOrNull()

        // Decode and scale artwork once on Dispatchers.IO so Compose never touches
        // Drawable.toBitmap() on the main thread during first composition.
        val bannerBitmapRaw = banner
            ?.let { drawableToBitmap(it, maxWidth = 320, maxHeight = 180) }
        val bannerBitmap = bannerBitmapRaw
            ?.let { runCatching { it.asImageBitmap() }.getOrNull() }
        val iconBitmapRaw = icon
            ?.let { drawableToBitmap(it, maxWidth = 128, maxHeight = 128) }
        val iconBitmap = iconBitmapRaw
            ?.let { runCatching { it.asImageBitmap() }.getOrNull() }
        val accent = extractAccent(bannerBitmapRaw ?: iconBitmapRaw)
        val componentName = ComponentName(pkg, info.name).flattenToString()
        val isSystemApp = ((appInfo?.flags ?: 0) and ApplicationInfo.FLAG_SYSTEM) != 0

        return AppEntry(
            packageName = pkg,
            label = displayLabel,
            componentName = componentName,
            isLeanback = isLeanback,
            bannerBitmap = bannerBitmap,
            iconBitmap = iconBitmap,
            accentColor = accent,
            isUninstallable = !isSystemApp && pkg != appContext.packageName,
            isSettingsEntry = false,
        )
    }

    private fun isEnabled(resolveInfo: ResolveInfo): Boolean {
        val ai = resolveInfo.activityInfo ?: return false
        if (!ai.enabled) return false
        val appInfo = ai.applicationInfo ?: return true
        return appInfo.enabled
    }

    private fun queryActivities(intent: Intent): List<ResolveInfo> {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.queryIntentActivities(
                    intent,
                    PackageManager.ResolveInfoFlags.of(0L),
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.queryIntentActivities(intent, 0)
            }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    private fun extractAccent(bitmap: Bitmap?): Int {
        if (bitmap == null) return AppEntry.DEFAULT_ACCENT
        return try {
            val palette = Palette.from(bitmap).generate()
            val swatch = palette.darkVibrantSwatch
                ?: palette.vibrantSwatch
                ?: palette.darkMutedSwatch
                ?: palette.dominantSwatch
                ?: palette.mutedSwatch
            swatch?.rgb ?: AppEntry.DEFAULT_ACCENT
        } catch (_: Throwable) {
            AppEntry.DEFAULT_ACCENT
        }
    }

    private fun drawableToBitmap(drawable: Drawable, maxWidth: Int, maxHeight: Int): Bitmap? {
        if (drawable is BitmapDrawable) {
            val source = drawable.bitmap
            if (source != null && !source.isRecycled && source.width > 0 && source.height > 0) {
                val scale = minOf(
                    1f,
                    maxWidth.toFloat() / source.width.toFloat(),
                    maxHeight.toFloat() / source.height.toFloat(),
                )
                val w = maxOf(1, (source.width * scale).toInt()).coerceAtMost(maxWidth)
                val h = maxOf(1, (source.height * scale).toInt()).coerceAtMost(maxHeight)
                if (w == source.width && h == source.height) return source
                try {
                    return Bitmap.createScaledBitmap(source, w, h, true)
                } catch (_: Throwable) {
                    // Fall through to the clamped Canvas path below.
                }
            }
        }

        val width = drawable.intrinsicWidth.takeIf { it > 0 } ?: maxWidth
        val height = drawable.intrinsicHeight.takeIf { it > 0 } ?: maxHeight
        val scale = minOf(
            1f,
            maxWidth.toFloat() / width.toFloat().coerceAtLeast(1f),
            maxHeight.toFloat() / height.toFloat().coerceAtLeast(1f),
        )
        val outW = maxOf(1, (width * scale).toInt()).coerceAtMost(maxWidth)
        val outH = maxOf(1, (height * scale).toInt()).coerceAtMost(maxHeight)

        val bitmap = Bitmap.createBitmap(outW, outH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val copy = drawable.constantState?.newDrawable()?.mutate() ?: drawable
        copy.setBounds(0, 0, canvas.width, canvas.height)
        copy.draw(canvas)
        return bitmap
    }

    // -----------------------------------------------------------------------
    // Launch / manage helpers
    // -----------------------------------------------------------------------

    fun launchApp(packageName: String): Boolean {
        val entry = findApp(packageName)
        val intents = ArrayList<Intent>(3)

        entry?.componentName?.let { flat ->
            ComponentName.unflattenFromString(flat)?.let { component ->
                intents.add(Intent(Intent.ACTION_MAIN).setComponent(component))
            }
        }
        runCatching { packageManager.getLeanbackLaunchIntentForPackage(packageName) }
            .getOrNull()?.let { intents.add(it) }
        runCatching { packageManager.getLaunchIntentForPackage(packageName) }
            .getOrNull()?.let { intents.add(it) }

        for (intent in intents) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                appContext.startActivity(intent)
                return true
            } catch (_: Throwable) {
                // Try the next launch strategy.
            }
        }
        return false
    }

    fun openAppInfo(packageName: String): Boolean {
        return try {
            val intent = Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.fromParts("package", packageName, null),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun uninstallApp(packageName: String): Boolean {
        if (packageName == appContext.packageName) return false
        val entry = findApp(packageName)
        if (entry != null && !entry.isUninstallable) return false
        return try {
            val intent = Intent(
                Intent.ACTION_DELETE,
                Uri.parse("package:$packageName"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** Opens Android's uninstaller for Lunar Launcher itself. */
    fun uninstallSelf(): Boolean {
        return try {
            val intent = Intent(
                Intent.ACTION_DELETE,
                Uri.parse("package:${appContext.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            appContext.startActivity(intent)
            true
        } catch (_: Throwable) {
            false
        }
    }

    /** Unregisters the package receiver and cancels background work. */
    fun cleanup() {
        if (receiverRegistered) {
            try {
                appContext.unregisterReceiver(packageReceiver)
            } catch (_: Throwable) {
                // Already unregistered.
            }
            receiverRegistered = false
        }
        scope.cancel()
    }

    companion object {
        /** A launcher never lists itself as an app, and stock/alternate TV launchers stay out of default favorites. */
        val EXCLUDED_FROM_FAVORITES: Set<String> = setOf(
            "dev.lunar.launcher",
            "com.google.android.tvlauncher",
            "com.spocky.projengmenu",
        )
    }
}
