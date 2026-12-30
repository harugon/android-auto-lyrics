package com.harugon.autolyrics

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.harugon.autolyrics.core.lyrics.LrcParser
import com.harugon.autolyrics.core.model.LyricsRecord
import com.harugon.autolyrics.core.lyrics.LyricsSession
import com.harugon.autolyrics.core.lyrics.LyricsStatus
import com.harugon.autolyrics.core.lyrics.LyricsTimelines
import com.harugon.autolyrics.core.model.LyricsTimeline
import com.harugon.autolyrics.core.model.PlayState
import com.harugon.autolyrics.core.model.PlaybackSnapshot
import com.harugon.autolyrics.core.model.PlaybackSource
import com.harugon.autolyrics.core.model.Track
import com.harugon.autolyrics.core.playback.MediaCommand
import com.harugon.autolyrics.core.storage.AppSettings
import com.harugon.autolyrics.core.storage.ThemeMode
import com.harugon.autolyrics.ui.AppTheme
import com.harugon.autolyrics.ui.ControlScreen
import com.harugon.autolyrics.ui.CoverTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi")
class ControlScreenTest {
    @get:Rule val rule = createComposeRule()

    private val track = Track("player", "デモトラック", "架空楽団", "見本集", 180_000, trackNumber = 3)
    private val lrc = "[00:10.00]青い風が窓を通る\n[00:20.00]遠くの灯りを数えて"
    private val synced = LyricsStatus.Synced(
        LyricsRecord(1, track.title, "架空楽団", "見本集", 180_000, false, lrc, "青い風が窓を通る"),
        LyricsTimeline(LyricsTimelines.normalize(LrcParser.parse(lrc).lines)),
    )

    @Test
    fun `ナビ版のスマートフォン側は歌詞を出さず、操作だけを常に表示する`() {
        val sent = mutableListOf<MediaCommand>()
        val cover = demoCover(track.key)
        var session by mutableStateOf(
            LyricsSession(PlaybackSource.Active(track, PlaybackSnapshot(PlayState.PLAYING, 12_000, 1)), synced),
        )
        rule.mainClock.autoAdvance = false
        rule.setContent {
            AppTheme(ThemeMode.DARK) {
                CoverTheme(cover.colors, moving = false) {
                    Surface(color = Color.Transparent, contentColor = Color.White) {
                        ControlScreen(
                            session, AppSettings(animationEnabled = false), cover, accessGranted = true,
                            {}, {}, {}, {}, { sent += it }, elapsedMs = { 1 },
                        )
                    }
                }
            }
        }
        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithText("Auto Lyrics Nav").assertIsDisplayed()
        rule.onNodeWithText("デモトラック").assertIsDisplayed()
        rule.onNodeWithTag("cover").assertIsDisplayed()
        rule.onNodeWithText("青い風が窓を通る").assertDoesNotExist()
        rule.onNodeWithText("歌詞は車載画面に表示します。").assertExists()
        rule.onNodeWithContentDescription("一時停止").performClick()
        rule.onNodeWithContentDescription("次の曲").performClick()
        assertEquals(listOf(MediaCommand.PAUSE, MediaCommand.NEXT), sent)
        saveScreenshot("screen-nav-controls", rule.onRoot().captureToImage().asAndroidBitmap())

        session = LyricsSession(PlaybackSource.NoSession)
        rule.mainClock.advanceTimeByFrame()
        rule.onNodeWithContentDescription("次の曲").assertDoesNotExist()
        rule.onNodeWithText("Auto Lyrics Nav").assertIsDisplayed()
    }

    @Test
    fun `ナビ版のアイコンを描ける`() {
        val icon = ApplicationProvider.getApplicationContext<Context>().getDrawable(R.mipmap.ic_launcher)!!
        val bitmap = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888)
        icon.setBounds(0, 0, 432, 432)
        icon.draw(Canvas(bitmap))
        // 四角は白く、現在行の線は切り抜かれて背景の青が見える。
        assertEquals(0xFFFFFFFF.toInt(), bitmap.getPixel(216, 100))
        assertEquals(0xFF1565D8.toInt(), bitmap.getPixel(216, 216))
        saveScreenshot("icon-nav", bitmap)
    }
}
