package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.LyricsRecord
import io.github.harugon.autolyrics.core.model.Track
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlin.math.roundToLong
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

enum class FailureReason { OFFLINE, RATE_LIMITED, SERVER }

sealed interface ApiResult<out T> {
    data class Success<T>(val value: T) : ApiResult<T>
    data object NotFound : ApiResult<Nothing>
    data class Failure(val reason: FailureReason, val retryAfterMs: Long? = null) : ApiResult<Nothing>
}

interface LrclibApi {
    suspend fun get(track: Track): ApiResult<LyricsRecord>
    suspend fun search(title: String, artist: String?): ApiResult<List<LyricsRecord>>
    suspend fun getById(id: Long): ApiResult<LyricsRecord>
}

/**
 * LRCLIB v1の読み取り専用クライアント。
 *
 * 送信するのは曲名・アーティスト・アルバム・曲長だけ。リクエストは1件ずつ間隔を空けて送り、
 * 429・503のRetry-Afterが過ぎるまでは通信せずに失敗を返す。
 */
class LrclibClient(
    private val userAgent: String,
    private val baseUrl: HttpUrl = "https://lrclib.net".toHttpUrl(),
    private val monotonicMs: () -> Long = { System.nanoTime() / 1_000_000 },
    private val minIntervalMs: Long = 300,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .callTimeout(20, TimeUnit.SECONDS)
        .build(),
) : LrclibApi {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    @Volatile private var blockedUntil: Long? = null
    private var lastRequestAt: Long? = null

    override suspend fun get(track: Track): ApiResult<LyricsRecord> {
        val url = endpoint("get")
            .addQueryParameter("track_name", track.title)
            .addQueryParameter("artist_name", track.artist.orEmpty())
        track.album?.takeIf { it.isNotBlank() }?.let { url.addQueryParameter("album_name", it) }
        track.durationMs?.let { (it / 1000.0).roundToLong() }?.takeIf { it in 1..3600 }
            ?.let { url.addQueryParameter("duration", it.toString()) }
        return execute(url.build(), LrclibDto.serializer()) { it.toRecord() }
    }

    override suspend fun search(title: String, artist: String?): ApiResult<List<LyricsRecord>> {
        val url = endpoint("search").addQueryParameter("track_name", title)
        artist?.takeIf { it.isNotBlank() }?.let { url.addQueryParameter("artist_name", it) }
        return execute(url.build(), ListSerializer(LrclibDto.serializer())) { list -> list.map { it.toRecord() } }
    }

    override suspend fun getById(id: Long): ApiResult<LyricsRecord> =
        execute(endpoint("get").addPathSegment(id.toString()).build(), LrclibDto.serializer()) { it.toRecord() }

    private fun endpoint(name: String) =
        baseUrl.newBuilder().addPathSegment("api").addPathSegment(name)

    private suspend fun <D, T> execute(
        url: HttpUrl,
        deserializer: DeserializationStrategy<D>,
        transform: (D) -> T,
    ): ApiResult<T> = mutex.withLock {
        blockedUntil?.let { until ->
            val remaining = until - monotonicMs()
            if (remaining > 0) return@withLock ApiResult.Failure(FailureReason.RATE_LIMITED, remaining)
            blockedUntil = null
        }
        lastRequestAt?.let { last ->
            val wait = minIntervalMs - (monotonicMs() - last)
            if (wait > 0) delay(wait)
        }
        try {
            val request = Request.Builder().url(url).header("User-Agent", userAgent).build()
            http.newCall(request).await { response ->
                when {
                    response.isSuccessful -> try {
                        ApiResult.Success(transform(json.decodeFromString(deserializer, response.body.string())))
                    } catch (_: SerializationException) {
                        ApiResult.Failure(FailureReason.SERVER)
                    }
                    response.code == 404 || response.code == 400 -> ApiResult.NotFound
                    response.code == 429 || (response.code == 503 && response.header("Retry-After") != null) ->
                        rateLimited(response.header("Retry-After"))
                    else -> ApiResult.Failure(FailureReason.SERVER)
                }
            }
        } catch (_: IOException) {
            ApiResult.Failure(FailureReason.OFFLINE)
        } finally {
            lastRequestAt = monotonicMs()
        }
    }

    private fun rateLimited(retryAfter: String?): ApiResult.Failure {
        val seconds = retryAfter?.trim()?.toLongOrNull()?.coerceIn(1, 86_400) ?: 60
        // 公式ドキュメントの推奨に従い、最大30%のゆらぎを加える。
        val waitMs = (seconds * 1000 * (1 + Random.nextDouble(0.3))).roundToLong()
        blockedUntil = monotonicMs() + waitMs
        return ApiResult.Failure(FailureReason.RATE_LIMITED, waitMs)
    }
}

/** コルーチンが取り消されたら通信も切断し、次の曲の検索を待たせない。 */
private suspend fun <T> Call.await(read: (Response) -> T): T = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

        override fun onResponse(call: Call, response: Response) =
            continuation.resumeWith(runCatching { response.use(read) })
    })
}

@Serializable
private data class LrclibDto(
    val id: Long,
    val trackName: String? = null,
    val artistName: String? = null,
    val albumName: String? = null,
    val duration: Double? = null,
    val instrumental: Boolean = false,
    val syncedLyrics: String? = null,
    val plainLyrics: String? = null,
    val hasWordSync: Boolean = false,
    val lyricsfile: String? = null,
) {
    fun toRecord() = LyricsRecord(
        lrclibId = id,
        title = trackName.orEmpty(),
        artist = artistName.orEmpty(),
        album = albumName,
        durationMs = duration?.takeIf { it > 0 }?.let { (it * 1000).roundToLong() },
        instrumental = instrumental,
        syncedLyrics = syncedLyrics,
        plainLyrics = plainLyrics,
        wordLyrics = lyricsfile?.takeIf { hasWordSync },
    )
}
