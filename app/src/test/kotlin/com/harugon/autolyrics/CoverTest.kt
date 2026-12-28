package com.harugon.autolyrics

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import com.harugon.autolyrics.core.playback.Artwork
import com.harugon.autolyrics.ui.Cover
import com.harugon.autolyrics.ui.CoverColors
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** 架空のジャケット。夕焼け色の地に、紺の帯と桃色の円。 */
internal fun demoCover(trackKey: String): Cover {
    val bitmap = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    Canvas(bitmap).run {
        drawColor(0xFFE8743B.toInt())
        drawRect(0f, 190f, 300f, 300f, paint.apply { color = 0xFF1D2F6F.toInt() })
        drawCircle(205f, 110f, 62f, paint.apply { color = 0xFFF2A9C4.toInt() })
        drawRect(30f, 30f, 90f, 240f, paint.apply { color = 0xFF2E9C8F.toInt() })
    }
    return Cover.of(Artwork(trackKey, bitmap))
}

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = android.app.Application::class)
class CoverTest {
    private fun check(colors: List<Color>) {
        assertEquals(CoverColors.COUNT, colors.size)
        colors.forEach { assertTrue("$it ${it.luminance()}", it.luminance() <= CoverColors.MAX_LUMINANCE + 0.005f && it.alpha == 1f) }
    }

    @Test
    fun `主な色を、白い文字が読める明るさで取り出す`() {
        val cover = demoCover("t")
        check(cover.colors)
        assertEquals(CoverColors.COUNT, cover.colors.toSet().size)
        val base = cover.colors.first()
        assertTrue("$base", base.red > base.green && base.green > base.blue)
        assertTrue(cover.colors.any { it.blue > it.red && it.blue > it.green })
    }

    @Test
    fun `白黒や1色だけの画像でも色がそろう`() {
        for (color in listOf(Color.White, Color.Black, Color.Yellow, Color.Gray)) check(CoverColors.pick(listOf(color to 100)))
        check(CoverColors.pick(emptyList()))
    }
}
