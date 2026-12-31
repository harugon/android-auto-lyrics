package com.harugon.autolyrics.car

/**
 * 歌詞が動いているはずなのに描画が止まったことを、一定間隔の確認で見つける。
 *
 * つなぎ直しても直らないときに画面が点滅し続けないよう、次に試すまでの間隔を倍々に延ばす。
 */
internal class StallDetector {
    private var seen = 0L
    private var still = 0
    private var wait = FIRST_WAIT

    /** 直前の確認からの間に、続けて描いていたか。 */
    var moving = false
        private set

    /** @return つなぎ直すべきならtrue。 */
    fun check(frames: Long, expected: Boolean): Boolean {
        // 作り直した直後の1、2コマは、動いているうちに数えない。
        moving = frames - seen >= MIN_FRAMES
        seen = frames
        if (moving) wait = FIRST_WAIT
        if (moving || !expected) {
            still = 0
            return false
        }
        if (++still < wait) return false
        still = 0
        wait = (wait * 2).coerceAtMost(MAX_WAIT)
        return true
    }

    private companion object {
        const val MIN_FRAMES = 5
        const val FIRST_WAIT = 2
        const val MAX_WAIT = 32
    }
}
