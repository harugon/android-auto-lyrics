package io.github.harugon.autolyrics.core.model

enum class PlayState { PLAYING, PAUSED, BUFFERING, STOPPED }

/**
 * プレーヤーが最後に通知した再生状態。
 *
 * @property positionMs 基準位置。不明ならnull。
 * @property updatedAtElapsedMs 基準位置の時刻（SystemClock.elapsedRealtime基準）。不明ならnull。
 */
data class PlaybackSnapshot(
    val state: PlayState,
    val positionMs: Long?,
    val updatedAtElapsedMs: Long?,
    val speed: Float = 1f,
)

/** 再生元の監視結果。 */
sealed interface PlaybackSource {
    /** 通知アクセスが許可されていない、またはリスナーが未接続。 */
    data object NoPermission : PlaybackSource

    /** 曲情報を持つセッションがない。 */
    data object NoSession : PlaybackSource

    data class Active(
        val track: Track,
        val snapshot: PlaybackSnapshot,
        val isAdvertisement: Boolean = false,
    ) : PlaybackSource
}

object PlaybackClock {
    /** 推定再生位置。位置や基準時刻が不明・無効ならnullを返し、同期不能として扱わせる。 */
    fun estimate(snapshot: PlaybackSnapshot, nowElapsedMs: Long): Long? {
        val base = snapshot.positionMs?.takeIf { it >= 0 } ?: return null
        return when (snapshot.state) {
            PlayState.STOPPED -> null
            PlayState.PAUSED, PlayState.BUFFERING -> base
            PlayState.PLAYING -> {
                val updatedAt = snapshot.updatedAtElapsedMs?.takeIf { it > 0 } ?: return null
                if (!snapshot.speed.isFinite() || snapshot.speed < 0f) return null
                val elapsed = (nowElapsedMs - updatedAt).coerceAtLeast(0)
                base + (elapsed * snapshot.speed.toDouble()).toLong()
            }
        }
    }

    /** 歌詞照合用の位置。[offsetMs]が正なら歌詞を早く表示する。 */
    fun lyricPosition(
        snapshot: PlaybackSnapshot,
        nowElapsedMs: Long,
        offsetMs: Long,
        durationMs: Long?,
    ): Long? {
        val shifted = (estimate(snapshot, nowElapsedMs) ?: return null) + offsetMs
        val upper = durationMs?.takeIf { it > 0 } ?: Long.MAX_VALUE
        return shifted.coerceIn(0, upper)
    }
}
