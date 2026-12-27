package io.github.harugon.autolyrics.core.model

/** 行の中の1単語。[start]から[end]は、行の文字列での範囲（endは含まない）。 */
data class LyricWord(val startMs: Long, val endMs: Long, val start: Int, val end: Int)

/**
 * 歌詞の1行。[text]が空の行は間奏を表す。
 *
 * [words]には、データに実際の単語タイミングがある場合だけ値を入れる。
 */
data class LyricLine(
    val timeMs: Long,
    val text: String,
    val endMs: Long? = null,
    val words: List<LyricWord> = emptyList(),
) {
    val isInterlude: Boolean get() = text.isEmpty()
}

/** LRCLIBの1レコード。検索候補としても、確定した歌詞としても使う。 */
data class LyricsRecord(
    val lrclibId: Long,
    val title: String,
    val artist: String,
    val album: String?,
    val durationMs: Long?,
    val instrumental: Boolean,
    val syncedLyrics: String?,
    val plainLyrics: String?,
    /** 単語タイミングを含むLyricsfile（YAML）。含まない場合はnull。 */
    val wordLyrics: String? = null,
) {
    val hasWords: Boolean get() = !wordLyrics.isNullOrBlank()
    val hasSynced: Boolean get() = !syncedLyrics.isNullOrBlank() || hasWords
    val hasPlain: Boolean get() = !plainLyrics.isNullOrBlank()
}

/** 時刻昇順の同期歌詞。 */
class LyricsTimeline(lines: List<LyricLine>) {
    val lines: List<LyricLine> = lines.sortedBy { it.timeMs }

    /** [positionMs]以下で最大の時刻を持つ行。最初の行より前なら-1。 */
    fun indexAt(positionMs: Long): Int {
        var low = 0
        var high = lines.size
        while (low < high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timeMs <= positionMs) low = mid + 1 else high = mid
        }
        return low - 1
    }

    override fun equals(other: Any?) = other is LyricsTimeline && other.lines == lines
    override fun hashCode() = lines.hashCode()
}
