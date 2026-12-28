package com.harugon.autolyrics.core.playback

import android.media.MediaMetadata
import android.media.session.PlaybackState
import com.harugon.autolyrics.core.model.PlayState
import com.harugon.autolyrics.core.model.PlaybackSnapshot
import com.harugon.autolyrics.core.model.Track

/** MediaMetadataCompatが定義する広告フラグ。プラットフォーム側に定数はない。 */
private const val KEY_ADVERTISEMENT = "android.media.metadata.ADVERTISEMENT"

internal fun MediaMetadata.toTrack(packageName: String): Track? {
    fun text(key: String) = getText(key)?.toString()?.trim()?.takeIf { it.isNotEmpty() }
    return Track(
        sourcePackage = packageName,
        title = text(MediaMetadata.METADATA_KEY_TITLE) ?: return null,
        artist = text(MediaMetadata.METADATA_KEY_ARTIST) ?: text(MediaMetadata.METADATA_KEY_ALBUM_ARTIST),
        album = text(MediaMetadata.METADATA_KEY_ALBUM),
        durationMs = getLong(MediaMetadata.METADATA_KEY_DURATION).takeIf { it > 0 },
        sourceMediaId = text(MediaMetadata.METADATA_KEY_MEDIA_ID),
        trackNumber = getLong(MediaMetadata.METADATA_KEY_TRACK_NUMBER).takeIf { it in 1..9_999 }?.toInt(),
    )
}

internal fun MediaMetadata.isAdvertisement(): Boolean = getLong(KEY_ADVERTISEMENT) != 0L

internal fun PlaybackState?.toSnapshot(): PlaybackSnapshot {
    if (this == null) return PlaybackSnapshot(PlayState.STOPPED, null, null)
    return PlaybackSnapshot(
        state = when (state) {
            PlaybackState.STATE_PLAYING -> PlayState.PLAYING
            PlaybackState.STATE_PAUSED -> PlayState.PAUSED
            PlaybackState.STATE_NONE, PlaybackState.STATE_STOPPED, PlaybackState.STATE_ERROR -> PlayState.STOPPED
            // 早送り・曲送り・接続中など。正しい位置が確定するまで進めない。
            else -> PlayState.BUFFERING
        },
        positionMs = position.takeIf { it >= 0 },
        updatedAtElapsedMs = lastPositionUpdateTime.takeIf { it > 0 },
        speed = playbackSpeed,
    )
}
