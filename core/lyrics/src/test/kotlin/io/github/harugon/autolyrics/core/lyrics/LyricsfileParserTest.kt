package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.LyricLine
import io.github.harugon.autolyrics.core.model.LyricWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LyricsfileParserTest {
    private val yaml = """
        version: '1.0'
        metadata:
          title: Demo
        lines:
        - text: Paper boats go
          start_ms: 1000
          end_ms: 3000
          words:
          - text: 'Paper '
            start_ms: 1100
          - text: 'boats '
            start_ms: 1600
          - text: go
            start_ms: 2200
        - text: 青い風
          start_ms: 9000
          end_ms: 10000
          words:
          - text: 青い
            start_ms: 9000
            end_ms: 9300
          - text: 風
            start_ms: 9500
        - text: 行だけ
          start_ms: 10500
        plain: x
    """.trimIndent()

    @Test
    fun `単語の範囲と終了時刻を求める`() {
        val lines = LyricsfileParser.parse(yaml)!!
        assertEquals("Paper boats go", lines[0].text)
        assertEquals(
            listOf(LyricWord(1100, 1600, 0, 5), LyricWord(1600, 2200, 6, 11), LyricWord(2200, 3000, 12, 14)),
            lines[0].words,
        )
        assertEquals(listOf(LyricWord(9000, 9300, 0, 2), LyricWord(9500, 10000, 2, 3)), lines[1].words)
        assertEquals(LyricLine(10_500, "行だけ"), lines[2])
    }

    @Test
    fun `壊れたデータや単語のないデータは使わない`() {
        assertNull(LyricsfileParser.parse("lines: ["))
        assertNull(LyricsfileParser.parse("just text"))
        assertNull(LyricsfileParser.parse("lines:\n- text: a\n  start_ms: 1\n"))
        // 時刻の逆行と欠落
        val odd = LyricsfileParser.parse(
            "lines:\n- text: a b\n  start_ms: 100\n  words:\n  - {text: 'a ', start_ms: 500}\n  - {text: b, start_ms: 300}\n" +
                "- text: c d\n  start_ms: 900\n  words:\n  - {text: 'c ', start_ms: 900}\n  - {text: d}\n",
        )!!
        assertEquals(listOf(500L to 501L, 500L to 1100L), odd[0].words.map { it.startMs to it.endMs })
        assertEquals(LyricLine(900, "c d"), odd[1])
    }

    @Test
    fun `長い空白だけを間奏として残す`() {
        val lines = LyricsTimelines.normalize(
            LrcParser.parse("[00:00.00]\n[00:01.00]a\n[00:03.00]\n[00:04.00]b\n[00:06.00]\n[00:12.00]c\n[00:15.00]").lines,
        )
        assertEquals(
            listOf(
                LyricLine(1_000, "a", 3_000), LyricLine(4_000, "b", 6_000), LyricLine(6_000, "", 12_000),
                LyricLine(12_000, "c", 15_000),
            ),
            lines,
        )
    }
}
