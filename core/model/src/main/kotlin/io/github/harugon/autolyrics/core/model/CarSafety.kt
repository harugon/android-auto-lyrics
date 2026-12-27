package io.github.harugon.autolyrics.core.model

/** 車載機との接続状態。 */
enum class CarLink { NOT_CONNECTED, CONNECTED, UNKNOWN }

/** 車両の停車状態。公式な手段で確認できない限り[UNKNOWN]とする。 */
enum class ParkedState { PARKED, MOVING, UNKNOWN }

/** 車載での歌詞表示可否を判断する材料。 */
data class CarConditions(
    val link: CarLink = CarLink.UNKNOWN,
    val parked: ParkedState = ParkedState.UNKNOWN,
    /**
     * 同期歌詞の自動切替が車載ホストの公式要件に適合すると確認済みか。
     *
     * 2026年12月時点のCar app quality ST-1は「自動的にスクロールするテキスト」を禁止しているためfalse。
     * 正式に許可されたことを確認するまで変更しないこと。
     */
    val hostPolicyVerified: Boolean = false,
    /** 停車中の動作確認のために、接続中も歌詞を出すか。テスト用ビルドでだけtrueにできる。 */
    val testing: Boolean = false,
)

enum class WidgetMode {
    SYNCED_LYRICS,

    /** 車に接続中の歌詞表示。操作の入り口は設けない。 */
    CAR_LYRICS,
    TRACK_ONLY,
}

object CarSafety {
    /**
     * ウィジェットは端末と車載機で同じ内容が共有され得るため、車載機につながっている間は全インスタンスを制限する。
     * 不明な状態はすべて制限側に倒す。
     */
    fun widgetMode(conditions: CarConditions): WidgetMode = when {
        conditions.link == CarLink.NOT_CONNECTED -> WidgetMode.SYNCED_LYRICS
        conditions.link == CarLink.CONNECTED &&
            conditions.parked == ParkedState.PARKED &&
            conditions.hostPolicyVerified -> WidgetMode.CAR_LYRICS
        conditions.testing && conditions.parked != ParkedState.MOVING -> WidgetMode.CAR_LYRICS
        else -> WidgetMode.TRACK_ONLY
    }
}
