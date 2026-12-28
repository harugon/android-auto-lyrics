package com.harugon.autolyrics.core.model

/** 再生中の楽曲。プレーヤーが公開していない項目は推測せずnullのまま保持する。 */
data class Track(
    val sourcePackage: String,
    val title: String,
    val artist: String?,
    val album: String? = null,
    val durationMs: Long? = null,
    val sourceMediaId: String? = null,
    val trackNumber: Int? = null,
) {
    /**
     * キャッシュ・手動選択・時刻補正を結び付けるキー。
     *
     * MEDIA_IDに固定値を入れるプレーヤーでも別の曲と混同しないよう、IDがある場合も曲名とアーティストを含める。
     * IDがない場合は、同名の別バージョンを区別するため曲長（秒）を加える。
     */
    val key: String = buildList {
        add(sourcePackage)
        add(sourceMediaId?.takeIf { it.isNotBlank() }?.let { "id=$it" } ?: "meta")
        add(TextNormalizer.normalize(title))
        add(TextNormalizer.normalize(artist.orEmpty()))
        if (sourceMediaId.isNullOrBlank()) {
            add(TextNormalizer.normalize(album.orEmpty()))
            add(durationMs?.let { (it + 500) / 1000 }?.toString().orEmpty())
        }
    }.joinToString("\u001F")
}
