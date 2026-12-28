package com.harugon.autolyrics.core.playback

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.view.KeyEvent
import androidx.car.app.connection.CarConnection
import androidx.test.core.app.ApplicationProvider
import com.harugon.autolyrics.core.model.CarLink
import com.harugon.autolyrics.core.model.PlayState
import com.harugon.autolyrics.core.model.PlaybackSnapshot
import com.harugon.autolyrics.core.model.PlaybackSource
import com.harugon.autolyrics.core.model.Track
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowMediaController

/** 送られたメディアキーを、送り先のアプリごとに記録する。 */
@Implements(MediaController::class)
class RecordingMediaController : ShadowMediaController() {
    @RealObject private lateinit var real: MediaController

    @Implementation
    fun dispatchMediaButtonEvent(event: KeyEvent): Boolean = sent.add(Triple(real.packageName, event.action, event.keyCode))

    companion object {
        val sent = mutableListOf<Triple<String, Int, Int>>()
    }
}

/** カバーアートをcontent URIで渡すプレーヤーの代わり。 */
class ArtProvider : ContentProvider() {
    override fun onCreate() = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (uri.lastPathSegment != "cover.png") throw SecurityException("denied")
        val file = File(context!!.cacheDir, "cover.png")
        file.outputStream().use { cover(800, 400, Color.BLUE).compress(Bitmap.CompressFormat.PNG, 100, it) }
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun getType(uri: Uri) = "image/png"
    override fun query(uri: Uri, a: Array<String>?, b: String?, c: Array<String>?, d: String?) = null
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, a: String?, b: Array<String>?) = 0
    override fun update(uri: Uri, values: ContentValues?, a: String?, b: Array<String>?) = 0
}

private fun cover(width: Int, height: Int, color: Int) =
    Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(shadows = [RecordingMediaController::class])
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
        val numbered = MediaMetadata.Builder(metadata("T")).putLong(MediaMetadata.METADATA_KEY_TRACK_NUMBER, 3).build()
        assertEquals(3, numbered.toTrack("p")?.trackNumber)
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
    fun `メディアキーは表示中のプレーヤーにだけ送る`() {
        RecordingMediaController.sent.clear()
        monitor.send(MediaCommand.PLAY)
        assertEquals(emptyList<Any>(), RecordingMediaController.sent)

        access.value = true
        manager.addController(controller("a", "Song A", PlaybackState.STATE_PAUSED))
        manager.addController(controller("b", "Song B", PlaybackState.STATE_PLAYING))
        idle()
        monitor.send(MediaCommand.PAUSE)
        monitor.send(MediaCommand.NEXT)
        assertEquals(
            listOf(KeyEvent.KEYCODE_MEDIA_PAUSE, KeyEvent.KEYCODE_MEDIA_NEXT)
                .flatMap { listOf(Triple("b", KeyEvent.ACTION_DOWN, it), Triple("b", KeyEvent.ACTION_UP, it)) },
            RecordingMediaController.sent,
        )
    }

    @Test
    fun `カバーアートは後から届いた画像も拾い、曲と対応付ける`() = runBlocking {
        access.value = true
        val a = controller("a", "Song A", PlaybackState.STATE_PLAYING)
        manager.addController(a)
        idle()
        assertNull(monitor.artwork.first())

        // 画像だけが増えた通知。MediaMetadataの比較では同じと見なされる。
        val withArt = MediaMetadata.Builder(metadata("Song A"))
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, cover(1_024, 512, Color.RED)).build()
        shadowOf(a).executeOnMetadataChanged(withArt)
        idle()
        val art = monitor.artwork.first()!!
        assertEquals((monitor.source.value as PlaybackSource.Active).track.key, art.trackKey)
        assertEquals(512 to 256, art.bitmap.width to art.bitmap.height)
        assertEquals(Color.RED, art.bitmap.getPixel(10, 10))
    }

    @Test
    fun `画像のURIは端末内のものだけを開く`() {
        Robolectric.setupContentProvider(ArtProvider::class.java, "art")
        fun load(uri: String) = ArtworkLoader.load(
            context, MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_ART_URI, uri).build(),
        )
        assertEquals(512 to 256, load("content://art/cover.png")!!.let { it.width to it.height })
        assertNull(load("content://art/denied.png"))
        assertNull(load("content://nobody/cover.png"))
        assertNull(load("https://example.com/cover.png"))
        assertNull(load("file:///data/cover.png"))
    }

    @Test
    fun `未知の接続種別は不明として扱う`() {
        assertEquals(CarLink.NOT_CONNECTED, CarLinkMonitor.toLink(CarConnection.CONNECTION_TYPE_NOT_CONNECTED))
        assertEquals(CarLink.CONNECTED, CarLinkMonitor.toLink(CarConnection.CONNECTION_TYPE_PROJECTION))
        assertEquals(CarLink.CONNECTED, CarLinkMonitor.toLink(CarConnection.CONNECTION_TYPE_NATIVE))
        assertEquals(CarLink.UNKNOWN, CarLinkMonitor.toLink(99))
    }
}
