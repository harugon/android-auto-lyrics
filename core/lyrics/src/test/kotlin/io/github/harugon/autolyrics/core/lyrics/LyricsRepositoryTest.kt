package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.Track
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsRepositoryTest {
    private val api = FakeApi()
    private val store = FakeStore()
    private var now = 0L
    private val repository = LyricsRepository(api, store) { now }
    private val track = Track("player", "Demo Song", "Demo Artist", "Demo Album", 180_000)

    @Test
    fun `取得した歌詞は期限までキャッシュを使う`() = runTest {
        api.onGet = { ApiResult.Success(record(1, words = "x")) }
        assertEquals(LyricsOutcome.Found(record(1, words = "x")), repository.resolve(track))
        repository.resolve(track)
        assertEquals(1, api.calls.size)
        now = LyricsRepository.FOUND_TTL_MS + 1
        repository.resolve(track)
        assertEquals(2, api.calls.size)
    }

    @Test
    fun `見つからない結果は24時間再検索しない`() = runTest {
        assertEquals(LyricsOutcome.NotFound, repository.resolve(track))
        val count = api.calls.size
        repository.resolve(track)
        assertEquals(count, api.calls.size)
        repository.resolve(track, forceRefresh = true)
        assertTrue(api.calls.size > count)
    }

    @Test
    fun `曲長不明の見つからない結果は記録しない`() = runTest {
        repository.resolve(track.copy(durationMs = null))
        assertTrue(store.cache.isEmpty())
        assertTrue(api.calls.none { it.startsWith("get") })
    }

    @Test
    fun `完全一致に同期歌詞がなければ検索で補う`() = runTest {
        api.onGet = { ApiResult.Success(record(1, synced = null)) }
        api.onSearch = { _, _ -> ApiResult.Success(listOf(record(2, album = "Best"))) }
        assertEquals(LyricsOutcome.Found(record(2, album = "Best")), repository.resolve(track))
    }

    @Test
    fun `表記ゆれを直した検索は1回だけ追加する`() = runTest {
        repository.resolve(track.copy(title = "Demo Song - Remastered 2011", artist = "Demo Artist, Guest"))
        assertEquals(
            listOf(
                "get:Demo Song - Remastered 2011",
                "search:Demo Song - Remastered 2011/Demo Artist, Guest",
                "search:demo song/demo artist",
            ),
            api.calls,
        )
        api.calls.clear()
        repository.resolve(track)
        assertEquals(2, api.calls.size)
    }

    @Test
    fun `期限切れでも通信できなければ取得済みの歌詞を使う`() = runTest {
        api.onGet = { ApiResult.Success(record(1, words = "x")) }
        repository.resolve(track)
        now = LyricsRepository.FOUND_TTL_MS + 1
        api.onGet = { ApiResult.Failure(FailureReason.OFFLINE) }
        assertEquals(LyricsOutcome.Found(record(1, words = "x")), repository.resolve(track))
        assertEquals(
            LyricsOutcome.Failed(FailureReason.OFFLINE, null),
            repository.resolve(track.copy(title = "Other")),
        )
    }

    @Test
    fun `手動選択は自動判定より優先し、削除済みなら自動検索に戻す`() = runTest {
        api.onGet = { ApiResult.Success(record(1, words = "x")) }
        repository.resolve(track)
        repository.select(track, record(9, title = "Different"))
        assertEquals(LyricsOutcome.Found(record(9, title = "Different")), repository.resolve(track))

        store.cache.clear()
        api.onId = { ApiResult.Success(record(it)) }
        assertEquals(LyricsOutcome.Found(record(9)), repository.resolve(track))

        store.cache.clear()
        api.onId = { ApiResult.NotFound }
        assertEquals(LyricsOutcome.Found(record(1, words = "x")), repository.resolve(track))
    }

    @Test
    fun `同じ録音に単語タイミング付きの登録があれば優先する`() = runTest {
        api.onGet = { ApiResult.Success(record(1)) }
        api.onSearch = { _, _ -> ApiResult.Success(listOf(record(2, album = "Best", words = "x"), record(3, artist = "Cover", words = "x"))) }
        assertEquals(LyricsOutcome.Found(record(2, album = "Best", words = "x")), repository.resolve(track))
    }

    @Test
    fun `単語タイミングの検索に失敗しても行同期の歌詞を使う`() = runTest {
        api.onGet = { ApiResult.Success(record(1)) }
        api.onSearch = { _, _ -> ApiResult.Failure(FailureReason.OFFLINE) }
        assertEquals(LyricsOutcome.Found(record(1)), repository.resolve(track))
    }
}
