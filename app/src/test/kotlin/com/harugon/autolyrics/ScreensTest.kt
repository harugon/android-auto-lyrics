package com.harugon.autolyrics

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.Surface
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.harugon.autolyrics.core.lyrics.ApiResult
import com.harugon.autolyrics.core.lyrics.CandidateMatcher
import com.harugon.autolyrics.core.lyrics.LrcParser
import com.harugon.autolyrics.core.lyrics.LyricsSession
import com.harugon.autolyrics.core.lyrics.LyricsTimelines
import com.harugon.autolyrics.core.lyrics.LyricsStatus
import com.harugon.autolyrics.core.model.CarConditions
import com.harugon.autolyrics.core.model.CarLink
import com.harugon.autolyrics.core.model.LyricsRecord
import com.harugon.autolyrics.core.model.LyricsTimeline
import com.harugon.autolyrics.core.model.PlayState
import com.harugon.autolyrics.core.model.PlaybackSnapshot
import com.harugon.autolyrics.core.model.PlaybackSource
import com.harugon.autolyrics.core.model.Track
import com.harugon.autolyrics.core.storage.AppSettings
import com.harugon.autolyrics.core.storage.ThemeMode
import com.harugon.autolyrics.ui.AppTheme
import com.harugon.autolyrics.ui.CandidatesScreen
import com.harugon.autolyrics.ui.CarScreen
import com.harugon.autolyrics.ui.LyricsScreen
import com.harugon.autolyrics.ui.SettingsScreen
import com.harugon.autolyrics.widget.CarDiagnostics
import com.harugon.autolyrics.widget.WidgetInstance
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
class ScreensTest {
    @get:Rule val rule = createComposeRule()

    private val lines = listOf(
        "青い風が窓を通る", "遠くの灯りを数えて", "今日の空に名前をつける", "Paper boats on a silver stream", "",
        "まだ知らない朝を待つ", "静かな駅に雪が降り積もり、誰かの足音だけが遠くへ続いていく", "手のひらに残る光",
    )
    private val lrc = lines.mapIndexed { i, s -> "[00:%02d.00]%s".format(10 + i * 5, s) }.joinToString("\n")
    private val track = Track("player", "デモトラック", "架空楽団", "見本集", 180_000)
    private fun record(id: Long, title: String = track.title, album: String = "見本集", durationMs: Long = 180_000) =
        LyricsRecord(id, title, "架空楽団", album, durationMs, false, lrc, lines.joinToString("\n"))
    private fun session(positionMs: Long, status: LyricsStatus = LyricsStatus.Synced(record(1), LyricsTimelines.normalize(LrcParser.parse(lrc).lines).let(::LyricsTimeline))) =
        LyricsSession(PlaybackSource.Active(track, PlaybackSnapshot(PlayState.PAUSED, positionMs, 1)), status, 300)

    private fun show(theme: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) =
        rule.setContent { AppTheme(theme) { Surface { content() } } }

    private fun capture(name: String) {
        rule.waitForIdle()
        saveScreenshot("screen-$name", rule.onRoot().captureToImage().asAndroidBitmap())
    }

    @Composable
    private fun Lyrics(session: LyricsSession, settings: AppSettings = AppSettings(), onOffset: (Long) -> Unit = {}) =
        LyricsScreen(session, settings, accessGranted = false, {}, {}, {}, onOffset, elapsedMs = { 1 })

    @Test
    fun `現在行を表示し、隣の行へも離れた行へも移動する`() {
        var current by mutableStateOf(session(20_000))
        var offset = 0L
        show { Lyrics(current) { offset = it } }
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

        rule.onNodeWithText("歌詞を早く").performClick()
        assertEquals(400L, offset)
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
