package com.harugon.autolyrics.core.playback

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.MediaMetadata
import android.net.Uri
import kotlin.math.roundToInt

/** 再生中の曲のカバーアート。端末内での表示にだけ使い、保存や送信はしない。 */
class Artwork(val trackKey: String, val bitmap: Bitmap) {
    internal fun sameAs(other: Artwork) = trackKey == other.trackKey && bitmap.sameAs(other.bitmap)
}

internal object ArtworkLoader {
    private const val MAX_SIZE = 512
    private val bitmapKeys = listOf(
        MediaMetadata.METADATA_KEY_ALBUM_ART, MediaMetadata.METADATA_KEY_ART, MediaMetadata.METADATA_KEY_DISPLAY_ICON,
    )
    private val uriKeys = listOf(
        MediaMetadata.METADATA_KEY_ALBUM_ART_URI, MediaMetadata.METADATA_KEY_ART_URI, MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI,
    )

    /** 画素を読める形で、長辺[MAX_SIZE]以下にして返す。画像がない、または読めなければnull。 */
    fun load(context: Context, metadata: MediaMetadata): Bitmap? =
        bitmapKeys.firstNotNullOfOrNull { key -> metadata.getBitmap(key)?.takeUnless { it.isRecycled }?.let(::normalize) }
            ?: uriKeys.firstNotNullOfOrNull { key -> metadata.getString(key)?.let { decode(context, Uri.parse(it)) } }

    private fun normalize(source: Bitmap): Bitmap? {
        // HARDWARE形式のままでは色を調べられない。
        val readable = if (source.config == Bitmap.Config.ARGB_8888) source else source.copy(Bitmap.Config.ARGB_8888, false) ?: return null
        val (width, height) = fit(readable.width, readable.height)
        return Bitmap.createScaledBitmap(readable, width, height, true)
    }

    /** 端末内のURIだけを開く。Webの画像は、曲の情報を外部に送ることになるため取得しない。 */
    private fun decode(context: Context, uri: Uri): Bitmap? {
        if (uri.scheme != ContentResolver.SCHEME_CONTENT && uri.scheme != ContentResolver.SCHEME_ANDROID_RESOURCE) return null
        return try {
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(context.contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val (width, height) = fit(info.size.width, info.size.height)
                decoder.setTargetSize(width, height)
            }
        } catch (_: Exception) {
            // 読み取りの許可がない、壊れているなど。他アプリの提供元が返す例外の種類は決まっていない。
            null
        }
    }

    private fun fit(width: Int, height: Int): Pair<Int, Int> {
        val scale = (MAX_SIZE.toFloat() / maxOf(width, height)).coerceAtMost(1f)
        return (width * scale).roundToInt().coerceAtLeast(1) to (height * scale).roundToInt().coerceAtLeast(1)
    }
}
