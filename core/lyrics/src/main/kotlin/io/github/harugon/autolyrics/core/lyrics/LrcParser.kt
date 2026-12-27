package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.LyricLine
import io.github.harugon.autolyrics.core.model.LyricsTimeline

/**
 * LRCの行同期を解析する。
 *
 * - 1行に複数の時刻があれば、それぞれの時刻に同じ歌詞を置く。
 * - 同じ時刻の行（原文と訳など）は改行でつないで1行にまとめる。
 * - 時刻のない行は同期できないため捨てる。時刻を推測して割り当てることはしない。
 * - 歌詞が空の時刻行は、間奏の開始として残す。
 * - offsetタグは一般的な解釈に従い、正の値で歌詞を早める。
 */
object LrcParser {
    private val timeTag = Regex("""\[(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?]""")
    private val offsetTag = Regex("""^\[offset:\s*([+-]?\d{1,7})\s*]$""", RegexOption.IGNORE_CASE)
    private val wordTag = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")

    fun parse(lrc: String): LyricsTimeline {
        var offsetMs = 0L
        val entries = mutableListOf<LyricLine>()
        for (rawLine in lrc.removePrefix("\uFEFF").lineSequence()) {
            val line = rawLine.trim()
            offsetTag.find(line)?.let { offsetMs = it.groupValues[1].toLong() }

            var cursor = 0
            val times = mutableListOf<Long>()
            while (true) {
                val match = timeTag.matchAt(line, cursor) ?: break
                toMillis(match)?.let(times::add)
                cursor = match.range.last + 1
                while (cursor < line.length && line[cursor].isWhitespace()) cursor++
            }
            if (times.isEmpty()) continue
            val text = line.substring(cursor).replace(wordTag, "").trim()
            times.mapTo(entries) { LyricLine(it, text) }
        }
        val lines = entries
            .groupBy { (it.timeMs - offsetMs).coerceAtLeast(0) }
            .map { (time, same) ->
                LyricLine(time, same.map { it.text }.filter { it.isNotEmpty() }.distinct().joinToString("\n"))
            }
        return LyricsTimeline(lines)
    }

    private fun toMillis(match: MatchResult): Long? {
        val (minutes, seconds, fraction) = match.destructured
        if (seconds.toInt() >= 60) return null
        // "5"は500ms、"05"は50ms、"005"は5ms。
        val millis = fraction.padEnd(3, '0').toLong()
        return minutes.toLong() * 60_000 + seconds.toLong() * 1_000 + millis
    }
}
