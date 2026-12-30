package com.harugon.autolyrics.update

import android.app.Application
import androidx.compose.runtime.Composable

/**
 * アプリ内の独自自動アップデート（:updater を入れないビルド。Google Play 向けはこちら）。
 *
 * 自分を更新する処理も、そのための権限（REQUEST_INSTALL_PACKAGES など）もアプリに残らない。
 */
object AppUpdates {
    val isAvailable: Boolean = false

    @Suppress("UNUSED_PARAMETER")
    fun start(app: Application) = Unit

    @Composable
    fun SettingsContent() = Unit
}
