package io.github.harugon.autolyrics.core.lyrics

import io.github.harugon.autolyrics.core.model.LyricsRecord
import io.github.harugon.autolyrics.core.model.TextNormalizer
import io.github.harugon.autolyrics.core.model.Track
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class ScoredCandidate(
    val record: LyricsRecord,
    val score: Int,
    /** ライブ版・リミックスなど、明らかに別バージョンと分かる。 */
    val versionConflict: Boolean,
    val durationDiffMs: Long?,
)

sealed interface MatchDecision {
    data class Accepted(val record: LyricsRecord) : MatchDecision
    data class NeedsSelection(val candidates: List<ScoredCandidate>) : MatchDecision
    data object None : MatchDecision
}

/** LRCLIBの候補を採点し、自動採用できるか判断する。配点は仕様書7.3の初期値。 */
object CandidateMatcher {
    const val AUTO_ACCEPT_SCORE = 90
    const val AUTO_ACCEPT_MARGIN = 10
    const val SAME_DURATION_MS = 3_000L
    private const val ZERO_DURATION_MS = 15_000L
    private const val PLAUSIBLE_SCORE = 50

    fun score(track: Track, record: LyricsRecord): ScoredCandidate {
        val diff = track.durationMs?.let { a -> record.durationMs?.let { b -> abs(a - b) } }
        val total = titleScore(track.title, record.title) +
            artistScore(track.artist, record.artist) +
            durationScore(diff) +
            albumScore(track.album, record.album)
        val conflict = versionTags(track.title, track.album) != versionTags(record.title, record.album)
        return ScoredCandidate(record, total.roundToInt(), conflict, diff)
    }

    fun rank(track: Track, records: List<LyricsRecord>): List<ScoredCandidate> =
        records.distinctBy { it.lrclibId }
            .map { score(track, it) }
            .sortedWith(
                compareBy<ScoredCandidate> { it.versionConflict }
                    .thenByDescending { it.score }
                    .thenByDescending { it.record.contentRank }
                    .thenBy { it.durationDiffMs ?: Long.MAX_VALUE },
            )

    fun decide(track: Track, records: List<LyricsRecord>): MatchDecision {
        val ranked = rank(track, records)
        val eligible = ranked.filter {
            !it.versionConflict && it.durationDiffMs != null && it.durationDiffMs <= SAME_DURATION_MS
        }
        val top = eligible.firstOrNull()
        if (top != null && top.score >= AUTO_ACCEPT_SCORE) {
            // LRCLIBには同じ録音がアルバム違いで多数登録されている。それらは競合とみなさず、
            // 別の録音の可能性がある候補とだけ点差を比べる。
            val (same, rivals) = eligible.partition { isSameRecording(top.record, it.record) }
            if (rivals.none { top.score - it.score < AUTO_ACCEPT_MARGIN }) {
                val best = same.filter { it.score >= AUTO_ACCEPT_SCORE }.maxWith(
                    compareBy<ScoredCandidate> { it.record.contentRank }
                        .thenBy { it.score }
                        .thenByDescending { it.durationDiffMs },
                )
                return MatchDecision.Accepted(best.record)
            }
        }
        val plausible = ranked.filter { it.score >= PLAUSIBLE_SCORE }
        return if (plausible.isEmpty()) MatchDecision.None else MatchDecision.NeedsSelection(plausible)
    }

    /** 表記ゆれを吸収した再検索用の曲名。ライブ等のバージョン表記は残す。 */
    fun searchTitle(title: String): String = baseTitle(title)

    /** 再検索用の主アーティスト。 */
    fun primaryArtist(artist: String): String =
        splitArtists(artist).firstOrNull() ?: TextNormalizer.normalize(artist)

    private val LyricsRecord.contentRank: Int
        get() = when {
            hasWords -> 4
            hasSynced -> 3
            hasPlain -> 2
            instrumental -> 1
            else -> 0
        }

    private fun isSameRecording(a: LyricsRecord, b: LyricsRecord): Boolean =
        loose(baseTitle(a.title)) == loose(baseTitle(b.title)) &&
            artistScore(a.artist, b.artist) >= ARTIST_SUBSET

    // ---- 曲名 ----

    private fun titleScore(a: String, b: String): Double {
        val x = TextNormalizer.normalize(a)
        val y = TextNormalizer.normalize(b)
        if (x == y) return 45.0
        if (loose(x) == loose(y)) return 43.0
        if (loose(baseTitle(a)) == loose(baseTitle(b))) return 42.0
        val ratio = similarity(loose(baseTitle(a)), loose(baseTitle(b)))
        return if (ratio >= 0.6) 45 * ratio * 0.8 else 0.0
    }

    private val featGroup = Regex("""\s*[(\[](?:feat\.?|ft\.?|featuring)\s[^)\]]*[)\]]""")
    private val featTail = Regex("""\s+(?:feat\.?|ft\.|featuring)\s.*$""")
    private val remaster =
        Regex("""\s*[-(\[]\s*(?:\d{4}\s+)?(?:digital\s+)?remaster(?:ed)?(?:\s+version)?(?:\s+\d{4})?\s*[)\]]?\s*$""")

    /** 客演表記とリマスター表記だけを除く。録音が異なるLive・Remix等は除かない。 */
    private fun baseTitle(title: String): String {
        val normalized = TextNormalizer.normalize(title)
        return normalized.replace(featGroup, "").replace(remaster, "").replace(featTail, "").trim()
            .ifEmpty { normalized }
    }

    // ---- アーティスト ----

    private const val ARTIST_SUBSET = 33.0
    private val artistSeparator = Regex("""\s*(?:,|、|&|/|;|・|\+|\s(?:x|×|and|with)\s|\s(?:feat\.?|ft\.?|featuring)\s)\s*""")

    private fun splitArtists(artist: String): List<String> =
        TextNormalizer.normalize(artist).removeSuffix(" - topic")
            .split(artistSeparator).filter { it.isNotBlank() }

    private fun artistScore(a: String?, b: String?): Double {
        if (a.isNullOrBlank() || b.isNullOrBlank()) return 0.0
        val x = TextNormalizer.normalize(a).removeSuffix(" - topic")
        val y = TextNormalizer.normalize(b).removeSuffix(" - topic")
        if (x == y || loose(x) == loose(y)) return 35.0
        val setA = splitArtists(a).map(::loose).toSet()
        val setB = splitArtists(b).map(::loose).toSet()
        if (setA == setB) return 35.0
        if (setA.containsAll(setB) || setB.containsAll(setA)) return ARTIST_SUBSET
        val ratio = similarity(loose(x), loose(y))
        return if (ratio >= 0.7) 35 * ratio * 0.8 else 0.0
    }

    // ---- 曲長・アルバム ----

    private fun durationScore(diffMs: Long?): Double = when {
        diffMs == null -> 0.0
        diffMs <= SAME_DURATION_MS -> 15.0
        diffMs >= ZERO_DURATION_MS -> 0.0
        else -> 15.0 * (ZERO_DURATION_MS - diffMs) / (ZERO_DURATION_MS - SAME_DURATION_MS)
    }

    private fun albumScore(a: String?, b: String?): Double =
        if (!a.isNullOrBlank() && !b.isNullOrBlank() && loose(a) == loose(b)) 5.0 else 0.0

    // ---- バージョン ----

    private enum class Version(pattern: String, val inAlbum: Boolean) {
        LIVE("""\blive\b|ライブ|ライヴ|\bunplugged\b""", true),
        ACOUSTIC("""\bacoustic\b|アコースティック|弾き語り""", true),
        KARAOKE("""\bkaraoke\b|カラオケ|\boff vocal\b|オフボーカル""", true),
        INSTRUMENTAL("""\binstrumentals?\b|インスト""", true),
        COVER("""\bcovers?\b|カバー|カヴァー""", true),
        REMIX("""\bremix(?:ed)?\b|リミックス|\bmix\b""", false),
        EDIT("""\b(?:radio|single|tv|short) (?:edit|size|ver\.?|version)\b|\bextended\b""", false),
        DEMO("""\bdemo (?:version|ver\.?)|[(\[-]\s*demo\b""", false),
        SPEED("""\bsped up\b|\bslowed\b|\bnightcore\b""", true);

        val regex = Regex(pattern)
    }

    private fun versionTags(title: String, album: String?): Set<Version> {
        val t = TextNormalizer.normalize(title)
        val a = TextNormalizer.normalize(album.orEmpty())
        return Version.entries.filterTo(mutableSetOf()) {
            it.regex.containsMatchIn(t) || (it.inAlbum && it.regex.containsMatchIn(a))
        }
    }

    // ---- 文字列 ----

    /** 記号と空白を無視した比較用。記号だけの曲名は元のまま比べる。 */
    private fun loose(text: String): String {
        val normalized = TextNormalizer.normalize(text)
        return normalized.filter { it.isLetterOrDigit() }.ifEmpty { normalized }
    }

    private fun similarity(a: String, b: String): Double {
        val longest = max(a.length, b.length)
        if (longest == 0) return 0.0
        var previous = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val current = IntArray(b.length + 1)
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = min(min(current[j - 1] + 1, previous[j] + 1), previous[j - 1] + cost)
            }
            previous = current
        }
        return 1.0 - previous[b.length].toDouble() / longest
    }
}
