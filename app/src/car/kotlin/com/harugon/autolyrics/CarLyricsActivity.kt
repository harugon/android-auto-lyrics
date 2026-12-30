package com.harugon.autolyrics

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.autolyrics.ui.CarLyrics

/**
 * 車載画面に表示する歌詞。Android Autoのアプリ一覧から、停車中にだけ開ける。
 *
 * 走行中に閉じる判断はAndroid Autoに任せる。画面が見えない間は歌詞の動きも止まる。
 */
class CarLyricsActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val container = appContainer
        setContent {
            val session by container.coordinator.session.collectAsStateWithLifecycle()
            val settings by container.settings.collectAsStateWithLifecycle()
            val cover by container.cover.collectAsStateWithLifecycle()
            CarLyrics(session, settings, cover)
        }
    }

    override fun onStart() {
        super.onStart()
        appContainer.firebase.suppressMessages(true)
    }

    override fun onStop() {
        appContainer.firebase.suppressMessages(false)
        super.onStop()
    }
}
