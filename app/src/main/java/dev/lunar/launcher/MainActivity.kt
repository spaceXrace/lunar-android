package dev.lunar.launcher

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.tvprovider.media.tv.TvContractCompat
import dev.lunar.launcher.ui.home.HomeScreen
import dev.lunar.launcher.ui.theme.LunarTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.setBackgroundDrawable(ColorDrawable(AndroidColor.parseColor("#0A0F1E")))
        WindowCompat.setDecorFitsSystemWindows(window, false)
        hideSystemBars()

        setContent {
            LunarTheme {
                LunarLauncherApp(viewModel)
            }
        }
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        viewModel.tvChannelRepository.updatePermissionState()
        viewModel.tvChannelRepository.refresh()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
        }
    }

    private fun hideSystemBars() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }
}

@Composable
private fun LunarLauncherApp(viewModel: MainViewModel) {
    val apps by viewModel.appRepository.apps.collectAsStateWithLifecycle()
    val config by viewModel.configRepository.config.collectAsStateWithLifecycle()
    val channels by viewModel.tvChannelRepository.channels.collectAsStateWithLifecycle()
    val previewPrograms by viewModel.tvChannelRepository.previewPrograms.collectAsStateWithLifecycle()
    val watchNextPrograms by viewModel.tvChannelRepository.watchNextPrograms.collectAsStateWithLifecycle()
    val hasTvPermission by viewModel.tvChannelRepository.hasPermission.collectAsStateWithLifecycle()
    val tvLoading by viewModel.tvChannelRepository.loading.collectAsStateWithLifecycle()

    LaunchedEffect(apps) {
        if (apps.isNotEmpty()) {
            viewModel.configRepository.setKnownApps(apps)
            viewModel.configRepository.ensureInitialized(apps)
        }
    }

    val context = LocalContext.current
    var permissionRequestAttempted by remember { mutableStateOf(false) }
    val openAppPermissionSettings = {
        val details = Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val opened = runCatching { context.startActivity(details) }.isSuccess
        if (!opened) {
            runCatching {
                context.startActivity(
                    Intent(Settings.ACTION_APPLICATION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                )
            }
        }
        Toast.makeText(
            context,
            "Enable TV Listings under Permissions to grant access",
            Toast.LENGTH_LONG,
        ).show()
    }
    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (!granted) {
            val activity = context as? ComponentActivity
            val canShowRationale = activity != null && ActivityCompat.shouldShowRequestPermissionRationale(
                activity,
                TvContractCompat.PERMISSION_READ_TV_LISTINGS,
            )
            if (!canShowRationale) {
                openAppPermissionSettings()
            }
        }
        viewModel.tvChannelRepository.updatePermissionState()
        viewModel.tvChannelRepository.refresh()
    }

    HomeScreen(
        config = config,
        apps = apps,
        channels = channels,
        previewPrograms = previewPrograms,
        watchNextPrograms = watchNextPrograms,
        hasTvPermission = hasTvPermission,
        tvLoading = tvLoading,
        configRepo = viewModel.configRepository,
        appRepo = viewModel.appRepository,
        tvRepo = viewModel.tvChannelRepository,
        backdropCache = viewModel.backdropBlurCache,
        onRequestTvPermission = {
            val permission = TvContractCompat.PERMISSION_READ_TV_LISTINGS
            val grantedNow = ContextCompat.checkSelfPermission(context, permission) ==
                PackageManager.PERMISSION_GRANTED
            if (grantedNow) {
                viewModel.tvChannelRepository.updatePermissionState()
                viewModel.tvChannelRepository.refresh()
            } else if (permissionRequestAttempted) {
                // A previous request was denied or silently suppressed; send the user to App Info.
                openAppPermissionSettings()
            } else {
                permissionRequestAttempted = true
                permissionLauncher.launch(permission)
            }
        },
    )
}
