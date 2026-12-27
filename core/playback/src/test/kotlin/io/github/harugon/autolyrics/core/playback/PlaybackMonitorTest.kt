package io.github.harugon.autolyrics.core.playback

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Looper
import androidx.car.app.connection.CarConnection
import androidx.test.core.app.ApplicationProvider
import io.github.harugon.autolyrics.core.model.CarLink
import io.github.harugon.autolyrics.core.model.PlayState
import io.github.harugon.autolyrics.core.model.PlaybackSnapshot
import io.github.harugon.autolyrics.core.model.PlaybackSource
import io.github.harugon.autolyrics.core.model.Track
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

@RunWith(RobolectricTestRunner::class)
class PlaybackMonitorTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val manager = shadowOf(context.getSystemService(MediaSessionManager::class.java))
    private val access = MutableStateFlow(false)
    private val fixed = MutableStateFlow<String?>(null)
    private val monitor = PlaybackMonitor(context).also {
        it.start(CoroutineScope(Dispatchers.Main.immediate), access, fixed)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    private fun controller(pkg: String, title: String, state: Int): MediaController {
        val controller = MediaController(context, MediaSession(context, pkg).sessionToken)
        shadowOf(controller).setPackageName(pkg)
        shadowOf(controller).setMetadata(metadata(title))
        shadowOf(controller).setPlaybackState(state(state))
        return controller
    }

    private fun metadata(title: String) = MediaMetadata.Builder()
        .putString(MediaMetadata.METADATA_KEY_TITLE, title)
        .putString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST, "Artist")
        .putLong(MediaMetadata.METADATA_KEY_DURATION, 180_000)
        .build()

    private fun state(state: Int) = PlaybackState.Builder().setState(state, 1_000, 1f, 500).build()

    private val title get() = (monitor.source.value as? PlaybackSource.Active)?.track?.title

    @Test
    fun `許可の有無と再生元の切り替えに追従する`() {
        idle()
        assertEquals(PlaybackSource.NoPermission, monitor.source.value)
        access.value = true
        idle()
        assertEquals(PlaybackSource.NoSession, monitor.source.value)

        val a = controller("a", "Song A", PlaybackState.STATE_PLAYING)
        val b = controller("b", "Song B", PlaybackState.STATE_PAUSED)
        manager.addController(a)
        manager.addController(b)
        idle()
        assertEquals("Song A", title)

        shadowOf(b).executeOnPlaybackStateChanged(state(PlaybackState.STATE_PLAYING))
        idle()
        assertEquals("Song B", title)

        shadowOf(b).executeOnMetadataChanged(metadata("Song B2"))
        idle()
        assertEquals("Song B2", title)

        fixed.value = "a"
        idle()
        assertEquals("Song A", title)

        access.value = false
        idle()
        assertEquals(PlaybackSource.NoPermission, monitor.source.value)
    }

    @Test
    fun `欠けた情報を推測せずに変換する`() {
        assertEquals(Track("p", "T", "Artist", null, 180_000, null), metadata(" T ").toTrack("p"))
        assertNull(metadata("  ").toTrack("p"))
        val noDuration = MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "T").build()
        assertEquals(Track("p", "T", null), noDuration.toTrack("p"))

        assertEquals(PlaybackSnapshot(PlayState.STOPPED, null, null), null.toSnapshot())
        val unknown = PlaybackState.Builder()
            .setState(PlaybackState.STATE_PLAYING, PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f, 500).build()
        assertNull(unknown.toSnapshot().positionMs)
        assertEquals(PlayState.BUFFERING, state(PlaybackState.STATE_FAST_FORWARDING).toSnapshot().state)
        assertEquals(PlaybackSnapshot(PlayState.PLAYING, 1_000, 500, 1f), state(PlaybackState.STATE_PLAYING).toSnapshot())
    }

    @Test
    fun `未知の接続種別は不明として扱う`() {
        assertEquals(CarLink.NOT_CONNECTED, CarLinkMonitor.toLink(CarConnection.CONNECTION_TYPE_NOT_CONNECTED))
        assertEquals(CarLink.CONNECTED, CarLinkMonitor.toLink(CarConnection.CONNECTION_TYPE_PROJECTION))
        assertEquals(CarLink.CONNECTED, CarLinkMonitor.toLink(CarConnection.CONNECTION_TYPE_NATIVE))
        assertEquals(CarLink.UNKNOWN, CarLinkMonitor.toLink(99))
    }
}
