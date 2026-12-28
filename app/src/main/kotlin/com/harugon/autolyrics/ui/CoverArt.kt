package com.harugon.autolyrics.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.withInfiniteAnimationFrameNanos
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.palette.graphics.Palette
import com.harugon.autolyrics.core.playback.Artwork
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** 画面に出すカバーアートと、そこから取り出した背景の色。 */
@Immutable
data class Cover(val trackKey: String, val image: ImageBitmap, val colors: List<Color>) {
    companion object {
        fun of(artwork: Artwork): Cover {
            val swatches = Palette.from(artwork.bitmap).clearFilters().maximumColorCount(16).generate().swatches
            return Cover(artwork.trackKey, artwork.bitmap.asImageBitmap(), CoverColors.pick(swatches.map { Color(it.rgb) to it.population }))
        }
    }
}

object CoverColors {
    const val COUNT = 4

    /** 白い文字とのコントラスト比が5以上になる明るさ。 */
    const val MAX_LUMINANCE = 0.16f
    private const val MIN_SHARE = 0.015f
    private const val MIN_DISTANCE = 0.12f

    /**
     * 面積が広く、互いに離れた色を[COUNT]色選ぶ。先頭が背景全体の色になる。
     *
     * 色の種類が少ない画像では、足りない分を選んだ色の濃淡で補う。
     */
    fun pick(swatches: List<Pair<Color, Int>>): List<Color> {
        val total = swatches.sumOf { it.second }.coerceAtLeast(1)
        // 面積が狭くても、鮮やかな色はその絵の印象を決めるので重く見る。
        val weighted = swatches.filter { it.second >= total * MIN_SHARE }
            .map { (color, count) -> color to sqrt(count.toFloat() / total) * (0.35f + color.saturation()) }
            .sortedByDescending { it.second }
        val picked = mutableListOf<Color>()
        while (picked.size < COUNT) {
            val next = weighted
                .map { (color, weight) -> color to weight * (picked.minOfOrNull { distance(it, color) } ?: 1f) }
                .filter { (color, _) -> picked.all { distance(it, color) > MIN_DISTANCE } }
                .maxByOrNull { it.second } ?: break
            picked += next.first
        }
        if (picked.isEmpty()) picked += Color(0xFF3A3A40)
        val shades = picked.map(::darken)
        return List(COUNT) { i ->
            val shade = shades[i % shades.size]
            if (i < shades.size) shade else lerp(shade, Color.Black, 0.45f)
        }
    }

    /** 色味を保ったまま、白い文字が読める明るさまで落とす。 */
    private fun darken(color: Color): Color {
        val luminance = color.luminance()
        if (luminance <= MAX_LUMINANCE) return color.copy(alpha = 1f)
        val linear = color.convert(ColorSpaces.LinearSrgb)
        val scale = MAX_LUMINANCE / luminance
        return Color(linear.red * scale, linear.green * scale, linear.blue * scale, 1f, ColorSpaces.LinearSrgb).convert(ColorSpaces.Srgb)
    }

    private fun Color.saturation(): Float = maxOf(red, green, blue) - minOf(red, green, blue)

    private fun distance(a: Color, b: Color): Float {
        val x = a.convert(ColorSpaces.Oklab)
        val y = b.convert(ColorSpaces.Oklab)
        // 明るさの違いは暗くすると消えるので、色味の違いを重く見る。
        val l = (x.red - y.red) * 0.5f
        val m = (x.green - y.green) * 2f
        val n = (x.blue - y.blue) * 2f
        return sqrt(l * l + m * m + n * n)
    }
}

/** グラデーションの上に置く部品の配色。面は半透明の白にして、背景の色を透かす。 */
private fun coverColorScheme(colors: List<Color>): ColorScheme {
    val base = colors.first()
    val tint = lerp(base, Color.White, 0.86f)
    val ink = lerp(base, Color.Black, 0.55f)
    fun veil(alpha: Float) = Color.White.copy(alpha = alpha)
    return darkColorScheme(
        primary = tint,
        onPrimary = ink,
        primaryContainer = veil(0.22f),
        onPrimaryContainer = Color.White,
        secondary = tint,
        onSecondary = ink,
        secondaryContainer = veil(0.18f),
        onSecondaryContainer = Color.White,
        background = base,
        onBackground = Color.White,
        surface = base,
        onSurface = Color.White,
        onSurfaceVariant = veil(0.84f),
        surfaceContainer = veil(0.10f),
        surfaceContainerHigh = veil(0.14f),
        surfaceContainerHighest = veil(0.18f),
        outline = veil(0.6f),
        outlineVariant = veil(0.35f),
    )
}

/**
 * カバーアートの色のグラデーションを背景に敷き、その上に合う配色で[content]を表示する。
 *
 * [colors]がnullなら、元の配色のまま何も敷かない。
 */
@Composable
fun CoverTheme(colors: List<Color>?, moving: Boolean, content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize()) {
        if (colors != null) CoverGradient(colors, moving)
        val scheme = remember(colors) { colors?.let(::coverColorScheme) } ?: MaterialTheme.colorScheme
        MaterialExpressiveTheme(colorScheme = scheme, content = content)
    }
}

/** 色の塊がゆっくり漂うグラデーション。[moving]がfalseの間はその場で止まり、フレームを更新しない。 */
@Composable
private fun CoverGradient(colors: List<Color>, moving: Boolean) {
    val shown = List(CoverColors.COUNT) {
        animateColorAsState(colors[it], tween(1_200, easing = LinearEasing), label = "cover")
    }
    var seconds by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(moving) {
        var last = 0L
        while (moving) withInfiniteAnimationFrameNanos { now ->
            // 画面が隠れていた間の分は飛ばし、戻ったときに色が跳ばないようにする。
            if (last != 0L) seconds += ((now - last) / 1e9f).coerceIn(0f, 0.05f)
            last = now
        }
    }
    Spacer(
        Modifier.fillMaxSize().drawBehind {
            drawRect(shown[0].value)
            val t = seconds * 2f * PI.toFloat()
            blob(shown[1].value, 0.85f + 0.20f * sin(t / 23f), 0.10f + 0.14f * cos(t / 19f), 0.60f)
            blob(shown[2].value, 0.08f + 0.18f * cos(t / 29f), 0.52f + 0.16f * sin(t / 17f), 0.46f)
            blob(shown[3].value, 0.80f + 0.22f * cos(t / 21f), 0.95f + 0.12f * sin(t / 27f), 0.52f)
        },
    )
}

private fun DrawScope.blob(color: Color, x: Float, y: Float, radius: Float) = drawRect(
    Brush.radialGradient(
        0f to color,
        0.3f to color.copy(alpha = 0.82f),
        0.6f to color.copy(alpha = 0.34f),
        0.85f to color.copy(alpha = 0.06f),
        1f to color.copy(alpha = 0f),
        center = Offset(size.width * x, size.height * y),
        radius = size.maxDimension * radius,
    ),
)
