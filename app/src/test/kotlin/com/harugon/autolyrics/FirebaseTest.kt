package com.harugon.autolyrics

import com.harugon.autolyrics.core.lyrics.LyricsSession
import com.harugon.autolyrics.core.lyrics.LyricsStatus
import com.harugon.autolyrics.core.model.LyricLine
import com.harugon.autolyrics.core.model.LyricsRecord
import com.harugon.autolyrics.core.model.LyricsTimeline
import com.harugon.autolyrics.core.model.PlayState
import com.harugon.autolyrics.core.model.PlaybackSnapshot
import com.harugon.autolyrics.core.model.PlaybackSource
import com.harugon.autolyrics.core.model.Track
import com.harugon.autolyrics.firebase.LrclibMetrics
import com.harugon.autolyrics.firebase.lyricsResults
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Test

class FirebaseTest {
    @Test
    fun `計測するURLに曲名や曲のIDを含めない`() {
        assertEquals(
            listOf("https://lrclib.net/api/get", "https://lrclib.net/api/get", "https://lrclib.net/api/search"),
            listOf("get?track_name=a&artist_name=b", "get/123", "search?track_name=a")
                .map { LrclibMetrics.anonymousUrl("https://lrclib.net/api/$it".toHttpUrl()) },
        )
    }

    @Test
    fun `歌詞の検索結果は、曲ごとに1回だけ分類名で記録する`() = runTest {
        fun session(title: String, status: LyricsStatus, position: Long = 0) = LyricsSession(
            PlaybackSource.Active(Track("p", title, "x", null, 1_000), PlaybackSnapshot(PlayState.PLAYING, position, 1)), status,
        )
        val synced = LyricsStatus.Synced(LyricsRecord(1, "a", "x", null, 1_000, false, "x", null), LyricsTimeline(listOf(LyricLine(0, "x"))))
        val out = flowOf(
            LyricsSession(), session("a", LyricsStatus.Searching), session("a", synced), session("a", synced, 500),
            session("b", LyricsStatus.Searching), session("b", synced), session("c", LyricsStatus.NotFound),
        ).lyricsResults().toList()
        assertEquals(listOf("line_sync", "line_sync", "not_found"), out)
    }
}
