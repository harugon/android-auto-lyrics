package io.github.harugon.autolyrics.core.model

import java.text.Normalizer
import java.util.Locale

/** 検索・照合専用の正規化。画面に表示する文字列には使わない。 */
object TextNormalizer {
    private val whitespace = Regex("\\s+")

    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFKC)
            .lowercase(Locale.ROOT)
            .replace('’', '\'')
            .replace('‘', '\'')
            .replace('“', '"')
            .replace('”', '"')
            .replace(whitespace, " ")
            .trim()
}
