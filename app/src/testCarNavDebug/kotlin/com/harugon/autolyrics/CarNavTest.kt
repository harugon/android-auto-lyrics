package com.harugon.autolyrics

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Point
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.display.DisplayManager
import android.view.Surface
import android.view.View
import androidx.car.app.SurfaceContainer
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.car.app.testing.TestCarContext
import androidx.car.app.validation.HostValidator
import androidx.compose.runtime.State
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.test.core.app.ApplicationProvider
import com.harugon.autolyrics.car.LyricsCarAppService
import com.harugon.autolyrics.car.LyricsCarSession
import com.harugon.autolyrics.car.LyricsNavigationScreen
import com.harugon.autolyrics.car.LyricsSurfaceRenderer
import com.harugon.autolyrics.car.StallDetector
import com.harugon.autolyrics.car.SurfaceHost
import com.harugon.autolyrics.car.SurfaceHostFactory
import com.harugon.autolyrics.car.SurfaceInsets
import com.harugon.autolyrics.car.SurfaceViewTreeOwners
import com.harugon.autolyrics.car.VirtualDisplaySurfaceHostFactory
import com.harugon.autolyrics.core.lyrics.LyricsSession
import com.harugon.autolyrics.core.model.CarConditions
import com.harugon.autolyrics.core.model.CarLink
import com.harugon.autolyrics.core.model.CarSafety
import com.harugon.autolyrics.core.model.ParkedState
import com.harugon.autolyrics.core.model.PlayState
import com.harugon.autolyrics.core.model.PlaybackSnapshot
import com.harugon.autolyrics.core.model.PlaybackSource
import com.harugon.autolyrics.core.model.Track
import com.harugon.autolyrics.core.model.WidgetMode
import com.harugon.autolyrics.core.playback.MediaCommand
import com.harugon.autolyrics.firebase.FirebaseServices
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class CarNavTest {
    @Test
    fun `carNavはNavigationテンプレート枠として宣言され、game枠やFirebaseを含まない`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("com.harugon.autolyrics.nav", context.packageName)
        assertEquals("Auto Lyrics Nav", context.getString(R.string.app_name))
        assertNotEquals(ApplicationInfo.CATEGORY_GAME, context.applicationInfo.category)
        assertTrue(BuildConfig.CAR_LYRICS_TEST)
        assertFalse(BuildConfig.FIREBASE_ENABLED)
        assertFalse(FirebaseServices(context).available)
        assertEquals(
            WidgetMode.CAR_LYRICS,
            CarSafety.widgetMode(CarConditions(CarLink.CONNECTED, ParkedState.UNKNOWN, testing = BuildConfig.CAR_LYRICS_TEST)),
        )

        val pm = context.packageManager
        val carLauncherActivities = pm.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.CAR_LAUNCHER").setPackage(context.packageName),
            0,
        )
        assertTrue(carLauncherActivities.isEmpty())

        val navQuery = Intent("androidx.car.app.CarAppService")
            .addCategory("androidx.car.app.category.NAVIGATION")
            .setPackage(context.packageName)
        val services = pm.queryIntentServices(navQuery, 0).map { it.serviceInfo }
        assertEquals(listOf(LyricsCarAppService::class.java.name), services.map { it.name })
        assertTrue(services.single().exported)

        val pkgInfo = pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        assertTrue(pkgInfo.requestedPermissions.orEmpty().contains("androidx.car.app.NAVIGATION_TEMPLATES"))

        val appInfo = pm.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        val meta = appInfo.metaData!!
        assertEquals(1, meta.getInt("androidx.car.app.minCarApiLevel"))
        val descResId = meta.getInt("com.google.android.gms.car.application")
        assertTrue(descResId != 0)
        val usesNames = mutableListOf<String>()
        context.resources.getXml(descResId).use { parser ->
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG && parser.name == "uses") {
                    parser.getAttributeValue(null, "name")?.let(usesNames::add)
                }
                parser.next()
            }
        }
        assertEquals(listOf("template"), usesNames)
    }

    @Test
    fun `LyricsCarAppServiceは全ホストを許可しLyricsCarSessionを生成する`() {
        val service = LyricsCarAppService()
        assertSame(HostValidator.ALLOW_ALL_HOSTS_VALIDATOR, service.createHostValidator())
        assertTrue(service.onCreateSession() is LyricsCarSession)
    }

    @Test
    fun `NavigationTemplateは最小限の再生操作を持ち、再生状態に応じてコマンドを切り替える`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val carContext = TestCarContext.createCarContext(context)
        val track = Track("p", "デモ曲", "架空楽団", null, 180_000)
        val sessionFlow = MutableStateFlow(
            LyricsSession(PlaybackSource.Active(track, PlaybackSnapshot(PlayState.PAUSED, 1_000, 1))),
        )
        val sent = mutableListOf<MediaCommand>()
        val screen = LyricsNavigationScreen(carContext, sessionFlow) { sent += it }

        val pausedTemplate = screen.onGetTemplate() as NavigationTemplate
        val pausedActions = pausedTemplate.actionStrip!!.actions
        assertEquals(3, pausedActions.size)
        val callback = object : androidx.car.app.OnDoneCallback {}
        pausedActions.forEach { it.onClickDelegate!!.sendClick(callback) }
        assertEquals(listOf(MediaCommand.PREVIOUS, MediaCommand.PLAY, MediaCommand.NEXT), sent)

        sessionFlow.value = LyricsSession(PlaybackSource.Active(track, PlaybackSnapshot(PlayState.PLAYING, 2_000, 2)))
        shadowOf(context.mainLooper).idle()
        val playingTemplate = screen.onGetTemplate() as NavigationTemplate
        playingTemplate.actionStrip!!.actions[1].onClickDelegate!!.sendClick(callback)
        assertEquals(MediaCommand.PAUSE, sent.last())
    }

    @Test
    fun `Surfaceの再生成と破棄、Session終了時に確実に解放される`() {
        val owner = FakeLifecycleOwner()
        owner.moveTo(Lifecycle.State.STARTED)
        val created = mutableListOf<FakeSurfaceHost>()
        var latestInsets: State<SurfaceInsets>? = null
        val renderer = LyricsSurfaceRenderer(
            lifecycle = owner.lifecycle,
            hostFactory = SurfaceHostFactory { container, initialState, insets ->
                latestInsets = insets
                FakeSurfaceHost(container.width, container.height, container.dpi, initialState).also { created += it }
            },
        )

        val texture1 = SurfaceTexture(1)
        val surface1 = Surface(texture1)
        val texture2 = SurfaceTexture(2)
        val surface2 = Surface(texture2)
        try {
            val first = SurfaceContainer(surface1, 800, 480, 160)
            renderer.onSurfaceAvailable(first)
            assertEquals(1, created.size)
            assertEquals(Lifecycle.State.STARTED, created[0].lastState)
            assertFalse(created[0].released)

            // 同一仕様の再通知では再生成しない。
            renderer.onSurfaceAvailable(SurfaceContainer(surface1, 800, 480, 160))
            assertEquals(1, created.size)
            assertFalse(created[0].released)

            // 可視領域の通知がインセットに反映される。
            renderer.onVisibleAreaChanged(Rect(10, 20, 760, 450))
            assertEquals(SurfaceInsets(leftPx = 10, topPx = 20, rightPx = 40, bottomPx = 30), latestInsets?.value)

            // サイズ・DPI変更では作り直さず差し替え、前のSurfaceだけを解放する。
            val surface1Again = Surface(texture1)
            val resized = SurfaceContainer(surface1Again, 1280, 720, 240)
            renderer.onSurfaceAvailable(resized)
            assertEquals(1, created.size)
            assertFalse(created[0].released)
            assertEquals(listOf(Triple(1280, 720, 240)), created[0].updates)
            assertFalse(surface1.isValid)
            assertTrue(surface1Again.isValid)
            // 小さいときの見える範囲を、広がった画面に使わない。
            assertEquals(SurfaceInsets.Zero, latestInsets?.value)

            // 見える範囲が大きさより先に届いても、広げた後・縮めた後に正しく効く。
            renderer.onVisibleAreaChanged(Rect(0, 80, 1920, 1080))
            renderer.onSurfaceAvailable(SurfaceContainer(surface1Again, 1920, 1080, 240))
            assertEquals(SurfaceInsets(topPx = 80), latestInsets?.value)
            renderer.onVisibleAreaChanged(Rect(0, 0, 600, 700))
            renderer.onSurfaceAvailable(SurfaceContainer(surface1Again, 640, 720, 240))
            assertEquals(SurfaceInsets(rightPx = 40, bottomPx = 20), latestInsets?.value)
            // 画面の外を指す範囲は使わない。
            renderer.onVisibleAreaChanged(Rect(700, 0, 900, 720))
            assertEquals(SurfaceInsets.Zero, latestInsets?.value)
            assertEquals(1, created.size)
            assertTrue(surface1Again.isValid)

            // Sessionライフサイクルの遷移がアクティブHostへ伝わる。
            owner.moveTo(Lifecycle.State.RESUMED)
            assertEquals(Lifecycle.State.RESUMED, created[0].lastState)

            // 破棄の通知では、実機と同じく受け取り時とは別のSurfaceオブジェクトが届く。
            renderer.onSurfaceDestroyed(SurfaceContainer(Surface(texture1), 1280, 720, 240))
            assertTrue(created[0].released)
            assertFalse(surface1Again.isValid)

            // カメラの割り込みなどで破棄された後、新しいSurfaceが届けば作り直す。
            renderer.onSurfaceAvailable(SurfaceContainer(surface2, 1280, 720, 240))
            assertEquals(2, created.size)
            assertEquals(Lifecycle.State.RESUMED, created[1].lastState)
            assertFalse(created[1].released)

            // SessionのON_DESTROYでSurfaceDestroyed未呼び出しでも解放される。
            owner.moveTo(Lifecycle.State.DESTROYED)
            assertTrue(created[1].released)

            // 破棄後は新たなSurfaceを受け付けない。
            renderer.onSurfaceAvailable(SurfaceContainer(Surface(texture2), 800, 480, 160))
            assertEquals(2, created.size)
        } finally {
            surface1.release()
            texture1.release()
            surface2.release()
            texture2.release()
        }
    }

    @Test
    @Config(application = AutoLyricsApp::class)
    fun `大きさが変わると、同じ仮想ディスプレイと画面のまま追従する`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val displays = context.getSystemService(DisplayManager::class.java)
        fun virtual() = displays.displays.filter { it.name == "AutoLyricsCarDisplay" }
        val owner = FakeLifecycleOwner()
        owner.moveTo(Lifecycle.State.RESUMED)
        val renderer = LyricsSurfaceRenderer(owner.lifecycle, VirtualDisplaySurfaceHostFactory(context, context.appContainer))
        val texture = SurfaceTexture(1)
        try {
            renderer.onSurfaceAvailable(SurfaceContainer(Surface(texture), 800, 480, 160))
            shadowOf(context.mainLooper).idleFor(100, TimeUnit.MILLISECONDS)
            val id = virtual().single().displayId
            for ((w, h) in listOf(1920 to 1080, 300 to 480)) {
                renderer.onSurfaceAvailable(SurfaceContainer(Surface(texture), w, h, 200))
                shadowOf(context.mainLooper).idleFor(100, TimeUnit.MILLISECONDS)
                val display = virtual().single()
                assertEquals(id, display.displayId)
                @Suppress("DEPRECATION")
                val size = Point().also(display::getRealSize)
                assertEquals(Point(w, h), size)
            }
            renderer.onSurfaceDestroyed(SurfaceContainer(Surface(texture), 300, 480, 200))
            shadowOf(context.mainLooper).idleFor(100, TimeUnit.MILLISECONDS)
            assertTrue(virtual().isEmpty())
        } finally {
            owner.moveTo(Lifecycle.State.DESTROYED)
            texture.release()
        }
    }

    @Test
    @Config(application = AutoLyricsApp::class)
    fun `歌詞が動くはずなのに描画が止まると、同じ仮想ディスプレイのままつなぎ直す`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val displays = context.getSystemService(DisplayManager::class.java)
        fun virtual() = displays.displays.filter { it.name == "AutoLyricsCarDisplay" }
        val log = context.appContainer.carDisplayLog.entries
        fun reconnects() = log.value.count { "つなぎ直す" in it }
        val owner = FakeLifecycleOwner()
        owner.moveTo(Lifecycle.State.RESUMED)
        var moving = false
        val renderer = LyricsSurfaceRenderer(
            owner.lifecycle,
            VirtualDisplaySurfaceHostFactory(context, context.appContainer, lyricsMoving = { moving }),
        )
        val texture = SurfaceTexture(1)
        try {
            renderer.onSurfaceAvailable(SurfaceContainer(Surface(texture), 800, 480, 160))
            shadowOf(context.mainLooper).idleFor(10, TimeUnit.SECONDS)
            val id = virtual().single().displayId
            // 歌詞がない曲や一時停止中は、描画がなくても正常。
            assertEquals(0, reconnects())

            moving = true
            shadowOf(context.mainLooper).idleFor(6, TimeUnit.SECONDS)
            assertEquals(1, reconnects())
            assertEquals(id, virtual().single().displayId)
            assertFalse(log.value.any { "失敗" in it })

            // 止まったままでも、間隔を延ばして試し続ける。
            shadowOf(context.mainLooper).idleFor(60, TimeUnit.SECONDS)
            assertTrue("${reconnects()}", reconnects() in 3..5)

            renderer.onSurfaceDestroyed(SurfaceContainer(Surface(texture), 800, 480, 160))
            val before = reconnects()
            shadowOf(context.mainLooper).idleFor(120, TimeUnit.SECONDS)
            assertEquals(before, reconnects())
            assertTrue(virtual().isEmpty())
        } finally {
            owner.moveTo(Lifecycle.State.DESTROYED)
            texture.release()
        }
    }

    @Test
    fun `動いている間はつなぎ直さず、止まるたびに短い間隔から試す`() {
        val stall = StallDetector()
        var frames = 0L
        repeat(10) {
            frames += 120
            assertFalse(stall.check(frames, expected = true))
        }
        assertTrue(stall.moving)
        // 作り直した直後の2コマだけでは、動いているとみなさない。
        frames += 2
        assertFalse(stall.check(frames, true))
        assertFalse(stall.moving)
        assertTrue(stall.check(frames, true))
        repeat(3) { assertFalse(stall.check(frames, true)) }
        assertTrue(stall.check(frames, true))
        // 再び動けば、間隔は元に戻る。
        frames += 120
        assertFalse(stall.check(frames, true))
        assertFalse(stall.check(frames, true))
        assertTrue(stall.check(frames, true))
        // 一時停止中は数えない。
        repeat(100) { assertFalse(stall.check(frames, false)) }
    }

    @Test
    fun `SurfaceViewTreeOwnersはViewへ各種Ownerを付与し破棄時にViewModelStoreをクリアする`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val view = View(context)
        val owners = SurfaceViewTreeOwners()
        owners.attachTo(view)

        assertSame(owners, view.findViewTreeLifecycleOwner())
        assertSame(owners, view.findViewTreeSavedStateRegistryOwner())
        assertSame(owners, view.findViewTreeViewModelStoreOwner())
        assertEquals(Lifecycle.State.CREATED, owners.lifecycle.currentState)

        val vm = ViewModelProvider(owners)[TestViewModel::class.java]
        assertFalse(vm.cleared)

        owners.moveTo(Lifecycle.State.RESUMED)
        assertEquals(Lifecycle.State.RESUMED, owners.lifecycle.currentState)

        owners.destroy()
        assertEquals(Lifecycle.State.DESTROYED, owners.lifecycle.currentState)
        assertTrue(vm.cleared)
    }

    private class FakeLifecycleOwner : LifecycleOwner {
        private val registry = LifecycleRegistry(this)
        override val lifecycle: Lifecycle get() = registry
        fun moveTo(state: Lifecycle.State) {
            registry.currentState = state
        }
    }

    private class FakeSurfaceHost(
        val width: Int,
        val height: Int,
        val dpi: Int,
        initialState: Lifecycle.State,
    ) : SurfaceHost {
        var lastState: Lifecycle.State = initialState
        var released: Boolean = false
        val updates = mutableListOf<Triple<Int, Int, Int>>()

        override fun update(surfaceContainer: SurfaceContainer) {
            updates += Triple(surfaceContainer.width, surfaceContainer.height, surfaceContainer.dpi)
        }

        override fun setLifecycleState(state: Lifecycle.State) {
            lastState = state
        }

        override fun release() {
            released = true
        }
    }

    class TestViewModel : ViewModel() {
        var cleared = false
        override fun onCleared() {
            cleared = true
        }
    }
}
