package com.harugon.autolyrics.core.playback

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import com.harugon.autolyrics.core.model.PlayState
import com.harugon.autolyrics.core.model.PlaybackSource
import com.harugon.autolyrics.core.model.SessionCandidate
import com.harugon.autolyrics.core.model.SessionSelector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

/** 表示中のプレーヤーに送れる操作。 */
enum class MediaCommand(internal val keyCode: Int) {
    PLAY(KeyEvent.KEYCODE_MEDIA_PLAY),
    PAUSE(KeyEvent.KEYCODE_MEDIA_PAUSE),
    PREVIOUS(KeyEvent.KEYCODE_MEDIA_PREVIOUS),
    NEXT(KeyEvent.KEYCODE_MEDIA_NEXT),
}

/**
 * 他アプリのMediaSessionを監視し、歌詞を表示する対象を1つ選ぶ。
 *
 * 再生の操作は、利用者がボタンを押したときに[send]で行うものだけ。独自のMediaSessionは作らない。
 * 状態はすべてメインスレッドで扱う。
 */
class PlaybackMonitor(private val context: Context) {
    private val manager = context.getSystemService(MediaSessionManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private val sourceState = MutableStateFlow<PlaybackSource>(PlaybackSource.NoPermission)
    private val artState = MutableStateFlow<ArtRequest?>(null)
    private val packagesState = MutableStateFlow<Set<String>>(emptySet())
    private val entries = LinkedHashMap<MediaSession.Token, Entry>()
    private var running = false
    private var fixedPackage: String? = null
    private var current: MediaSession.Token? = null
    private var playCounter = 0L

    val source: StateFlow<PlaybackSource> = sourceState

    /**
     * 選んだ曲のカバーアート。購読されている間だけ読み込む。
     *
     * 曲名が先に、画像が後から届くプレーヤーが多いため、画像がない場合は少し待ってからnullを流す。
     * それまでは前の曲の値が残るので、曲との対応は[Artwork.trackKey]で確かめる。
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    val artwork: Flow<Artwork?> = artState
        .transformLatest { request ->
            val art = request?.let { r -> ArtworkLoader.load(context, r.metadata)?.let { Artwork(r.trackKey, it) } }
            if (art == null) delay(ART_GRACE_MS)
            emit(art)
        }
        .distinctUntilChanged { a, b -> a === b || (a != null && b != null && a.sameAs(b)) }
        .flowOn(Dispatchers.IO)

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

    /**
     * 表示中のプレーヤーにメディアキーを送る。メインスレッドから呼ぶ。
     *
     * 端末全体ではなく対象のセッションに直接送るので、別のアプリが動き出すことはない。
     */
    fun send(command: MediaCommand) {
        val controller = current?.let(entries::get)?.controller ?: return
        for (action in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) {
            controller.dispatchMediaButtonEvent(KeyEvent(action, command.keyCode))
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
            artState.value = null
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
        artState.value = entry?.art
    }

    /** MediaMetadataの比較は画像の違いを見ないため、通知ごとに別の要求として扱う。 */
    private class ArtRequest(val trackKey: String, val metadata: MediaMetadata)

    private inner class Entry(val controller: MediaController) : MediaController.Callback() {
        var track = controller.metadata?.toTrack(controller.packageName)
            private set
        var art = controller.metadata.toArtRequest()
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

        private fun MediaMetadata?.toArtRequest(): ArtRequest? {
            val track = track ?: return null
            return this?.let { ArtRequest(track.key, it) }
        }

        fun close() = controller.unregisterCallback(this)

        override fun onMetadataChanged(metadata: MediaMetadata?) {
            track = metadata?.toTrack(controller.packageName)
            art = metadata.toArtRequest()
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

    private companion object {
        const val ART_GRACE_MS = 800L
    }
}
