package com.harugon.autolyrics.firebase

import com.google.firebase.perf.FirebasePerformance
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Response

/**
 * LRCLIBとの通信時間を計測する。
 *
 * 自動計測ではURLがそのまま扱われるため使わない。検索語や曲のIDを除いた固定のURLだけを渡す。
 */
class LrclibMetrics : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val metric = FirebasePerformance.getInstance().newHttpMetric(anonymousUrl(chain.request().url), "GET")
        metric.start()
        try {
            return chain.proceed(chain.request()).also { metric.setHttpResponseCode(it.code) }
        } finally {
            metric.stop()
        }
    }

    companion object {
        internal fun anonymousUrl(url: HttpUrl): String =
            "https://lrclib.net/api/" + if (url.pathSegments.getOrNull(1) == "search") "search" else "get"
    }
}
