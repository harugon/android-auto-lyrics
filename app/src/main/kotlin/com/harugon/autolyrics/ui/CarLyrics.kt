package com.harugon.autolyrics.ui

import android.os.SystemClock
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.harugon.autolyrics.core.lyrics.LyricsPresenter
import com.harugon.autolyrics.core.lyrics.LyricsSession
import com.harugon.autolyrics.core.lyrics.LyricsStatus
import com.harugon.autolyrics.core.lyrics.Notice
import com.harugon.autolyrics.core.storage.AppSettings
import com.harugon.autolyrics.core.storage.ThemeMode

/** 離れて見るため、暗い背景に大きな文字で、曲名と歌詞だけを出す。カバーアートがあれば、その色を背景に敷く。 */
@Composable
internal fun CarLyrics(
    session: LyricsSession,
    settings: AppSettings,
    cover: Cover?,
    elapsedMs: () -> Long = SystemClock::elapsedRealtime,
    contentPadding: PaddingValues = PaddingValues(),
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
                BoxWithConstraints(Modifier.safeDrawingPadding().padding(contentPadding)) {
                    val height = maxHeight
                    val scale = carTextScale(maxWidth, height)
                    Column(
                        Modifier.fillMaxSize().padding(
                            horizontal = (maxWidth * 0.05f).coerceIn(12.dp, 40.dp),
                            vertical = (height * 0.035f).coerceIn(4.dp, 16.dp),
                        ),
                    ) {
                        // 低い画面では、曲名より歌詞に場所を使う。
                        session.track?.takeIf { height >= 180.dp }?.let {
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
                                session, synced.timeline,
                                settings.copy(
                                    theme = theme,
                                    textScale = settings.textScale * scale,
                                    // 行数を絞っていなければ、画面の下まで歌詞で埋める。
                                    contextLines = if (settings.contextLines >= AppSettings().contextLines) Int.MAX_VALUE else settings.contextLines,
                                ),
                                elapsedMs, Modifier.weight(1f).fillMaxWidth(),
                            )
                        } else {
                            Text(
                                stringResource((notice ?: Notice.SEARCHING).screenText()),
                                Modifier.padding(top = (height * 0.08f).coerceAtMost(32.dp)),
                                style = if (scale < 1f) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall,
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 歌詞の文字の倍率。高さと幅のうち、余裕のないほうに合わせる。
 *
 * 分割表示で狭くなっても1行に10文字ほど入り、全画面では広さに見合う大きさになる。
 */
internal fun carTextScale(width: Dp, height: Dp): Float {
    val byHeight = maxOf(height / 400.dp, (height / 300.dp).coerceAtMost(1f))
    return minOf(byHeight, width / 360.dp).coerceIn(0.7f, 2.5f)
}
