package com.evcalex.testcard.core.normalise

import java.util.Locale

/** `splitTitle.ts`, `titleKey.ts` and `genres.ts`: film and series titles told apart, and the genre labels. */
class TitleParts(val title: String, val year: String?, val is4k: Boolean)

/** "4K-TOP - ", and the pipe form most panels use: "EN| ", "EN |", "4K-EN|". */
private val PREFIX = Regex("^([A-Z0-9][A-Z0-9+&]*(?:-[A-Z0-9+&]+)*)(?:[$WS]+-[$WS]+|[$WS]*\\|[$WS]*)")
private val YEAR = Regex("[$WS]*\\(([0-9]{4})\\)[$WS]*\\z")
private val COUNTRY = Regex("[$WS]*\\([A-Z]{2,3}\\)[$WS]*\\z")
/** The year written after a dash instead of in brackets, as many panels do: "Heat - 1995". */
private val DASH_YEAR = Regex("[$WS]+-[$WS]+((?:19|20)[0-9]{2})[$WS]*\\z")
/** A trailing tag in square brackets: "[MULTI-SUB]", "[4K]", "[EVENT ONLY]". */
private val BRACKET_TAG = Regex("[$WS]*\\[([^\\[\\]]*)\\][$WS]*\\z")
private val FOUR_K = Regex("\\b4K\\b", RegexOption.IGNORE_CASE)

/** The trailing country and bracket tags taken off, in whatever order they come; whether one said 4K. */
private fun dropTrailingTags(text: String): Pair<String, Boolean> {
    var rest = text
    var is4k = false
    while (true) {
        val bracket = BRACKET_TAG.find(rest)
        if (bracket != null && bracket.range.first > 0) {
            if (FOUR_K.containsMatchIn(bracket.groupValues[1])) is4k = true
            rest = rest.substring(0, bracket.range.first)
            continue
        }
        val country = COUNTRY.find(rest)
        if (country != null && country.range.first > 0) {
            rest = rest.substring(0, country.range.first)
            continue
        }
        return rest to is4k
    }
}
private val RANK = Regex("^[0-9]{1,3}\\.[$WS]+")
/** JS's /[^a-z0-9À-￿]+/g works on UTF-16 units, so an astral character (a surrogate pair) is kept; Java's regex would see one code point above ￿ and drop it. */
private fun keyWords(text: String): String {
    val out = StringBuilder()
    var gap = false
    for (c in text) {
        if (c in 'a'..'z' || c in '0'..'9' || c >= 'À') {
            if (gap) out.append(' ')
            gap = false
            out.append(c)
        } else gap = true
    }
    return if (gap) out.append(' ').toString() else out.toString()
}

fun splitTitle(name: String): TitleParts {
    var rest = name.jsTrim()
    var is4k = false
    val prefix = PREFIX.find(rest)
    if (prefix != null && prefix.groupValues[1].length <= 12) {
        is4k = "4K" in prefix.groupValues[1]
        rest = rest.substring(prefix.value.length)
    }
    val before = dropTrailingTags(rest)
    rest = before.first
    var year: String? = null
    val yearMatch = YEAR.find(rest) ?: DASH_YEAR.find(rest)
    if (yearMatch != null) {
        year = yearMatch.groupValues[1]
        rest = rest.substring(0, yearMatch.range.first)
    }
    // A tag can sit before the year too: "Dune [4K] (2021)".
    val after = dropTrailingTags(rest)
    rest = after.first
    return TitleParts(rest.jsTrim().ifEmpty { name.jsTrim() }, year, is4k || before.second || after.second)
}

/** The leading chart rank ("42. Dune") removed, as the key and the version search both do. */
fun withoutRank(title: String): String = title.replaceFirst(RANK, "")

fun titleKey(name: String): String {
    val parts = splitTitle(name)
    val bare = withoutRank(parts.title)
    return "${keyWords(bare.lowercase(Locale.ROOT)).jsTrim()}|${parts.year ?: ""}"
}

fun isDatedTitle(name: String): Boolean = splitTitle(name).year != null

/**
 * The list with later copies of a title dropped: the first met is kept, but a 4K copy takes the place of one that is
 * not. Undated names are all kept unless [undated] is set, which is for series (a series' name is the show itself).
 */
fun <T> dedupeTitles(rows: List<T>, nameOf: (T) -> String, limit: Int = Int.MAX_VALUE, undated: Boolean = false): List<T> {
    val kept = HashMap<String, Int>() // key -> where its copy sits in `out`
    val out = ArrayList<T>()
    for (row in rows) {
        if (undated || isDatedTitle(nameOf(row))) {
            val key = titleKey(nameOf(row))
            val at = kept[key]
            if (at != null) {
                if (splitTitle(nameOf(row)).is4k && !splitTitle(nameOf(out[at])).is4k) out[at] = row
                continue
            }
            kept[key] = out.size
        }
        out += row
        if (out.size >= limit) break
    }
    return out
}

val GENRE_LABELS: Map<String, String> = mapOf(
    "sports" to "Sports",
    "kids" to "Kids & family",
    "news" to "News",
    "documentary" to "Documentary",
    "music" to "Music",
    "reality" to "Reality & lifestyle",
    "comedy" to "Comedy",
    "drama" to "Drama",
    "action" to "Action & adventure",
    "horror" to "Horror & thriller",
    "scifi" to "Sci-fi & fantasy",
    "romance" to "Romance",
    "animation" to "Animation & anime",
    "holiday" to "Holiday",
    "crime" to "Crime & mystery",
)

/**
 * The streaming services that get a row of their own on the Movies and Series pages, keyed by classifyCategory's
 * `service`. Sports services (DAZN, ESPN) are left out: their categories are live events, not a catalogue.
 */
val SERVICE_LABELS: Map<String, String> = mapOf(
    "netflix" to "Netflix",
    "disney+" to "Disney+",
    "prime" to "Prime Video",
    "apple" to "Apple TV+",
    "hbo" to "HBO",
    "paramount+" to "Paramount+",
    "peacock" to "Peacock",
    "hulu" to "Hulu",
    "discovery+" to "Discovery+",
    "viaplay" to "Viaplay",
    "osn+" to "OSN+",
    "showtime" to "Showtime",
    "nickelodeon" to "Nickelodeon",
    "sky" to "Sky",
    "bbc" to "BBC",
)

/**
 * A provider's genre words for one title ("Crime, Mystery", "Sci-Fi &amp; Fantasy", "Drame") turned into the keys of
 * [GENRE_LABELS]. Each word is matched whole after lower-casing, so an unknown word is simply dropped.
 */
private val TITLE_GENRE_WORDS: Map<String, String> = mapOf(
    "drama" to "drama", "drame" to "drama", "dramma" to "drama", "soap" to "drama",
    "comedy" to "comedy", "comédie" to "comedy", "comedia" to "comedy", "commedia" to "comedy", "komedi" to "comedy", "sitcom" to "comedy",
    "action" to "action", "adventure" to "action", "aventure" to "action", "aventura" to "action", "war" to "action", "western" to "action",
    "sci-fi" to "scifi", "science fiction" to "scifi", "science-fiction" to "scifi", "fantasy" to "scifi", "fantastique" to "scifi",
    "animation" to "animation", "anime" to "animation", "animasyon" to "animation",
    "documentary" to "documentary", "documentaire" to "documentary", "documental" to "documentary", "belgesel" to "documentary", "history" to "documentary",
    "crime" to "crime", "crimen" to "crime", "mystery" to "crime", "mystère" to "crime", "misterio" to "crime", "gizem" to "crime",
    "horror" to "horror", "thriller" to "horror", "suspense" to "horror",
    "reality" to "reality", "talk" to "reality",
    "kids" to "kids", "family" to "kids", "children" to "kids",
    "news" to "news",
    "romance" to "romance", "romantic" to "romance",
    "music" to "music", "musical" to "music",
)

private val TITLE_GENRE_SPLIT = Regex("[,/|&;]| and ")

/**
 * The genre keys of one series, from the genre text Xtream's get_series list gives each title, stored the way
 * `series.genres` holds them: space-separated with a space at each end (" drama crime "), so `LIKE '% crime %'` finds
 * one. Null when none is recognised. Port of `titleGenres` in genres.ts.
 */
fun titleGenres(raw: String?): String? {
    if (raw == null) return null
    val keys = ArrayList<String>()
    for (word in raw.lowercase(Locale.ROOT).replace("&amp;", "&").split(TITLE_GENRE_SPLIT)) {
        val key = TITLE_GENRE_WORDS[word.jsTrim()] ?: continue
        if (key !in keys) keys += key
    }
    return if (keys.isEmpty()) null else " ${keys.joinToString(" ")} "
}

class GenreOption(val genre: String, val label: String, val count: Int)

/** The genres present in a list of categories, biggest first; empty unless there are at least two. */
fun genreOptions(categories: List<Pair<String?, Int>>): List<GenreOption> {
    val totals = LinkedHashMap<String, Int>()
    for ((genre, count) in categories) {
        if (genre == null || genre !in GENRE_LABELS) continue
        totals[genre] = (totals[genre] ?: 0) + count
    }
    val options = totals.map { (genre, count) -> GenreOption(genre, GENRE_LABELS.getValue(genre), count) }
        .sortedWith(compareByDescending<GenreOption> { it.count }.thenBy(java.text.Collator.getInstance(Locale.ENGLISH)) { it.label })
    return if (options.size >= 2) options else emptyList()
}
