package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.LyricsRecord
import io.github.harugon.autolyrics.core.model.Track
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun record(
    id: Long,
    title: String = "Demo Song",
    artist: String = "Demo Artist",
    album: String? = "Demo Album",
    durationMs: Long? = 180_000,
    synced: String? = "[00:01.00]line $id",
    plain: String? = "line $id",
    instrumental: Boolean = false,
    words: String? = null,
) = LyricsRecord(id, title, artist, album, durationMs, instrumental, synced, plain, words)

class CandidateMatcherTest {
    private val track = Track("player", "Demo Song", "Demo Artist", "Demo Album", 180_000)

    private fun accepted(track: Track, vararg records: LyricsRecord): Long? =
        (CandidateMatcher.decide(track, records.toList()) as? MatchDecision.Accepted)?.record?.lrclibId

    @Test
    fun `完全一致は100点で採用する`() {
        assertEquals(100, CandidateMatcher.score(track, record(1)).score)
        assertEquals(1L, accepted(track, record(1)))
    }

    @Test
    fun `同名異曲とカバーは採用しない`() {
        assertEquals(null, accepted(track, record(1, artist = "Someone Else")))
        assertEquals(null, accepted(track, record(1, title = "Demo Song (Cover)")))
        assertEquals(1L, accepted(track, record(2, artist = "Someone Else"), record(1)))
    }

    @Test
    fun `ライブやリミックスなどの別バージョンは採用しない`() {
        for (title in listOf(
            "Demo Song (Live)", "Demo Song - Remix", "Demo Song (Acoustic Version)", "Demo Song (カラオケ)",
            "Demo Song - ライブ", "Demo Song (Instrumental)", "Demo Song (Sped Up)", "Demo Song (TV Size)",
        )) {
            assertEquals(title, null, accepted(track, record(1, title = title)))
            assertEquals(title, null, accepted(track.copy(title = title), record(1)))
            assertEquals(title, 1L, accepted(track.copy(title = title), record(1, title = title)))
        }
        assertEquals(null, accepted(track, record(1, album = "Live at Demo Hall")))
    }

    @Test
    fun `曲長が違う、または不明なら自動採用しない`() {
        assertEquals(1L, accepted(track, record(1, durationMs = 183_000)))
        assertEquals(null, accepted(track, record(1, durationMs = 184_000)))
        assertEquals(null, accepted(track.copy(durationMs = null), record(1)))
        assertEquals(null, accepted(track, record(1, durationMs = null)))
        assertTrue(
            CandidateMatcher.decide(track.copy(durationMs = null), listOf(record(1))) is MatchDecision.NeedsSelection,
        )
    }

    @Test
    fun `アルバム違いの同一録音は競合とみなさず同期歌詞を優先する`() {
        assertEquals(
            2L,
            accepted(
                track,
                record(1, synced = null),
                record(2, album = "Best Hits", durationMs = 180_400),
                record(3, album = "Video Hits", durationMs = 187_000),
                record(4, album = "Other", synced = null, plain = null, instrumental = true),
            ),
        )
    }

    @Test
    fun `別の録音と点差が小さければ選択待ちにする`() {
        // 曲名が1文字違いの別の曲が同じ曲長で並ぶ場合
        val long = track.copy(title = "A Very Long Demo Song Title Part 1", album = null)
        val result = CandidateMatcher.decide(
            long,
            listOf(
                record(1, title = "A Very Long Demo Song Title Part 1 (feat. X)", album = null),
                record(2, title = "A Very Long Demo Song Title Part 2", album = null),
            ),
        )
        assertTrue(result is MatchDecision.NeedsSelection)
    }

    @Test
    fun `表記ゆれとリマスターと客演を吸収する`() {
        assertEquals(1L, accepted(track.copy(title = "ＤＥＭＯ　ＳＯＮＧ"), record(1)))
        assertEquals(1L, accepted(track.copy(title = "Demo Song - Remastered 2011"), record(1)))
        assertEquals(1L, accepted(track.copy(title = "Demo Song - 2011 Remaster"), record(1)))
        assertEquals(1L, accepted(track.copy(title = "Demo Song (feat. Guest)", album = null), record(1)))
        assertEquals(1L, accepted(track.copy(artist = "Demo Artist, Guest"), record(1)))
        assertEquals(1L, accepted(track.copy(artist = "Demo Artist - Topic"), record(1)))
        assertEquals(1L, accepted(track.copy(title = "夜を、歩く", artist = "架空楽団"), record(1, "夜を 歩く", "架空楽団")))
    }

    @Test
    fun `無関係な候補は一致なしとする`() {
        assertEquals(MatchDecision.None, CandidateMatcher.decide(track, listOf(record(1, "Zzz", "Qqq", null, 60_000))))
        assertEquals(MatchDecision.None, CandidateMatcher.decide(track, emptyList()))
    }

    @Test
    fun `再検索用の文字列にはバージョン表記を残す`() {
        assertEquals("demo song (live)", CandidateMatcher.searchTitle("Demo Song (Live) [feat. X]"))
        assertEquals("demo song", CandidateMatcher.searchTitle("Demo Song - Remastered"))
        assertEquals("demo artist", CandidateMatcher.primaryArtist("Demo Artist feat. Guest"))
    }
}
