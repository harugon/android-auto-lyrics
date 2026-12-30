package com.harugon.autolyrics

import com.harugon.autolyrics.widget.CarDisplayLog
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CarDisplayLogTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun `記録は時刻つきで保存され、次の起動でも読める`() = runBlocking {
        val file = folder.root.resolve("log")
        val time = LocalDateTime.of(2026, 12, 30, 9, 8, 7)
        val job = Job()
        val first = CarDisplayLog(file) { time }
        first.start(CoroutineScope(job))
        repeat(250) { first.add("記録$it") }
        withTimeout(5_000) { while (!file.exists() || !file.readText().endsWith("記録249")) delay(10) }
        job.cancelAndJoin()

        val second = CarDisplayLog(file) { time }
        val next = Job()
        second.start(CoroutineScope(next))
        val lines = withTimeout(5_000) { second.entries.first { it.isNotEmpty() } }
        next.cancelAndJoin()
        assertEquals(200, lines.size)
        assertEquals("12-30 09:08:07.000 記録50", lines.first())
        assertEquals("12-30 09:08:07.000 記録249", lines.last())
    }
}
