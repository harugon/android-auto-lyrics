package com.harugon.autolyrics.car

import android.app.Presentation
import android.content.Context
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.view.Display
import android.view.Surface
import android.view.View
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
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

internal data class SurfaceInsets(
    val leftPx: Int = 0,
    val topPx: Int = 0,
    val rightPx: Int = 0,
    val bottomPx: Int = 0,
) {
    companion object {
        val Zero = SurfaceInsets()

        fun fromVisibleArea(visibleArea: Rect, width: Int, height: Int): SurfaceInsets {
            if (visibleArea.isEmpty || width <= 0 || height <= 0) return Zero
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
) : SurfaceCallback {
    private data class SurfaceSpec(
        val surface: Surface,
        val width: Int,
        val height: Int,
        val dpi: Int,
    )

    private val insetsState = mutableStateOf(SurfaceInsets.Zero)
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
        if (released) return
        val surface = surfaceContainer.surface
        if (surface == null || surfaceContainer.width <= 0 || surfaceContainer.height <= 0 || surfaceContainer.dpi <= 0) {
            releaseActiveHost()
            return
        }
        val spec = SurfaceSpec(surface, surfaceContainer.width, surfaceContainer.height, surfaceContainer.dpi)
        if (spec == activeSpec && activeHost != null) return

        releaseActiveHost()
        insetsState.value = SurfaceInsets.Zero
        val created = hostFactory.create(surfaceContainer, targetLifecycleState(), insetsState) ?: return
        activeSpec = spec
        activeHost = created
    }

    override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
        val destroyedSurface = surfaceContainer.surface
        // 既に新しいSurfaceへ切り替わった後に古いSurfaceの破棄通知が遅れて届いた場合は無視する。
        if (activeSpec != null && destroyedSurface != null && activeSpec?.surface !== destroyedSurface) return
        releaseActiveHost()
    }

    override fun onVisibleAreaChanged(visibleArea: Rect) {
        val spec = activeSpec ?: return
        insetsState.value = SurfaceInsets.fromVisibleArea(visibleArea, spec.width, spec.height)
    }

    fun release() {
        if (released) return
        released = true
        lifecycle.removeObserver(lifecycleObserver)
        releaseActiveHost()
    }

    private fun releaseActiveHost() {
        val host = activeHost
        activeHost = null
        activeSpec = null
        insetsState.value = SurfaceInsets.Zero
        host?.release()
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
        val displayManager = context.getSystemService(DisplayManager::class.java) ?: return null
        val virtualDisplay = displayManager.createVirtualDisplay(
            VIRTUAL_DISPLAY_NAME,
            surfaceContainer.width,
            surfaceContainer.height,
            surfaceContainer.dpi,
            surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_PRESENTATION or DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
        ) ?: return null

        val owners = SurfaceViewTreeOwners()
        owners.moveTo(initialState)
        val presentation = try {
            LyricsPresentation(context, virtualDisplay.display, owners) {
                val session by container.coordinator.session.collectAsStateWithLifecycle()
                val settings by container.settings.collectAsStateWithLifecycle()
                val cover by container.cover.collectAsStateWithLifecycle()
                val surfaceInsets = insets.value
                val contentPadding = with(LocalDensity.current) {
                    PaddingValues.Absolute(
                        left = surfaceInsets.leftPx.toDp(),
                        top = surfaceInsets.topPx.toDp(),
                        right = surfaceInsets.rightPx.toDp(),
                        bottom = surfaceInsets.bottomPx.toDp(),
                    )
                }
                CarLyrics(session, settings, cover, contentPadding = contentPadding)
            }.also { it.show() }
        } catch (error: RuntimeException) {
            owners.destroy()
            virtualDisplay.release()
            throw error
        }

        return object : SurfaceHost {
            private var hostReleased = false

            override fun setLifecycleState(state: Lifecycle.State) {
                if (!hostReleased) owners.moveTo(state)
            }

            override fun release() {
                if (hostReleased) return
                hostReleased = true
                presentation.composeView?.disposeComposition()
                owners.destroy()
                presentation.dismiss()
                virtualDisplay.release()
            }
        }
    }

    private companion object {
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
