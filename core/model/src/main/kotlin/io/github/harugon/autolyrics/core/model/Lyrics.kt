package io.github.harugon.autolyrics.core.model

data class LyricLine(val timeMs: Long, val text: String)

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
) {
    val hasSynced: Boolean get() = !syncedLyrics.isNullOrBlank()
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
