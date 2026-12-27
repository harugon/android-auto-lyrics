package io.github.harugon.autolyrics.core.model

import kotlin.math.abs
import kotlin.math.exp

/**
 * 表示用の再生位置。
 *
 * プレーヤーが通知する位置には数十msの揺れがある。小さなずれは短時間で吸収して動きを途切れさせず、
 * 大きなずれはシークとして直ちに合わせる。
 */
class SmoothClock {
    var positionMs = Float.NaN
        private set
    private var lastNanos = 0L

    /** @return シークとみなした場合、または最初の呼び出しならtrue。 */
    fun advance(rawMs: Float, frameNanos: Long, speed: Float): Boolean {
        val dt = ((frameNanos - lastNanos) / 1e6f).coerceIn(0f, 1_000f)
        lastNanos = frameNanos
        val expected = positionMs + dt * speed
        if (positionMs.isNaN() || abs(rawMs - expected) > SEEK_MS) {
            positionMs = rawMs
            return true
        }
        positionMs = expected + (rawMs - expected) * (1f - exp(-dt / CORRECTION_MS))
        return false
    }

    fun settled(rawMs: Float): Boolean = abs(rawMs - positionMs) < 1f

    private companion object {
        const val SEEK_MS = 400f
        const val CORRECTION_MS = 180f
    }
}
