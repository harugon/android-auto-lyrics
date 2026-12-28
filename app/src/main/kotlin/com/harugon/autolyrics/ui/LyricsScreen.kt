package com.harugon.autolyrics.ui

import android.os.SystemClock
import androidx.annotation.StringRes
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.harugon.autolyrics.R
import com.harugon.autolyrics.core.lyrics.LyricsPresenter
import com.harugon.autolyrics.core.lyrics.LyricsSession
import com.harugon.autolyrics.core.lyrics.LyricsStatus
import com.harugon.autolyrics.core.lyrics.Notice
import com.harugon.autolyrics.core.model.Track
import com.harugon.autolyrics.core.playback.MediaCommand
import com.harugon.autolyrics.core.storage.AppSettings

@Composable
fun LyricsScreen(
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
    var open by rememberSaveable { mutableStateOf(false) }
    val track = session.track
    // 前の曲の画像が残っている間は出さない。
    val image = cover?.takeIf { it.trackKey == track?.key }?.image
    val lyrics: @Composable (Modifier) -> Unit = { modifier ->
        // 読み上げでは取っ手が同じ操作を担うので、ここには意味を付けない。
        val tap = if (track == null) Modifier else Modifier.pointerInput(Unit) { detectTapGestures { open = !open } }
        Box(modifier.then(tap)) { LyricsBody(session, settings, accessGranted, onGrant, onChoose, elapsedMs) }
    }
    val panel = @Composable {
        PlayerPanel(
            session, open, { open = it }, settings.animationEnabled, elapsedMs, onCommand, onChoose, onRefresh, onOffset,
        )
    }

    if (isWide() && track != null) {
        // 高さが足りないので、操作を開いても歌詞が隠れないよう左右に分ける。
        Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), Arrangement.spacedBy(32.dp)) {
            Column(Modifier.weight(0.4f).fillMaxHeight().padding(top = 16.dp), Arrangement.spacedBy(12.dp)) {
                // 操作を開くと、空いた高さに合わせて画像が縮む。
                BoxWithConstraints(Modifier.weight(1f)) {
                    val side = minOf(maxWidth, maxHeight)
                    if (image != null && side >= 40.dp) {
                        Image(
                            image, null,
                            Modifier.testTag("cover").size(side).clip(MaterialTheme.shapes.extraLarge),
                            contentScale = ContentScale.Crop,
                        )
                    }
                }
                TrackNames(track, titleLines = 1)
                panel()
            }
            lyrics(Modifier.weight(0.6f).fillMaxHeight())
        }
    } else {
        Column(Modifier.fillMaxSize().padding(horizontal = 24.dp)) {
            if (track != null) TrackHeader(track, image, Modifier.padding(top = 16.dp, bottom = 12.dp))
            lyrics(Modifier.weight(1f).fillMaxWidth())
            panel()
        }
    }
}

/** 横向きのスマートフォンやタブレットのように、左右に分けられる幅があるか。 */
@Composable
internal fun isWide(): Boolean {
    val size = LocalWindowInfo.current.containerSize
    return size.width > size.height && size.width >= with(LocalDensity.current) { 600.dp.toPx() }
}

@Composable
private fun LyricsBody(
    session: LyricsSession,
    settings: AppSettings,
    accessGranted: Boolean,
    onGrant: () -> Unit,
    onChoose: () -> Unit,
    elapsedMs: () -> Long,
) {
    val notice = LyricsPresenter.notice(session, elapsedMs())
    val status = session.status
    val body = Modifier.fillMaxSize()
    when {
        notice == null && status is LyricsStatus.Synced ->
            FlowingLyrics(session, status.timeline, settings, elapsedMs, body.fadeEdges())
        notice == Notice.NO_PERMISSION && !accessGranted -> AccessRequest(onGrant, body)
        status is LyricsStatus.PlainOnly -> PlainLyrics(
            stringResource(R.string.notice_plain),
            status.record.plainLyrics.orEmpty(),
            settings.textScale,
            body,
        )
        else -> Message(notice ?: Notice.SEARCHING, onChoose, body)
    }
}

/** 上下の端で歌詞が急に切れないよう、なだらかに消す。 */
private fun Modifier.fadeEdges() = graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen).drawWithContent {
    drawContent()
    if (size.height <= 0f) return@drawWithContent
    val edge = (20.dp.toPx() / size.height).coerceAtMost(0.5f)
    drawRect(
        Brush.verticalGradient(0f to Color.Transparent, edge to Color.Black, 1f - edge to Color.Black, 1f to Color.Transparent),
        blendMode = BlendMode.DstIn,
    )
}

/** 曲名とアーティスト。カバーアートがあれば左に添える。 */
@Composable
private fun TrackHeader(track: Track, image: ImageBitmap?, modifier: Modifier = Modifier) {
    Row(modifier, Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        image?.let {
            Image(it, null, Modifier.size(64.dp).clip(MaterialTheme.shapes.large), contentScale = ContentScale.Crop)
        }
        TrackNames(track, titleLines = if (image == null) 2 else 1, Modifier.weight(1f))
    }
}

@Composable
private fun TrackNames(track: Track, titleLines: Int, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(
            track.title,
            style = MaterialTheme.typography.titleLargeEmphasized,
            maxLines = titleLines,
            overflow = TextOverflow.Ellipsis,
        )
        track.artist?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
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
        Text(stringResource(R.string.notice_no_permission), style = MaterialTheme.typography.headlineSmallEmphasized)
        Text(stringResource(R.string.grant_explanation), style = MaterialTheme.typography.bodyLarge)
        Button(onGrant, ButtonDefaults.shapes()) { Text(stringResource(R.string.grant_access)) }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Message(notice: Notice, onChoose: () -> Unit, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically)) {
        val connecting = notice == Notice.NO_PERMISSION
        if (connecting || notice == Notice.SEARCHING) LoadingIndicator(Modifier.size(64.dp))
        Text(
            stringResource(if (connecting) R.string.notice_connecting else notice.screenText()),
            style = MaterialTheme.typography.headlineSmallEmphasized,
        )
        if (notice == Notice.NEEDS_SELECTION || notice == Notice.NOT_FOUND) {
            Button(onChoose, ButtonDefaults.shapes()) { Text(stringResource(R.string.choose_lyrics)) }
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
