package com.harugon.autolyrics

import android.graphics.Color
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import com.harugon.autolyrics.core.lyrics.LyricsSession
import com.harugon.autolyrics.core.lyrics.LyricsStatus
import com.harugon.autolyrics.core.model.LyricLine
import com.harugon.autolyrics.core.model.LyricsRecord
import com.harugon.autolyrics.core.model.LyricsTimeline
import com.harugon.autolyrics.core.model.PlayState
import com.harugon.autolyrics.core.model.PlaybackSnapshot
import com.harugon.autolyrics.core.model.PlaybackSource
import com.harugon.autolyrics.core.model.Track
import com.harugon.autolyrics.core.storage.AppSettings
import com.harugon.autolyrics.ui.CarLyrics
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w2000dp-h2000dp-mdpi")
class CarSizesTest {
    @get:Rule val rule = createComposeRule()

    private val session = LyricsSession(
        PlaybackSource.Active(Track("p", "デモトラック", "架空楽団", null, 60_000), PlaybackSnapshot(PlayState.PAUSED, 21_500, 1)),
        LyricsStatus.Synced(
            LyricsRecord(1, "デモ", "架空楽団", null, 60_000, false, null, null),
            LyricsTimeline(
                List(3) { listOf("青い風が窓を通る", "遠くの灯りを数えて歩く長い長い坂道の途中で", "Paper boats on a silver stream", "まだ知らない朝を待つ", "手のひらに残る光") }
                    .flatten().mapIndexed { i, s -> LyricLine(i * 4_000L, s) },
            ),
        ),
    )

    @Test
    fun `小さくしても広げても、現在行が収まり、下まで歌詞で埋まる`() {
        var size by mutableStateOf(DpSize(800.dp, 480.dp))
        rule.setContent {
            Box(Modifier.requiredSize(size).testTag("car")) { CarLyrics(session, AppSettings(), null, elapsedMs = { 1 }) }
        }
        for ((w, h) in listOf(800 to 480, 300 to 480, 420 to 700, 800 to 200, 300 to 200, 1280 to 720, 1920 to 1080, 720 to 1280)) {
            size = DpSize(w.dp, h.dp)
            rule.waitForIdle()
            val bitmap = rule.onNodeWithTag("car").captureToImage().asAndroidBitmap()
            saveScreenshot("car-size-${w}x$h", bitmap)
            val name = "${w}x$h"
            assertEquals(name, w to h, bitmap.width to bitmap.height)

            fun textIn(rows: IntRange, brightness: Int) = rows.count { y ->
                (0 until w step 2).any { x -> Color.red(bitmap.getPixel(x, y)) > brightness }
            }
            assertTrue("$name 下が空いている", textIn(h * 3 / 4 until h, 50) > 0)
            // 現在行だけが明るい。最後の行まで画面に入っていること。
            assertTrue("$name 現在行がない", textIn(0 until h, 200) > 0)
            assertEquals("$name 現在行がはみ出す", 0, textIn(h - 4 until h, 200))
        }
    }
}
