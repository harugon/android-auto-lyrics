package io.github.harugon.autolyrics.widget

import android.content.Context
import android.util.Log
import androidx.glance.appwidget.updateAll
import io.github.harugon.autolyrics.core.lyrics.WidgetContent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * 表示内容が変わったときだけウィジェットを更新する。
 *
 * 多くても行の切り替えごとに1回であり、フレーム単位の更新は送らない。動きは[LyricsDocument]がホスト側で描く。更新が追いつかない場合は途中を飛ばして最新だけを送る。
 */
class LyricsWidgetUpdater(
    private val context: Context,
    private val content: Flow<WidgetContent>,
    private val appearance: Flow<Any>,
) {
    fun start(scope: CoroutineScope) {
        scope.launch {
            combine(content, appearance, ::Pair).distinctUntilChanged().conflate().collect {
                try {
                    LyricsWidget().updateAll(context)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // 1回の失敗で以後の更新を止めない。曲名などはログに残さない。
                    Log.w("LyricsWidget", "update failed: ${e.javaClass.simpleName}")
                }
            }
        }
    }
}
