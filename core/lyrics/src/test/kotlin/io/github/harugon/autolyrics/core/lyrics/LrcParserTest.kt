package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.LyricLine
import org.junit.Assert.assertEquals
import org.junit.Test

class LrcParserTest {
    private fun parse(text: String) = LrcParser.parse(text).lines

    @Test
    fun `仕様書の例を解析する`() {
        assertEquals(
            listOf(
                LyricLine(10_000, "青い風が窓を通る"),
                LyricLine(14_500, "遠くの灯りを数えて"),
                LyricLine(19_250, "今日の空に名前をつける"),
            ),
            parse("[00:10.000]青い風が窓を通る\n[00:14.500]遠くの灯りを数えて\n[00:19.250]今日の空に名前をつける"),
        )
    }

    @Test
    fun `小数部の桁数を区別する`() {
        assertEquals(
            listOf(1_000L, 2_500L, 3_050L, 4_005L, 5_250L, 6_000_000L),
            parse("[00:01]a\n[00:02.5]b\n[00:03.05]c\n[00:04.005]d\n[00:05:25]e\n[100:00.00]f").map { it.timeMs },
        )
    }

    @Test
    fun `複数の時刻を展開して昇順にする`() {
        assertEquals(
            listOf(LyricLine(5_000, "Chorus"), LyricLine(10_000, "Verse"), LyricLine(20_000, "Chorus")),
            parse("[00:20.00][00:05.00] Chorus\r\n[00:10.00] Verse"),
        )
    }

    @Test
    fun `同じ時刻の行はまとめ、空行は間奏として残す`() {
        assertEquals(
            listOf(LyricLine(1_000, "Hello\nこんにちは"), LyricLine(2_000, "")),
            parse("[00:01.00]Hello\n[00:01.00]こんにちは\n[00:01.00]Hello\n[00:02.00]"),
        )
    }

    @Test
    fun `メタデータと不正行を無視する`() {
        assertEquals(
            listOf(LyricLine(1_000, "ok [live]")),
            parse("\uFEFF[ti:Demo]\n[ar:Artist]\n時刻なし\n[00:99.00]bad\n[xx:yy]bad\n[00:01.00]ok [live]\n\n[00:"),
        )
        assertEquals(emptyList<LyricLine>(), parse(""))
    }

    @Test
    fun `offsetは正の値で早め、負の時刻は0に丸める`() {
        assertEquals(listOf(0L, 9_500L), parse("[offset:+500]\n[00:00.20]a\n[00:10.00]b").map { it.timeMs })
        assertEquals(listOf(10_500L), parse("[00:10.00]b\n[offset:-500]").map { it.timeMs })
    }

    @Test
    fun `単語タグは表示から除く`() {
        assertEquals(listOf(LyricLine(1_000, "Hello world")), parse("[00:01.00]<00:01.00>Hello <00:01.50>world"))
    }
}
