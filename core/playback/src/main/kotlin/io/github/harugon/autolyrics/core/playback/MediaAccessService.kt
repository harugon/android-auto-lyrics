package io.github.harugon.autolyrics.core.playback

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** MediaSessionを参照する資格を得るためだけのサービス。通知の内容は読まない。 */
class MediaAccessService : NotificationListenerService() {
    override fun onListenerConnected() {
        connectedState.value = true
    }

    override fun onListenerDisconnected() {
        connectedState.value = false
    }

    override fun onDestroy() {
        connectedState.value = false
        super.onDestroy()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) = Unit
    override fun onNotificationRemoved(sbn: StatusBarNotification?) = Unit

    companion object {
        private val connectedState = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = connectedState

        fun component(context: Context) = ComponentName(context, MediaAccessService::class.java)

        fun isGranted(context: Context): Boolean =
            context.getSystemService(NotificationManager::class.java)
                .isNotificationListenerAccessGranted(component(context))
    }
}
