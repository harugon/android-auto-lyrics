package io.github.harugon.autolyrics.core.storage

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import io.github.harugon.autolyrics.core.lyrics.CacheKind
import io.github.harugon.autolyrics.core.lyrics.CachedLyrics
import io.github.harugon.autolyrics.core.lyrics.UserMatch
import io.github.harugon.autolyrics.core.model.LyricsRecord
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class StorageTest {
    @get:Rule val folder = TemporaryFolder()

    private var now = 0L
    private val db = Room.inMemoryDatabaseBuilder(
        ApplicationProvider.getApplicationContext(), LyricsDatabase::class.java,
    ).build()
    private val store = RoomLyricsStore(db.dao(), { ++now }, maxEntries = 3)
    private fun found(id: Long) = CachedLyrics(
        CacheKind.FOUND, LyricsRecord(id, "曲", "歌手", null, 180_000, false, "[00:01.00]あ", null), 99,
    )

    @Test
    fun `上限を超えたら最も長く使っていない曲から消す`() = runTest {
        (1L..3L).forEach { store.saveCache("$it", found(it)) }
        assertEquals(found(1), store.cached("1"))
        store.saveCache("4", found(4))
        assertNull(store.cached("2"))
        assertEquals(found(1), store.cached("1"))
        store.clearCache()
        assertNull(store.cached("1"))
    }

    @Test
    fun `選択と補正は互いを上書きしない`() = runTest {
        assertEquals(UserMatch(), store.userMatch("a").first())
        store.setSelection("a", 5)
        store.setOffset("a", -300)
        assertEquals(UserMatch(5, -300), store.userMatch("a").first())
        store.setSelection("a", null)
        store.clearCache()
        assertEquals(UserMatch(null, -300), store.userMatch("a").first())
        store.clearMatches()
        assertEquals(UserMatch(), store.userMatch("a").first())
    }

    @Test
    fun `設定を保存し範囲外の値を丸める`() = runTest {
        val settings = SettingsStore(
            PreferenceDataStoreFactory.create(scope = backgroundScope) { File(folder.root, "s.preferences_pb") },
        )
        assertEquals(AppSettings(), settings.settings.first())
        settings.update { it.copy(playerPackage = "p", theme = ThemeMode.DARK, textScale = 9f, contextLines = -1) }
        assertEquals(AppSettings("p", ThemeMode.DARK, 1.6f, 0), settings.settings.first())
        settings.update { it.copy(playerPackage = null) }
        assertNull(settings.settings.first().playerPackage)
    }
}
