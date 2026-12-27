package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.PlayState
import io.github.harugon.autolyrics.core.model.PlaybackClock
import io.github.harugon.autolyrics.core.model.PlaybackSource
import io.github.harugon.autolyrics.core.model.WidgetMode
import kotlin.math.ceil
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.transformLatest

/** 歌詞の代わりに表示する案内。 */
enum class Notice {
    NO_PERMISSION, NO_PLAYER, ADVERTISEMENT, SEARCHING, PLAIN_ONLY, INSTRUMENTAL,
    NOT_FOUND, NEEDS_SELECTION, OFFLINE, RATE_LIMITED, SERVER_ERROR, POSITION_UNKNOWN,
}

/** ある時点での現在行。 */
data class SyncPosition(
    /** 現在行。最初の行より前は-1。 */
    val index: Int,
    /** 次の行に変わるまでの実時間。進行していない、または最終行ならnull。 */
    val nextChangeInMs: Long?,
)

object LyricsPresenter {
    fun notice(session: LyricsSession, nowElapsedMs: Long): Notice? {
        val active = when (val source = session.source) {
            PlaybackSource.NoPermission -> return Notice.NO_PERMISSION
            PlaybackSource.NoSession -> return Notice.NO_PLAYER
            is PlaybackSource.Active -> source
        }
        if (active.isAdvertisement) return Notice.ADVERTISEMENT
        return when (val status = session.status) {
            LyricsStatus.Idle, LyricsStatus.Searching -> Notice.SEARCHING
            is LyricsStatus.PlainOnly -> Notice.PLAIN_ONLY
            is LyricsStatus.Instrumental -> Notice.INSTRUMENTAL
            LyricsStatus.NotFound -> Notice.NOT_FOUND
            LyricsStatus.NeedsSelection -> Notice.NEEDS_SELECTION
            is LyricsStatus.Failed -> when (status.reason) {
                FailureReason.OFFLINE -> Notice.OFFLINE
                FailureReason.RATE_LIMITED -> Notice.RATE_LIMITED
                FailureReason.SERVER -> Notice.SERVER_ERROR
            }
            is LyricsStatus.Synced ->
                if (PlaybackClock.estimate(active.snapshot, nowElapsedMs) == null) Notice.POSITION_UNKNOWN else null
        }
    }

    /** 同期歌詞がない、または位置が不明ならnull。 */
    fun position(session: LyricsSession, nowElapsedMs: Long): SyncPosition? {
        val active = session.source as? PlaybackSource.Active ?: return null
        val timeline = (session.status as? LyricsStatus.Synced)?.timeline ?: return null
        val snapshot = active.snapshot
        val position = PlaybackClock.lyricPosition(
            snapshot, nowElapsedMs, session.offsetMs, active.track.durationMs,
        ) ?: return null
        val index = timeline.indexAt(position)
        val next = timeline.lines.getOrNull(index + 1)
        val moving = snapshot.state == PlayState.PLAYING && snapshot.speed > 0f
        // 補正が負の間は丸める前の位置から待ち時間を求める。
        val raw = (PlaybackClock.estimate(snapshot, nowElapsedMs) ?: return null) + session.offsetMs
        val reachable = next != null && active.track.durationMs?.let { it <= 0 || next.timeMs <= it } != false
        return SyncPosition(
            index = index,
            nextChangeInMs = if (moving && next != null && reachable) {
                ceil((next.timeMs - raw) / snapshot.speed.toDouble()).toLong().coerceAtLeast(1)
            } else {
                null
            },
        )
    }
}

/** ウィジェットに渡す表示内容。車載制限中は[lines]がnullになり、歌詞そのものが渡らない。 */
data class WidgetContent(
    val title: String? = null,
    val artist: String? = null,
    val notice: Notice? = null,
    val lines: Lines? = null,
    val restricted: Boolean = false,
) {
    data class Lines(val previous: String?, val current: String?, val next: String?)
}

object WidgetContents {
    /**
     * 歌詞の行が変わる時刻にだけ値を流す。フレーム単位の更新は行わない。
     * [WidgetMode.TRACK_ONLY]ではタイマー自体を動かさない。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun flow(
        session: Flow<LyricsSession>,
        mode: Flow<WidgetMode>,
        elapsedMs: () -> Long,
    ): Flow<WidgetContent> = combine(session, mode, ::Pair)
        .transformLatest { (session, mode) ->
            while (true) {
                val now = elapsedMs()
                emit(content(session, mode, now))
                if (mode != WidgetMode.SYNCED_LYRICS) break
                delay(LyricsPresenter.position(session, now)?.nextChangeInMs ?: break)
            }
        }
        .distinctUntilChanged()

    fun content(session: LyricsSession, mode: WidgetMode, nowElapsedMs: Long): WidgetContent {
        val notice = LyricsPresenter.notice(session, nowElapsedMs)
        val base = WidgetContent(title = session.track?.title, artist = session.track?.artist)
        if (mode == WidgetMode.TRACK_ONLY) {
            // 歌詞に関する案内も出さず、設定が必要な場合と再生元がない場合だけ知らせる。
            val basic = notice?.takeIf { it == Notice.NO_PERMISSION || it == Notice.NO_PLAYER }
            return base.copy(notice = basic, restricted = true)
        }
        if (notice != null) return base.copy(notice = notice)
        val index = LyricsPresenter.position(session, nowElapsedMs)?.index ?: return base
        val lines = (session.status as LyricsStatus.Synced).timeline.lines
        return base.copy(
            lines = WidgetContent.Lines(
                previous = lines.getOrNull(index - 1)?.text,
                current = lines.getOrNull(index)?.text,
                next = lines.getOrNull(index + 1)?.text,
            ),
        )
    }
}
