package com.evcalex.testcard.core.sports

import com.evcalex.testcard.core.epg.isPlaceholderChannelName
import com.evcalex.testcard.core.epg.leaguesOf
import java.text.Normalizer
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale

/**
 * What an event channel's name says about the game on it ("Service 12 [NHL: Away vs Home (2026-12-14 19:00:00)]").
 *
 * [service] groups the channels a provider names the same way (the name before the game, numbers left out); its times are all in one
 * zone, which [ServiceZones] works out. [stamp] is the start as written, in that unknown zone; [clock] a bare "7:30 pm" with [clockZone]
 * when the name says one ("ET", "UK"). [sides] are the two teams or fighters in the name's order.
 */
class EventName(
    val service: String,
    val title: String,
    val label: String?,
    val sides: Pair<String, String>?,
    val stamp: LocalDateTime?,
    val clock: LocalTime?,
    val clockZone: String?,
    val leagues: List<String>,
    /** The game text with times taken out, lower case: the same idle text on many slots ("next event soon") is not a game. */
    val body: String,
    /** The stamp says a day but not a time ("2026-12-17 00:00:00"): the game is that day, the time is to be confirmed. */
    val dateOnly: Boolean = false,
) {
    val timed: Boolean get() = stamp != null || clock != null
}

private val TAIL_BRACKET = Regex("""\[([^\[\]]*)\]\s*$""")
private val STAMP = Regex("""\(?\s*(\d{4})-(\d{2})-(\d{2})[ T](\d{2}):(\d{2})(?::(\d{2}))?\s*\)?""")
private val CLOCK = Regex("""(?<![\d:])(\d{1,2})(?:[:.](\d{2}))?\s*([ap])\.?m\.?\b(?:\s*\(?\b(ET|EST|EDT|CT|CST|CDT|MT|PT|PST|PDT|UK|GMT|BST|CET|CEST)\b\)?)?""", RegexOption.IGNORE_CASE)
private val CLOCK_24 = Regex("""(?<![\d:/-])([01]?\d|2[0-3]):([0-5]\d)(?!\d)\s*(?:\(?\b(ET|EST|EDT|CT|CST|CDT|MT|PT|PST|PDT|UK|GMT|BST|CET|CEST)\b\)?)?""", RegexOption.IGNORE_CASE)
/** "Dec 14 -", "Sat 13/12 |": a date leading the game, already said better by the stamp. */
private val DATE_LEAD = Regex("""^(?:(?:mon|tue|wed|thu|fri|sat|sun)[a-z]*\.?\s+)?(?:(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?\s+\d{1,2}|\d{1,2}\s+(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?|\d{1,2}[/.]\d{1,2}(?:[/.]\d{2,4})?)\s*(?:[-|:–]\s*)?""", RegexOption.IGNORE_CASE)
/** "@ Dec 13", "Dec. 14": a date trailing the game. */
private val DATE_TAIL = Regex("""\s*(?:@\s*)?(?:(?:mon|tue|wed|thu|fri|sat|sun)[a-z]*\.?\s+)?(?:jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?\s+\d{1,2}(?:st|nd|rd|th)?\s*$""", RegexOption.IGNORE_CASE)
private val LABEL_LEAD = Regex("""^([^:|]{2,40}?)\s*:\s+(.+)$""")
private val SIDES = Regex("""\s+(?:vs\.?|v\.?|@|x)\s+""", RegexOption.IGNORE_CASE)
private val BRACKET_TAG = Regex("""\[[^\[\]]*\]""")
private val COUNTRY_PREFIX = Regex("""^\s*([A-Za-z]{2,4}(?:-[A-Za-z]{2,4})?)\s*[|:]\s*""")
private val TRAILING_PAREN = Regex("""\s*\([^()]*\)\s*$""")
private val SPACES = Regex("""\s+""")
/** Words that mean the name is a station (a channel numbered like an event slot), not a game. */
private val STATION_ONLY = Regex("""^[\s\W\d]*$""")

private fun clean(text: String) = text.replace(SPACES, " ").trim().trim('-', '|', ':', '–', '_', ',', ' ')

/**
 * Reads an event channel's name, or null when it carries no game: a placeholder or divider, an empty slot, or a station name with
 * neither a time nor two sides. [categoryRaw] helps find the league.
 */
fun parseEventName(rawName: String, categoryRaw: String = ""): EventName? {
    if (isPlaceholderChannelName(rawName)) return null
    val tail = TAIL_BRACKET.find(rawName)
    val bracketed = tail != null && tail.groupValues[1].isNotBlank()
    val head: String
    var body: String
    if (bracketed) {
        head = rawName.substring(0, tail!!.range.first)
        body = tail.groupValues[1]
    } else {
        val prefix = COUNTRY_PREFIX.find(rawName)
        head = prefix?.value ?: ""
        body = if (prefix != null) rawName.substring(prefix.range.last + 1) else rawName
    }
    if (isPlaceholderChannelName(body)) return null

    var stamp: LocalDateTime? = null
    var dateOnly = false
    STAMP.find(body)?.let { m ->
        val (y, mo, d, h, mi) = m.destructured
        dateOnly = h == "00" && mi == "00" && m.groupValues[6].let { it.isEmpty() || it == "00" }
        stamp = runCatching { LocalDateTime.of(y.toInt(), mo.toInt(), d.toInt(), h.toInt(), mi.toInt()) }.getOrNull()
        body = body.removeRange(m.range)
    }
    var clock: LocalTime? = null
    var clockZone: String? = null
    // A clock beside a stamp says the same thing again ("Dec 14 10:00AM ET (2026-12-14 10:00:00)").
    if (stamp != null) CLOCK.find(body)?.let { body = body.removeRange(it.range) }
    if (stamp == null) {
        val ampm = CLOCK.find(body)
        if (ampm != null) {
            val hour = ampm.groupValues[1].toInt()
            val minute = ampm.groupValues[2].ifEmpty { "0" }.toInt()
            val pm = ampm.groupValues[3].equals("p", ignoreCase = true)
            if (hour in 1..12 && minute in 0..59) {
                clock = LocalTime.of(hour % 12 + if (pm) 12 else 0, minute)
                clockZone = ampm.groupValues[4].ifEmpty { null }?.uppercase(Locale.ROOT)
                body = body.removeRange(ampm.range)
            }
        } else if (bracketed || SIDES.containsMatchIn(body)) {
            CLOCK_24.find(body)?.let { m ->
                clock = LocalTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt())
                clockZone = m.groupValues[3].ifEmpty { null }?.uppercase(Locale.ROOT)
                body = body.removeRange(m.range)
            }
        }
    }
    body = clean(body.replace(DATE_LEAD, ""))
    body = clean(body.replace(DATE_LEAD, "").replace(DATE_TAIL, ""))
    if (body.isEmpty() || STATION_ONLY.matches(body) || isPlaceholderChannelName(body)) return null

    var label: String? = null
    var game = body
    LABEL_LEAD.find(body)?.let { m ->
        val lead = clean(m.groupValues[1])
        // "UFC 310: A vs B" keeps its card name; "NHL: A vs B" is a label.
        label = lead
        game = clean(m.groupValues[2])
    }
    game = clean(game.replace(DATE_LEAD, "").replace(DATE_TAIL, ""))
    if (game.isEmpty() || STATION_ONLY.matches(game)) {
        // "Big Fight Night: Dec. 14": the label is the game.
        game = label ?: return null
        label = null
    }
    // A slot carrying several games ("QUC vs SHU • JUS vs NAU") has no two sides: it is one event, its games listed.
    val several = game.contains('•') || SIDES.findAll(game).count() > 1
    if (several) game = clean(game.replace(Regex("""\s*•\s*"""), ", "))
    val split = if (several) emptyList() else SIDES.split(game, limit = 2)
    val sides = if (split.size == 2) {
        // What a provider adds after a bar is not the team ("Castleford Tigers | Rugby League").
        val first = clean(split[0].substringBefore(" | ").replace(TRAILING_PAREN, ""))
        val second = clean(split[1].substringBefore(" | ").replace(TRAILING_PAREN, "").replace(DATE_TAIL, ""))
        if (first.any { it.isLetter() } && second.any { it.isLetter() }) first to second else null
    } else {
        null
    }
    // A name with nothing but words, outside a game bracket, is a station.
    if (!bracketed && sides == null && stamp == null && clock == null) return null

    val title = when {
        sides != null && label != null && !isLeagueOnly(label!!) -> "${label}: ${sides.first} vs ${sides.second}"
        sides != null -> "${sides.first} vs ${sides.second}"
        else -> game.replace(TRAILING_PAREN, "").let(::clean).ifEmpty { game }
    }
    val service = clean(head.replace(BRACKET_TAG, " ").replace(Regex("""\d+"""), " ")).lowercase(Locale.ROOT).replace(SPACES, " ")
    val leagues = leaguesOf("${label ?: ""} $game $head $categoryRaw")
    return EventName(service, title, label, sides, stamp, clock, clockZone, leagues, body.lowercase(Locale.ROOT), dateOnly)
}

/** A label that only names the league ("NHL", "Premier League"), which the league row already says. */
private fun isLeagueOnly(label: String): Boolean {
    val leagues = leaguesOf(label)
    if (leagues.isEmpty()) return false
    return label.split(SPACES).size <= 3 && !label.any { it.isDigit() }
}

private val DIACRITICS = Regex("""\p{M}+""")
private val NOT_WORD = Regex("""[^a-z0-9 ]+""")
private val CLUB_WORDS = setOf("fc", "afc", "cf", "sc", "the", "club", "de", "ac", "ssc", "cd", "as", "us", "rc", "sl", "fk", "sk", "bk", "if")

/** A team's name for matching: lower case, no accents or punctuation, without club words ("Rangers FC" = "rangers"). */
fun sideKey(name: String): String {
    val plain = DIACRITICS.replace(Normalizer.normalize(name.lowercase(Locale.ROOT), Normalizer.Form.NFD), "")
        .replace('&', ' ').replace(NOT_WORD, " ")
    val words = plain.split(' ').filter { it.isNotEmpty() && it !in CLUB_WORDS }
    return words.joinToString(" ").ifEmpty { plain.trim() }
}

/** True when two team names are the same team: equal keys, or one a whole-word start of the other ("Man City" ~ "Manchester City" is not). */
fun sameSide(a: String, b: String): Boolean {
    val x = sideKey(a)
    val y = sideKey(b)
    if (x.isEmpty() || y.isEmpty()) return false
    if (x == y) return true
    val (short, long) = if (x.length <= y.length) x to y else y to x
    return short.length >= 4 && (long.startsWith("$short ") || long.endsWith(" $short"))
}
