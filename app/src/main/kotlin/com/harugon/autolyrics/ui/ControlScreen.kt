package com.harugon.autolyrics.ui

import android.os.SystemClock
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.harugon.autolyrics.R
import com.harugon.autolyrics.core.lyrics.LyricsPresenter
import com.harugon.autolyrics.core.lyrics.LyricsSession
import com.harugon.autolyrics.core.lyrics.Notice
import com.harugon.autolyrics.core.playback.MediaCommand
import com.harugon.autolyrics.core.storage.AppSettings

/**
 * ナビ版のスマートフォン側の画面。
 *
 * 歌詞は車載画面に出すので、ここには再生の操作と歌詞の調整だけを置き、歌詞を表示する版と見分けられるようにする。
 */
@Composable
fun ControlScreen(
    session: LyricsSession,
    settings: AppSettings,
    cover: Cover?,
    accessGranted: Boolean,
    onGrant: () -> Unit,
    onChoose: () -> Unit,
    onRefresh: () -> Unit,
    onOffset: (Long) -> Unit,
    onCommand: (MediaCommand) -> Unit,
    elapsedMs: () -> Long = SystemClock::elapsedRealtime,
) {
    val track = session.track
    val notice = LyricsPresenter.notice(session, elapsedMs())
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        Text(
            stringResource(R.string.app_name),
            Modifier.padding(top = 16.dp, bottom = 12.dp),
            style = MaterialTheme.typography.titleLargeEmphasized,
        )
        when {
            notice == Notice.NO_PERMISSION && !accessGranted -> AccessRequest(onGrant, Modifier.weight(1f).fillMaxWidth())
            track == null -> Message(notice ?: Notice.NO_PLAYER, onChoose, Modifier.weight(1f).fillMaxWidth())
            else -> Box(
                Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    Modifier.widthIn(max = 480.dp).padding(vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    // 前の曲の画像が残っている間は出さない。
                    cover?.takeIf { it.trackKey == track.key }?.image?.let {
                        Image(
                            it, null,
                            Modifier.testTag("cover").align(Alignment.CenterHorizontally).size(220.dp)
                                .clip(MaterialTheme.shapes.extraLarge),
                            contentScale = ContentScale.Crop,
                        )
                    }
                    TrackNames(track, titleLines = 2)
                    PlayerControls(session, settings.animationEnabled, elapsedMs, onCommand, onChoose, onRefresh, onOffset)
                    Text(
                        stringResource(notice?.screenText() ?: R.string.lyrics_on_car),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
