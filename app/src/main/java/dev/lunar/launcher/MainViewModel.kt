package dev.lunar.launcher

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.lunar.launcher.data.AppRepository
import dev.lunar.launcher.data.ConfigRepository
import dev.lunar.launcher.data.TvChannelRepository
import dev.lunar.launcher.ui.glass.BackdropBlurCache
import dev.lunar.launcher.ui.glass.GlassImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class MainViewModel(application: Application) : AndroidViewModel(application) {
    val appRepository = AppRepository(application)
    val tvChannelRepository = TvChannelRepository(application)
    val configRepository = ConfigRepository(application)
    val backdropBlurCache = BackdropBlurCache(application)

    init {
        val wallpaperId = configRepository.config.value.appearance.wallpaperId
        backdropBlurCache.preload(wallpaperId)
        val density = application.resources.displayMetrics.density
        viewModelScope.launch(Dispatchers.Default) {
            GlassImages.preload(density)
        }
    }

    override fun onCleared() {
        appRepository.cleanup()
        tvChannelRepository.cleanup()
        configRepository.cleanup()
        backdropBlurCache.cleanup()
        super.onCleared()
    }
}
