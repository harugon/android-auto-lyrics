package io.github.harugon.autolyrics.widget

import android.annotation.SuppressLint
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import android.text.TextUtils
import android.widget.RemoteViews
import androidx.compose.remote.core.RcProfiles
import androidx.compose.remote.core.RemoteContext
import androidx.compose.remote.core.operations.ConditionalOperations
import androidx.compose.remote.core.operations.utilities.AnimatedFloatExpression as Op
import androidx.compose.remote.creation.CreationDisplayInfo
import androidx.compose.remote.creation.RemoteComposeWriter
import androidx.compose.remote.creation.RemoteComposeWriterAndroid
import androidx.compose.remote.creation.modifiers.RecordingModifier
import androidx.compose.remote.creation.platform.AndroidxRcPlatformServices
import androidx.compose.remote.creation.profile.Profile
import io.github.harugon.autolyrics.core.lyrics.LyricFlow
import io.github.harugon.autolyrics.core.model.LyricLine
import io.github.harugon.autolyrics.core.model.LyricMotion
import io.github.harugon.autolyrics.core.model.LyricSweep
import io.github.harugon.autolyrics.core.model.SweepSegment
import java.time.Instant
import java.time.ZoneId
import kotlin.math.ceil
import kotlin.math.max

/** 描画に必要な、ウィジェットの大きさと色。長さはすべてpx。 */
data class DocumentStyle(
    val width: Int,
    val height: Int,
    val density: Float,
    val densityDpi: Int,
    val fontScale: Float,
    val textScale: Float,
    val contextLines: Int,
    val background: Int,
    val foreground: Int,
    val secondary: Int,
    /** まだ歌っていない単語と、現在行以外の濃さ。 */
    val dim: Float = LyricMotion.DIM_ALPHA,
)

/**
 * 歌詞の流れと単語の塗りを、RemoteComposeの描画プログラムとして書き出す。
 *
 * 位置の計算式に時計の変数を埋め込むため、再生と描画はホスト（ランチャー）側だけで進む。
 * アプリからフレームを送る必要はなく、更新が届くまでの遅れも同期に影響しない。
 *
 * 動きの式は[LyricMotion]と同じ。区間の期限[LyricFlow.untilMs]を過ぎると、歌詞は描かれなくなる。
 */
@SuppressLint("RestrictedApi")
class LyricsDocument private constructor(
    private val flow: LyricFlow,
    private val style: DocumentStyle,
    private val rc: RemoteComposeWriter,
) {
    private val padding = 16 * style.density
    private val vertical = WidgetLayout.verticalPadding(style.height / style.density) * style.density
    private val contentWidth = (style.width - padding * 2).toInt().coerceAtLeast(1)
    /** 現在行より下に見え得る行数。これより先の行は、近づくまで計算しない。 */
    private var rowsBefore = 1
    private val fontUnit = style.density * style.fontScale

    /** 位置は精度を保つため、区間の先頭からの秒で扱う。 */
    private val originMs = flow.positionMs
    private fun seconds(ms: Float): Float = (ms - originMs) / 1000f

    private class Row(val line: LyricLine, val layout: StaticLayout?, val textId: Int, val height: Float)

    private fun build(title: String, artist: String?, wallClockMs: Long) {
        rc.root {
            rc.canvas(RecordingModifier().fillMaxSize()) { draw(title, artist, wallClockMs) }
        }
    }

    private fun draw(title: String, artist: String?, wallClockMs: Long) {
        rc.save()
        // 実際の表示サイズが想定と違っても、全体を合わせて縮める。
        val fit = expr(
            rc.addComponentWidthValue(), style.width.toFloat(), Op.DIV,
            rc.addComponentHeightValue(), style.height.toFloat(), Op.DIV, Op.MIN,
        )
        rc.scale(fit, fit, 0f, 0f)
        rc.rcPaint.setColor(style.background).setStyle(Paint.Style.FILL.ordinal).commit()
        rc.drawRect(0f, 0f, style.width.toFloat() * 2, style.height.toFloat() * 2)

        val compact = style.height / style.density < WidgetLayout.ROOMY_HEIGHT
        val headerHeight = if (style.height / style.density >= HEADER_MIN_HEIGHT) header(title, artist) else 0f
        lyrics(vertical + headerHeight, style.height - vertical, compact, wallClockMs)
        rc.restore()
    }

    private fun header(title: String, artist: String?): Float {
        val size = WidgetLayout.HEADER_SP * fontUnit
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size }
        val text = TextUtils.ellipsize(
            listOfNotNull(title, artist).joinToString(" — "), paint, contentWidth.toFloat(), TextUtils.TruncateAt.END,
        ).toString()
        text(style.secondary, size, bold = false)
        rc.rcPaint.commit()
        rc.drawTextRun(rc.addText(text), 0, text.length, 0, text.length, padding, vertical - paint.fontMetrics.top, false)
        return paint.fontMetrics.run { bottom - top } + WidgetLayout.HEADER_GAP * style.density
    }

    private fun lyrics(top: Float, bottom: Float, compact: Boolean, wallClockMs: Long) {
        val area = bottom - top
        val wanted = (if (compact) 17f else 22f) * style.textScale * fontUnit
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textSize = minOf(wanted, area / 1.5f)
        }
        val metrics = paint.fontMetrics
        val rowHeight = metrics.bottom - metrics.top
        val gap = 8 * style.density
        rowsBefore = ceil(area / (rowHeight * 0.8f + gap)).toInt() + 1
        val rows = flow.lines.map { line ->
            if (line.isInterlude) {
                Row(line, null, 0, rowHeight * 0.8f)
            } else {
                val layout = StaticLayout.Builder.obtain(line.text, 0, line.text.length, paint, contentWidth)
                    .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                    .setTextDirection(TextDirectionHeuristics.LTR)
                    .setIncludePad(false)
                    .build()
                Row(line, layout, rc.addText(line.text), layout.height.toFloat())
            }
        }
        val tops = FloatArray(rows.size)
        for (i in 1 until rows.size) tops[i] = tops[i - 1] + rows[i - 1].height + gap

        // 余裕があれば前の行も見せる。狭ければ、入る行数を減らさない範囲で余白を取る。
        val anchor = top + if (area >= rowHeight * 4.2f) rowHeight + gap else ((area % rowHeight) / 2).coerceAtMost(rowHeight * 0.3f)
        val clock = clock(wallClockMs)

        val prepared = rows.indices.map { prepare(rows, tops, it, anchor, bottom, clock.position, paint) }

        rc.save()
        rc.clipRect(0f, top - 2 * style.density, style.width.toFloat(), bottom + if (compact) 0f else vertical)
        // 期限が切れるか、時計が想定の範囲を外れたら何も描かない。
        whenTrue(ConditionalOperations.TYPE_GT, clock.valid, 0f) {
            prepared.forEach { row ->
                whenTrue(ConditionalOperations.TYPE_GTE, clock.position, row.from) {
                    whenTrue(ConditionalOperations.TYPE_LT, clock.position, row.to) { row.draw() }
                }
            }
        }
        rc.restore()

        // 行が出入りする上下の端は、背景へ溶け込ませる。
        if (!compact) fade(bottom - rowHeight * 0.6f, bottom + vertical, visibleAtStart = true)
        val above = minOf(anchor - top, rowHeight * 0.7f)
        if (above > 0f) fade(top - 2 * style.density, top + above, visibleAtStart = false)
    }

    private fun fade(from: Float, to: Float, visibleAtStart: Boolean) {
        val clear = style.background and 0x00FFFFFF
        val colors = if (visibleAtStart) intArrayOf(clear, style.background) else intArrayOf(style.background, clear)
        rc.rcPaint.setColor(style.background).setLinearGradient(0f, from, 0f, to, colors, null, Shader.TileMode.CLAMP.ordinal).commit()
        rc.drawRect(0f, from, style.width.toFloat(), to)
        rc.rcPaint.setShader(0).commit()
    }

    private class Clock(val position: Float, val valid: Float)

    /** 現在の再生位置（秒）と、期限内かどうかを計算する式。 */
    private fun clock(wallClockMs: Long): Clock {
        if (flow.speed == 0f) return Clock(expr(0f, 0f, Op.ADD), expr(1f, 0f, Op.ADD))
        val now = Instant.ofEpochMilli(wallClockMs).atZone(ZoneId.systemDefault())
        val inHour = now.minute * 60 + now.second + now.nano / 1e9f
        // 毎時0分をまたいでも続くように、1時間で折り返す。時計のわずかな戻りは許容する。
        val elapsed = expr(
            RemoteContext.FLOAT_CONTINUOUS_SEC, inHour, Op.SUB, HOUR + SLACK, Op.ADD, HOUR, Op.MOD, SLACK, Op.SUB,
        )
        val position = expr(elapsed, flow.speed, Op.MUL)
        // 折り返しだけでは1時間後に再び有効になるため、日と時も確かめる。年末をまたぐと日は1に戻る。
        val year = now.toLocalDate().lengthOfYear().toFloat()
        val drift = expr(
            RemoteContext.FLOAT_DAY_OF_YEAR, now.dayOfYear.toFloat(), Op.SUB, year, Op.ADD, year, Op.MOD, 24f, Op.MUL,
            RemoteContext.FLOAT_TIME_IN_HR, now.hour.toFloat(), Op.SUB, Op.ADD, HOUR, Op.MUL,
            RemoteContext.FLOAT_CONTINUOUS_SEC, inHour, Op.SUB, Op.ADD,
        )
        val limit = (flow.untilMs - flow.positionMs) / 1000f / flow.speed
        return Clock(position, expr(limit, drift, Op.SUB, drift, SLACK, Op.ADD, Op.MIN))
    }

    /** 描く期間（区間の先頭からの秒）と、描く処理。 */
    private class Prepared(val from: Float, val to: Float, val draw: () -> Unit)

    /**
     * 1行分の位置や塗りの式を書き出し、描く処理を返す。
     *
     * プレーヤーは条件ブロックの中の式をまとめて先に評価する。ほかの式の結果を使う式を中に置くと1段ごとに
     * 1フレームずつ遅れるため、式はすべてブロックの外に書き、中では描くだけにする。
     */
    private fun prepare(
        rows: List<Row>, tops: FloatArray, index: Int, anchor: Float, bottom: Float, t: Float, paint: TextPaint,
    ): Prepared {
        val row = rows[index]
        val transitions = max(1, index - rowsBefore)..minOf(rows.lastIndex, index + NEAR_AFTER)
        // 画面に入り得る間だけ描く。
        val from = transitions.first.takeIf { it > 1 }?.let { startOf(rows[it - 1].line) } ?: -BIG
        val to = if (index + NEAR_AFTER + 1 <= rows.lastIndex) startOf(rows[index + NEAR_AFTER + 1].line) else BIG
        var y = anchor + tops[index] - tops[transitions.first - 1]
        for (i in transitions) {
            val delay = LyricMotion.staggerMs(index, i) / 1000f
            y = expr(y, *spring(t, startOf(rows[i].line) + delay), tops[i] - tops[i - 1], Op.MUL, Op.SUB)
        }
        y = follow(row, rows.getOrNull(index + 1), y, bottom - anchor, t)
        val on = if (index == 0 && flow.positionMs > row.line.timeMs) 1f else expr(*spring(t, startOf(row.line)))
        val off = rows.getOrNull(index + 1)?.let { expr(*spring(t, startOf(it.line))) } ?: 0f
        val focus = expr(on, off, Op.SUB, 0f, Op.MAX)
        val content = if (row.layout == null) interlude(row, focus, t) else text(row, row.layout, focus, t, paint)
        return Prepared(from, to) {
            rc.save()
            rc.translate(padding, y)
            content()
            rc.restore()
        }
    }

    /** 枠より背の高い行は、歌っている部分が見えるように折り返し1行ずつ送る。 */
    private fun follow(row: Row, next: Row?, y: Float, room: Float, t: Float): Float {
        val layout = row.layout ?: return y
        val fitting = (0 until layout.lineCount).count { layout.getLineBottom(it) <= room }.coerceAtLeast(1)
        if (fitting >= layout.lineCount) return y
        val end = row.line.endMs ?: next?.line?.timeMs ?: return y
        val sweep = sweep(row.line, layout)
        var shifted = y
        for (line in fitting until layout.lineCount) {
            // 次の折り返しが読めるよう、枠に2行以上入るなら1行早く送る。
            val trigger = if (fitting > 1) line - 1 else line
            val at = sweep[trigger].firstOrNull()?.startMs
                ?: (row.line.timeMs + (end - row.line.timeMs) * trigger / layout.lineCount.toFloat())
            val step = (layout.getLineTop(line) - layout.getLineTop(line - 1)).toFloat()
            shifted = expr(shifted, *spring(t, seconds(at - FOLLOW_LEAD_MS)), step, Op.MUL, Op.SUB)
        }
        return shifted
    }

    private fun sweep(line: LyricLine, layout: StaticLayout): List<List<SweepSegment>> =
        LyricSweep.segments(line, List(layout.lineCount, layout::getLineStart)) { row, offset ->
            if (offset >= layout.getLineVisibleEnd(row)) layout.getLineRight(row) else layout.getPrimaryHorizontal(offset)
        }

    private fun startOf(line: LyricLine): Float = seconds(line.timeMs - LyricMotion.LEAD_MS)

    private fun text(row: Row, layout: StaticLayout, focus: Float, t: Float, paint: TextPaint): () -> Unit {
        val scale = expr(focus, 1f - LyricMotion.INACTIVE_SCALE, Op.MUL, LyricMotion.INACTIVE_SCALE, Op.ADD)
        // 設定で前後の行を隠す場合は、現在行だけを見せる。
        val dim = if (style.contextLines == 0) expr(focus, style.dim, Op.MUL) else style.dim
        val feather = paint.textSize * FEATHER
        val edges = if (row.line.words.isEmpty()) null else {
            sweep(row.line, layout).map {
                val edge = edge(it, t, feather)
                expr(edge, feather, Op.SUB) to expr(edge, feather, Op.ADD)
            }
        }
        return {
            rc.scale(scale, scale, 0f, row.height / 2)
            text(style.foreground, paint.textSize, bold = true)
            rc.rcPaint.setAlpha(dim).commit()
            for (line in 0 until layout.lineCount) run(row, layout, line)

            // 薄い文字の上に、歌った部分だけを重ねる。
            whenTrue(ConditionalOperations.TYPE_GT, focus, 0.004f) {
                rc.rcPaint.setAlpha(focus).commit()
                for (line in 0 until layout.lineCount) {
                    edges?.get(line)?.let { (start, end) ->
                        rc.rcPaint.setLinearGradient(
                            start, 0f, end, 0f, intArrayOf(style.foreground, style.foreground and 0x00FFFFFF), null,
                            Shader.TileMode.CLAMP.ordinal,
                        ).commit()
                    }
                    run(row, layout, line)
                }
                rc.rcPaint.setShader(0).setAlpha(1f).commit()
            }
        }
    }

    private fun run(row: Row, layout: StaticLayout, line: Int) {
        val start = layout.getLineStart(line)
        val end = layout.getLineVisibleEnd(line)
        if (start < end) {
            rc.drawTextRun(row.textId, start, end, start, end, 0f, layout.getLineBaseline(line).toFloat(), false)
        }
    }

    /** 塗りの先端。区間ごとの進み具合に幅を掛けて足し合わせる。 */
    private fun edge(segments: List<SweepSegment>, t: Float, feather: Float): Float {
        val first = segments.firstOrNull() ?: return -feather
        var edge = first.left - feather
        var reached = edge
        segments.forEachIndexed { i, s ->
            // 単語の前の空白は、その単語と一緒に進める。最後は、ぼかしの分まで塗り切る。
            val right = if (i == segments.lastIndex) s.right + feather else s.right
            val start = seconds(s.startMs)
            val length = max(0.001f, (s.endMs - s.startMs) / 1000f)
            edge = expr(edge, t, start, Op.SUB, length, Op.DIV, 0f, Op.MAX, 1f, Op.MIN, right - reached, Op.MUL, Op.ADD)
            reached = right
        }
        return edge
    }

    private fun interlude(row: Row, focus: Float, t: Float): () -> Unit {
        val start = seconds(row.line.timeMs.toFloat())
        val length = max(0.1f, ((row.line.endMs ?: row.line.timeMs) - row.line.timeMs) / 1000f)
        val progress = expr(t, start, Op.SUB, length, Op.DIV, 0f, Op.MAX, 1f, Op.MIN, 3f, Op.MUL)
        val radius = expr(row.height * 0.16f, focus, Op.MUL)
        val alphas = List(3) { i ->
            expr(
                progress, i.toFloat(), Op.SUB, 0f, Op.MAX, 1f, Op.MIN, 1f - style.dim, Op.MUL,
                style.dim, Op.ADD, focus, Op.MUL,
            )
        }
        return {
            alphas.forEachIndexed { i, alpha ->
                rc.rcPaint.setColor(style.foreground).setAlpha(alpha).commit()
                rc.drawCircle(row.height * (0.2f + i * 0.5f), row.height / 2, radius)
            }
            rc.rcPaint.setAlpha(1f).commit()
        }
    }

    private fun text(color: Int, size: Float, bold: Boolean) {
        rc.rcPaint.setColor(color).setTextSize(size)
            .setTypeface(0, if (bold) 700 else 400, false)
    }

    /** [LyricMotion.spring]と同じ式。時刻は秒。ほかの式に埋め込めるように、演算の列を返す。 */
    private fun spring(t: Float, start: Float) = floatArrayOf(
        t, start, Op.SUB, 1000f / LyricMotion.SPRING_MS, Op.MUL, 0f, Op.MAX, // x
        Op.DUP, 1f, Op.ADD, Op.SWAP, -1f, Op.MUL, Op.EXP, Op.MUL, // (1 + x) * exp(-x)
        1f, Op.SWAP, Op.SUB,
    )

    private fun expr(vararg values: Float): Float = rc.floatExpression(*values)

    private fun whenTrue(type: Byte, a: Float, b: Float, content: () -> Unit) {
        rc.conditionalOperations(type, a, b)
        content()
        rc.endConditionalOperations()
    }

    companion object {
        private const val API_LEVEL = 7
        private const val HOUR = 3_600f
        private const val SLACK = 5f
        private const val BIG = 1e6f
        private const val FEATHER = 0.45f

        /** 折り返しを送るときは、直前の部分を歌い終える前に隠さないよう、先行を短くする。 */
        private const val FOLLOW_LEAD_MS = 120f

        /** 歌い終わった行が画面から出るまでに起こる、行の切り替えの回数。 */
        private const val NEAR_AFTER = 2
        private const val HEADER_MIN_HEIGHT = 110f

        /** Android 17のプレーヤーで使える、ウィジェット用の標準機能だけを使う。 */
        private val profile = Profile(API_LEVEL, RcProfiles.PROFILE_WIDGETS, AndroidxRcPlatformServices()) { info, profile, _ ->
            RemoteComposeWriterAndroid(info, null, profile)
        }

        /** ホストが、この形式の描画プログラムを受け付けるか。 */
        val supported: Boolean
            get() = RemoteViews.DrawInstructions.getSupportedVersion() >= API_LEVEL

        fun create(flow: LyricFlow, title: String, artist: String?, style: DocumentStyle, wallClockMs: Long): ByteArray {
            val writer = RemoteComposeWriterAndroid(
                CreationDisplayInfo(style.width, style.height, style.densityDpi), title, profile,
            )
            LyricsDocument(flow, style, writer).build(title, artist, wallClockMs)
            return writer.buffer().copyOf(writer.bufferSize())
        }

        fun remoteViews(document: ByteArray): RemoteViews =
            RemoteViews(RemoteViews.DrawInstructions.Builder(listOf(document)).build())
    }
}
