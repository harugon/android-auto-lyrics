package io.github.harugon.autolyrics

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import io.github.harugon.autolyrics.core.lyrics.LyricsSession
import io.github.harugon.autolyrics.core.lyrics.LyricsStatus
import io.github.harugon.autolyrics.core.model.LyricLine
import io.github.harugon.autolyrics.core.model.LyricsRecord
import io.github.harugon.autolyrics.core.model.LyricsTimeline
import io.github.harugon.autolyrics.core.model.PlayState
import io.github.harugon.autolyrics.core.model.PlaybackSnapshot
import io.github.harugon.autolyrics.core.model.PlaybackSource
import io.github.harugon.autolyrics.core.model.Track
import io.github.harugon.autolyrics.core.storage.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w800dp-h480dp-land-mdpi")
class CarLyricsTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun `Android Autoの一覧に載る条件を満たし、起動できる`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val query = Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.CAR_LAUNCHER").setPackage(context.packageName)
        val found = context.packageManager.queryIntentActivities(query, 0).map { it.activityInfo }
        assertEquals(listOf(CarLyricsActivity::class.java.name), found.map { it.name })
        assertEquals(true, found.single().exported)
        assertEquals(ApplicationInfo.CATEGORY_GAME, context.applicationInfo.category)
        Robolectric.buildActivity(CarLyricsActivity::class.java).setup().pause().stop().destroy()
    }

    @Test
    @Config(application = android.app.Application::class)
    fun `横長の車載画面に大きな文字で現在行を出す`() = check("car-screen")

    @Test
    @Config(application = android.app.Application::class, qualifiers = "w720dp-h1280dp-port-mdpi")
    fun `縦長の車載画面でも表示する`() = check("car-screen-portrait")

    private fun check(name: String) {
        val lines = listOf("青い風が窓を通る", "遠くの灯りを数えて", "Paper boats on a silver stream", "まだ知らない朝を待つ", "手のひらに残る光")
            .mapIndexed { i, s -> LyricLine(i * 4_000L, s) }
        val session = LyricsSession(
            PlaybackSource.Active(Track("p", "デモトラック", "架空楽団", null, 60_000), PlaybackSnapshot(PlayState.PAUSED, 9_500, 1)),
            LyricsStatus.Synced(LyricsRecord(1, "デモ", "架空楽団", null, 60_000, false, null, null), LyricsTimeline(lines)),
        )
        rule.setContent { CarLyrics(session, AppSettings(), elapsedMs = { 1 }) }
        rule.onNodeWithText("Paper boats on a silver stream").assertIsDisplayed()
        saveScreenshot(name, rule.onRoot().captureToImage().asAndroidBitmap())
    }
}
