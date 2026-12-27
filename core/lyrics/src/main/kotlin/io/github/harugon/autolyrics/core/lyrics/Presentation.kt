package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.LyricLine
import io.github.harugon.autolyrics.core.model.PlayState
import io.github.harugon.autolyrics.core.model.PlaybackClock
import io.github.harugon.autolyrics.core.model.PlaybackSource
import io.github.harugon.autolyrics.core.model.WidgetMode
import kotlin.math.abs
import kotlin.math.ceil
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine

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

/**
 * ホスト側で動かすための歌詞の区間。
 *
 * 再生位置と時刻の対応を含むので、受け取った側が自分の時計で現在行と単語を計算できる。
 * [untilMs]を過ぎたら歌詞を消す。アプリが止まっても歌詞が流れ続けないようにするための期限。
 */
data class LyricFlow(
    val lines: List<LyricLine>,
    val positionMs: Long,
    val atElapsedMs: Long,
    /** 一時停止中は0。 */
    val speed: Float,
    val untilMs: Long,
) {
    fun positionAt(elapsedMs: Long): Double = positionMs + (elapsedMs - atElapsedMs) * speed.toDouble()
}

/** ウィジェットに渡す表示内容。車載制限中は[lines]と[flow]がnullになり、歌詞そのものが渡らない。 */
data class WidgetContent(
    val title: String? = null,
    val artist: String? = null,
    val notice: Notice? = null,
    val lines: Lines? = null,
    val flow: LyricFlow? = null,
    val restricted: Boolean = false,
    /** 車に接続中に歌詞を出しているか。 */
    val carLyrics: Boolean = false,
) {
    /** 車に接続中、または接続状態が不明。操作の入り口を設けない。 */
    val inCar: Boolean get() = restricted || carLyrics

    data class Lines(val previous: String?, val current: String?, val next: String?)
}

object WidgetContents {
    /** 1回に渡す歌詞の長さ（実時間）と、次の区間を送るまでの間隔。 */
    const val WINDOW_MS = 45_000L
    const val REFRESH_MS = 20_000L
    private const val SAME_POSITION_MS = 80.0
    private const val MAX_LINES = 20

    /**
     * ウィジェットの内容。フレーム単位の更新は行わない。
     *
     * [animated]なら歌詞の区間を[REFRESH_MS]ごとに渡し、動きはホストに任せる。そうでなければ行が変わる時刻に値を流す。
     * [WidgetMode.TRACK_ONLY]ではタイマー自体を動かさない。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun flow(
        session: Flow<LyricsSession>,
        mode: Flow<WidgetMode>,
        animated: Flow<Boolean>,
        elapsedMs: () -> Long,
    ): Flow<WidgetContent> = channelFlow {
        var last: WidgetContent? = null
        combine(session, mode, animated, ::Triple).collectLatest { (session, mode, animated) ->
            while (true) {
                val now = elapsedMs()
                var next = content(session, mode, now, animated)
                // 位置の細かな通知では送り直さず、送信済みの区間を続ける。
                last?.takeIf { continues(it, next, now) }?.let { next = it }
                if (next != last) {
                    last = next
                    send(next)
                }
                if (mode == WidgetMode.TRACK_ONLY) break
                val flow = next.flow
                delay(
                    if (flow == null) {
                        LyricsPresenter.position(session, now)?.nextChangeInMs ?: break
                    } else {
                        if (flow.speed == 0f) break
                        (flow.atElapsedMs + REFRESH_MS - now).coerceAtLeast(1)
                    },
                )
            }
        }
    }

    private fun continues(sent: WidgetContent, next: WidgetContent, now: Long): Boolean {
        val a = sent.flow ?: return false
        val b = next.flow ?: return false
        return sent.copy(flow = null, lines = null) == next.copy(flow = null, lines = null) &&
            a.speed == b.speed &&
            now - a.atElapsedMs < REFRESH_MS &&
            abs(a.positionAt(now) - b.positionMs) < SAME_POSITION_MS &&
            a.lines.lastOrNull() in b.lines
    }

    fun content(
        session: LyricsSession,
        mode: WidgetMode,
        nowElapsedMs: Long,
        animated: Boolean = false,
    ): WidgetContent {
        val notice = LyricsPresenter.notice(session, nowElapsedMs)
        val base = WidgetContent(title = session.track?.title, artist = session.track?.artist, carLyrics = mode == WidgetMode.CAR_LYRICS)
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
            flow = if (animated) window(session, lines, index, nowElapsedMs) else null,
        )
    }

    private fun window(session: LyricsSession, lines: List<LyricLine>, index: Int, now: Long): LyricFlow? {
        val snapshot = (session.source as PlaybackSource.Active).snapshot
        val position = (PlaybackClock.estimate(snapshot, now) ?: return null) + session.offsetMs
        val speed = if (snapshot.state == PlayState.PLAYING) snapshot.speed else 0f
        val until = position + (WINDOW_MS * maxOf(speed, 1f)).toLong()
        val from = (index - 2).coerceAtLeast(0)
        val shown = lines.drop(from).take(MAX_LINES).filterIndexed { i, line -> from + i <= index + 3 || line.timeMs < until }
        return LyricFlow(shown, position, now, speed, until)
    }
}
