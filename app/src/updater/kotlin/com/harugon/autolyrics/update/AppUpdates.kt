package com.harugon.autolyrics.update

import android.app.Application
import androidx.compose.runtime.Composable
import com.harugon.autolyrics.BuildConfig
import com.harugon.autolyrics.R
import com.harugon.autolyrics.ui.UpdateSettingsSection
import com.harugon.updater.Updater
import com.harugon.updater.UpdaterConfig

/** アプリ内の独自自動アップデート（:updater を組み込む配布版。Google Play 向けビルドには入れない）。 */
object AppUpdates {
    val isAvailable: Boolean get() = Updater.getOrNull() != null

    fun start(app: Application) {
        if (BuildConfig.UPDATE_BASE_URL.isBlank()) return
        Updater.initialize(
            app,
            UpdaterConfig(
                baseUrl = BuildConfig.UPDATE_BASE_URL,
                appId = BuildConfig.UPDATE_APP_ID,
                isDebugBuild = BuildConfig.DEBUG,
                notificationIcon = R.drawable.ic_notification,
            ),
        ).onAppStart()
    }

    @Composable
    fun SettingsContent() {
        Updater.getOrNull()?.let { UpdateSettingsSection(it) }
    }
}
