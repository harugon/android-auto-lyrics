package com.harugon.autolyrics.core.storage

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import java.io.IOException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map

enum class ThemeMode { SYSTEM, LIGHT, DARK, HIGH_CONTRAST }

data class AppSettings(
    /** 固定するプレーヤーのパッケージ名。nullなら自動選択。 */
    val playerPackage: String? = null,
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val textScale: Float = 1f,
    /** 現在行の前後に表示する行数。 */
    val contextLines: Int = 4,
    val animationEnabled: Boolean = true,
    /** 車に接続中も歌詞を表示する。テスト用ビルドでだけ使う。 */
    val carLyricsTest: Boolean = true,
    /** 利用状況・不具合・速度の記録をFirebaseに送る。 */
    val sendUsage: Boolean = true,
) {
    companion object {
        val TEXT_SCALE_RANGE = 0.8f..1.6f
        val CONTEXT_LINES_RANGE = 0..6
    }
}

class SettingsStore(private val dataStore: DataStore<Preferences>) {
    val settings: Flow<AppSettings> = dataStore.data
        .catch { if (it is IOException) emit(emptyPreferences()) else throw it }
        .map { it.toSettings() }

    suspend fun update(change: (AppSettings) -> AppSettings) {
        dataStore.edit { prefs ->
            val next = change(prefs.toSettings())
            if (next.playerPackage == null) prefs -= PLAYER else prefs[PLAYER] = next.playerPackage
            prefs[THEME] = next.theme.name
            prefs[TEXT_SCALE] = next.textScale.coerceIn(AppSettings.TEXT_SCALE_RANGE)
            prefs[CONTEXT_LINES] = next.contextLines.coerceIn(AppSettings.CONTEXT_LINES_RANGE)
            prefs[ANIMATION] = next.animationEnabled
            prefs[CAR_TEST] = next.carLyricsTest
            prefs[SEND_USAGE] = next.sendUsage
        }
    }

    private fun Preferences.toSettings(): AppSettings {
        val default = AppSettings()
        return AppSettings(
            playerPackage = this[PLAYER],
            theme = ThemeMode.entries.firstOrNull { it.name == this[THEME] } ?: default.theme,
            textScale = this[TEXT_SCALE] ?: default.textScale,
            contextLines = this[CONTEXT_LINES] ?: default.contextLines,
            animationEnabled = this[ANIMATION] ?: default.animationEnabled,
            carLyricsTest = this[CAR_TEST] ?: default.carLyricsTest,
            sendUsage = this[SEND_USAGE] ?: default.sendUsage,
        )
    }

    private companion object {
        val PLAYER = stringPreferencesKey("player_package")
        val THEME = stringPreferencesKey("theme")
        val TEXT_SCALE = floatPreferencesKey("text_scale")
        val CONTEXT_LINES = intPreferencesKey("context_lines")
        val ANIMATION = booleanPreferencesKey("animation_enabled")
        val SEND_USAGE = booleanPreferencesKey("send_usage")
        val CAR_TEST = booleanPreferencesKey("car_lyrics_test")
    }
}
