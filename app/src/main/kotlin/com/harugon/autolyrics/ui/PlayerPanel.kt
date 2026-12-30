package com.harugon.autolyrics.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.harugon.autolyrics.R
import com.harugon.autolyrics.core.lyrics.LyricsCoordinator
import com.harugon.autolyrics.core.lyrics.LyricsSession
import com.harugon.autolyrics.core.lyrics.LyricsStatus
import com.harugon.autolyrics.core.model.PlayState
import com.harugon.autolyrics.core.model.PlaybackClock
import com.harugon.autolyrics.core.model.PlaybackSource
import com.harugon.autolyrics.core.playback.MediaCommand
import java.util.Locale
import kotlinx.coroutines.delay

/**
 * 再生の操作と歌詞の調整。普段は取っ手だけを出し、取っ手か歌詞のタップ、または上へのスワイプで開く。
 */
@Composable
internal fun PlayerPanel(
    session: LyricsSession,
    open: Boolean,
    onOpen: (Boolean) -> Unit,
    animated: Boolean,
    elapsedMs: () -> Long,
    onCommand: (MediaCommand) -> Unit,
    onChoose: () -> Unit,
    onRefresh: () -> Unit,
    onOffset: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (session.source !is PlaybackSource.Active) return
    val motion = MaterialTheme.motionScheme
    val threshold = with(LocalDensity.current) { 24.dp.toPx() }
    var dragged by remember { mutableFloatStateOf(0f) }
    Column(
        modifier.fillMaxWidth().draggable(
            rememberDraggableState { dragged += it },
            Orientation.Vertical,
            onDragStarted = { dragged = 0f },
            onDragStopped = { if (dragged < -threshold) onOpen(true) else if (dragged > threshold) onOpen(false) },
        ),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Handle(open, onOpen)
        AnimatedVisibility(
            open,
            enter = expandVertically(motion.defaultSpatialSpec(), Alignment.Top) + fadeIn(motion.defaultEffectsSpec()),
            exit = shrinkVertically(motion.defaultSpatialSpec(), Alignment.Top) + fadeOut(motion.fastEffectsSpec()),
        ) {
            PlayerControls(
                session, animated, elapsedMs, onCommand, onChoose, onRefresh, onOffset,
                Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp),
            )
        }
    }
}

/** 再生位置、再生の操作、時刻補正と歌詞の選択。再生中の曲がなければ何も出さない。 */
@Composable
internal fun PlayerControls(
    session: LyricsSession,
    animated: Boolean,
    elapsedMs: () -> Long,
    onCommand: (MediaCommand) -> Unit,
    onChoose: () -> Unit,
    onRefresh: () -> Unit,
    onOffset: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val source = session.source as? PlaybackSource.Active ?: return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Progress(source, animated, elapsedMs)
        Transport(source.snapshot.state, onCommand)
        if (session.status is LyricsStatus.Synced) Offsets(session.offsetMs, onOffset)
        Links(session.status, onChoose, onRefresh)
    }
}

@Composable
private fun Handle(open: Boolean, onOpen: (Boolean) -> Unit) {
    val label = stringResource(if (open) R.string.controls_close else R.string.controls_open)
    Box(
        Modifier
            .size(width = 96.dp, height = 48.dp)
            .clickable(remember { MutableInteractionSource() }, indication = null, role = Role.Button) { onOpen(!open) }
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Surface(Modifier.size(width = 40.dp, height = 5.dp), CircleShape, MaterialTheme.colorScheme.outline) {}
    }
}

/** 曲の情報と再生位置。位置や長さが分からなければ、その部分を出さない。 */
@Composable
private fun Progress(source: PlaybackSource.Active, animated: Boolean, elapsedMs: () -> Long) {
    val track = source.track
    val playing = source.snapshot.state == PlayState.PLAYING
    var now by remember { mutableLongStateOf(elapsedMs()) }
    LaunchedEffect(source) {
        now = elapsedMs()
        while (playing) {
            delay(500)
            now = elapsedMs()
        }
    }
    val duration = track.durationMs
    val position = PlaybackClock.lyricPosition(source.snapshot, now, 0, duration)
    val details = listOfNotNull(track.album, track.trackNumber?.let { stringResource(R.string.track_number, it) })
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (details.isNotEmpty()) {
            Text(
                details.joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (duration != null && position != null) {
            val wave = playing && animated
            LinearWavyProgressIndicator(
                progress = { position.toFloat() / duration },
                modifier = Modifier.fillMaxWidth(),
                amplitude = { if (wave) 1f else 0f },
                waveSpeed = if (wave) 20.dp else 0.dp,
            )
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                for (time in listOf(position, duration)) {
                    Text(
                        formatDuration(time),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun Transport(state: PlayState, onCommand: (MediaCommand) -> Unit) {
    // 読み込み中も再生は続いているので、止める操作を出す。
    val playing = state == PlayState.PLAYING || state == PlayState.BUFFERING
    val sources = remember { List(3) { MutableInteractionSource() } }
    Box(Modifier.fillMaxWidth(), Alignment.Center) {
        ButtonGroup(overflowIndicator = {}) {
            customItem({
                FilledTonalIconButton(
                    { onCommand(MediaCommand.PREVIOUS) },
                    IconButtonDefaults.shapes(IconButtonDefaults.mediumRoundShape, IconButtonDefaults.mediumPressedShape),
                    Modifier.size(IconButtonDefaults.mediumContainerSize()).animateWidth(sources[0]),
                    interactionSource = sources[0],
                ) { Symbol(R.drawable.ic_skip_previous, R.string.previous_track) }
            }) {}
            customItem({
                FilledIconButton(
                    { onCommand(if (playing) MediaCommand.PAUSE else MediaCommand.PLAY) },
                    // 再生中は角ばらせ、止まっている間は丸くする。
                    IconButtonDefaults.shapes(
                        if (playing) IconButtonDefaults.mediumSquareShape else IconButtonDefaults.mediumRoundShape,
                        IconButtonDefaults.mediumPressedShape,
                    ),
                    Modifier
                        .size(IconButtonDefaults.mediumContainerSize(IconButtonDefaults.IconButtonWidthOption.Wide))
                        .animateWidth(sources[1]),
                    interactionSource = sources[1],
                ) {
                    if (playing) Symbol(R.drawable.ic_pause, R.string.pause) else Symbol(R.drawable.ic_play_arrow, R.string.play)
                }
            }) {}
            customItem({
                FilledTonalIconButton(
                    { onCommand(MediaCommand.NEXT) },
                    IconButtonDefaults.shapes(IconButtonDefaults.mediumRoundShape, IconButtonDefaults.mediumPressedShape),
                    Modifier.size(IconButtonDefaults.mediumContainerSize()).animateWidth(sources[2]),
                    interactionSource = sources[2],
                ) { Symbol(R.drawable.ic_skip_next, R.string.next_track) }
            }) {}
        }
    }
}

@Composable
private fun Symbol(@DrawableRes icon: Int, @StringRes label: Int) =
    Icon(painterResource(icon), stringResource(label), Modifier.size(IconButtonDefaults.mediumIconSize))

@Composable
private fun Offsets(offset: Long, onOffset: (Long) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        // リセットの有無で高さが変わらないようにする。
        Row(Modifier.height(ButtonDefaults.MinHeight), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.offset_label, String.format(Locale.ROOT, "%+.1f", offset / 1000.0)),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            if (offset != 0L) TextButton({ onOffset(0) }, ButtonDefaults.shapes()) { Text(stringResource(R.string.offset_reset)) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                { onOffset(offset - LyricsCoordinator.OFFSET_STEP_MS) },
                ButtonDefaults.shapes(),
                Modifier.weight(1f),
                enabled = offset > -LyricsCoordinator.MAX_OFFSET_MS,
            ) { Text(stringResource(R.string.offset_later)) }
            FilledTonalButton(
                { onOffset(offset + LyricsCoordinator.OFFSET_STEP_MS) },
                ButtonDefaults.shapes(),
                Modifier.weight(1f),
                enabled = offset < LyricsCoordinator.MAX_OFFSET_MS,
            ) { Text(stringResource(R.string.offset_earlier)) }
        }
    }
}

@Composable
private fun Links(status: LyricsStatus, onChoose: () -> Unit, onRefresh: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val found = status is LyricsStatus.Synced || status is LyricsStatus.PlainOnly
        Text(
            if (found) stringResource(R.string.lyrics_source) else "",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onRefresh, ButtonDefaults.shapes()) { Text(stringResource(R.string.refresh)) }
        TextButton(onChoose, ButtonDefaults.shapes()) { Text(stringResource(R.string.choose_lyrics)) }
    }
}

internal fun formatDuration(ms: Long): String =
    String.format(Locale.ROOT, "%d:%02d", ms / 60_000, ms / 1000 % 60)
