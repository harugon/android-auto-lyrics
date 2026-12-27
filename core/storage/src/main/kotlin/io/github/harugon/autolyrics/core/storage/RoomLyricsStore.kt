package io.github.harugon.autolyrics.core.storage

import android.content.Context
import androidx.room.Room
import io.github.harugon.autolyrics.core.lyrics.CacheKind
import io.github.harugon.autolyrics.core.lyrics.CachedLyrics
import io.github.harugon.autolyrics.core.lyrics.LyricsStore
import io.github.harugon.autolyrics.core.lyrics.UserMatch
import io.github.harugon.autolyrics.core.model.LyricsRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

class RoomLyricsStore internal constructor(
    private val dao: LyricsDao,
    private val now: () -> Long,
    private val maxEntries: Int = MAX_ENTRIES,
) : LyricsStore {

    override suspend fun cached(trackKey: String): CachedLyrics? {
        val row = dao.cache(trackKey) ?: return null
        dao.touch(trackKey, now())
        return CachedLyrics(
            kind = CacheKind.entries.firstOrNull { it.name == row.kind } ?: return null,
            record = row.lrclibId?.let {
                LyricsRecord(
                    it, row.title.orEmpty(), row.artist.orEmpty(), row.album, row.durationMs,
                    row.instrumental, row.syncedLyrics, row.plainLyrics, row.wordLyrics,
                )
            },
            expiresAtMs = row.expiresAtMs,
        )
    }

    override suspend fun saveCache(trackKey: String, entry: CachedLyrics) {
        val record = entry.record
        dao.save(
            CacheRow(
                trackKey, entry.kind.name, record?.lrclibId, record?.title, record?.artist, record?.album,
                record?.durationMs, record?.instrumental == true, record?.syncedLyrics, record?.plainLyrics,
                record?.wordLyrics,
                entry.expiresAtMs, now(),
            ),
            maxEntries,
        )
    }

    override fun userMatch(trackKey: String): Flow<UserMatch> = dao.match(trackKey)
        .map { row -> row?.let { UserMatch(it.selectedLrclibId, it.offsetMs) } ?: UserMatch() }
        .distinctUntilChanged()

    override suspend fun setSelection(trackKey: String, lrclibId: Long?) =
        dao.updateMatch(trackKey) { it.copy(selectedLrclibId = lrclibId, updatedAtMs = now()) }

    override suspend fun setOffset(trackKey: String, offsetMs: Long) =
        dao.updateMatch(trackKey) { it.copy(offsetMs = offsetMs, updatedAtMs = now()) }

    suspend fun clearCache() = dao.clearCache()

    /** 手動で選んだ歌詞と時刻補正を消す。 */
    suspend fun clearMatches() = dao.clearMatches()

    companion object {
        const val MAX_ENTRIES = 500

        fun create(context: Context): RoomLyricsStore {
            val db = Room.databaseBuilder(context, LyricsDatabase::class.java, "lyrics.db")
                .addMigrations(MIGRATION_1_2).build()
            return RoomLyricsStore(db.dao(), System::currentTimeMillis)
        }
    }
}
