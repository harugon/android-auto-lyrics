package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.Track
import java.util.concurrent.TimeUnit
import kotlin.time.measureTime
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class LrclibClientTest {
    private val server = MockWebServer()
    private var now = 1_000L
    private lateinit var client: LrclibClient
    private val track = Track("com.secret.player", "Demo Track", "Demo & Artist", "Demo Album", 180_400, "secret-id")

    @Before
    fun setUp() {
        server.start()
        client = LrclibClient("TestAgent/1.0", server.url("/"), { now }, minIntervalMs = 0)
    }

    @After
    fun tearDown() = server.close()

    private fun respond(code: Int, body: String = "{}", retryAfter: String? = null, delaySeconds: Long = 0) {
        val builder = MockResponse.Builder().code(code).body(body)
        retryAfter?.let { builder.addHeader("Retry-After", it) }
        if (delaySeconds > 0) builder.headersDelay(delaySeconds, TimeUnit.SECONDS)
        server.enqueue(builder.build())
    }

    @Test
    fun `曲情報だけを秒単位の曲長で送る`() = runBlocking {
        respond(
            200,
            """{"id":7,"name":"x","trackName":"Demo Track","artistName":"Demo & Artist","albumName":null,
               "duration":180.42,"instrumental":false,"plainLyrics":null,"syncedLyrics":"[00:01.00]a","lyricsfile":"v"}""",
        )
        val result = client.get(track) as ApiResult.Success
        assertEquals(7L, result.value.lrclibId)
        assertEquals(180_420L, result.value.durationMs)

        val request = server.takeRequest()
        assertEquals("/api/get", request.url.encodedPath)
        assertEquals(setOf("track_name", "artist_name", "album_name", "duration"), request.url.queryParameterNames)
        assertEquals("180", request.url.queryParameter("duration"))
        assertEquals("Demo & Artist", request.url.queryParameter("artist_name"))
        assertEquals("TestAgent/1.0", request.headers["User-Agent"])
        assertTrue("secret" !in request.url.toString() + request.headers.toString())
    }

    @Test
    fun `404と5xxと壊れた応答を区別する`() = runBlocking {
        respond(404)
        assertEquals(ApiResult.NotFound, client.getById(1))
        respond(500)
        assertEquals(ApiResult.Failure(FailureReason.SERVER), client.getById(1))
        respond(200, "<html>")
        assertEquals(ApiResult.Failure(FailureReason.SERVER), client.getById(1))
    }

    @Test
    fun `RetryAfterが過ぎるまで通信しない`() = runBlocking {
        respond(429, retryAfter = "10")
        respond(200, "[]")
        val first = client.search("a", null) as ApiResult.Failure
        assertEquals(FailureReason.RATE_LIMITED, first.reason)
        assertTrue(first.retryAfterMs!! in 10_000..13_000)

        now += 9_999
        assertEquals(FailureReason.RATE_LIMITED, (client.search("a", null) as ApiResult.Failure).reason)
        assertEquals(1, server.requestCount)

        now += 3_001
        assertEquals(ApiResult.Success(emptyList<Any>()), client.search("a", null))
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `接続できなければオフラインとする`() = runBlocking {
        server.close()
        val failure = client.search("a", null) as ApiResult.Failure
        assertEquals(FailureReason.OFFLINE, failure.reason)
        assertNull(failure.retryAfterMs)
    }

    @Test
    fun `取り消すと応答を待たずに中断する`() = runBlocking {
        respond(200, "[]", delaySeconds = 10)
        val job = launch { client.search("a", null) }
        delay(300)
        assertTrue(measureTime { job.cancelAndJoin() } < 3.seconds)
    }
}
