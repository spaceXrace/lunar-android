package dev.lunar.launcher

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import dev.lunar.launcher.data.AppRepository
import dev.lunar.launcher.data.ConfigRepository
import dev.lunar.launcher.data.TvChannelRepository
import dev.lunar.launcher.ui.glass.BackdropBlurCache

class MainViewModel(application: Application) : AndroidViewModel(application) {
    val appRepository = AppRepository(application)
    val tvChannelRepository = TvChannelRepository(application)
    val configRepository = ConfigRepository(application)
    val backdropBlurCache = BackdropBlurCache(application)

    init {
        val wallpaperId = configRepository.config.value.appearance.wallpaperId
        backdropBlurCache.preload(listOf(wallpaperId))
    }

    override fun onCleared() {
        appRepository.cleanup()
        tvChannelRepository.cleanup()
        configRepository.cleanup()
        backdropBlurCache.cleanup()
        super.onCleared()
    }
}
