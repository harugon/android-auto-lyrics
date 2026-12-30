package com.harugon.autolyrics.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.ResolvedTextDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.harugon.autolyrics.core.lyrics.LyricsSession
import com.harugon.autolyrics.core.model.LyricLine
import com.harugon.autolyrics.core.model.LyricMotion
import com.harugon.autolyrics.core.model.LyricSweep
import com.harugon.autolyrics.core.model.LyricsTimeline
import com.harugon.autolyrics.core.model.PlayState
import com.harugon.autolyrics.core.model.PlaybackClock
import com.harugon.autolyrics.core.model.PlaybackSource
import com.harugon.autolyrics.core.model.SmoothClock
import com.harugon.autolyrics.core.model.SweepSegment
import com.harugon.autolyrics.core.storage.AppSettings
import com.harugon.autolyrics.core.storage.ThemeMode
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin

/** 現在行を置く高さ（表示領域に対する割合）。 */
private const val ANCHOR = 0.28f
private const val SEEK_DECAY_MS = 110f

/** 画面に出す分だけ配置する、現在行の前後の行数。 */
private const val ROWS_BEFORE = 6
private const val ROWS_AFTER = 14

/** 文字の配置結果。再生中は変わらないので、曲・幅・文字サイズが変わったときだけ計算する。 */
private class Row(val line: LyricLine, val layout: TextLayoutResult?, val height: Float) {
    private val leftToRight = layout == null ||
        line.text.indices.none { layout.getBidiRunDirection(it) == ResolvedTextDirection.Rtl }

    /** 単語タイミングがある行の、折り返しごとの塗りの区間。右から左の文字を含む行は行単位で強調する。 */
    val sweep: List<List<SweepSegment>> = if (layout == null || line.words.isEmpty() || !leftToRight) {
        emptyList()
    } else {
        LyricSweep.segments(line, List(layout.lineCount, layout::getLineStart)) { row, offset ->
            if (offset >= layout.getLineEnd(row, visibleEnd = true)) layout.getLineRight(row)
            else layout.getHorizontalPosition(offset, usePrimaryDirection = true)
        }
    }
}

private class Rows(val rows: List<Row>, gap: Float) {
    val lines = rows.map { it.line }
    val tallest = rows.maxOfOrNull { it.height } ?: 0f
    val tops = FloatArray(rows.size).also { tops ->
        for (i in 1 until rows.size) tops[i] = tops[i - 1] + rows[i - 1].height + gap
    }
}

private fun measure(measurer: TextMeasurer, timeline: LyricsTimeline, style: TextStyle, width: Int, gap: Float): Rows {
    // 拡大率は1が上限なので、現在行になっても幅からはみ出さない。
    val constraints = Constraints(maxWidth = width)
    val blank = measurer.measure("♪", style).size.height * 0.8f
    return Rows(
        timeline.lines.map { line ->
            if (line.isInterlude) Row(line, null, blank)
            else measurer.measure(line.text, style, constraints = constraints).let { Row(line, it, it.size.height.toFloat()) }
        },
        gap,
    )
}

/**
 * 再生位置に合わせて流れる歌詞。
 *
 * 位置の更新は描画の段階でだけ読むため、毎フレームの再コンポーズは起こらない。
 */
@Composable
fun FlowingLyrics(
    session: LyricsSession,
    timeline: LyricsTimeline,
    settings: AppSettings,
    elapsedMs: () -> Long,
    modifier: Modifier = Modifier,
) {
    val measurer = rememberTextMeasurer(cacheSize = 0)
    val size = 30f * settings.textScale
    val style = LocalTextStyle.current.merge(
        TextStyle(fontSize = size.sp, lineHeight = (size * 1.3f).sp, fontWeight = FontWeight.Bold),
    )
    val color = MaterialTheme.colorScheme.onSurface
    val animated = settings.animationEnabled
    val contrast = settings.theme == ThemeMode.HIGH_CONTRAST
    val density = LocalDensity.current

    BoxWithConstraints(modifier.clipToBounds()) {
        val width = constraints.maxWidth
        val viewport = constraints.maxHeight.toFloat()
        val rows = remember(measurer, timeline, style, width, density) {
            measure(measurer, timeline, style, width, with(density) { 20.dp.toPx() })
        }
        // 狭い画面で折り返しの多い行が下にはみ出すときは、入るところまで上げる。
        val anchor = (viewport * ANCHOR).coerceAtMost((viewport - rows.tallest).coerceAtLeast(0f))
        val player = remember(rows) { FlowState(rows) }
        val current by rememberUpdatedState(session)
        val lifecycle = LocalLifecycleOwner.current.lifecycle
        val playing = (session.source as? PlaybackSource.Active)?.snapshot?.state == PlayState.PLAYING

        // 初回の描画から正しい位置に出す。
        remember(player) { rawPosition(current, elapsedMs())?.let { player.frame(it, 0L, 0f, animated, viewport) } }
        LaunchedEffect(player, session, playing, animated, viewport) {
            lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                do {
                    val moving = withFrameNanos { nanos ->
                        val raw = rawPosition(current, elapsedMs())
                        val speed = (current.source as? PlaybackSource.Active)?.snapshot?.speed ?: 1f
                        raw != null && player.frame(raw, nanos, if (playing) speed else 0f, animated, viewport)
                    }
                } while (playing || moving)
            }
        }

        val index by remember(player) { derivedStateOf { timeline.indexAt(player.position.toLong()) } }
        val visible = (index - ROWS_BEFORE).coerceAtLeast(0)..(index + ROWS_AFTER).coerceAtMost(rows.rows.lastIndex)
        for (i in visible) key(i) {
            LyricRow(
                rows, i, player, color, anchor, animated,
                contextLines = settings.contextLines,
                blur = animated && !contrast,
                dim = if (contrast) 0.62f else LyricMotion.DIM_ALPHA,
                hidden = abs(i - index) > settings.contextLines,
            )
        }
    }
}

private fun rawPosition(session: LyricsSession, now: Long): Float? {
    val snapshot = (session.source as? PlaybackSource.Active)?.snapshot ?: return null
    return PlaybackClock.estimate(snapshot, now)?.let { (it + session.offsetMs).toFloat() }
}

private class FlowState(private val rows: Rows) {
    var position by mutableFloatStateOf(0f)
        private set

    /** シーク直後に残る縦方向のずれ。短時間で0になり、離れた位置へも滑らかに着地する。 */
    var residual by mutableFloatStateOf(0f)
        private set
    private val clock = SmoothClock()
    private var lastNanos = 0L

    /** @return まだ動いていればtrue。 */
    fun frame(raw: Float, nanos: Long, speed: Float, animated: Boolean, viewport: Float): Boolean {
        val before = position
        val started = !clock.positionMs.isNaN()
        val jumped = clock.advance(raw, nanos, speed)
        position = clock.positionMs
        val dt = ((nanos - lastNanos) / 1e6f).coerceIn(0f, 100f)
        lastNanos = nanos
        residual = when {
            !animated -> 0f
            jumped && started -> (residual + scroll(position) - scroll(before)).coerceIn(-viewport / 2, viewport / 2)
            abs(residual) < 0.5f -> 0f
            else -> residual * exp(-dt / SEEK_DECAY_MS)
        }
        return residual != 0f || !clock.settled(raw)
    }

    private fun scroll(at: Float): Float =
        rows.tops.indices.lastOrNull { rows.lines[it].timeMs <= at }?.let { rows.tops[it] } ?: 0f
}

@Composable
private fun LyricRow(
    rows: Rows,
    index: Int,
    player: FlowState,
    color: Color,
    anchor: Float,
    animated: Boolean,
    contextLines: Int,
    blur: Boolean,
    dim: Float,
    hidden: Boolean,
) {
    val row = rows.rows[index]
    val density = LocalDensity.current
    fun emphasis(): Float = when {
        animated -> LyricMotion.emphasis(rows.lines, player.position, index)
        else -> {
            val t = player.position
            val next = rows.lines.getOrNull(index + 1)
            if (t >= row.line.timeMs && (next == null || t < next.timeMs)) 1f else 0f
        }
    }
    Box(
        Modifier
            .fillMaxWidth()
            .height(with(density) { row.height.toDp() })
            .graphicsLayer {
                val t = player.position
                val focus = emphasis()
                val y = if (animated) {
                    LyricMotion.offset(rows.lines, rows.tops, t, index)
                } else {
                    rows.tops[index] - (rows.tops.indices.lastOrNull { rows.lines[it].timeMs <= t }?.let { rows.tops[it] } ?: 0f)
                }
                translationY = anchor + y + player.residual
                val scale = LyricMotion.INACTIVE_SCALE + (1f - LyricMotion.INACTIVE_SCALE) * focus
                scaleX = scale
                scaleY = scale
                transformOrigin = TransformOrigin(0f, 0.5f)

                // 現在行から離れるほど薄く、ぼかす。
                val distance = distance(rows, t, index) * (1f - focus)
                alpha = (1f - (distance - contextLines)).coerceIn(0f, 1f)
                val radius = if (blur) (distance - 0.6f).coerceIn(0f, 4f) * 1.1f.dp.toPx() else 0f
                renderEffect = if (radius > 0.5f) BlurEffect(radius, radius, TileMode.Decal) else null
                clip = false
            }
            .clearAndSetSemantics {
                if (!hidden && row.layout != null) text = AnnotatedString(row.line.text)
            }
            .drawBehind {
                val focus = emphasis()
                val layout = row.layout
                when {
                    layout == null -> interlude(row.line, player.position, color, focus)
                    row.sweep.isEmpty() || !animated ->
                        drawText(layout, color, alpha = dim + (1f - dim) * focus)
                    else -> sweep(row, layout, player.position, color, dim, focus)
                }
            },
    )
}

/** 現在位置から何行離れているか。行の切り替え中は小数になる。 */
private fun distance(rows: Rows, t: Float, index: Int): Float {
    var at = 0f
    for (i in 1 until rows.lines.size) {
        val step = LyricMotion.spring(t - rows.lines[i].timeMs + LyricMotion.LEAD_MS)
        if (step == 0f) break
        at += step
    }
    return abs(index - at)
}

/** 歌った部分を左から塗る。先端はぼかし、歌っている単語はわずかに浮き上がらせる。 */
private fun DrawScope.sweep(row: Row, layout: TextLayoutResult, t: Float, color: Color, dim: Float, focus: Float) {
    val feather = layout.layoutInput.style.fontSize.toPx() * 0.45f
    val bright = color.copy(alpha = dim + (1f - dim) * focus)
    val dark = color.copy(alpha = dim)
    val lift = 2.dp.toPx()
    row.sweep.forEachIndexed { rowIndex, segments ->
        val top = layout.getLineTop(rowIndex)
        val bottom = layout.getLineBottom(rowIndex)
        val finished = segments.lastOrNull()?.let { t >= it.endMs + FEATHER_OUT_MS } ?: true
        val edge = when {
            finished -> Float.MAX_VALUE / 4
            t < (segments.firstOrNull()?.startMs ?: 0f) -> -feather
            else -> LyricSweep.edge(segments, t) + feather * ((t - segments.last().endMs) / FEATHER_OUT_MS).coerceIn(0f, 1f)
        }
        val brush = if (finished) {
            Brush.horizontalGradient(listOf(bright, bright))
        } else {
            Brush.horizontalGradient(listOf(bright, dark), startX = edge - feather, endX = edge + feather)
        }
        // 単語の間で文字が切れないよう、前後の単語との中間で区切って描く。
        segments.forEachIndexed { i, s ->
            val left = if (i == 0) -feather else (segments[i - 1].right + s.left) / 2
            val right = segments.getOrNull(i + 1)?.let { (s.right + it.left) / 2 } ?: (size.width + feather)
            val rise = LyricMotion.spring((t - s.startMs) * RISE_RATE) * focus
            translate(top = -lift * rise) {
                clipRect(left, top - lift, right, bottom + lift) { drawText(layout, brush, Offset.Zero) }
            }
        }
    }
}

private const val FEATHER_OUT_MS = 160f
private const val RISE_RATE = 0.7f

/** 間奏の進み具合を示す3つの点。間奏の間だけ現れ、ゆっくり脈打つ。 */
private fun DrawScope.interlude(line: LyricLine, t: Float, color: Color, focus: Float) {
    if (focus <= 0.01f) return
    val length = ((line.endMs ?: line.timeMs) - line.timeMs).coerceAtLeast(1).toFloat()
    val progress = ((t - line.timeMs) / length).coerceIn(0f, 1f) * 3f
    val pulse = 1f + 0.08f * sin(t / 1_000f * PI.toFloat())
    val radius = size.height * 0.16f * pulse * focus
    repeat(3) { i ->
        val filled = LyricMotion.DIM_ALPHA + (1f - LyricMotion.DIM_ALPHA) * (progress - i).coerceIn(0f, 1f)
        drawCircle(color, radius, Offset(size.height * (0.2f + i * 0.5f), size.height / 2), alpha = filled * focus)
    }
}
