package io.github.harugon.autolyrics

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.View
import android.widget.FrameLayout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import io.github.harugon.autolyrics.core.lyrics.LyricFlow
import io.github.harugon.autolyrics.core.lyrics.LyricsSession
import io.github.harugon.autolyrics.core.lyrics.LyricsStatus
import io.github.harugon.autolyrics.core.model.LyricLine
import io.github.harugon.autolyrics.core.model.LyricWord
import io.github.harugon.autolyrics.core.model.LyricsRecord
import io.github.harugon.autolyrics.core.model.LyricsTimeline
import io.github.harugon.autolyrics.core.model.PlayState
import io.github.harugon.autolyrics.core.model.PlaybackSnapshot
import io.github.harugon.autolyrics.core.model.PlaybackSource
import io.github.harugon.autolyrics.core.model.Track
import io.github.harugon.autolyrics.core.storage.AppSettings
import io.github.harugon.autolyrics.core.storage.ThemeMode
import io.github.harugon.autolyrics.ui.AppTheme
import io.github.harugon.autolyrics.ui.FlowingLyrics
import io.github.harugon.autolyrics.widget.DocumentStyle
import io.github.harugon.autolyrics.widget.LyricsDocument
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 架空の歌詞。単語の時刻は等間隔ではなく、行の中に間もある。 */
private fun line(start: Long, end: Long, vararg words: Pair<Long, String>): LyricLine {
    val text = words.joinToString("") { it.second }.trimEnd()
    var at = 0
    return LyricLine(start, text, end, words.mapIndexed { i, (time, word) ->
        val from = at.also { at += word.length }
        LyricWord(time, words.getOrNull(i + 1)?.first ?: end, from, from + word.trimEnd().length)
    })
}

private val demo = listOf(
    line(1_000, 3_400, 1_000L to "青い", 1_500L to "風が", 2_100L to "窓を", 2_600L to "通る"),
    line(3_600, 6_600, 3_600L to "Paper ", 4_000L to "boats ", 4_500L to "on ", 4_700L to "a ", 4_900L to "silver ", 5_500L to "stream"),
    line(6_800, 10_800, 6_800L to "静かな", 7_400L to "駅に", 7_900L to "雪が", 8_300L to "降り積もり", 9_300L to "誰かの", 9_900L to "足音だけ"),
    LyricLine(11_000, "まだ知らない朝を待つ", 13_000),
    LyricLine(13_000, "", 18_000),
    line(18_000, 20_500, 18_000L to "遠くの", 18_800L to "灯りを", 19_600L to "数えて"),
    LyricLine(21_000, "手のひらに残る光"),
    LyricLine(24_000, "今日の空に名前をつける"),
)

private fun Bitmap.brightInk(rows: IntRange, left: Int, right: Int): Int {
    var count = 0
    for (y in rows step 2) for (x in left until right step 2) {
        val c = getPixel(x, y)
        if ((c shr 8 and 0xFF) > 170) count++
    }
    return count
}

/** Android 17本体に含まれるRemoteComposeプレーヤーで、実際の描画結果を確かめる。 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi")
class FlowingWidgetTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    /** 文書を1つだけ渡し、以後は端末の時計だけを進めるホスト。 */
    private inner class Host(
        flow: LyricFlow, private val name: String, private val start: Instant,
        width: Int, height: Int, style: (DocumentStyle) -> DocumentStyle,
    ) {
        private val metrics = context.resources.displayMetrics
        private val w = (width * metrics.density).toInt()
        private val h = (height * metrics.density).toInt()
        private val parent = FrameLayout(context)

        init {
            SystemClock.setCurrentTimeMillis(start.toEpochMilli())
            val document = LyricsDocument.create(
                flow, "デモトラック", "架空楽団",
                style(DocumentStyle(
                    w, h, metrics.density, metrics.densityDpi, 1f, 1f, 4,
                    0xFF15131A.toInt(), 0xFFF2EEF7.toInt(), 0xFFB9B2C4.toInt(),
                )),
                start.toEpochMilli(),
            )
            assertTrue("${document.size}", document.size < 100_000)
            parent.addView(LyricsDocument.remoteViews(document).apply(context, parent), FrameLayout.LayoutParams(w, h))
            parent.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
            )
            parent.layout(0, 0, w, h)
        }

        fun at(elapsedMs: Long): Bitmap {
            SystemClock.setCurrentTimeMillis(start.toEpochMilli() + elapsedMs)
            val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            repeat(2) { parent.draw(Canvas(bitmap)) }
            saveScreenshot("flow-$name-$elapsedMs", bitmap)
            return bitmap
        }
    }

    /** Robolectricの時計は戻せないため、ホストを作るたびに日付を進める。 */
    private var hosts = 0L

    private fun host(
        name: String, flow: LyricFlow, width: Int = 320, height: Int = 230,
        start: Instant = Instant.parse("2026-06-01T04:20:30Z").plus(Duration.ofDays(hosts++)), style: (DocumentStyle) -> DocumentStyle = { it },
    ) = Host(flow, name, start, width, height, style)

    private fun difference(a: Bitmap, b: Bitmap): Int = a.pixels().zip(b.pixels()).count { (p, q) ->
        listOf(0, 8, 16).any { abs((p shr it and 0xFF) - (q shr it and 0xFF)) > 40 }
    }

    private fun playing(positionMs: Long = 0, untilMs: Long = positionMs + 45_000) = LyricFlow(demo, positionMs, 0, 1f, untilMs)

    @Test
    fun `文書を1つ渡すだけで、単語の塗りと行の流れが時計に合わせて進む`() {
        assertTrue(LyricsDocument.supported)
        val host = host("widget", playing())
        val frames = listOf(500L, 1_800L, 3_300L, 3_420L, 3_560L, 3_900L, 4_800L, 6_000L, 8_900L, 15_500L, 19_000L)
            .associateWith(host::at)
        assertEquals(frames.size, frames.values.map { it.pixels() }.toSet().size)
        // 同じ行の中で、明るい画素が増えていく
        fun ink(ms: Long) = frames.getValue(ms).let { it.brightInk(0 until it.height, 0, it.width) }
        assertTrue(ink(6_000) > ink(4_800) && ink(4_800) > ink(3_900))
    }

    @Test
    fun `次の区間の文書に差し替わっても絵がつながる`() {
        val a = host("seam-a", playing()).at(5_000)
        val b = host("seam-b", playing(5_000)).at(0)
        assertTrue("${difference(a, b)}", difference(a, b) < a.width * a.height / 200)
    }

    @Test
    fun `期限を過ぎたら歌詞を描かない`() {
        val host = host("limit", playing(untilMs = 10_000))
        fun ink(ms: Long) = host.at(ms).let { it.brightInk(60 until it.height, 0, it.width) }
        assertTrue(ink(8_900) > 100)
        for (elapsed in listOf(10_500L, 60_000L, 3_605_000L, 86_405_000L)) assertEquals("$elapsed", 0, ink(elapsed))
    }

    @Test
    fun `毎時0分や年末をまたいでも途切れない`() {
        val usual = host("usual", playing()).at(4_800)
        for (at in listOf("2026-12-31T23:59:58", "2027-03-05T04:59:58", "2028-12-31T23:59:58")) {
            val start = LocalDateTime.parse(at).atZone(ZoneId.systemDefault()).toInstant()
            val crossed = host("crossed-${at.take(4)}", playing(), start = start).at(4_800)
            assertTrue("$at ${difference(usual, crossed)}", difference(usual, crossed) < usual.width * usual.height / 200)
        }
    }

    @Test
    fun `一時停止中は時計が進んでも動かない`() {
        val host = host("paused", LyricFlow(demo, 4_800, 0, 0f, 49_800))
        assertEquals(host.at(0).pixels(), host.at(7_000).pixels())
    }

    @Test
    fun `小さい枠や大きい文字でも、歌っている部分が見える`() {
        val hosts = listOf(200 to 50, 260 to 90, 260 to 120, 300 to 180, 380 to 420)
            .map { (w, h) -> { host("size-$h", playing(), w, h) } } +
            { host("large", playing(), 300, 230) { it.copy(textScale = 1.6f, fontScale = 1.5f) } } +
            { host("tiny", playing(), 160, 50) { it.copy(textScale = 1.6f) } }
        for (create in hosts) {
            val host = create()
            for (ms in listOf(7_600L, 8_800L, 9_800L, 10_500L)) {
                val frame = host.at(ms)
                assertTrue("${frame.height} $ms", frame.brightInk(20 until frame.height, 0, frame.width) > 80)
            }
        }
    }

    private fun Bitmap.pixels() = IntArray(width * height).also { getPixels(it, 0, width, 0, 0, width, height) }.toList()
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi")
class FlowingScreenTest {
    @get:Rule val rule = createComposeRule()

    private fun session(positionMs: Long, state: PlayState = PlayState.PAUSED) = LyricsSession(
        PlaybackSource.Active(Track("p", "デモ", "架空楽団", null, 60_000), PlaybackSnapshot(state, positionMs, 1)),
        LyricsStatus.Synced(LyricsRecord(1, "デモ", "架空楽団", null, 60_000, false, null, null), LyricsTimeline(demo)),
    )

    @Test
    fun `再生に合わせて連続して流れる`() {
        rule.mainClock.autoAdvance = false
        val start = rule.mainClock.currentTime
        rule.setContent {
            AppTheme(ThemeMode.DARK) {
                Surface {
                    FlowingLyrics(session(0, PlayState.PLAYING), LyricsTimeline(demo), AppSettings(), { rule.mainClock.currentTime - start + 1 }, Modifier.fillMaxSize().padding(24.dp))
                }
            }
        }
        var previous = emptyList<Int>()
        for (time in listOf(1_800L, 3_300L, 3_420L, 3_560L, 4_800L, 8_900L, 15_500L, 19_000L)) {
            rule.mainClock.advanceTimeBy(start + time - rule.mainClock.currentTime)
            val bitmap = rule.onRoot().captureToImage().asAndroidBitmap()
            saveScreenshot("flow-screen-$time", bitmap)
            val pixels = IntArray(bitmap.width * bitmap.height).also { bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height) }.toList()
            assertTrue("$time", pixels != previous)
            previous = pixels
        }
    }

    @Test
    fun `一時停止するとフレームの更新が止まる`() {
        var current by mutableStateOf(session(4_800))
        rule.setContent { AppTheme(ThemeMode.DARK) { Surface { FlowingLyrics(current, LyricsTimeline(demo), AppSettings(), { 1 }) } } }
        // 動き続けていれば、ここで待ちが終わらず失敗する。
        rule.waitForIdle()
        current = session(19_000)
        rule.waitForIdle()
    }
}
