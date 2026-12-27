package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.LyricsRecord
import kotlinx.coroutines.flow.Flow

enum class CacheKind { FOUND, NOT_FOUND, NEEDS_SELECTION }

data class CachedLyrics(
    val kind: CacheKind,
    val record: LyricsRecord?,
    val expiresAtMs: Long,
)

data class UserMatch(val selectedLrclibId: Long? = null, val offsetMs: Long = 0)

/** 端末内の歌詞キャッシュと、曲ごとのユーザー設定。 */
interface LyricsStore {
    suspend fun cached(trackKey: String): CachedLyrics?
    suspend fun saveCache(trackKey: String, entry: CachedLyrics)
    fun userMatch(trackKey: String): Flow<UserMatch>
    suspend fun setSelection(trackKey: String, lrclibId: Long?)
    suspend fun setOffset(trackKey: String, offsetMs: Long)
}
