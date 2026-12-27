package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.PlayState
import io.github.harugon.autolyrics.core.model.PlaybackSnapshot
import io.github.harugon.autolyrics.core.model.PlaybackSource
import io.github.harugon.autolyrics.core.model.Track
import io.github.harugon.autolyrics.core.model.WidgetMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LyricsCoordinatorTest {
    private val api = FakeApi()
    private val store = FakeStore()
    private val source = MutableStateFlow<PlaybackSource>(PlaybackSource.NoSession)

    private fun track(title: String) = Track("player", title, "Demo Artist", "Demo Album", 180_000)
    private fun playing(title: String, position: Long = 0, at: Long = 1) =
        PlaybackSource.Active(track(title), PlaybackSnapshot(PlayState.PLAYING, position, at))

    private fun TestScope.coordinator() = LyricsCoordinator(
        source, LyricsRepository(api, store) { testScheduler.currentTime }, store, backgroundScope,
    ) { testScheduler.currentTime }.also { runCurrent() }

    private val LyricsSession.recordTitle get() = (status as? LyricsStatus.Synced)?.record?.title

    private fun respondWithSameTitle() {
        api.onGet = { ApiResult.Success(record(it.title.hashCode().toLong(), title = it.title)) }
    }

    @Test
    fun `曲が変わると直ちに前の歌詞を消し、遅い応答を混入させない`() = runTest {
        respondWithSameTitle()
        api.latencyMs = { if (it == "A") 5_000 else 100 }
        val c = coordinator()
        source.value = playing("A")
        advanceTimeBy(1_000)
        source.value = playing("B")
        runCurrent()
        assertEquals(LyricsStatus.Searching, c.session.value.status)
        advanceTimeBy(800)
        assertEquals("B", c.session.value.recordTitle)
        advanceTimeBy(10_000)
        assertEquals("B", c.session.value.recordTitle)

        source.value = playing("C")
        runCurrent()
        assertEquals(LyricsStatus.Searching, c.session.value.status)
    }

    @Test
    fun `連続スキップと再生状態の更新では重複して検索しない`() = runTest {
        respondWithSameTitle()
        val c = coordinator()
        for (title in listOf("A", "B", "C")) {
            source.value = playing(title)
            advanceTimeBy(100)
        }
        advanceTimeBy(1_000)
        repeat(5) {
            source.value = playing("C", position = it * 1_000L)
            advanceTimeBy(500)
        }
        assertEquals(listOf("get:C", "search:C/Demo Artist"), api.calls)
        assertEquals("C", c.session.value.recordTitle)
    }

    @Test
    fun `失敗したらRetryAfterを守って再試行し復帰する`() = runTest {
        api.onGet = { ApiResult.Failure(FailureReason.RATE_LIMITED, 30_000) }
        val c = coordinator()
        source.value = playing("A")
        advanceTimeBy(1_000)
        assertEquals(LyricsStatus.Failed(FailureReason.RATE_LIMITED), c.session.value.status)
        respondWithSameTitle()
        advanceTimeBy(29_000)
        assertEquals(1, api.calls.size)
        advanceTimeBy(2_000)
        assertEquals("A", c.session.value.recordTitle)
    }

    @Test
    fun `広告中と権限解除時は歌詞を出さない`() = runTest {
        respondWithSameTitle()
        val c = coordinator()
        source.value = playing("A").copy(isAdvertisement = true)
        advanceTimeBy(2_000)
        assertTrue(api.calls.isEmpty())
        assertEquals(Notice.ADVERTISEMENT, LyricsPresenter.notice(c.session.value, 1))
        source.value = playing("A")
        advanceTimeBy(2_000)
        assertEquals("A", c.session.value.recordTitle)
        source.value = PlaybackSource.NoPermission
        runCurrent()
        assertEquals(LyricsStatus.Idle, c.session.value.status)
    }

    @Test
    fun `手動更新の連打を抑え、補正は曲ごとに反映する`() = runTest {
        respondWithSameTitle()
        val c = coordinator()
        source.value = playing("A")
        advanceTimeBy(1_000)
        assertTrue(c.refresh())
        assertFalse(c.refresh())
        advanceTimeBy(1_000)
        assertEquals(2, api.calls.count { it.startsWith("get") })

        c.setOffset(track("A"), 99_999)
        runCurrent()
        assertEquals(10_000L, c.session.value.offsetMs)
        source.value = playing("B")
        runCurrent()
        assertEquals(0L, c.session.value.offsetMs)
    }

    @Test
    fun `候補を選ぶと表示が切り替わり、解除で自動判定に戻る`() = runTest {
        respondWithSameTitle()
        val c = coordinator()
        source.value = playing("A")
        advanceTimeBy(1_000)
        c.select(track("A"), record(9, title = "Chosen"))
        advanceTimeBy(1_000)
        assertEquals("Chosen", c.session.value.recordTitle)
        c.clearSelection(track("A"))
        advanceTimeBy(1_000)
        assertEquals("A", c.session.value.recordTitle)
    }

    // ---- 表示内容 ----

    private val still = MutableStateFlow(false)
    private val lrc = "[00:10.00]一\n[00:14.50]二\n[00:19.25]三"
    private fun session(snapshot: PlaybackSnapshot, offsetMs: Long = 0) = LyricsSession(
        PlaybackSource.Active(track("A"), snapshot),
        LyricsStatus.Synced(record(1, synced = lrc), LrcParser.parse(lrc)),
        offsetMs,
    )

    @Test
    fun `行が変わる時刻にだけウィジェットを更新する`() = runTest {
        val session = MutableStateFlow(session(PlaybackSnapshot(PlayState.PLAYING, 9_000, 1_000, 2f)))
        val times = mutableListOf<Pair<Long, String?>>()
        backgroundScope.launch {
            WidgetContents.flow(session, MutableStateFlow(WidgetMode.SYNCED_LYRICS), still) { testScheduler.currentTime + 1_000 }
                .collect { times += testScheduler.currentTime to it.lines?.current }
        }
        advanceTimeBy(60_000)
        assertEquals(listOf(0L to null, 500L to "一", 2_750L to "二", 5_125L to "三"), times)
    }

    @Test
    fun `シークと一時停止に追従する`() = runTest {
        val session = MutableStateFlow(session(PlaybackSnapshot(PlayState.PLAYING, 19_500, 1)))
        val out = mutableListOf<String?>()
        backgroundScope.launch {
            WidgetContents.flow(session, MutableStateFlow(WidgetMode.SYNCED_LYRICS), still) { testScheduler.currentTime + 1 }
                .collect { out += it.lines?.current }
        }
        runCurrent()
        session.value = session(PlaybackSnapshot(PlayState.PAUSED, 14_400, 1))
        advanceTimeBy(60_000)
        session.value = session(PlaybackSnapshot(PlayState.PAUSED, 14_400, 1), offsetMs = 100)
        advanceTimeBy(60_000)
        assertEquals(listOf("三", "一", "二"), out)
    }

    @Test
    fun `車載制限中は歌詞を渡さず行送りも行わない`() = runTest {
        val session = MutableStateFlow(session(PlaybackSnapshot(PlayState.PLAYING, 0, 1)))
        val mode = MutableStateFlow(WidgetMode.TRACK_ONLY)
        val out = mutableListOf<WidgetContent>()
        backgroundScope.launch { WidgetContents.flow(session, mode, MutableStateFlow(true)) { testScheduler.currentTime + 1 }.toList(out) }
        advanceTimeBy(60_000)
        assertEquals(listOf(WidgetContent("A", "Demo Artist", restricted = true)), out)

        // 表示中に車載機へ接続したら即座に消す
        mode.value = WidgetMode.SYNCED_LYRICS
        runCurrent()
        assertEquals("三", out.last().lines?.current)
        assertTrue(out.last().flow != null)
        mode.value = WidgetMode.TRACK_ONLY
        runCurrent()
        assertNull(out.last().lines)
        assertNull(out.last().flow)

        // テスト用ビルドの車載表示では、動く歌詞を20秒ごとに渡し続ける
        out.clear()
        mode.value = WidgetMode.CAR_LYRICS
        advanceTimeBy(45_000)
        assertTrue(out.size >= 3 && out.all { it.inCar && it.flow != null })
    }

    @Test
    fun `位置が不明なら同期せず、曲長を超える行を待たない`() {
        val unknown = session(PlaybackSnapshot(PlayState.PLAYING, null, null))
        assertEquals(Notice.POSITION_UNKNOWN, LyricsPresenter.notice(unknown, 5))
        assertNull(LyricsPresenter.position(unknown, 5))

        val s = session(PlaybackSnapshot(PlayState.PLAYING, 15_000, 1))
        val short = s.copy(source = (s.source as PlaybackSource.Active).let { it.copy(track = it.track.copy(durationMs = 16_000)) })
        assertEquals(SyncPosition(1, null), LyricsPresenter.position(short, 1))
        assertEquals(SyncPosition(1, 4_250), LyricsPresenter.position(s, 1))
    }

    @Test
    fun `動く歌詞は区間単位で送り、位置の細かな通知では送り直さない`() = runTest {
        val session = MutableStateFlow(session(PlaybackSnapshot(PlayState.PLAYING, 0, 1)))
        val out = mutableListOf<Pair<Long, LyricFlow?>>()
        backgroundScope.launch {
            WidgetContents.flow(session, MutableStateFlow(WidgetMode.SYNCED_LYRICS), MutableStateFlow(true)) {
                testScheduler.currentTime + 1
            }.collect { out += testScheduler.currentTime to it.flow }
        }
        repeat(10) {
            advanceTimeBy(1_000)
            val now = testScheduler.currentTime
            session.value = session(PlaybackSnapshot(PlayState.PLAYING, now + 30, now + 1))
        }
        runCurrent()
        assertEquals(1, out.size)
        assertEquals(45_000L, out[0].second!!.untilMs)
        advanceTimeBy(15_000)
        assertEquals(listOf(0L, 20_000L), out.map { it.first })

        // シークと一時停止は直ちに反映する
        session.value = session(PlaybackSnapshot(PlayState.PAUSED, 5_000, 1))
        advanceTimeBy(60_000)
        assertEquals(3, out.size)
        assertEquals(0f, out[2].second!!.speed)
        assertEquals(5_000L, out[2].second!!.positionMs)
    }
}
