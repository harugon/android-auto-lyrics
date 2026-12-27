package io.github.harugon.autolyrics.core.model

import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricMotionTest {
    private val lines = List(10) { LyricLine(1_000L + it * 2_000, "line$it") }
    private val tops = FloatArray(10) { it * 100f }

    @Test
    fun `切り替えは約330msで9割進み、行き過ぎない`() {
        assertEquals(0f, LyricMotion.spring(-1f), 0f)
        assertEquals(0.9f, LyricMotion.spring(330f), 0.02f)
        val values = (0..2_000).map { LyricMotion.spring(it.toFloat()) }
        assertTrue(values.zipWithNext().all { (a, b) -> b >= a } && values.last() <= 1f)
    }

    @Test
    fun `現在行は基準位置に来て、動きは1フレームごとに連続する`() {
        for (i in lines.indices) {
            val settled = lines[i].timeMs + 1_500f
            assertEquals(0f, LyricMotion.offset(lines, tops, settled, i), 0.5f)
            assertEquals(1f, LyricMotion.emphasis(lines, settled, i), 0.01f)
        }
        for (line in lines.indices) for (ms in 0..20_000 step 16) {
            val a = LyricMotion.offset(lines, tops, ms.toFloat(), line)
            val b = LyricMotion.offset(lines, tops, ms + 16f, line)
            assertTrue("$line $ms", b <= a + 0.01f && abs(a - b) < 9f)
        }
    }

    @Test
    fun `下の行ほど遅れて動く`() {
        val t = lines[3].timeMs - LyricMotion.LEAD_MS + 120f
        val moved = (3..7).map { tops[it] - tops[2] - LyricMotion.offset(lines, tops, t, it) }
        assertTrue(moved.toString(), moved.zipWithNext().all { (a, b) -> a >= b } && moved.first() > moved.last())
    }

    @Test
    fun `折り返す単語の時間を幅で分け、塗りの先端は戻らない`() {
        val line = LyricLine(0, "ab cdef", 1_000, listOf(LyricWord(0, 200, 0, 2), LyricWord(400, 1_000, 3, 7)))
        // 2行に折り返し: "ab cd" / "ef"
        val rows = LyricSweep.segments(line, listOf(0, 5)) { row, offset -> (offset - listOf(0, 5)[row]) * 10f }
        assertEquals(listOf(SweepSegment(0f, 20f, 0f, 200f), SweepSegment(30f, 50f, 400f, 700f)), rows[0])
        assertEquals(listOf(SweepSegment(0f, 20f, 700f, 1_000f)), rows[1])
        assertEquals(10f, LyricSweep.edge(rows[0], 100f), 0.01f)
        assertEquals(20f, LyricSweep.edge(rows[0], 300f), 0.01f)
        assertEquals(50f, LyricSweep.edge(rows[0], 900f), 0.01f)
        val edges = (0..1_000).map { LyricSweep.edge(rows[0], it.toFloat()) }
        assertTrue(edges.zipWithNext().all { (a, b) -> b >= a })
    }

    @Test
    fun `位置の揺れは滑らかに吸収し、シークには直ちに合わせる`() {
        val clock = SmoothClock()
        assertTrue(clock.advance(0f, 0, 1f))
        var previous = 0f
        for (frame in 1..200) {
            val time = frame * 16f
            val jitter = if (frame / 20 % 2 == 0) 60f else -60f
            assertFalse(clock.advance(time + jitter, frame * 16_000_000L, 1f))
            val step = clock.positionMs - previous
            assertTrue("$frame $step", step in 0f..32f)
            previous = clock.positionMs
        }
        assertTrue(clock.advance(90_000f, 201 * 16_000_000L, 1f))
        assertEquals(90_000f, clock.positionMs, 0f)
    }
}
