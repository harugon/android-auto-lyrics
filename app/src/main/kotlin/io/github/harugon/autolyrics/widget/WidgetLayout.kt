package io.github.harugon.autolyrics.widget

/**
 * 枠の高さに収まる表示要素を決める。文字を欠けさせず、主役の行が読めることを優先する。
 *
 * 高さはすべてdp、文字サイズはsp。日本語フォントの行高を見込み、1行を文字サイズの1.5倍として計算する。
 */
internal data class WidgetLayout(
    val mainSp: Float,
    val mainLines: Int,
    /** 歌詞表示では曲名の見出し、曲情報だけの表示ではアーティスト名。 */
    val showSub: Boolean,
    val showNext: Boolean = false,
    val showPrevious: Boolean = false,
    val showMessage: Boolean = false,
) {
    companion object {
        const val ROOMY_HEIGHT = 90f
        const val HEADER_SP = 12f
        const val CONTEXT_SP = 14f
        const val ARTIST_SP = 14f
        const val MESSAGE_SP = 13f
        const val HEADER_GAP = 6f
        const val CONTEXT_GAP = 4f
        const val MESSAGE_GAP = 8f
        private const val LINE_HEIGHT = 1.5f

        fun verticalPadding(height: Float) = if (height >= ROOMY_HEIGHT) 12f else 4f

        fun lyrics(height: Float, textScale: Float, fontScale: Float, contextLines: Int): WidgetLayout {
            val budget = Budget(height, fontScale)
            val main = budget.main(height, textScale)
            val second = height >= ROOMY_HEIGHT && budget.take(main)
            val header = budget.take(HEADER_SP, HEADER_GAP)
            val next = contextLines > 0 && budget.take(CONTEXT_SP * textScale, CONTEXT_GAP)
            val previous = next && budget.take(CONTEXT_SP * textScale, CONTEXT_GAP)
            return WidgetLayout(main, if (second) 2 else 1, header, next, previous)
        }

        fun track(height: Float, fontScale: Float, hasMessage: Boolean): WidgetLayout {
            val budget = Budget(height, fontScale)
            val main = budget.main(height, 1f)
            val message = hasMessage && budget.take(MESSAGE_SP, MESSAGE_GAP)
            val artist = budget.take(ARTIST_SP)
            val second = budget.take(main)
            return WidgetLayout(main, if (second) 2 else 1, artist, showMessage = message)
        }
    }

    private class Budget(height: Float, private val fontScale: Float) {
        private var remaining = height - verticalPadding(height) * 2

        fun main(height: Float, textScale: Float): Float {
            val wanted = (if (height >= ROOMY_HEIGHT) 20f else 16f) * textScale
            val size = minOf(wanted, remaining / (LINE_HEIGHT * fontScale))
            remaining -= size * LINE_HEIGHT * fontScale
            return size
        }

        fun take(sp: Float, gap: Float = 0f): Boolean {
            val needed = sp * LINE_HEIGHT * fontScale + gap
            if (needed > remaining) return false
            remaining -= needed
            return true
        }
    }
}
