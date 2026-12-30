package com.harugon.autolyrics

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.os.SystemClock
import androidx.datastore.preferences.preferencesDataStore
import com.harugon.autolyrics.core.lyrics.LrclibClient
import com.harugon.autolyrics.core.lyrics.LyricsCoordinator
import com.harugon.autolyrics.core.lyrics.LyricsRepository
import com.harugon.autolyrics.core.lyrics.WidgetContent
import com.harugon.autolyrics.core.lyrics.WidgetContents
import com.harugon.autolyrics.core.model.CarConditions
import com.harugon.autolyrics.core.model.CarSafety
import com.harugon.autolyrics.core.playback.CarLinkMonitor
import com.harugon.autolyrics.core.playback.MediaAccessService
import com.harugon.autolyrics.core.playback.PlaybackMonitor
import com.harugon.autolyrics.core.storage.AppSettings
import com.harugon.autolyrics.core.storage.RoomLyricsStore
import com.harugon.autolyrics.core.storage.SettingsStore
import com.harugon.autolyrics.firebase.FirebaseServices
import com.harugon.autolyrics.firebase.LrclibMetrics
import com.harugon.autolyrics.firebase.PushService
import com.harugon.autolyrics.ui.Cover
import com.harugon.autolyrics.update.AppUpdates
import com.harugon.autolyrics.widget.CarDisplayLog
import com.harugon.autolyrics.widget.LyricsDocument
import com.harugon.autolyrics.widget.LyricsWidgetUpdater
import java.io.File
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import okhttp3.OkHttpClient

class AutoLyricsApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.start()
        AppUpdates.start(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        container.configuration.value = Configuration(newConfig)
    }
}

private val Context.settingsDataStore by preferencesDataStore("settings")

/** アプリ全体で共有する依存関係。 */
class AppContainer(private val context: Context) {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val firebase = FirebaseServices(context)
    val settingsStore = SettingsStore(context.settingsDataStore)
    val lyricsStore = RoomLyricsStore.create(context)
    val playback = PlaybackMonitor(context)
    val carDisplayLog = CarDisplayLog(File(context.noBackupFilesDir, "car-display.log"))
    val repository = LyricsRepository(LrclibClient(userAgent(), http = http()), lyricsStore)
    val coordinator = LyricsCoordinator(playback.source, repository, lyricsStore, scope)

    val settings: StateFlow<AppSettings> =
        settingsStore.settings.stateIn(scope, SharingStarted.Eagerly, AppSettings())
    val carConditions: StateFlow<CarConditions> =
        CarLinkMonitor(context).conditions.stateIn(scope, SharingStarted.Eagerly, CarConditions())

    /** 再生中の曲のカバーアートと背景の色。画面が見ている間だけ作る。 */
    val cover: StateFlow<Cover?> = playback.artwork
        .map { it?.let(Cover::of) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /** ウィジェット内のアニメーションを使えるか。描画プログラムを作れなかった場合は、以後は行単位の表示に戻す。 */
    val widgetAnimation = MutableStateFlow(LyricsDocument.supported)

    /** ウィジェットの色と文字サイズは生成時に決まるため、端末の表示設定が変わったら作り直す。 */
    val configuration = MutableStateFlow(Configuration(context.resources.configuration))

    /** 接続状態が確認できるまでは、歌詞を含まない内容から始める。 */
    val widgetContent: StateFlow<WidgetContent> = WidgetContents.flow(
        session = coordinator.session,
        mode = combine(carConditions, settingsStore.settings, firebase.flags) { car, s, flags ->
            CarSafety.widgetMode(car.copy(testing = BuildConfig.CAR_LYRICS_TEST && s.carLyricsTest && flags.carLyrics))
        }.distinctUntilChanged(),
        animated = combine(settings, widgetAnimation, firebase.flags) { s, available, flags ->
            s.animationEnabled && available && flags.widgetAnimation
        }
            .distinctUntilChanged(),
        elapsedMs = SystemClock::elapsedRealtime,
    ).stateIn(scope, SharingStarted.Eagerly, WidgetContent(restricted = true))

    fun start() {
        carDisplayLog.start(scope)
        PushService.createChannel(context)
        firebase.start(scope, coordinator.session, settingsStore.settings.map { it.sendUsage })
        playback.start(
            scope,
            MediaAccessService.connected,
            settingsStore.settings.map { it.playerPackage }.distinctUntilChanged(),
        )
        LyricsWidgetUpdater(context, widgetContent, combine(settings, configuration, ::Pair)).start(scope)
    }

    private fun http() = OkHttpClient.Builder()
        .callTimeout(20, TimeUnit.SECONDS)
        .apply { if (firebase.available) addInterceptor(LrclibMetrics()) }
        .build()

    private fun userAgent(): String {
        val contact = BuildConfig.CONTACT.ifEmpty { "Android" }
        return "AutoLyricsWidget/${BuildConfig.VERSION_NAME} ($contact)"
    }
}

val Context.appContainer: AppContainer get() = (applicationContext as AutoLyricsApp).container
