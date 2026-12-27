package io.github.harugon.autolyrics.core.storage

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "lyrics_cache")
internal data class CacheRow(
    @PrimaryKey val trackKey: String,
    val kind: String,
    val lrclibId: Long?,
    val title: String?,
    val artist: String?,
    val album: String?,
    val durationMs: Long?,
    val instrumental: Boolean,
    val syncedLyrics: String?,
    val plainLyrics: String?,
    val wordLyrics: String?,
    val expiresAtMs: Long,
    @ColumnInfo(index = true) val lastUsedAtMs: Long,
)

@Entity(tableName = "user_match")
internal data class UserMatchRow(
    @PrimaryKey val trackKey: String,
    val selectedLrclibId: Long?,
    val offsetMs: Long,
    val updatedAtMs: Long,
)

@Dao
internal interface LyricsDao {
    @Query("SELECT * FROM lyrics_cache WHERE trackKey = :key")
    suspend fun cache(key: String): CacheRow?

    @Query("UPDATE lyrics_cache SET lastUsedAtMs = :now WHERE trackKey = :key")
    suspend fun touch(key: String, now: Long)

    @Upsert
    suspend fun upsert(row: CacheRow)

    @Query(
        "DELETE FROM lyrics_cache WHERE trackKey NOT IN " +
            "(SELECT trackKey FROM lyrics_cache ORDER BY lastUsedAtMs DESC LIMIT :max)",
    )
    suspend fun trim(max: Int)

    @Transaction
    suspend fun save(row: CacheRow, max: Int) {
        upsert(row)
        trim(max)
    }

    @Query("DELETE FROM lyrics_cache")
    suspend fun clearCache()

    @Query("DELETE FROM user_match")
    suspend fun clearMatches()

    @Query("SELECT * FROM user_match WHERE trackKey = :key")
    fun match(key: String): Flow<UserMatchRow?>

    @Query("SELECT * FROM user_match WHERE trackKey = :key")
    suspend fun matchNow(key: String): UserMatchRow?

    @Upsert
    suspend fun upsert(row: UserMatchRow)

    @Transaction
    suspend fun updateMatch(key: String, change: (UserMatchRow) -> UserMatchRow) {
        upsert(change(matchNow(key) ?: UserMatchRow(key, null, 0, 0)))
    }
}

@Database(entities = [CacheRow::class, UserMatchRow::class], version = 2, exportSchema = false)
internal abstract class LyricsDatabase : RoomDatabase() {
    abstract fun dao(): LyricsDao
}

/** 単語タイミングの列を追加する。古いキャッシュには単語情報がないため消し、選択と補正は残す。 */
internal val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("DELETE FROM lyrics_cache")
        db.execSQL("ALTER TABLE lyrics_cache ADD COLUMN wordLyrics TEXT")
    }
}
