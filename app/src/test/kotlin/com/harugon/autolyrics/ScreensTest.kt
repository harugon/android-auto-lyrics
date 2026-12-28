package com.harugon.autolyrics

import android.graphics.Bitmap
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import com.harugon.autolyrics.core.lyrics.ApiResult
import com.harugon.autolyrics.core.lyrics.CandidateMatcher
import com.harugon.autolyrics.core.lyrics.LrcParser
import com.harugon.autolyrics.core.lyrics.LyricsSession
import com.harugon.autolyrics.core.lyrics.LyricsStatus
import com.harugon.autolyrics.core.lyrics.LyricsTimelines
import com.harugon.autolyrics.core.model.CarConditions
import com.harugon.autolyrics.core.model.CarLink
import com.harugon.autolyrics.core.model.LyricsRecord
import com.harugon.autolyrics.core.model.LyricsTimeline
import com.harugon.autolyrics.core.model.PlayState
import com.harugon.autolyrics.core.model.PlaybackSnapshot
import com.harugon.autolyrics.core.model.PlaybackSource
import com.harugon.autolyrics.core.model.Track
import com.harugon.autolyrics.core.playback.MediaCommand
import com.harugon.autolyrics.core.storage.AppSettings
import com.harugon.autolyrics.core.storage.ThemeMode
import com.harugon.autolyrics.ui.AppTheme
import com.harugon.autolyrics.ui.CandidatesScreen
import com.harugon.autolyrics.ui.CarScreen
import com.harugon.autolyrics.ui.Cover
import com.harugon.autolyrics.ui.CoverTheme
import com.harugon.autolyrics.ui.LyricsScreen
import com.harugon.autolyrics.ui.SettingsScreen
import com.harugon.autolyrics.widget.CarDiagnostics
import com.harugon.autolyrics.widget.WidgetInstance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi")
class ScreensTest {
    @get:Rule val rule = createComposeRule()

    private val lines = listOf(
        "青い風が窓を通る", "遠くの灯りを数えて", "今日の空に名前をつける", "Paper boats on a silver stream", "",
        "まだ知らない朝を待つ", "静かな駅に雪が降り積もり、誰かの足音だけが遠くへ続いていく", "手のひらに残る光",
    )
    private val lrc = lines.mapIndexed { i, s -> "[00:%02d.00]%s".format(10 + i * 5, s) }.joinToString("\n")
    private val track = Track("player", "デモトラック", "架空楽団", "見本集", 180_000, trackNumber = 3)
    private fun record(id: Long, title: String = track.title, album: String = "見本集", durationMs: Long = 180_000) =
        LyricsRecord(id, title, "架空楽団", album, durationMs, false, lrc, lines.joinToString("\n"))
    private fun session(positionMs: Long, status: LyricsStatus = LyricsStatus.Synced(record(1), LyricsTimelines.normalize(LrcParser.parse(lrc).lines).let(::LyricsTimeline)), state: PlayState = PlayState.PAUSED) =
        LyricsSession(PlaybackSource.Active(track, PlaybackSnapshot(state, positionMs, 1)), status, 300)

    private fun show(theme: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) =
        rule.setContent { AppTheme(theme) { Surface { content() } } }

    private fun capture(name: String) {
        rule.waitForIdle()
        saveScreenshot("screen-$name", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Composable
    private fun Lyrics(
        session: LyricsSession,
        settings: AppSettings = AppSettings(),
        cover: Cover? = null,
        onCommand: (MediaCommand) -> Unit = {},
        onChoose: () -> Unit = {},
        onOffset: (Long) -> Unit = {},
    ) = LyricsScreen(session, settings, cover, accessGranted = false, {}, onChoose, {}, onOffset, onCommand, elapsedMs = { 1 })

    @Test
    fun `現在行を表示し、隣の行へも離れた行へも移動する`() {
        var current by mutableStateOf(session(20_000))
        var offset = 0L
        show { Lyrics(current, onOffset = { offset = it }) }
        rule.onNodeWithText(lines[2]).assertIsDisplayed()
        capture("lyrics")
        val top = rule.onNodeWithText(lines[2]).fetchSemanticsNode().boundsInRoot.top

        current = session(25_000)
        rule.waitForIdle()
        assertEquals(top, rule.onNodeWithText(lines[3]).fetchSemanticsNode().boundsInRoot.top, 40f)
        current = session(45_000)
        rule.waitForIdle()
        assertEquals(top, rule.onNodeWithText(lines[7]).fetchSemanticsNode().boundsInRoot.top, 40f)
        current = session(0)
        rule.waitForIdle()
        rule.onNodeWithText(lines[0]).assertIsDisplayed()

        rule.onNodeWithContentDescription("再生の操作を開く").performClick()
        rule.onNodeWithText("歌詞を早く").performClick()
        assertEquals(400L, offset)
    }

    @Test
    fun `再生の操作は普段は隠れ、タップやスワイプで開閉できる`() {
        val sent = mutableListOf<MediaCommand>()
        var current by mutableStateOf(session(20_000))
        show { Lyrics(current, onCommand = { sent += it }) }
        rule.onNodeWithContentDescription("次の曲").assertDoesNotExist()

        rule.onRoot().performTouchInput { click(center) }
        rule.onNodeWithText("見本集 · トラック3").assertIsDisplayed()
        rule.onNodeWithText("0:20").assertIsDisplayed()
        rule.onNodeWithContentDescription("前の曲").performClick()
        rule.onNodeWithContentDescription("再生").performClick()
        rule.onNodeWithContentDescription("次の曲").performClick()
        assertEquals(listOf(MediaCommand.PREVIOUS, MediaCommand.PLAY, MediaCommand.NEXT), sent)
        capture("controls")
        current = session(20_000, state = PlayState.BUFFERING)
        rule.onNodeWithContentDescription("一時停止").performClick()
        assertEquals(MediaCommand.PAUSE, sent.last())

        rule.onNodeWithContentDescription("再生の操作を閉じる").performTouchInput { swipeDown(centerY, centerY + 300f) }
        rule.onNodeWithContentDescription("次の曲").assertDoesNotExist()
        rule.onNodeWithContentDescription("再生の操作を開く").performTouchInput { swipeUp(centerY, centerY - 300f) }
        rule.onNodeWithContentDescription("次の曲").assertIsDisplayed()
    }

    @Test
    fun `カバーアートの色を背景に敷く`() {
        val cover = demoCover(track.key)
        rule.setContent {
            AppTheme(ThemeMode.LIGHT) {
                CoverTheme(cover.colors, moving = false) {
                    Surface(color = Color.Transparent, contentColor = Color.White) { Lyrics(session(20_000), cover = cover) }
                }
            }
        }
        capture("cover")
        rule.onNodeWithContentDescription("再生の操作を開く").performClick()
        capture("cover-controls")
    }

    @Test
    @Config(qualifiers = "w891dp-h411dp-land-xhdpi")
    fun `横向きでは、操作を開いても歌詞が見える`() {
        val cover = demoCover(track.key)
        rule.setContent {
            AppTheme(ThemeMode.DARK) {
                CoverTheme(cover.colors, moving = false) {
                    Surface(color = Color.Transparent, contentColor = Color.White) { Lyrics(session(20_000), cover = cover) }
                }
            }
        }
        // 主役は歌詞。画像は小さく、歌詞の列が画面の半分より広い。
        val screen = rule.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue(rule.onNodeWithTag("cover").fetchSemanticsNode().boundsInRoot.width < screen.width * 0.08f)
        assertTrue(rule.onNodeWithText(lines[2]).fetchSemanticsNode().boundsInRoot.left < screen.width * 0.4f)
        capture("landscape")
        rule.onNodeWithContentDescription("再生の操作を開く").performClick()
        rule.onNodeWithText(lines[2]).assertIsDisplayed()
        rule.onNodeWithContentDescription("次の曲").assertIsDisplayed()
        rule.onNodeWithText("歌詞を選ぶ").performScrollTo().assertIsDisplayed()
        capture("landscape-controls")
    }

    @Test
    fun `背景は再生中だけ動く`() {
        rule.mainClock.autoAdvance = false
        var moving by mutableStateOf(true)
        val colors = demoCover("t").colors
        rule.setContent { AppTheme(ThemeMode.DARK) { CoverTheme(colors, moving) {} } }
        fun after(ms: Long): Bitmap {
            rule.mainClock.advanceTimeBy(ms)
            return rule.onRoot().captureToImage().asAndroidBitmap()
        }
        val first = after(100)
        val later = after(5_000)
        saveScreenshot("cover-moved", later)
        assertFalse(first.sameAs(later))

        moving = false
        val stopped = after(100)
        assertTrue(stopped.sameAs(after(5_000)))
    }

    @Test
    fun `歌詞を特定できなければ、その場で選べる`() {
        var choosing = false
        show { Lyrics(session(20_000, LyricsStatus.NeedsSelection), onChoose = { choosing = true }) }
        rule.onNodeWithText("歌詞を選ぶ").performClick()
        assertEquals(true, choosing)
        capture("needs-selection")
    }

    @Test
    fun `高コントラストと最大文字サイズで長い行を折り返す`() {
        show(ThemeMode.HIGH_CONTRAST) { Lyrics(session(40_000), AppSettings(textScale = 1.6f)) }
        rule.onNodeWithText(lines[6]).assertIsDisplayed()
        capture("lyrics-contrast")
    }

    @Test
    fun `権限がなければ理由と手順を示す`() {
        show { Lyrics(LyricsSession()) }
        rule.onNodeWithText("通知へのアクセスを許可").assertIsDisplayed()
        capture("access")
    }

    @Test
    fun `同期できない歌詞はその旨を示す`() {
        show { Lyrics(session(20_000, LyricsStatus.PlainOnly(record(1)))) }
        rule.onNodeWithText("時刻情報がない", substring = true).assertIsDisplayed()
        capture("plain")
    }

    @Test
    fun `候補を選べる`() {
        var selected: Long? = null
        val records = listOf(record(1), record(2, "デモトラック (Live)", "ライブ盤", 243_000))
        show {
            CandidatesScreen(
                track, LyricsStatus.NeedsSelection,
                search = { _, _ -> ApiResult.Success(CandidateMatcher.rank(track, records)) },
                onSelect = { selected = it.lrclibId }, onAutomatic = {}, onBack = {},
            )
        }
        capture("candidates")
        rule.onNodeWithText("デモトラック (Live)").performClick()
        assertEquals(2L, selected)
    }

    @Test
    fun `選択と補正の消去は確認してから行う`() {
        var cleared = 0
        show {
            SettingsScreen(
                AppSettings(), true, setOf("com.example.player"), {}, {},
                notificationsAllowed = false, onAllowNotifications = {}, onCheckUpdate = {},
                onPinWidget = {}, onClearCache = {}, onClearMatches = { cleared++ },
            )
        }
        capture("settings")
        rule.onNodeWithText("選んだ歌詞と時刻補正を消去").performScrollTo().performClick()
        assertEquals(0, cleared)
        rule.onNodeWithText("消去").performClick()
        assertEquals(1, cleared)
        capture("settings-bottom")
    }

    @Test
    fun `車載診断は表示先を区別し、テスト表示を切り替えられる`() {
        var test by mutableStateOf(true)
        show {
            CarScreen(CarConditions(CarLink.CONNECTED), testLyrics = test, onTestLyrics = { test = it }) {
                CarDiagnostics(
                    "17 (API 37)", "18.3", 1,
                    listOf(
                        WidgetInstance(3, 0, 300..340, 110..200, emptyList()),
                        WidgetInstance(4, 7, 200..200, 160..160, emptyList()),
                        WidgetInstance(5, null, 0..0, 0..0, emptyList()),
                    ),
                )
            }
        }
        rule.onNodeWithText("外部ディスプレイ（ID 7）", substring = true).assertExists()
        capture("car")
        rule.onNodeWithText("車に接続中も歌詞を流す（テスト用）").performClick()
        assertEquals(false, test)
    }
}
