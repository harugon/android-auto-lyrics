package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.LyricsRecord
import io.github.harugon.autolyrics.core.model.Track
import kotlinx.coroutines.flow.first

sealed interface LyricsOutcome {
    data class Found(val record: LyricsRecord) : LyricsOutcome
    data object NotFound : LyricsOutcome
    data object NeedsSelection : LyricsOutcome
    data class Failed(val reason: FailureReason, val retryAfterMs: Long?) : LyricsOutcome
}

/** ローカルの選択・キャッシュを優先し、なければLRCLIBから歌詞を特定する（仕様書7.2）。 */
class LyricsRepository(
    private val api: LrclibApi,
    private val store: LyricsStore,
    private val wallClockMs: () -> Long = System::currentTimeMillis,
) {
    suspend fun resolve(track: Track, forceRefresh: Boolean = false): LyricsOutcome {
        val cached = store.cached(track.key)
        val selectedId = store.userMatch(track.key).first().selectedLrclibId
        // 選択を変えた直後など、キャッシュが選択と食い違う場合は使わない。
        val usable = cached?.takeIf { selectedId == null || it.record?.lrclibId == selectedId }
        if (!forceRefresh && usable != null && usable.expiresAtMs > wallClockMs()) return usable.toOutcome()

        val fetched = (selectedId?.let { fetchSelected(it) }) ?: fetchAutomatically(track)
        return when (fetched) {
            is LyricsOutcome.Failed ->
                // 期限切れでも、取得済みの歌詞があればオフライン時に使う。
                usable?.record?.let { LyricsOutcome.Found(it) } ?: fetched
            else -> fetched.also { save(track, it) }
        }
    }

    /** 手動選択用の候補一覧。点数の低いものも含めて返す。 */
    suspend fun searchCandidates(track: Track, title: String, artist: String?): ApiResult<List<ScoredCandidate>> =
        when (val result = api.search(title.trim(), artist?.trim())) {
            is ApiResult.Success -> ApiResult.Success(CandidateMatcher.rank(track, result.value))
            ApiResult.NotFound -> ApiResult.Success(emptyList())
            is ApiResult.Failure -> result
        }

    suspend fun select(track: Track, record: LyricsRecord) {
        // 先にキャッシュを書き、選択だけが先行して余分な再取得が走るのを防ぐ。
        save(track, LyricsOutcome.Found(record))
        store.setSelection(track.key, record.lrclibId)
    }

    suspend fun clearSelection(track: Track) = store.setSelection(track.key, null)

    /** 選択済みレコードが削除されていた場合はnullを返し、自動検索に戻す。 */
    private suspend fun fetchSelected(id: Long): LyricsOutcome? = when (val result = api.getById(id)) {
        is ApiResult.Success -> LyricsOutcome.Found(result.value)
        ApiResult.NotFound -> null
        is ApiResult.Failure -> LyricsOutcome.Failed(result.reason, result.retryAfterMs)
    }

    private suspend fun fetchAutomatically(track: Track): LyricsOutcome {
        val candidates = mutableListOf<LyricsRecord>()
        val artist = track.artist?.takeIf { it.isNotBlank() }

        if (artist != null && !track.album.isNullOrBlank() && track.durationMs != null) {
            when (val result = api.get(track)) {
                is ApiResult.Success -> candidates += result.value
                ApiResult.NotFound -> Unit
                is ApiResult.Failure -> return LyricsOutcome.Failed(result.reason, result.retryAfterMs)
            }
            acceptedWithWords(track, candidates)?.let { return it }
        }

        when (val result = api.search(track.title, artist)) {
            is ApiResult.Success -> candidates += result.value
            ApiResult.NotFound -> Unit
            is ApiResult.Failure -> return fallback(track, candidates, result)
        }

        val title = CandidateMatcher.searchTitle(track.title)
        val primary = artist?.let(CandidateMatcher::primaryArtist)
        val differs = !title.equals(track.title, ignoreCase = true) || !primary.equals(artist, ignoreCase = true)
        if (differs && CandidateMatcher.decide(track, candidates) !is MatchDecision.Accepted) {
            when (val result = api.search(title, primary)) {
                is ApiResult.Success -> candidates += result.value
                ApiResult.NotFound -> Unit
                is ApiResult.Failure -> return fallback(track, candidates, result)
            }
        }
        return when (val decision = CandidateMatcher.decide(track, candidates)) {
            is MatchDecision.Accepted -> LyricsOutcome.Found(decision.record)
            is MatchDecision.NeedsSelection -> LyricsOutcome.NeedsSelection
            MatchDecision.None -> LyricsOutcome.NotFound
        }
    }

    /** 完全一致でも単語タイミングがなければ、同じ録音の別登録を検索で探す。 */
    private fun acceptedWithWords(track: Track, candidates: List<LyricsRecord>): LyricsOutcome? =
        (CandidateMatcher.decide(track, candidates) as? MatchDecision.Accepted)
            ?.takeIf { it.record.hasWords }
            ?.let { LyricsOutcome.Found(it.record) }

    /** 途中で通信に失敗しても、確定できる候補があればそれを使う。 */
    private fun fallback(track: Track, candidates: List<LyricsRecord>, failure: ApiResult.Failure): LyricsOutcome =
        (CandidateMatcher.decide(track, candidates) as? MatchDecision.Accepted)
            ?.let { LyricsOutcome.Found(it.record) }
            ?: LyricsOutcome.Failed(failure.reason, failure.retryAfterMs)

    private suspend fun save(track: Track, outcome: LyricsOutcome) {
        val now = wallClockMs()
        val entry = when (outcome) {
            is LyricsOutcome.Found -> CachedLyrics(CacheKind.FOUND, outcome.record, now + FOUND_TTL_MS)
            LyricsOutcome.NotFound -> CachedLyrics(CacheKind.NOT_FOUND, null, now + MISS_TTL_MS)
            LyricsOutcome.NeedsSelection -> CachedLyrics(CacheKind.NEEDS_SELECTION, null, now + MISS_TTL_MS)
            is LyricsOutcome.Failed -> return
        }
        // 曲長が後から届くプレーヤーがある。不完全な情報による「見つからない」は記録しない。
        if (entry.kind != CacheKind.FOUND && track.durationMs == null) return
        store.saveCache(track.key, entry)
    }

    private fun CachedLyrics.toOutcome(): LyricsOutcome = when (kind) {
        CacheKind.FOUND -> record?.let { LyricsOutcome.Found(it) } ?: LyricsOutcome.NotFound
        CacheKind.NOT_FOUND -> LyricsOutcome.NotFound
        CacheKind.NEEDS_SELECTION -> LyricsOutcome.NeedsSelection
    }

    companion object {
        const val FOUND_TTL_MS = 30L * 24 * 60 * 60 * 1000
        const val MISS_TTL_MS = 24L * 60 * 60 * 1000
    }
}
