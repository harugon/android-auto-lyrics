package io.github.harugon.autolyrics.core.playback

import android.content.Context
import androidx.car.app.connection.CarConnection
import androidx.lifecycle.asFlow
import io.github.harugon.autolyrics.core.model.CarConditions
import io.github.harugon.autolyrics.core.model.CarLink
import io.github.harugon.autolyrics.core.model.ParkedState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart

/**
 * 車載機との接続状態を公式のCarConnection APIで監視する。
 *
 * このAPIで分かるのは接続の有無だけで、停車中かどうかは分からない。Android 17の公開APIにも、
 * ウィジェットから停車状態を確認する手段は見つかっていないため、常にUNKNOWNを返す。
 * GPSの速度などからの推測は、公式な確認手段ではないため行わない。
 */
class CarLinkMonitor(context: Context) {
    val conditions: Flow<CarConditions> = CarConnection(context).type.asFlow()
        .map { CarConditions(link = toLink(it), parked = ParkedState.UNKNOWN) }
        .onStart { emit(CarConditions()) }
        .flowOn(Dispatchers.Main)

    companion object {
        internal fun toLink(type: Int): CarLink = when (type) {
            CarConnection.CONNECTION_TYPE_NOT_CONNECTED -> CarLink.NOT_CONNECTED
            CarConnection.CONNECTION_TYPE_NATIVE, CarConnection.CONNECTION_TYPE_PROJECTION -> CarLink.CONNECTED
            else -> CarLink.UNKNOWN
        }
    }
}
