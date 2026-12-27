package io.github.harugon.autolyrics

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import androidx.test.core.app.ApplicationProvider
import androidx.glance.GlanceTheme
import io.github.harugon.autolyrics.core.lyrics.Notice
import io.github.harugon.autolyrics.core.lyrics.WidgetContent
import io.github.harugon.autolyrics.core.storage.AppSettings
import io.github.harugon.autolyrics.widget.WidgetBody
import io.github.harugon.autolyrics.widget.WidgetLayout
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

internal fun saveScreenshot(name: String, bitmap: Bitmap) {
    val file = File("build/screenshots/$name.png").apply { parentFile!!.mkdirs() }
    file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
}

/** Glanceが生成した実際のRemoteViewsを展開し、文字の欠けと表示内容を調べる。 */
@OptIn(ExperimentalGlanceRemoteViewsApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class, qualifiers = "w411dp-h891dp-xhdpi")
class WidgetTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val lyrics = WidgetContent(
        title = "とても長い曲名のデモトラック（架空の楽曲）",
        artist = "架空楽団 & The Imaginary Orchestra",
        lines = WidgetContent.Lines(
            "青い風が窓を通り抜けて遠くの街まで届いていく",
            "遠くの灯りを数えて歩くあの長い坂道の途中で立ち止まる jumping quickly",
            "今日の空に名前をつける",
        ),
    )

    private suspend fun render(name: String, content: WidgetContent, width: Int, height: Int, settings: AppSettings): View {
        val size = DpSize(width.dp, height.dp)
        val remoteViews = GlanceRemoteViews()
            .compose(context, size) { GlanceTheme { WidgetBody(content, settings) } }.remoteViews
        val density = context.resources.displayMetrics.density
        val (w, h) = (width * density).toInt() to (height * density).toInt()
        val parent = FrameLayout(context)
        val view = remoteViews.apply(context, parent)
        parent.addView(view, FrameLayout.LayoutParams(w, h))
        parent.measure(
            View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY),
        )
        parent.layout(0, 0, w, h)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        parent.draw(Canvas(bitmap))
        saveScreenshot(name, bitmap)
        return parent
    }

    private fun texts(view: View): List<TextView> = when (view) {
        is TextView -> if (view.visibility == View.VISIBLE && view.text.isNotEmpty()) listOf(view) else emptyList()
        is ViewGroup -> (0 until view.childCount).flatMap { texts(view.getChildAt(it)) }
        else -> emptyList()
    }

    private fun assertFits(label: String, root: View) {
        val rects = texts(root).map { view ->
            assertTrue("$label: ${view.text}", view.height >= view.layout.height)
            var top = 0
            var v: View = view
            while (v !== root) {
                top += v.top
                v = v.parent as View
            }
            assertTrue("$label はみ出し: ${view.text}", top >= 0 && top + view.height <= root.height)
            top..(top + view.height)
        }
        // 案内だけの表示は、省略されずに全文が読めること。
        texts(root).singleOrNull()?.takeIf { it.text.contains("設定") }?.let { view ->
            assertEquals(label, 0, view.layout.getEllipsisCount(view.layout.lineCount - 1))
        }
        rects.zipWithNext { a, b -> assertTrue("$label 重なり", a.last <= b.first) }
        assertTrue(label, rects.isNotEmpty())
    }

    private suspend fun checkAll(suffix: String) {
        for (height in listOf(50, 90, 120, 180, 230)) for (scale in listOf(0.8f, 1f, 1.6f)) {
            val settings = AppSettings(textScale = scale)
            val label = "widget-$suffix-$height-${(scale * 100).toInt()}"
            assertFits(label, render(label, lyrics, 260, height, settings))
            if (scale == 1f) {
                val track = lyrics.copy(lines = null, restricted = true)
                assertFits(label, render("$label-car", track, 260, height, settings))
                assertFits(label, render("$label-notice", lyrics.copy(lines = null, notice = Notice.NEEDS_SELECTION), 260, height, settings))
                assertFits(label, render("$label-empty", WidgetContent(notice = Notice.NO_PERMISSION, restricted = true), 260, height, settings))
            }
        }
    }

    @Test
    fun `どの枠でも文字が欠けたり重なったりしない`() = runTest { checkAll("light") }

    @Test
    @Config(qualifiers = "+night", fontScale = 1.5f)
    fun `ダークテーマと大きなフォントでも欠けない`() = runTest { checkAll("night-large") }

    @Test
    fun `車に接続中の表示は歌詞を含まずタップもできない`() = runTest {
        val root = render("car", lyrics.copy(lines = null, restricted = true), 260, 230, AppSettings())
        assertEquals(listOf(lyrics.title, lyrics.artist), texts(root).map { it.text.toString() })
        fun clickable(v: View): Boolean =
            v.hasOnClickListeners() || (v is ViewGroup && (0 until v.childCount).any { clickable(v.getChildAt(it)) })
        assertFalse(clickable(root))
        assertTrue(clickable(render("phone", lyrics, 260, 230, AppSettings())))
    }

    @Test
    fun `十分な枠では3行、小型枠では1行にする`() {
        val large = WidgetLayout.lyrics(180f, 1f, 1f, 2)
        assertTrue(large.showSub && large.showPrevious && large.showNext && large.mainLines == 2)
        assertEquals(WidgetLayout(16f, 1, false), WidgetLayout.lyrics(50f, 1f, 1f, 2))
        assertFalse(WidgetLayout.lyrics(230f, 1f, 1f, 0).showNext)
    }
}
