package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.LyricLine
import io.github.harugon.autolyrics.core.model.LyricWord
import org.snakeyaml.engine.v2.api.Load
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.exceptions.YamlEngineException

/**
 * LRCLIBのLyricsfile（YAML）から単語タイミング付きの行を読む。
 *
 * 単語の表記には後ろの空白が含まれるため、つなげた文字列をその行の歌詞として使う。
 */
object LyricsfileParser {
    /** 解析できない、または単語タイミングが1つもない場合はnull。 */
    fun parse(yaml: String): List<LyricLine>? {
        val settings = LoadSettings.builder().setMaxAliasesForCollections(10).setCodePointLimit(2_000_000).build()
        val root = try {
            Load(settings).loadFromString(yaml) as? Map<*, *>
        } catch (_: YamlEngineException) {
            null
        }
        val lines = (root?.get("lines") as? List<*>)?.mapNotNull { (it as? Map<*, *>)?.let(::line) } ?: return null
        return lines.sortedBy { it.timeMs }.takeIf { all -> all.any { it.words.isNotEmpty() } }
    }

    private fun line(node: Map<*, *>): LyricLine? {
        val start = millis(node["start_ms"]) ?: return null
        val end = millis(node["end_ms"])?.takeIf { it > start }
        val plain = node["text"]?.toString()?.trim().orEmpty()

        val text = StringBuilder()
        val starts = mutableListOf<LyricWord>()
        for (item in (node["words"] as? List<*>).orEmpty()) {
            val word = item as? Map<*, *> ?: continue
            val body = word["text"]?.toString() ?: continue
            // 時刻のない単語が混じる行は、行単位の同期として扱う。
            val at = millis(word["start_ms"]) ?: return LyricLine(start, plain, end)
            val visible = body.trimEnd()
            val from = text.length + (visible.length - visible.trimStart().length)
            if (visible.isNotBlank()) {
                starts += LyricWord(at, millis(word["end_ms"]) ?: 0, from, text.length + visible.length)
            }
            text.append(body)
        }
        if (starts.isEmpty()) return LyricLine(start, plain, end)

        var previous = start
        val ordered = starts.map { word ->
            // 時刻が前後している場合は、前の単語より早く始まらないようにそろえる。
            word.copy(startMs = maxOf(word.startMs, previous)).also { previous = it.startMs }
        }
        val words = ordered.mapIndexed { i, word ->
            val next = ordered.getOrNull(i + 1)?.startMs ?: end ?: (word.startMs + LAST_WORD_MS)
            val limit = if (word.endMs > word.startMs) minOf(word.endMs, next) else next
            word.copy(endMs = maxOf(limit, word.startMs + 1))
        }
        return LyricLine(start, text.toString().trimEnd(), end, words)
    }

    private fun millis(value: Any?): Long? = (value as? Number)?.toLong()?.takeIf { it >= 0 }

    /** 行の終わりが分からない場合に、最後の単語へ割り当てる長さ。 */
    private const val LAST_WORD_MS = 600L
}
