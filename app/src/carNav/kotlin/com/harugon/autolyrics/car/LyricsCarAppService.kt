package com.harugon.autolyrics.car

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.car.app.AppManager
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleEventObserver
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
        val log = container.carDisplayLog
        log.add("セッション: 画面を作成")
        lifecycle.addObserver(LifecycleEventObserver { _, event -> log.add("セッション: ${event.name}") })
        // スマートフォンの画面の消灯が、車載画面の停止と重なるかを確かめる。
        val phoneScreen = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                log.add(if (intent.action == Intent.ACTION_SCREEN_ON) "スマートフォンの画面: 点灯" else "スマートフォンの画面: 消灯")
            }
        }
        val appContext = carContext.applicationContext
        appContext.registerReceiver(
            phoneScreen,
            IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) },
            Context.RECEIVER_NOT_EXPORTED,
        )
        val renderer = LyricsSurfaceRenderer(
            lifecycle = lifecycle,
            log = log::add,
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
                    appContext.unregisterReceiver(phoneScreen)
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
