package com.harugon.autolyrics.widget

import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 車載画面の表示が止まった原因を、あとからスマートフォンで調べるための記録。
 *
 * 描画先と画面の状態の変化だけを端末内に残す。曲名や歌詞は記録しない。
 */
class CarDisplayLog(private val file: File, private val now: () -> LocalDateTime = LocalDateTime::now) {
    private val state = MutableStateFlow<List<String>>(emptyList())

    /** 古い順。 */
    val entries: StateFlow<List<String>> = state

    /** 前回までの記録を読み込み、以後の変化を保存する。 */
    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            val saved = try {
                if (file.exists()) file.readLines() else emptyList()
            } catch (_: IOException) {
                emptyList()
            }
            state.update { (saved + it).takeLast(MAX) }
            state.collect {
                try {
                    file.writeText(it.joinToString("\n"))
                } catch (_: IOException) {
                    // 保存できなくても、表示と画面上の記録は続ける。
                }
            }
        }
    }

    fun add(event: String) {
        val line = "${now().format(TIME)} $event"
        state.update { (it + line).takeLast(MAX) }
    }

    private companion object {
        const val MAX = 200
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss.SSS")
    }
}
