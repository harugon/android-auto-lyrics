package com.harugon.autolyrics.car

import android.content.Intent
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.harugon.autolyrics.appContainer

/**
 * Android AutoのNavigation枠として起動し、走行中もSurfaceCallback経由で歌詞を表示するサービス。
 */
class LyricsCarAppService : CarAppService() {
    // 実機・DHUでの検証用。
    override fun createHostValidator(): HostValidator = HostValidator.ALLOW_ALL_HOSTS_VALIDATOR

    override fun onCreateSession(): Session = LyricsCarSession()
}

class LyricsCarSession : Session() {
    override fun onCreateScreen(intent: Intent): Screen {
        val container = carContext.applicationContext.appContainer
        val renderer = LyricsSurfaceRenderer(
            lifecycle = lifecycle,
            hostFactory = VirtualDisplaySurfaceHostFactory(carContext, container),
        )
        val appManager = carContext.getCarService(AppManager::class.java)
        appManager.setSurfaceCallback(renderer)
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) {
                    container.firebase.suppressMessages(true)
                }

                override fun onStop(owner: LifecycleOwner) {
                    container.firebase.suppressMessages(false)
                }

                override fun onDestroy(owner: LifecycleOwner) {
                    appManager.setSurfaceCallback(null)
                    renderer.release()
                }
            },
        )
        return LyricsNavigationScreen(
            carContext = carContext,
            sessionFlow = container.coordinator.session,
            onCommand = container.playback::send,
        )
    }
}
