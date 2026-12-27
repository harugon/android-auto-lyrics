package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.LyricsRecord
import io.github.harugon.autolyrics.core.model.Track
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

internal class FakeStore : LyricsStore {
    val cache = mutableMapOf<String, CachedLyrics>()
    val matches = MutableStateFlow(emptyMap<String, UserMatch>())

    override suspend fun cached(trackKey: String) = cache[trackKey]
    override suspend fun saveCache(trackKey: String, entry: CachedLyrics) {
        cache[trackKey] = entry
    }
    override fun userMatch(trackKey: String): Flow<UserMatch> =
        matches.map { it[trackKey] ?: UserMatch() }.distinctUntilChanged()
    override suspend fun setSelection(trackKey: String, lrclibId: Long?) = change(trackKey) { it.copy(selectedLrclibId = lrclibId) }
    override suspend fun setOffset(trackKey: String, offsetMs: Long) = change(trackKey) { it.copy(offsetMs = offsetMs) }
    private fun change(key: String, block: (UserMatch) -> UserMatch) =
        matches.update { it + (key to block(it[key] ?: UserMatch())) }
}

internal class FakeApi : LrclibApi {
    val calls = mutableListOf<String>()
    var latencyMs: (String) -> Long = { 0 }
    var onGet: (Track) -> ApiResult<LyricsRecord> = { ApiResult.NotFound }
    var onSearch: (String, String?) -> ApiResult<List<LyricsRecord>> = { _, _ -> ApiResult.Success(emptyList()) }
    var onId: (Long) -> ApiResult<LyricsRecord> = { ApiResult.NotFound }

    override suspend fun get(track: Track): ApiResult<LyricsRecord> {
        calls += "get:${track.title}"
        delay(latencyMs(track.title))
        return onGet(track)
    }
    override suspend fun search(title: String, artist: String?): ApiResult<List<LyricsRecord>> {
        calls += "search:$title/$artist"
        delay(latencyMs(title))
        return onSearch(title, artist)
    }
    override suspend fun getById(id: Long): ApiResult<LyricsRecord> {
        calls += "id:$id"
        return onId(id)
    }
}
