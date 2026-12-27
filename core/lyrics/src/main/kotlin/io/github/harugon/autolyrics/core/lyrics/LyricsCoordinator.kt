package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.LyricsRecord
import io.github.harugon.autolyrics.core.model.LyricsTimeline
import io.github.harugon.autolyrics.core.model.PlaybackSource
import io.github.harugon.autolyrics.core.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update

sealed interface LyricsStatus {
    data object Idle : LyricsStatus
    data object Searching : LyricsStatus
    data class Synced(val record: LyricsRecord, val timeline: LyricsTimeline) : LyricsStatus
    data class PlainOnly(val record: LyricsRecord) : LyricsStatus
    data class Instrumental(val record: LyricsRecord) : LyricsStatus
    data object NotFound : LyricsStatus
    data object NeedsSelection : LyricsStatus
    data class Failed(val reason: FailureReason) : LyricsStatus
}

/** 再生元・歌詞・補正をまとめた、画面表示の元になる状態。 */
data class LyricsSession(
    val source: PlaybackSource = PlaybackSource.NoPermission,
    val status: LyricsStatus = LyricsStatus.Idle,
    val offsetMs: Long = 0,
) {
    val track: Track? get() = (source as? PlaybackSource.Active)?.track
}

/**
 * 曲の変化に合わせて歌詞を取得する。
 *
 * 曲が変わると進行中の検索は取り消される。加えて、結果には楽曲キーを付けて保持し、
 * 現在の曲と一致する場合だけ公開するため、遅れて届いた応答が別の曲に表示されることはない。
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LyricsCoordinator(
    source: Flow<PlaybackSource>,
    private val repository: LyricsRepository,
    private val store: LyricsStore,
    scope: CoroutineScope,
    private val monotonicMs: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private data class Tagged<T>(val trackKey: String?, val value: T)
    private data class Request(val generation: Int = 0, val force: Boolean = false)

    private val requests = MutableStateFlow(Request())
    private var lastRefreshAt: Long? = null

    private val track: Flow<Track?> = source
        .map { active -> (active as? PlaybackSource.Active)?.takeUnless { it.isAdvertisement }?.track }
        .distinctUntilChanged()

    private val status: Flow<Tagged<LyricsStatus>> = run {
        var settled: Tagged<LyricsStatus>? = null
        var handledGeneration = 0
        combine(track, requests) { track, request -> track to request }
            .transformLatest { (track, request) ->
                if (track == null) {
                    settled = null
                    emit(Tagged(null, LyricsStatus.Idle))
                    return@transformLatest
                }
                val requested = request.generation != handledGeneration
                var force = requested && request.force
                // アルバム名などが後から補われただけなら、表示中の歌詞を消さずに確認する。
                if (requested || settled?.trackKey != track.key) {
                    settled = null
                    emit(Tagged(track.key, LyricsStatus.Searching))
                }
                if (!requested) delay(DEBOUNCE_MS)
                handledGeneration = request.generation

                var attempt = 0
                while (true) {
                    val outcome = repository.resolve(track, force)
                    val result = Tagged(track.key, outcome.toStatus())
                    emit(result)
                    if (outcome !is LyricsOutcome.Failed) {
                        settled = result
                        return@transformLatest
                    }
                    val backoff = (RETRY_BASE_MS shl attempt.coerceAtMost(7)).coerceAtMost(RETRY_MAX_MS)
                    delay(maxOf(backoff, outcome.retryAfterMs ?: 0))
                    attempt++
                    force = false
                }
            }
    }

    private val offset: Flow<Tagged<Long>> = track.flatMapLatest { track ->
        if (track == null) flowOf(Tagged(null, 0L))
        else store.userMatch(track.key).map { Tagged(track.key, it.offsetMs) }
    }

    val session: StateFlow<LyricsSession> = combine(
        source,
        status.stateIn(scope, SharingStarted.Eagerly, Tagged(null, LyricsStatus.Idle)),
        offset.stateIn(scope, SharingStarted.Eagerly, Tagged(null, 0L)),
    ) { source, status, offset ->
        val active = source as? PlaybackSource.Active
        val key = active?.track?.key
        LyricsSession(
            source = source,
            status = when {
                active == null || active.isAdvertisement -> LyricsStatus.Idle
                status.trackKey == key -> status.value
                else -> LyricsStatus.Searching
            },
            offsetMs = if (offset.trackKey == key) offset.value else 0,
        )
    }.stateIn(scope, SharingStarted.Eagerly, LyricsSession())

    /** 手動更新。短時間の連打は無視し、受け付けたかどうかを返す。 */
    fun refresh(): Boolean {
        val now = monotonicMs()
        lastRefreshAt?.let { if (now - it < REFRESH_INTERVAL_MS) return false }
        lastRefreshAt = now
        requests.update { Request(it.generation + 1, force = true) }
        return true
    }

    /** キャッシュや選択が変わったので、保存内容から読み直す。 */
    fun reload() = requests.update { Request(it.generation + 1, force = false) }

    suspend fun select(track: Track, record: LyricsRecord) {
        repository.select(track, record)
        reload()
    }

    suspend fun clearSelection(track: Track) {
        repository.clearSelection(track)
        requests.update { Request(it.generation + 1, force = true) }
    }

    suspend fun setOffset(track: Track, offsetMs: Long) =
        store.setOffset(track.key, offsetMs.coerceIn(-MAX_OFFSET_MS, MAX_OFFSET_MS))

    private fun LyricsOutcome.toStatus(): LyricsStatus = when (this) {
        is LyricsOutcome.Found -> record.toStatus()
        LyricsOutcome.NotFound -> LyricsStatus.NotFound
        LyricsOutcome.NeedsSelection -> LyricsStatus.NeedsSelection
        is LyricsOutcome.Failed -> LyricsStatus.Failed(reason)
    }

    private fun LyricsRecord.toStatus(): LyricsStatus {
        val timeline = syncedLyrics?.let(LrcParser::parse)
        return when {
            timeline != null && timeline.lines.any { it.text.isNotEmpty() } -> LyricsStatus.Synced(this, timeline)
            hasPlain -> LyricsStatus.PlainOnly(this)
            instrumental -> LyricsStatus.Instrumental(this)
            else -> LyricsStatus.NotFound
        }
    }

    companion object {
        const val DEBOUNCE_MS = 400L
        const val REFRESH_INTERVAL_MS = 5_000L
        const val RETRY_BASE_MS = 5_000L
        const val RETRY_MAX_MS = 600_000L
        const val MAX_OFFSET_MS = 10_000L
        const val OFFSET_STEP_MS = 100L
    }
}
