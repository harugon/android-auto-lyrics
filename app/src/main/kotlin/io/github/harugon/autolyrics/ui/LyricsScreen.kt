package io.github.harugon.autolyrics.ui

import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.harugon.autolyrics.R
import io.github.harugon.autolyrics.core.lyrics.LyricsCoordinator
import io.github.harugon.autolyrics.core.lyrics.LyricsPresenter
import io.github.harugon.autolyrics.core.lyrics.LyricsSession
import io.github.harugon.autolyrics.core.lyrics.LyricsStatus
import io.github.harugon.autolyrics.core.lyrics.Notice
import io.github.harugon.autolyrics.core.storage.AppSettings
import java.util.Locale

@Composable
fun LyricsScreen(
    session: LyricsSession,
    settings: AppSettings,
    accessGranted: Boolean,
    onGrant: () -> Unit,
    onChoose: () -> Unit,
    onRefresh: () -> Unit,
    onOffset: (Long) -> Unit,
    elapsedMs: () -> Long = SystemClock::elapsedRealtime,
) {
    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
        val track = session.track
        if (track != null) {
            Column(Modifier.padding(top = 20.dp, bottom = 12.dp)) {
                Text(
                    track.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                track.artist?.let {
                    Text(
                        it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        val notice = LyricsPresenter.notice(session, elapsedMs())
        val synced = session.status as? LyricsStatus.Synced
        val body = Modifier.weight(1f).fillMaxWidth()
        when {
            notice == null && synced != null -> FlowingLyrics(session, synced.timeline, settings, elapsedMs, body)
            notice == Notice.NO_PERMISSION && !accessGranted -> AccessRequest(onGrant, body)
            session.status is LyricsStatus.PlainOnly -> PlainLyrics(
                stringResource(R.string.notice_plain),
                (session.status as LyricsStatus.PlainOnly).record.plainLyrics.orEmpty(),
                settings.textScale,
                body,
            )
            else -> Message(
                stringResource(
                    if (notice == Notice.NO_PERMISSION) R.string.notice_connecting
                    else (notice ?: Notice.SEARCHING).screenText(),
                ),
                body,
            )
        }

        if (track != null) Controls(session, onChoose, onRefresh, onOffset)
    }
}

@Composable
private fun PlainLyrics(notice: String, text: String, textScale: Float, modifier: Modifier) {
    Column(modifier.verticalScroll(rememberScrollState())) {
        Text(notice, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            text,
            fontSize = (18 * textScale).sp,
            lineHeight = (30 * textScale).sp,
            modifier = Modifier.padding(vertical = 20.dp),
        )
    }
}

@Composable
private fun AccessRequest(onGrant: () -> Unit, modifier: Modifier) {
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
    ) {
        Text(stringResource(R.string.notice_no_permission), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.grant_explanation), style = MaterialTheme.typography.bodyLarge)
        Button(onGrant) { Text(stringResource(R.string.grant_access)) }
    }
}

@Composable
private fun Message(text: String, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.Center) {
        Text(text, style = MaterialTheme.typography.headlineSmall)
    }
}

@Composable
private fun Controls(
    session: LyricsSession,
    onChoose: () -> Unit,
    onRefresh: () -> Unit,
    onOffset: (Long) -> Unit,
) {
    Column(Modifier.padding(vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (session.status is LyricsStatus.Synced) {
            val offset = session.offsetMs
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.offset_label, String.format(Locale.ROOT, "%+.1f", offset / 1000.0)),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                if (offset != 0L) TextButton({ onOffset(0) }) { Text(stringResource(R.string.offset_reset)) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    { onOffset(offset - LyricsCoordinator.OFFSET_STEP_MS) },
                    Modifier.weight(1f),
                    enabled = offset > -LyricsCoordinator.MAX_OFFSET_MS,
                ) { Text(stringResource(R.string.offset_later)) }
                OutlinedButton(
                    { onOffset(offset + LyricsCoordinator.OFFSET_STEP_MS) },
                    Modifier.weight(1f),
                    enabled = offset < LyricsCoordinator.MAX_OFFSET_MS,
                ) { Text(stringResource(R.string.offset_earlier)) }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (session.status is LyricsStatus.Synced || session.status is LyricsStatus.PlainOnly) {
                    stringResource(R.string.lyrics_source)
                } else {
                    ""
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            TextButton(onRefresh) { Text(stringResource(R.string.refresh)) }
            TextButton(onChoose) { Text(stringResource(R.string.choose_lyrics)) }
        }
    }
}

@StringRes
internal fun Notice.screenText(): Int = when (this) {
    Notice.NO_PERMISSION -> R.string.notice_no_permission
    Notice.NO_PLAYER -> R.string.notice_no_player
    Notice.ADVERTISEMENT -> R.string.notice_ad
    Notice.SEARCHING -> R.string.notice_searching
    Notice.PLAIN_ONLY -> R.string.notice_plain
    Notice.INSTRUMENTAL -> R.string.notice_instrumental
    Notice.NOT_FOUND -> R.string.notice_not_found
    Notice.NEEDS_SELECTION -> R.string.notice_needs_selection
    Notice.OFFLINE -> R.string.notice_offline
    Notice.RATE_LIMITED -> R.string.notice_rate_limited
    Notice.SERVER_ERROR -> R.string.notice_server
    Notice.POSITION_UNKNOWN -> R.string.notice_position_unknown
}
