package com.harugon.autolyrics.car

import androidx.annotation.DrawableRes
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.CarIcon
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate
import androidx.core.graphics.drawable.IconCompat
import androidx.lifecycle.lifecycleScope
import com.harugon.autolyrics.R
import com.harugon.autolyrics.core.lyrics.LyricsSession
import com.harugon.autolyrics.core.model.PlayState
import com.harugon.autolyrics.core.model.PlaybackSource
import com.harugon.autolyrics.core.playback.MediaCommand
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * 最小限の再生操作だけを持つNavigationTemplateを返す。歌詞本体はSurfaceCallback側で描画する。
 */
internal class LyricsNavigationScreen(
    carContext: CarContext,
    sessionFlow: StateFlow<LyricsSession>,
    private val onCommand: (MediaCommand) -> Unit,
) : Screen(carContext) {
    private var playing: Boolean = sessionFlow.value.isActivePlayback()

    init {
        lifecycleScope.launch {
            sessionFlow
                .map { it.isActivePlayback() }
                .distinctUntilChanged()
                .collect { next ->
                    if (next != playing) {
                        playing = next
                        invalidate()
                    }
                }
        }
    }

    override fun onGetTemplate(): Template {
        val actionStrip = ActionStrip.Builder()
            .addAction(mediaAction(R.drawable.ic_skip_previous) { onCommand(MediaCommand.PREVIOUS) })
            .addAction(
                mediaAction(if (playing) R.drawable.ic_pause else R.drawable.ic_play_arrow) {
                    onCommand(if (playing) MediaCommand.PAUSE else MediaCommand.PLAY)
                },
            )
            .addAction(mediaAction(R.drawable.ic_skip_next) { onCommand(MediaCommand.NEXT) })
            .build()
        return NavigationTemplate.Builder()
            .setActionStrip(actionStrip)
            .build()
    }

    private fun mediaAction(@DrawableRes iconRes: Int, onClick: () -> Unit): Action =
        Action.Builder()
            .setIcon(CarIcon.Builder(IconCompat.createWithResource(carContext, iconRes)).build())
            .setOnClickListener(onClick)
            .build()
}

internal fun LyricsSession.isActivePlayback(): Boolean {
    val state = (source as? PlaybackSource.Active)?.snapshot?.state
    return state == PlayState.PLAYING || state == PlayState.BUFFERING
}
