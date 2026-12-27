package io.github.harugon.autolyrics.core.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelTest {
    private fun playing(pos: Long?, at: Long?, speed: Float = 1f) =
        PlaybackSnapshot(PlayState.PLAYING, pos, at, speed)

    @Test
    fun `再生中は速度を掛けて補間する`() {
        assertEquals(12_000L, PlaybackClock.estimate(playing(10_000, 5_000), 7_000))
        assertEquals(13_000L, PlaybackClock.estimate(playing(10_000, 5_000, 1.5f), 7_000))
    }

    @Test
    fun `一時停止とバッファ中は進まない`() {
        for (state in listOf(PlayState.PAUSED, PlayState.BUFFERING)) {
            assertEquals(10_000L, PlaybackClock.estimate(PlaybackSnapshot(state, 10_000, 5_000), 99_000))
        }
    }

    @Test
    fun `位置や基準時刻が不明なら推定しない`() {
        assertNull(PlaybackClock.estimate(playing(null, 5_000), 7_000))
        assertNull(PlaybackClock.estimate(playing(-1, 5_000), 7_000))
        assertNull(PlaybackClock.estimate(playing(10_000, null), 7_000))
        assertNull(PlaybackClock.estimate(playing(10_000, 0), 7_000))
        assertNull(PlaybackClock.estimate(playing(10_000, 5_000, Float.NaN), 7_000))
        assertNull(PlaybackClock.estimate(PlaybackSnapshot(PlayState.STOPPED, 0, 5_000), 7_000))
    }

    @Test
    fun `補正後の位置は0から曲長に収める`() {
        val s = playing(1_000, 1_000)
        assertEquals(0L, PlaybackClock.lyricPosition(s, 1_000, -5_000, null))
        assertEquals(3_000L, PlaybackClock.lyricPosition(s, 1_000, 2_000, null))
        assertEquals(180_000L, PlaybackClock.lyricPosition(s, 999_000, 0, 180_000))
        assertEquals(999_000L, PlaybackClock.lyricPosition(s, 999_000, 0, null))
    }

    @Test
    fun `現在行は境界を含めて二分探索する`() {
        val t = LyricsTimeline(listOf(LyricLine(19_250, "c"), LyricLine(10_000, "a"), LyricLine(14_500, "b")))
        assertEquals(-1, t.indexAt(9_999))
        assertEquals(0, t.indexAt(10_000))
        assertEquals(0, t.indexAt(14_499))
        assertEquals(1, t.indexAt(14_500))
        assertEquals(2, t.indexAt(1_000_000))
        assertEquals(-1, LyricsTimeline(emptyList()).indexAt(5))
    }

    @Test
    fun `楽曲キーは表記ゆれを吸収し別の曲を区別する`() {
        val a = Track("p", "Ｄｅｍｏ  Track", "Artist", "Album", 180_000)
        assertEquals(a.key, Track("p", "demo track", "ARTIST", "album", 180_300).key)
        assertNotEquals(a.key, a.copy(durationMs = 240_000).key)
        assertNotEquals(a.key, a.copy(sourcePackage = "q").key)
        // MEDIA_IDが固定値のプレーヤー
        assertNotEquals(a.copy(sourceMediaId = "0").key, a.copy(sourceMediaId = "0", title = "Other").key)
    }

    private fun session(id: Int, pkg: String, state: PlayState, order: Long, hasTrack: Boolean = true) =
        SessionCandidate(id, pkg, hasTrack, state, order)

    @Test
    fun `自動選択は直近に再生を始めたセッションを選ぶ`() {
        val s = listOf(session(1, "a", PlayState.PLAYING, 1), session(2, "b", PlayState.PLAYING, 2))
        assertEquals(2, SessionSelector.select(s, null, 1))
        assertEquals(1, SessionSelector.select(s, "a", 2))
    }

    @Test
    fun `一時停止中は現在の曲を保持する`() {
        val s = listOf(session(1, "a", PlayState.PAUSED, 1), session(2, "b", PlayState.PAUSED, 5))
        assertEquals(1, SessionSelector.select(s, null, 1))
        assertEquals(2, SessionSelector.select(s, null, null))
    }

    @Test
    fun `曲情報のないセッションと停止済みは選ばない`() {
        assertNull(SessionSelector.select(listOf(session(1, "a", PlayState.PLAYING, 1, false)), "a", 1))
        assertNull(SessionSelector.select(listOf(session(1, "a", PlayState.STOPPED, 1)), null, 1))
        // 固定プレーヤーが使えなければ自動選択に戻る
        assertEquals(2, SessionSelector.select(listOf(session(2, "b", PlayState.PLAYING, 1)), "a", null))
    }

    @Test
    fun `車載の歌詞は停車と公式要件の両方が確認できた場合だけ許可する`() {
        for (link in CarLink.entries) for (parked in ParkedState.entries) for (verified in listOf(true, false)) {
            val expected = when {
                link == CarLink.NOT_CONNECTED -> WidgetMode.SYNCED_LYRICS
                link == CarLink.CONNECTED && parked == ParkedState.PARKED && verified -> WidgetMode.CAR_LYRICS
                else -> WidgetMode.TRACK_ONLY
            }
            assertEquals(
                "$link $parked $verified",
                expected,
                CarSafety.widgetMode(CarConditions(link, parked, verified)),
            )
        }
        assertEquals(WidgetMode.TRACK_ONLY, CarSafety.widgetMode(CarConditions()))
    }

    @Test
    fun `テスト用ビルドでは接続中も歌詞を出し、走行中と分かれば止める`() {
        fun mode(link: CarLink, parked: ParkedState) = CarSafety.widgetMode(CarConditions(link, parked, testing = true))
        assertEquals(WidgetMode.CAR_LYRICS, mode(CarLink.CONNECTED, ParkedState.UNKNOWN))
        assertEquals(WidgetMode.TRACK_ONLY, mode(CarLink.CONNECTED, ParkedState.MOVING))
        assertEquals(WidgetMode.SYNCED_LYRICS, mode(CarLink.NOT_CONNECTED, ParkedState.UNKNOWN))
    }
}
