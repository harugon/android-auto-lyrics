package com.harugon.autolyrics

import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.harugon.autolyrics.core.lyrics.LyricsPresenter
import com.harugon.autolyrics.core.lyrics.LyricsSession
import com.harugon.autolyrics.core.lyrics.LyricsStatus
import com.harugon.autolyrics.core.lyrics.Notice
import com.harugon.autolyrics.core.storage.AppSettings
import com.harugon.autolyrics.core.storage.ThemeMode
import com.harugon.autolyrics.ui.AppTheme
import com.harugon.autolyrics.ui.Cover
import com.harugon.autolyrics.ui.CoverTheme
import com.harugon.autolyrics.ui.FlowingLyrics
import com.harugon.autolyrics.ui.isPlaying
import com.harugon.autolyrics.ui.screenText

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

/** 離れて見るため、暗い背景に大きな文字で、曲名と歌詞だけを出す。カバーアートがあれば、その色を背景に敷く。 */
@Composable
internal fun CarLyrics(
    session: LyricsSession,
    settings: AppSettings,
    cover: Cover?,
    elapsedMs: () -> Long = SystemClock::elapsedRealtime,
) {
    val theme = if (settings.theme == ThemeMode.HIGH_CONTRAST) settings.theme else ThemeMode.DARK
    AppTheme(theme) {
        val colors = cover?.colors?.takeIf { session.track != null && theme != ThemeMode.HIGH_CONTRAST }
        CoverTheme(colors, moving = settings.animationEnabled && session.isPlaying) {
            Surface(
                Modifier.fillMaxSize(),
                color = if (colors != null) Color.Transparent else MaterialTheme.colorScheme.surface,
                contentColor = MaterialTheme.colorScheme.onSurface,
            ) {
                BoxWithConstraints(Modifier.safeDrawingPadding()) {
                    val scale = (maxHeight / 400.dp).coerceIn(1f, 1.7f)
                    Column(Modifier.fillMaxSize().padding(horizontal = 40.dp, vertical = 16.dp)) {
                        session.track?.let {
                            Text(
                                listOfNotNull(it.title, it.artist).joinToString(" — "),
                                Modifier.padding(bottom = 16.dp),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        val notice = LyricsPresenter.notice(session, elapsedMs())
                        val synced = session.status as? LyricsStatus.Synced
                        if (notice == null && synced != null) {
                            FlowingLyrics(
                                session, synced.timeline, settings.copy(theme = theme, textScale = settings.textScale * scale),
                                elapsedMs, Modifier.weight(1f).fillMaxWidth(),
                            )
                        } else {
                            Text(
                                stringResource((notice ?: Notice.SEARCHING).screenText()),
                                Modifier.padding(top = 32.dp),
                                style = MaterialTheme.typography.headlineSmall,
                            )
                        }
                    }
                }
            }
        }
    }
}
