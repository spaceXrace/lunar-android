package dev.lunar.launcher.service

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import dev.lunar.launcher.MainActivity

/**
 * Optional fallback for APK-only installs where Lunar cannot be made the system default
 * Home app (for example, devices without ADB/developer options). Not needed when Lunar
 * is already the default Home activity, which the ADB installer script sets up.
 *
 * When enabled in Android Accessibility settings it redirects any other installed Home
 * launcher and the remote's Home key to Lunar Launcher.
 */
class HomeAccessibilityService : AccessibilityService() {

    private var lastRedirectAt = 0L
    private var lastHomeRefreshAt = 0L
    private var foregroundPackage: String? = null
    private var homePackages: Set<String> = emptySet()

    override fun onServiceConnected() {
        super.onServiceConnected()
        refreshHomePackages()
        Log.i(TAG, "Home redirection service connected for: $homePackages")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString() ?: return
        foregroundPackage = pkg
        if (pkg !in homePackages) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            -> redirectHome()
        }
    }

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (
            event.keyCode == KeyEvent.KEYCODE_HOME &&
            event.action == KeyEvent.ACTION_DOWN &&
            event.repeatCount == 0
        ) {
            refreshHomePackagesIfStale()
            if (isLunarForeground()) return super.onKeyEvent(event)
            redirectHome()
            return true
        }
        return super.onKeyEvent(event)
    }

    private fun isLunarForeground(): Boolean {
        if (foregroundPackage == packageName) return true
        val rootPackage = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
        if (rootPackage != null) {
            foregroundPackage = rootPackage
            return rootPackage == packageName
        }
        return false
    }

    private fun refreshHomePackages() {
        homePackages = resolveOtherHomePackages()
        lastHomeRefreshAt = SystemClock.elapsedRealtime()
    }

    private fun refreshHomePackagesIfStale() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastHomeRefreshAt < HOME_REFRESH_INTERVAL_MS) return
        refreshHomePackages()
    }

    private fun resolveOtherHomePackages(): Set<String> {
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val resolved = runCatching {
            packageManager.queryIntentActivities(homeIntent, PackageManager.MATCH_ALL)
        }.getOrDefault(emptyList())
        val installed = resolved
            .mapNotNull { it.activityInfo?.packageName }
            .filter { it != packageName && it !in IGNORED_HOME_PACKAGES }
            .toSet()
        return installed + FALLBACK_LAUNCHER_PACKAGES
    }

    private fun redirectHome() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastRedirectAt < REDIRECT_COOLDOWN_MS) return
        lastRedirectAt = now
        try {
            val intent = Intent(this, MainActivity::class.java).apply {
                action = Intent.ACTION_MAIN
                addCategory(Intent.CATEGORY_HOME)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED,
                )
            }
            startActivity(intent)
        } catch (t: Throwable) {
            Log.w(TAG, "Could not redirect Home to Lunar: ${t.message}")
        }
    }

    override fun onInterrupt() {
        // Nothing in flight to interrupt.
    }

    companion object {
        private const val TAG = "LunarA11y"
        private const val REDIRECT_COOLDOWN_MS = 450L
        private const val HOME_REFRESH_INTERVAL_MS = 5_000L

        private val IGNORED_HOME_PACKAGES = setOf(
            "android",
            "com.android.tv.settings",
        )

        private val FALLBACK_LAUNCHER_PACKAGES = setOf(
            "com.google.android.tvlauncher",
            "com.android.tv.launcher",
            "com.spocky.projengmenu",
        )
    }
}
