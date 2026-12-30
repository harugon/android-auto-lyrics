package com.harugon.autolyrics

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Rect
import android.graphics.SurfaceTexture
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
import com.harugon.autolyrics.car.SurfaceHost
import com.harugon.autolyrics.car.SurfaceHostFactory
import com.harugon.autolyrics.car.SurfaceInsets
import com.harugon.autolyrics.car.SurfaceViewTreeOwners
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

            // サイズ・DPI変更で旧Hostを解放して再生成する。
            val surface1Again = Surface(texture1)
            val resized = SurfaceContainer(surface1Again, 1280, 720, 240)
            renderer.onSurfaceAvailable(resized)
            assertEquals(2, created.size)
            assertTrue(created[0].released)
            assertFalse(surface1.isValid)
            assertFalse(created[1].released)
            assertEquals(SurfaceInsets.Zero, latestInsets?.value)

            // Sessionライフサイクルの遷移がアクティブHostへ伝わる。
            owner.moveTo(Lifecycle.State.RESUMED)
            assertEquals(Lifecycle.State.RESUMED, created[1].lastState)

            // 破棄の通知では、実機と同じく受け取り時とは別のSurfaceオブジェクトが届く。
            renderer.onSurfaceDestroyed(SurfaceContainer(Surface(texture1), 1280, 720, 240))
            assertTrue(created[1].released)
            assertFalse(surface1Again.isValid)

            // カメラの割り込みなどで破棄された後、新しいSurfaceが届けば作り直す。
            renderer.onSurfaceAvailable(SurfaceContainer(surface2, 1280, 720, 240))
            assertEquals(3, created.size)
            assertEquals(Lifecycle.State.RESUMED, created[2].lastState)
            assertFalse(created[2].released)

            // SessionのON_DESTROYでSurfaceDestroyed未呼び出しでも解放される。
            owner.moveTo(Lifecycle.State.DESTROYED)
            assertTrue(created[2].released)

            // 破棄後は新たなSurfaceを受け付けない。
            renderer.onSurfaceAvailable(SurfaceContainer(Surface(texture2), 800, 480, 160))
            assertEquals(3, created.size)
        } finally {
            surface1.release()
            texture1.release()
            surface2.release()
            texture2.release()
        }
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
