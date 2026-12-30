package com.harugon.autolyrics.firebase

import android.content.Context
import android.os.Bundle
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.appdistribution.FirebaseAppDistribution
import com.google.firebase.appdistribution.FirebaseAppDistributionException
import com.google.firebase.crashlytics.FirebaseCrashlytics
import com.google.firebase.inappmessaging.FirebaseInAppMessaging
import com.google.firebase.perf.FirebasePerformance
import com.google.firebase.remoteconfig.ConfigUpdate
import com.google.firebase.remoteconfig.ConfigUpdateListener
import com.google.firebase.remoteconfig.FirebaseRemoteConfig
import com.google.firebase.remoteconfig.FirebaseRemoteConfigException
import com.harugon.autolyrics.BuildConfig
import com.harugon.autolyrics.R
import com.harugon.autolyrics.core.lyrics.LyricsSession
import com.harugon.autolyrics.core.lyrics.LyricsStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.launch

/** 配信後に、アプリを更新せずに切り替えられる機能。初期値はres/xml/remote_config_defaults.xml。 */
data class RemoteFlags(
    /** 車に接続中の歌詞表示（車載機能を持つビルドだけ）。 */
    val carLyrics: Boolean = true,
    /** ウィジェットの動く歌詞。端末によって不具合が出た場合に、行単位の表示へ戻す。 */
    val widgetAnimation: Boolean = true,
)

/**
 * Firebaseの各機能の窓口。
 *
 * google-services.jsonなしでビルドした場合は[available]がfalseになり、何もしない。
 * 曲名・アーティスト・歌詞・通知の内容は、どの機能にも渡さない。
 */
class FirebaseServices(private val context: Context) {
    val available: Boolean = BuildConfig.FIREBASE_ENABLED && FirebaseApp.getApps(context).isNotEmpty()

    private val _flags = MutableStateFlow(RemoteFlags())
    val flags: StateFlow<RemoteFlags> = _flags

    fun start(scope: CoroutineScope, session: Flow<LyricsSession>, sendUsage: Flow<Boolean>) {
        if (!available) return
        // ほかの機能より先に有効にする必要がある。
        FirebaseAppCheck.getInstance().installAppCheckProviderFactory(appCheckProvider())
        startRemoteConfig()
        scope.launch { sendUsage.distinctUntilChanged().collect(::setCollection) }
        scope.launch { session.lyricsResults().collect(::logLyricsResult) }
    }

    private fun setCollection(enabled: Boolean) {
        FirebaseAnalytics.getInstance(context).setAnalyticsCollectionEnabled(enabled)
        FirebaseCrashlytics.getInstance().isCrashlyticsCollectionEnabled = enabled
        FirebasePerformance.getInstance().isPerformanceCollectionEnabled = enabled
        FirebaseInAppMessaging.getInstance().isAutomaticDataCollectionEnabled = enabled
    }

    private fun startRemoteConfig() {
        val config = FirebaseRemoteConfig.getInstance()
        fun apply() {
            _flags.value = RemoteFlags(config.getBoolean("car_lyrics_enabled"), config.getBoolean("widget_animation_enabled"))
        }
        config.setDefaultsAsync(R.xml.remote_config_defaults).addOnCompleteListener {
            apply()
            config.fetchAndActivate().addOnCompleteListener { apply() }
        }
        config.addOnConfigUpdateListener(object : ConfigUpdateListener {
            override fun onUpdate(update: ConfigUpdate) {
                config.activate().addOnCompleteListener { apply() }
            }

            override fun onError(error: FirebaseRemoteConfigException) {
                Log.w(TAG, "remote config: ${error.code}")
            }
        })
    }

    /** 見つかったかどうかの割合だけを調べる。どの曲かは送らない。 */
    private fun logLyricsResult(result: String) {
        FirebaseAnalytics.getInstance(context).logEvent("lyrics_result", Bundle().apply { putString("result", result) })
    }

    /** 車載画面には、お知らせを重ねて出さない。 */
    fun suppressMessages(suppress: Boolean) {
        if (available) FirebaseInAppMessaging.getInstance().setMessagesSuppressed(suppress)
    }

    /**
     * 配信版の更新を確認し、あればダイアログを出してインストールまで案内する。
     *
     * @param onResult 更新を始められなかった場合の理由。更新がなかった場合もnull以外を返す。
     */
    fun checkForUpdate(onResult: (UpdateResult) -> Unit = {}) {
        if (!available || !BuildConfig.IN_APP_UPDATE) return onResult(UpdateResult.UNAVAILABLE)
        var found = false
        FirebaseAppDistribution.getInstance().updateIfNewReleaseAvailable()
            .addOnProgressListener { found = true }
            .addOnSuccessListener { if (!found) onResult(UpdateResult.UP_TO_DATE) }
            .addOnFailureListener { error ->
                val code = (error as? FirebaseAppDistributionException)?.errorCode
                Log.w(TAG, "update: $code")
                onResult(
                    when (code) {
                        FirebaseAppDistributionException.Status.AUTHENTICATION_CANCELED,
                        FirebaseAppDistributionException.Status.INSTALLATION_CANCELED,
                        -> UpdateResult.CANCELED
                        else -> UpdateResult.FAILED
                    },
                )
            }
    }

    private companion object {
        const val TAG = "FirebaseServices"
    }
}

enum class UpdateResult { UNAVAILABLE, UP_TO_DATE, CANCELED, FAILED }

/** 曲ごとに確定した検索結果を、曲を特定できない分類名だけにして流す。 */
internal fun Flow<LyricsSession>.lyricsResults(): Flow<String> =
    map { it.track?.key to it.status.label() }.distinctUntilChanged().mapNotNull { it.second }

private fun LyricsStatus.label(): String? = when (this) {
    LyricsStatus.Idle, LyricsStatus.Searching -> null
    is LyricsStatus.Synced -> if (record.hasWords) "word_sync" else "line_sync"
    is LyricsStatus.PlainOnly -> "plain"
    is LyricsStatus.Instrumental -> "instrumental"
    LyricsStatus.NotFound -> "not_found"
    LyricsStatus.NeedsSelection -> "needs_selection"
    is LyricsStatus.Failed -> "failed"
}
