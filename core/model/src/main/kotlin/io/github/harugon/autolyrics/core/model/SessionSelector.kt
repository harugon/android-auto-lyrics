package io.github.harugon.autolyrics.core.model

/** 選択判定に必要な情報だけを取り出したメディアセッション。 */
data class SessionCandidate<T>(
    val id: T,
    val packageName: String,
    val hasTrack: Boolean,
    val state: PlayState,
    /** このセッションが最後に再生状態へ入った順序。大きいほど新しい。未再生は0。 */
    val lastPlayOrder: Long,
)

object SessionSelector {
    fun <T> select(
        sessions: List<SessionCandidate<T>>,
        fixedPackage: String?,
        currentId: T?,
    ): T? {
        val valid = sessions.filter { it.hasTrack }
        val fixed = valid.filter { fixedPackage != null && it.packageName == fixedPackage }
        return pick(fixed, currentId) ?: pick(valid, currentId)
    }

    private fun <T> pick(sessions: List<SessionCandidate<T>>, currentId: T?): T? {
        // 再生中のものがあれば、直近に再生を始めたセッション。
        sessions.filter { it.state == PlayState.PLAYING }
            .maxByOrNull { it.lastPlayOrder }
            ?.let { return it.id }
        // 一時停止中は現在の曲を保持し、他サービスの通知だけでは切り替えない。
        sessions.firstOrNull { it.id == currentId && it.state != PlayState.STOPPED }?.let { return it.id }
        return sessions.filter { it.state != PlayState.STOPPED }
            .maxByOrNull { it.lastPlayOrder }?.id
    }
}
