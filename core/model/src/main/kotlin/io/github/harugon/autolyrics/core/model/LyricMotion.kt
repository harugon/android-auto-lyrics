package io.github.harugon.autolyrics.core.model

import kotlin.math.exp

/**
 * 「流れる歌詞」の動きの定義。スマートフォンの画面とウィジェットで同じ式を使う。
 *
 * 動きはすべて再生位置だけの関数で表す。そのため、一時停止で止まり、シークすればその位置の姿になり、
 * 端末とウィジェットのホストが別々に計算しても同じ結果になる。
 */
object LyricMotion {
    /** 行の開始より少し早く動き始め、歌い出しには読める位置へ来ているようにする。 */
    const val LEAD_MS = 260f

    /** ばねの時定数。約3.9倍の330msで90%まで動く。 */
    const val SPRING_MS = 85f

    /** 下の行ほど遅れて動き出し、波のように続いて流れる。 */
    const val STAGGER_MS = 38f
    const val MAX_STAGGER = 5

    const val INACTIVE_SCALE = 0.93f

    /** まだ歌っていない単語と、現在行以外の濃さ。 */
    const val DIM_ALPHA = 0.36f

    /** 臨界減衰ばねの応答。0から始まり、行き過ぎずに1へ近づく。 */
    fun spring(elapsedMs: Float): Float {
        if (elapsedMs <= 0f) return 0f
        val x = elapsedMs / SPRING_MS
        return 1f - exp(-x) * (1f + x)
    }

    fun staggerMs(line: Int, transition: Int): Float =
        (line - transition).coerceIn(0, MAX_STAGGER) * STAGGER_MS

    /** 行[transition]への切り替えが、行[line]でどこまで進んだか。 */
    fun progress(positionMs: Float, transitionTimeMs: Float, line: Int, transition: Int): Float =
        spring(positionMs - transitionTimeMs + LEAD_MS - staggerMs(line, transition))

    /** 行[line]の縦位置。基準位置からの距離で、[tops]は各行の上端。 */
    fun offset(lines: List<LyricLine>, tops: FloatArray, positionMs: Float, line: Int): Float {
        var scroll = tops.firstOrNull() ?: 0f
        for (i in 1 until lines.size) {
            val elapsed = positionMs - lines[i].timeMs + LEAD_MS
            if (elapsed <= 0f) break
            scroll += (tops[i] - tops[i - 1]) * progress(positionMs, lines[i].timeMs.toFloat(), line, i)
        }
        return tops[line] - scroll
    }

    /** 行[line]がどれだけ「現在行」か。0から1。 */
    fun emphasis(lines: List<LyricLine>, positionMs: Float, line: Int): Float {
        val on = spring(positionMs - lines[line].timeMs + LEAD_MS)
        val off = lines.getOrNull(line + 1)?.let { spring(positionMs - it.timeMs + LEAD_MS) } ?: 0f
        return (on - off).coerceIn(0f, 1f)
    }
}

/** 折り返した1行分の中で、1単語が占める範囲と時間。 */
data class SweepSegment(val left: Float, val right: Float, val startMs: Float, val endMs: Float)

object LyricSweep {
    /**
     * 単語を画面上の行ごとの区間に分ける。折り返しをまたぐ単語は、幅に応じて時間を分ける。
     *
     * @param rowStarts 各行の先頭の文字位置。
     * @param xOf 行と文字位置から横位置を求める。
     * @return 行ごとの区間。左から右、時刻順に並ぶ。
     */
    fun segments(line: LyricLine, rowStarts: List<Int>, xOf: (row: Int, offset: Int) -> Float): List<List<SweepSegment>> {
        val rows = List(rowStarts.size) { mutableListOf<SweepSegment>() }
        for (word in line.words) {
            val parts = rowStarts.indices.mapNotNull { row ->
                val from = maxOf(word.start, rowStarts[row])
                val to = minOf(word.end, rowStarts.getOrElse(row + 1) { line.text.length })
                if (from < to) Triple(row, xOf(row, from), xOf(row, to)) else null
            }
            val total = parts.sumOf { (it.third - it.second).toDouble() }.toFloat()
            if (total <= 0f) continue
            var at = word.startMs.toFloat()
            for ((row, left, right) in parts) {
                val end = at + (word.endMs - word.startMs) * (right - left) / total
                rows[row] += SweepSegment(left, right, at, end)
                at = end
            }
        }
        return rows
    }

    /** 塗りの先端の横位置。単語の間では次の単語が始まるまで止まる。 */
    fun edge(segments: List<SweepSegment>, positionMs: Float): Float {
        var edge = segments.firstOrNull()?.left ?: return 0f
        for (s in segments) {
            if (positionMs < s.startMs) break
            edge = s.left + (s.right - s.left) * ((positionMs - s.startMs) / (s.endMs - s.startMs)).coerceIn(0f, 1f)
        }
        return edge
    }
}
