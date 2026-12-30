package com.harugon.autolyrics.car

import android.app.Presentation
import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Surface
import android.view.View
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.harugon.autolyrics.AppContainer
import com.harugon.autolyrics.ui.CarLyrics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

internal data class SurfaceInsets(
    val leftPx: Int = 0,
    val topPx: Int = 0,
    val rightPx: Int = 0,
    val bottomPx: Int = 0,
) {
    companion object {
        val Zero = SurfaceInsets()

        fun fromVisibleArea(visibleArea: Rect, width: Int, height: Int): SurfaceInsets {
            // 画面の外を指す範囲は使わない。余白が画面より大きくなり、歌詞が消えてしまう。
            if (visibleArea.isEmpty || !Rect.intersects(visibleArea, Rect(0, 0, width, height))) return Zero
            return SurfaceInsets(
                leftPx = visibleArea.left.coerceIn(0, width),
                topPx = visibleArea.top.coerceIn(0, height),
                rightPx = (width - visibleArea.right).coerceIn(0, width),
                bottomPx = (height - visibleArea.bottom).coerceIn(0, height),
            )
        }
    }
}

internal interface SurfaceHost {
    fun setLifecycleState(state: Lifecycle.State)

    /** 描画を続けたまま、描画先と大きさを差し替える。 */
    fun update(surfaceContainer: SurfaceContainer)
    fun release()
}

internal fun interface SurfaceHostFactory {
    fun create(
        surfaceContainer: SurfaceContainer,
        initialState: Lifecycle.State,
        insets: State<SurfaceInsets>,
    ): SurfaceHost?
}

/**
 * Android AutoのNavigation Surfaceを受け取り、VirtualDisplay + Presentationのライフサイクルを管理する。
 */
internal class LyricsSurfaceRenderer(
    private val lifecycle: Lifecycle,
    private val hostFactory: SurfaceHostFactory,
    private val log: (String) -> Unit = {},
) : SurfaceCallback {
    private data class SurfaceSpec(
        val surface: Surface,
        val width: Int,
        val height: Int,
        val dpi: Int,
    )

    private val insetsState = mutableStateOf(SurfaceInsets.Zero)
    private var visibleArea: Rect? = null
    private var activeSpec: SurfaceSpec? = null
    private var activeHost: SurfaceHost? = null
    private var released = false

    private val lifecycleObserver = LifecycleEventObserver { _, event ->
        if (event == Lifecycle.Event.ON_DESTROY) {
            release()
        } else {
            activeHost?.setLifecycleState(targetLifecycleState())
        }
    }

    init {
        if (lifecycle.currentState == Lifecycle.State.DESTROYED) {
            released = true
        } else {
            lifecycle.addObserver(lifecycleObserver)
        }
    }

    override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
        val surface = surfaceContainer.surface
        if (released) {
            surface?.release()
            return
        }
        log("描画先: 受け取り ${surfaceContainer.width}x${surfaceContainer.height} ${surfaceContainer.dpi}dpi 有効=${surface?.isValid}")
        if (surface == null || surfaceContainer.width <= 0 || surfaceContainer.height <= 0 || surfaceContainer.dpi <= 0) {
            releaseActiveHost()
            surface?.release()
            return
        }
        val spec = SurfaceSpec(surface, surfaceContainer.width, surfaceContainer.height, surfaceContainer.dpi)
        val previous = activeSpec
        val host = activeHost
        if (previous != null && host != null) {
            if (spec == previous) return
            // 同じSurfaceのまま大きさだけが変わることがある。作り直すと、前の仮想ディスプレイが手放す前に
            // 次がつなごうとして失敗しうるため、つないだまま差し替える。
            visibleArea = visibleArea?.takeIf { fitsAfterResize(it, previous, spec) }
            activeSpec = spec
            applyVisibleArea()
            host.update(surfaceContainer)
            if (previous.surface !== surface) previous.surface.release()
            return
        }

        val created = hostFactory.create(surfaceContainer, targetLifecycleState(), insetsState)
        if (created == null) {
            log("描画先: 仮想ディスプレイを作れない")
            surface.release()
            return
        }
        activeSpec = spec
        activeHost = created
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        log("描画先: 破棄")
        // Surfaceはプロセス間通信のたびに別のオブジェクトになるため、受け取ったときのものとは比べられない。
        releaseActiveHost()
        surfaceContainer.surface?.release()
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        if (activeSpec == null) return
        log("描画先: 見える範囲 ${visibleArea.toShortString()}")
        this.visibleArea = Rect(visibleArea)
        applyVisibleArea()
    }

    override fun onStableAreaChanged(stableArea: Rect) {
        log("描画先: 常に見える範囲 ${stableArea.toShortString()}")
    }

    private fun applyVisibleArea() {
        val spec = activeSpec
        val area = visibleArea
        insetsState.value = if (spec == null || area == null) {
            SurfaceInsets.Zero
        } else {
            SurfaceInsets.fromVisibleArea(area, spec.width, spec.height)
        }
    }

    /**
     * 大きさが変わる前に届いた「見える範囲」を、変わった後も使えるか。
     *
     * 前の大きさに対する範囲を広がった画面に使うと、歌詞が画面の一部にしか出なくなる。
     */
    private fun fitsAfterResize(area: Rect, before: SurfaceSpec, after: SurfaceSpec): Boolean {
        if (before.width == after.width && before.height == after.height) return true
        if (!Rect(0, 0, after.width, after.height).contains(area)) return false
        val grew = after.width > before.width || after.height > before.height
        return !grew || !Rect(0, 0, before.width, before.height).contains(area)
    }

    fun release() {
        if (released) return
        released = true
        lifecycle.removeObserver(lifecycleObserver)
        releaseActiveHost()
    }

    private fun releaseActiveHost() {
        val host = activeHost
        val surface = activeSpec?.surface
        activeHost = null
        activeSpec = null
        visibleArea = null
        insetsState.value = SurfaceInsets.Zero
        host?.release()
        // 受け取ったSurfaceは、使い終えたら必ず解放するようSurfaceCallbackで定められている。
        surface?.release()
    }

    private fun targetLifecycleState(): Lifecycle.State =
        lifecycle.currentState.coerceAtLeast(Lifecycle.State.CREATED)
}

/**
 * Presentation上のComposeViewにアタッチするLifecycle / SavedState / ViewModelStoreの所有者。
 */
internal class SurfaceViewTreeOwners : LifecycleOwner, SavedStateRegistryOwner, ViewModelStoreOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)

    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry
    override val viewModelStore: ViewModelStore = ViewModelStore()

    init {
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.currentState = Lifecycle.State.CREATED
    }

    fun attachTo(view: View) {
        view.setViewTreeLifecycleOwner(this)
        view.setViewTreeSavedStateRegistryOwner(this)
        view.setViewTreeViewModelStoreOwner(this)
    }

    fun moveTo(state: Lifecycle.State) {
        if (lifecycleRegistry.currentState == Lifecycle.State.DESTROYED) return
        if (state == Lifecycle.State.DESTROYED) {
            destroy()
            return
        }
        lifecycleRegistry.currentState = state.coerceAtLeast(Lifecycle.State.CREATED)
    }

    fun destroy() {
        if (lifecycleRegistry.currentState == Lifecycle.State.DESTROYED) return
        lifecycleRegistry.currentState = Lifecycle.State.DESTROYED
        viewModelStore.clear()
    }
}

internal class VirtualDisplaySurfaceHostFactory(
    private val context: Context,
    private val container: AppContainer,
) : SurfaceHostFactory {
    override fun create(
        surfaceContainer: SurfaceContainer,
        initialState: Lifecycle.State,
        insets: State<SurfaceInsets>,
    ): SurfaceHost? {
        val surface = surfaceContainer.surface ?: return null
        val log = container.carDisplayLog
        val displayManager = context.getSystemService(DisplayManager::class.java) ?: return null
        val virtualDisplay = displayManager.createVirtualDisplay(
            VIRTUAL_DISPLAY_NAME,
            surfaceContainer.width,
            surfaceContainer.height,
            surfaceContainer.dpi,
            surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
            object : VirtualDisplay.Callback() {
                override fun onPaused() = log.add("仮想ディスプレイ: 一時停止")
                override fun onResumed() = log.add("仮想ディスプレイ: 再開")
                override fun onStopped() = log.add("仮想ディスプレイ: 終了")
            },
            Handler(Looper.getMainLooper()),
        ) ?: return null

        val owners = SurfaceViewTreeOwners()
        owners.moveTo(initialState)
        val dpi = mutableIntStateOf(surfaceContainer.dpi)
        val presentation = try {
            LyricsPresentation(context, virtualDisplay.display, owners) {
                val session by container.coordinator.session.collectAsStateWithLifecycle()
                val settings by container.settings.collectAsStateWithLifecycle()
                val cover by container.cover.collectAsStateWithLifecycle()
                val surfaceInsets = insets.value
                // 画面の密度は、システムの設定変更が届くのを待たず、車から届いた値を使う。
                val density = Density(dpi.intValue / 160f, LocalDensity.current.fontScale)
                val contentPadding = with(density) {
                    PaddingValues.Absolute(
                        left = surfaceInsets.leftPx.toDp(),
                        top = surfaceInsets.topPx.toDp(),
                        right = surfaceInsets.rightPx.toDp(),
                        bottom = surfaceInsets.bottomPx.toDp(),
                    )
                }
                CompositionLocalProvider(LocalDensity provides density) {
                    CarLyrics(session, settings, cover, contentPadding = contentPadding)
                }
            }.also { it.show() }
        } catch (error: RuntimeException) {
            owners.destroy()
            virtualDisplay.release()
            throw error
        }

        val drawing = watchDrawing(presentation)
        presentation.composeView?.addOnLayoutChangeListener { _, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom ->
            if (right - left != oldRight - oldLeft || bottom - top != oldBottom - oldTop) {
                log.add("アプリの描画: 大きさ ${right - left}x${bottom - top}")
            }
        }

        return object : SurfaceHost {
            private var hostReleased = false

            override fun setLifecycleState(state: Lifecycle.State) {
                if (!hostReleased) owners.moveTo(state)
            }

            override fun update(surfaceContainer: SurfaceContainer) {
                if (hostReleased) return
                dpi.intValue = surfaceContainer.dpi
                virtualDisplay.resize(surfaceContainer.width, surfaceContainer.height, surfaceContainer.dpi)
                virtualDisplay.surface = surfaceContainer.surface
            }

            override fun release() {
                if (hostReleased) return
                hostReleased = true
                drawing.cancel()
                presentation.composeView?.disposeComposition()
                owners.destroy()
                presentation.dismiss()
                virtualDisplay.release()
            }
        }
    }

    /**
     * アプリが描き続けているかを記録する。
     *
     * 描いているのに車の画面が止まっていれば、原因はアプリの外にある。描画の合図が止まっても気づけるよう、
     * フレームではなく時間で確かめる。
     */
    private fun watchDrawing(presentation: LyricsPresentation): Job {
        var frames = 0L
        presentation.composeView?.viewTreeObserver?.addOnDrawListener { frames++ }
        return container.scope.launch(Dispatchers.Main) {
            var seen = 0L
            var drawing = false
            while (true) {
                delay(DRAW_CHECK_MS)
                val now = frames != seen
                if (now != drawing) {
                    val playing = container.coordinator.session.value.isActivePlayback()
                    container.carDisplayLog.add("アプリの描画: ${if (now) "動作中" else "停止"}（再生中=$playing、累計${frames}コマ）")
                    drawing = now
                }
                seen = frames
            }
        }
    }

    private companion object {
        const val DRAW_CHECK_MS = 2_000L
        const val VIRTUAL_DISPLAY_NAME = "AutoLyricsCarDisplay"
    }
}

private class LyricsPresentation(
    outerContext: Context,
    display: Display,
    private val owners: SurfaceViewTreeOwners,
    private val content: @Composable () -> Unit,
) : Presentation(outerContext, display, android.R.style.Theme_DeviceDefault_NoActionBar) {
    var composeView: ComposeView? = null
        private set

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window?.decorView?.let(owners::attachTo)
        val view = ComposeView(context).apply {
            owners.attachTo(this)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent(content)
        }
        composeView = view
        setContentView(view)
    }
}
