package com.harugon.autolyrics

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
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
import com.harugon.autolyrics.ui.Cover
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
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
        assertEquals("com.harugon.autolyrics", context.packageName)
        assertEquals("Auto Lyrics", context.getString(R.string.app_name))
        val appInfo = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        assertTrue(appInfo.metaData?.containsKey("com.google.android.gms.car.application") != true)
        val navServices = context.packageManager.queryIntentServices(
            Intent("androidx.car.app.CarAppService").setPackage(context.packageName),
            0,
        )
        assertTrue(navServices.isEmpty())
        Robolectric.buildActivity(CarLyricsActivity::class.java).setup().pause().stop().destroy()
    }

    @Test
    @Config(application = android.app.Application::class)
    fun `横長の車載画面に大きな文字で現在行を出す`() = check("car-screen", null)

    @Test
    @Config(application = android.app.Application::class, qualifiers = "w720dp-h1280dp-port-mdpi")
    fun `縦長の車載画面でも表示する`() = check("car-screen-portrait", null)

    @Test
    @Config(application = android.app.Application::class)
    fun `カバーアートの色を背景に敷く`() = check("car-screen-cover", demoCover("t"))

    private fun check(name: String, cover: Cover?) {
        val lines = listOf("青い風が窓を通る", "遠くの灯りを数えて", "Paper boats on a silver stream", "まだ知らない朝を待つ", "手のひらに残る光")
            .mapIndexed { i, s -> LyricLine(i * 4_000L, s) }
        val session = LyricsSession(
            PlaybackSource.Active(Track("p", "デモトラック", "架空楽団", null, 60_000), PlaybackSnapshot(PlayState.PAUSED, 9_500, 1)),
            LyricsStatus.Synced(LyricsRecord(1, "デモ", "架空楽団", null, 60_000, false, null, null), LyricsTimeline(lines)),
        )
        rule.setContent { CarLyrics(session, AppSettings(), cover, elapsedMs = { 1 }) }
        rule.onNodeWithText("Paper boats on a silver stream").assertIsDisplayed()
        saveScreenshot(name, rule.onRoot().captureToImage().asAndroidBitmap())
    }
}
