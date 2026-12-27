package io.github.harugon.autolyrics.core.playback

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import io.github.harugon.autolyrics.core.model.PlayState
import io.github.harugon.autolyrics.core.model.PlaybackSource
import io.github.harugon.autolyrics.core.model.SessionCandidate
import io.github.harugon.autolyrics.core.model.SessionSelector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * 他アプリのMediaSessionを監視し、歌詞を表示する対象を1つ選ぶ。
 *
 * 読み取りだけを行い、再生の操作や独自のMediaSessionの作成はしない。状態はすべてメインスレッドで扱う。
 */
class PlaybackMonitor(private val context: Context) {
    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val sourceState = MutableStateFlow<PlaybackSource>(PlaybackSource.NoPermission)
    private val packagesState = MutableStateFlow<Set<String>>(emptySet())
    private val entries = LinkedHashMap<MediaSession.Token, Entry>()
    private var running = false
    private var fixedPackage: String? = null
    private var current: MediaSession.Token? = null
    private var playCounter = 0L

    val source: StateFlow<PlaybackSource> = sourceState

    /** 起動後に見つかったプレーヤー。設定画面の選択肢に使う。 */
    val seenPackages: StateFlow<Set<String>> = packagesState

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { update(it.orEmpty()) }

    fun start(scope: CoroutineScope, accessConnected: Flow<Boolean>, fixedPlayer: Flow<String?>) {
        scope.launch(Dispatchers.Main.immediate) {
            fixedPlayer.collect {
                fixedPackage = it
                publish()
            }
        }
        scope.launch(Dispatchers.Main.immediate) {
            accessConnected.collect { if (it) connect() else disconnect() }
        }
    }

    private fun connect() {
        if (running) return
        val component = MediaAccessService.component(context)
        try {
            manager.addOnActiveSessionsChangedListener(sessionsListener, component, handler)
            running = true
            update(manager.getActiveSessions(component))
        } catch (_: SecurityException) {
            // 接続直後に許可が取り消された場合。
            disconnect()
        }
    }

    private fun disconnect() {
        manager.removeOnActiveSessionsChangedListener(sessionsListener)
        entries.values.forEach { it.close() }
        entries.clear()
        current = null
        running = false
        publish()
    }

    private fun update(controllers: List<MediaController>) {
        if (!running) return
        val active = controllers.filter { it.packageName != context.packageName }.associateBy { it.sessionToken }
        (entries.keys - active.keys).forEach { entries.remove(it)?.close() }
        // システムは優先度の高い順に返すため、末尾から登録して先頭を最新扱いにする。
        active.entries.reversed().forEach { (token, controller) ->
            if (token !in entries) entries[token] = Entry(controller)
        }
        packagesState.value += active.values.map { it.packageName }
        publish()
    }

    private fun publish() {
        if (!running) {
            sourceState.value = PlaybackSource.NoPermission
            return
        }
        current = SessionSelector.select(
            entries.map { (token, entry) ->
                SessionCandidate(
                    id = token,
                    packageName = entry.controller.packageName,
                    hasTrack = entry.track != null,
                    state = entry.snapshot.state,
                    lastPlayOrder = entry.lastPlayOrder,
                )
            },
            fixedPackage,
            current,
        )
        val entry = current?.let(entries::get)
        val track = entry?.track
        sourceState.value = if (entry == null || track == null) {
            PlaybackSource.NoSession
        } else {
            PlaybackSource.Active(track, entry.snapshot, entry.isAdvertisement)
        }
    }

    private inner class Entry(val controller: MediaController) : MediaController.Callback() {
        var track = controller.metadata?.toTrack(controller.packageName)
            private set
        var isAdvertisement = controller.metadata?.isAdvertisement() == true
            private set
        var snapshot = controller.playbackState.toSnapshot()
            private set
        var lastPlayOrder = if (snapshot.state == PlayState.PLAYING) ++playCounter else 0L
            private set

        init {
            controller.registerCallback(this, handler)
        }

        fun close() = controller.unregisterCallback(this)

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            track = metadata?.toTrack(controller.packageName)
            isAdvertisement = metadata?.isAdvertisement() == true
            publish()
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) {
            val wasPlaying = snapshot.state == PlayState.PLAYING
            snapshot = state.toSnapshot()
            if (!wasPlaying && snapshot.state == PlayState.PLAYING) lastPlayOrder = ++playCounter
            publish()
        }

        override fun onSessionDestroyed() {
            entries.remove(controller.sessionToken)?.close()
            publish()
        }
    }
}
