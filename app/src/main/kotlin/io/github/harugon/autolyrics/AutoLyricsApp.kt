package io.github.harugon.autolyrics

import android.app.Application
import android.content.Context
import android.os.SystemClock
import androidx.datastore.preferences.preferencesDataStore
import io.github.harugon.autolyrics.core.lyrics.LrclibClient
import io.github.harugon.autolyrics.core.lyrics.LyricsCoordinator
import io.github.harugon.autolyrics.core.lyrics.LyricsRepository
import io.github.harugon.autolyrics.core.lyrics.WidgetContent
import io.github.harugon.autolyrics.core.lyrics.WidgetContents
import io.github.harugon.autolyrics.core.model.CarConditions
import io.github.harugon.autolyrics.core.model.CarSafety
import io.github.harugon.autolyrics.core.playback.CarLinkMonitor
import io.github.harugon.autolyrics.core.playback.MediaAccessService
import io.github.harugon.autolyrics.core.playback.PlaybackMonitor
import io.github.harugon.autolyrics.core.storage.AppSettings
import io.github.harugon.autolyrics.core.storage.RoomLyricsStore
import io.github.harugon.autolyrics.core.storage.SettingsStore
import io.github.harugon.autolyrics.widget.LyricsWidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

class AutoLyricsApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.start()
    }
}

private val Context.settingsDataStore by preferencesDataStore("settings")

/** アプリ全体で共有する依存関係。 */
class AppContainer(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val settingsStore = SettingsStore(context.settingsDataStore)
    val lyricsStore = RoomLyricsStore.create(context)
    val playback = PlaybackMonitor(context)
    val repository = LyricsRepository(LrclibClient(userAgent()), lyricsStore)
    val coordinator = LyricsCoordinator(playback.source, repository, lyricsStore, scope)

    val settings: StateFlow<AppSettings> =
        settingsStore.settings.stateIn(scope, SharingStarted.Eagerly, AppSettings())
    val carConditions: StateFlow<CarConditions> =
        CarLinkMonitor(context).conditions.stateIn(scope, SharingStarted.Eagerly, CarConditions())

    /** 接続状態が確認できるまでは、歌詞を含まない内容から始める。 */
    val widgetContent: StateFlow<WidgetContent> = WidgetContents.flow(
        session = coordinator.session,
        mode = carConditions.map(CarSafety::widgetMode).distinctUntilChanged(),
        elapsedMs = SystemClock::elapsedRealtime,
    ).stateIn(scope, SharingStarted.Eagerly, WidgetContent(restricted = true))

    fun start() {
        playback.start(
            scope,
            MediaAccessService.connected,
            settingsStore.settings.map { it.playerPackage }.distinctUntilChanged(),
        )
        LyricsWidgetUpdater(context, widgetContent, settings).start(scope)
    }

    private fun userAgent(): String {
        val contact = BuildConfig.CONTACT.ifEmpty { "Android" }
        return "AutoLyricsWidget/${BuildConfig.VERSION_NAME} ($contact)"
    }
}

val Context.appContainer: AppContainer get() = (applicationContext as AutoLyricsApp).container
