package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.LyricLine
import io.github.harugon.autolyrics.core.model.LyricsRecord
import io.github.harugon.autolyrics.core.model.LyricsTimeline

object LyricsTimelines {
    /** これより短い空白は間奏とみなさず、直前の行を表示し続ける。 */
    const val INTERLUDE_MS = 4_000L

    /** 単語タイミングがあればそれを使い、なければ行単位のLRCを使う。同期できる行がなければnull。 */
    fun of(record: LyricsRecord): LyricsTimeline? {
        val lines = record.wordLyrics?.let(LyricsfileParser::parse)
            ?: record.syncedLyrics?.let { LrcParser.parse(it).lines }
            ?: return null
        return normalize(lines).takeIf { it.isNotEmpty() }?.let(::LyricsTimeline)
    }

    /**
     * 空行と行の終了時刻を、間奏の行にそろえる。
     *
     * LRCの空行は歌詞の終わりを示すだけのことが多い。短い空白は取り除き、長い空白だけを間奏として残す。
     */
    fun normalize(lines: List<LyricLine>): List<LyricLine> {
        val result = mutableListOf<LyricLine>()
        val sung = lines.filterNot { it.isInterlude }
        for ((i, line) in sung.withIndex()) {
            val next = sung.getOrNull(i + 1)?.timeMs
            val blank = lines.firstOrNull { it.isInterlude && it.timeMs > line.timeMs && (next == null || it.timeMs < next) }
            val end = (line.endMs ?: blank?.timeMs)?.let { if (next == null) it else minOf(it, next) }
            result += line.copy(endMs = end)
            if (end != null && next != null && next - end >= INTERLUDE_MS) {
                result += LyricLine(end, "", next)
            }
        }
        return result
    }
}
