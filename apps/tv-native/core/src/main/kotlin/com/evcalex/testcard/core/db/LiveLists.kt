package com.evcalex.testcard.core.db

import androidx.sqlite.SQLiteConnection
import com.evcalex.testcard.core.epg.isPlaceholderChannelName
import com.evcalex.testcard.core.normalise.sameChannelKey
import java.util.Locale

/**
 * Live TV by country, then by what is on: "UK › Sports", "USA › News". Providers file channels under groups of their own making, often behind
 * a region tag ("EU | UK SPORT", "AM | USA NEWS", "VIP | UFC PPV"), in an order that starts wherever they please (an account notice, empty
 * pay-per-view slots). These lists read the country and the subject out of each group's name and gather the groups that mean the same thing,
 * whatever their quality or region tag, so the viewer picks a country and a subject instead of scrolling the provider's list.
 *
 * Only for the sources the viewer has tidied (`sources.epg_optimise`, "Tidy playlist and improve TV guide"): every other source is
 * shown as its provider files it. Native app only for now: the React Native app still shows the provider's groups (see 02-parity.md, LIVE).
 */

/** What a live list is about, in the order a country's lists are shown. */
enum class LiveTopic(val key: String, val label: String) {
    Entertainment("entertainment", "Entertainment"),
    Sports("sports", "Sports"),
    Events("events", "Live events"),
    News("news", "News"),
    Movies("movies", "Movies"),
    Streaming("streaming", "Streaming"),
    Kids("kids", "Kids"),
    Documentary("documentary", "Documentaries"),
    Music("music", "Music"),
    Local("local", "Local channels"),
    Spanish("spanish", "En Español"),
    AlwaysOn("247", "24/7"),
    Holiday("holiday", "Holiday"),
    International("international", "International"),
}

private val COUNTRY_WORDS = listOf(
    "UNITED KINGDOM" to "UK", "UK" to "UK", "GB" to "UK", "GREAT BRITAIN" to "UK", "USA" to "US", "US" to "US", "UNITED STATES" to "US",
    "CANADA" to "CA", "CA" to "CA", "IRELAND" to "IE", "IE" to "IE", "AUSTRALIA" to "AU", "AU" to "AU", "NEW ZEALAND" to "NZ", "NZ" to "NZ",
    "GERMANY" to "DE", "DE" to "DE", "FRANCE" to "FR", "FR" to "FR", "SPAIN" to "ES", "ES" to "ES", "ITALY" to "IT", "IT" to "IT",
    "NETHERLANDS" to "NL", "NL" to "NL", "PORTUGAL" to "PT", "PT" to "PT", "POLAND" to "PL", "PL" to "PL", "SWEDEN" to "SE", "SE" to "SE",
    "NORWAY" to "NO", "NO" to "NO", "DENMARK" to "DK", "DK" to "DK", "FINLAND" to "FI", "FI" to "FI", "BELGIUM" to "BE", "BE" to "BE",
    "SWITZERLAND" to "CH", "CH" to "CH", "AUSTRIA" to "AT", "AT" to "AT", "GREECE" to "GR", "GR" to "GR", "TURKEY" to "TR", "TR" to "TR",
    "BRAZIL" to "BR", "BR" to "BR", "MEXICO" to "MX", "MX" to "MX", "SOUTH AFRICA" to "ZA", "ZA" to "ZA",
).sortedByDescending { it.first.length }

/** A provider's own name for a country, at the start of [text]: the country code and what follows it, or null. */
private fun leadingCountry(text: String): Pair<String, String>? {
    val upper = text.uppercase(Locale.ROOT)
    for ((word, code) in COUNTRY_WORDS) {
        if (!upper.startsWith(word)) continue
        val rest = text.substring(word.length)
        // A whole word only: "AT&T" is not Austria, "ITV" not Italy.
        if (rest.isEmpty() || rest[0].isWhitespace() || rest[0] in "|:-") return code to rest.trimStart { !it.isLetterOrDigit() }
    }
    return null
}

/** Where a group's subject is read from, and what makes it one; the first that matches wins. */
private val TOPIC_RULES: List<Pair<LiveTopic?, Regex>> = listOf(
    // An account notice or a divider is not a list.
    null to Regex("""\b(?:ACCOU?N?T|ACCOUT|INFO(?:RMATION)?|EXPIR\w*|SUBSCRI\w*)\b"""),
    LiveTopic.Events to Regex("""\bPPV\b|PAY.PER.VIEW"""),
    LiveTopic.Sports to Regex("""\bSPORTS?\b|\bESPN\b(?!\s*\+|\s*PLUS)|\bSKY SPORTS\b|\bTNT SPORTS\b|\bBT SPORT\b|\bDAZN\b"""),
    LiveTopic.Events to Regex("""\bEVENTS?\b|\bESPN\s*(?:\+|PLUS)|\b(?:NFL|NHL|NBA|MLB|MILB|MLS|NCAA[FB]?|OHL|WHL|QMJHL|AHL|BTN|FLO\w*|UFC|WWE|AEW|F1|MOTOGP|DARTS?|EUROLEAGUE|OLYMPICS?|FIFA\w*|UEFA|EPL|EFL|CRICKET|RUGBY|GOLF|TENNIS|BOXING|FOOTBALL|SOCCER|FANDUEL|VICTORY\+?|TRILLER\w*|DIRTVISION|RACING)\b"""),
    LiveTopic.News to Regex("""\bNEWS\b"""),
    LiveTopic.Streaming to Regex("""\b(?:APPLE\s*TV\+?|HBO\s*MAX|HULU|PEACOCK|PARAMOUNT\+?|NETFLIX|DISNEY\+?|PRIME(?: VIDEO)?|STREAMED|STREAMING|MAX)\b"""),
    LiveTopic.Movies to Regex("""\b(?:CINEMA\w*|MOVIES?|FILMS?|HBO)\b"""),
    LiveTopic.Kids to Regex("""\b(?:KIDS?|KIDZ|FAMILY|FAMLIY|CARTOONS?|JUNIOR|CHILDREN)\b"""),
    LiveTopic.Documentary to Regex("""\b(?:DOCUMENTAR\w*|DOCS?|NATURE|HISTORY|SCIENCE)\b"""),
    LiveTopic.Music to Regex("""\b(?:MUSIC|RADIO)\b"""),
    LiveTopic.Local to Regex("""\b(?:LOCALS?|ABC|CBS|NBC|FOX|CW|MY|PBS|SPECTRUM|METV|ION|REGIONAL)\b"""),
    LiveTopic.Spanish to Regex("""\b(?:LATINO|LATINA|UNIVISION|TELEMUNDO|VIX|SPANISH|ESPA[NÑ]OL)\b"""),
    LiveTopic.AlwaysOn to Regex("""24\s*/\s*7|\bON.?DEMAND\b|\bSERIES\b|\bSEREIS\b"""),
    LiveTopic.Holiday to Regex("""\b(?:CHRISTMAS|XMAS|HOLIDAYS?)\b"""),
    LiveTopic.International to Regex("""\b(?:INDIA\w*|ARAB\w*|AFRICA\w*|ASIA\w*|PAKISTAN\w*|TURKISH|POLISH|INTERNATIONAL|WORLD)\b"""),
)

/** A group of the provider's live channels read as a country and a subject. [topic] is null for one that is not a list at all. */
class LiveScope(val country: String?, val topic: LiveTopic?)

/**
 * What a provider's live group is: "EU | UK SPORT" is (UK, Sports), "AM | USA PBS" is (US, Local channels), "VIP | UFC PPV" is (no country,
 * Live events), "Account Information" is no list. A region tag before the bar ("EU", "AM", "VIP") is not a country; the first words after it
 * may be. A group with no other clue is Entertainment ("UK GENERAL"). [tags] are the stored category tags ("ppv").
 */
fun liveScopeOf(rawName: String, tags: String = ""): LiveScope {
    val name = rawName.replace(Regex("""[ \s]+"""), " ").trim()
    val bar = name.indexOfFirst { it == '|' || it == ':' }
    val head = if (bar >= 0) name.substring(0, bar).trim() else ""
    val body = if (bar >= 0) name.substring(bar + 1).trim() else name
    // "UK| SPORT": the part before the bar is the country. "EU | UK SPORT": it is a region tag, and the country follows it.
    val headCountry = leadingCountry(head)?.takeIf { it.second.isBlank() }?.first
    val bodyCountry = if (headCountry == null) leadingCountry(body) else null
    val country = headCountry ?: bodyCountry?.first
    val subject = (if (bodyCountry != null) bodyCountry.second else body).uppercase(Locale.ROOT)
    val text = "${if (headCountry == null) head.uppercase(Locale.ROOT) else ""} $subject ${if (tags.split(" ").contains("ppv")) "PPV" else ""}"
    for ((topic, rule) in TOPIC_RULES) if (rule.containsMatchIn(text)) return LiveScope(country, topic)
    return LiveScope(country, LiveTopic.Entertainment)
}

/** One live list: a country's subject. [id] is `live:<country or ->:<topic>`, with `@<source>` inside one source's section. */
class LiveList(val id: String, val country: String?, val topic: LiveTopic, val count: Int)

private const val LIVE_PREFIX = "live:"

fun liveListId(country: String?, topic: LiveTopic, sourceId: String? = null): String =
    "$LIVE_PREFIX${country ?: "-"}:${topic.key}${if (sourceId != null) "@$sourceId" else ""}"

class LiveListRef(val country: String?, val topic: LiveTopic, val sourceId: String?)

fun parseLiveListId(id: String): LiveListRef? {
    val match = Regex("^live:([^:]+):([^@]+)(?:@(.+))?$").find(id) ?: return null
    val topic = LiveTopic.entries.firstOrNull { it.key == match.groupValues[2] } ?: return null
    return LiveListRef(match.groupValues[1].takeIf { it != "-" }, topic, match.groupValues[3].ifEmpty { null })
}

private class LiveRow(val categoryId: String, val sourceId: String, val categoryRaw: String, val tags: String, val channelId: String, val channelRaw: String, val name: String)

private fun hiddenTag(tags: String) = tags.split(" ").any { it == "junk" || it == "separator" || it == "adult" }

/**
 * Every live channel of the tidied sources shown, with its group, in the provider's order; dividers, empty event slots and hidden or
 * adult groups left out.
 */
private fun SQLiteConnection.liveRows(sourceId: String?): List<LiveRow> = query(
    """SELECT cat.id, cat.source_id, cat.raw_name, cat.tags, c.id, c.raw_name, c.normalised_name
       FROM categories cat JOIN channels c ON c.category_id = cat.id JOIN sources s ON s.id = cat.source_id AND s.epg_optimise = 1
       WHERE ${categoryShown("cat", CategoryKind.Live)} AND ${channelShown("c")}${if (sourceId != null) " AND cat.source_id = ?" else ""}
       ORDER BY cat.rowid, c.rowid""",
    *listOfNotNull(sourceId).toTypedArray(),
) { LiveRow(it.getText(0), it.getText(1), it.getText(2), it.textOrNull(3) ?: "", it.getText(4), it.getText(5), it.getText(6)) }
    .filter { !hiddenTag(it.tags) && !isPlaceholderChannelName(it.channelRaw) }

/** A country's place: the viewer's own first, then the usual English-speaking ones, then by size; groups with no country last. */
private fun countryOrder(preferred: String?, counts: Map<String?, Int>): List<String?> {
    val usual = listOf("UK", "US", "CA", "IE", "AU", "NZ")
    return counts.keys.sortedWith(
        compareBy<String?>({ if (it == null) 2 else if (it == preferred) 0 else 1 }, { usual.indexOf(it ?: "").let { at -> if (at < 0) 99 else at } }, { -(counts[it] ?: 0) }, { it ?: "" }),
    )
}

/**
 * The live lists, a country at a time (the viewer's [preferred] country first; "UK" for a British TV), each country's subjects in
 * [LiveTopic] order. A list counts every channel it shows. A list needs [least] channels: a stray group is not worth a line.
 */
fun SQLiteConnection.listLiveLists(sourceId: String? = null, preferred: String? = null, least: Int = 2): List<LiveList> {
    val counts = LinkedHashMap<Pair<String?, LiveTopic>, Int>()
    val scopes = HashMap<String, LiveScope>()
    for (row in liveRows(sourceId)) {
        val scope = scopes.getOrPut(row.categoryId) { liveScopeOf(row.categoryRaw, row.tags) }
        val topic = scope.topic ?: continue
        val key = scope.country to topic
        counts[key] = (counts[key] ?: 0) + 1
    }
    val byCountry = counts.entries.groupBy({ it.key.first }, { it.key.second to it.value })
    val order = countryOrder(preferred?.let { if (it.equals("GB", true)) "UK" else it.uppercase(Locale.ROOT) }, byCountry.mapValues { (_, v) -> v.sumOf { it.second } })
    return order.flatMap { country ->
        byCountry.getValue(country).filter { it.second >= least }.sortedBy { it.first.ordinal }.map { (topic, count) -> LiveList(liveListId(country, topic, sourceId), country, topic, count) }
    }
}

/**
 * The "on now" rows for a live-first Home (native TV only): the viewer's own country's Entertainment, Sports and News lists, in
 * that order, each list's stations once. Lists the provider does not have are skipped.
 */
fun SQLiteConnection.homeLiveLists(sourceId: String? = null, preferred: String? = null, perList: Int = 24): List<HomeLiveList> {
    val lists = listLiveLists(sourceId, preferred)
    val country = lists.firstOrNull()?.country ?: return emptyList()
    return listOf(LiveTopic.Entertainment, LiveTopic.Sports, LiveTopic.News).mapNotNull { topic ->
        val list = lists.firstOrNull { it.country == country && it.topic == topic } ?: return@mapNotNull null
        val ids = browseLiveListIds(list.id, sourceId, perList, onePerStation = true)
        if (ids.isEmpty()) null else HomeLiveList(list, ids)
    }
}

/** One of Home's on-now rows: the list, and its channels' ids (cheap to keep; the rows are read fresh with [channelsByIds]). */
class HomeLiveList(val list: LiveList, val channelIds: List<String>)

/** Channels by id, in the order asked; ids no longer there are skipped. */
fun SQLiteConnection.channelsByIds(ids: List<String>): List<ChannelRow> {
    val byId = HashMap<String, ChannelRow>()
    for (part in ids.distinct().chunked(500)) {
        for (row in query("SELECT $CHANNEL_COLUMNS FROM channels c WHERE c.id IN (${part.joinToString(",") { "?" }})", *part.toTypedArray()) { it.channelRow() }) byId[row.id] = row
    }
    return ids.mapNotNull { byId[it] }
}

/**
 * The channels of one live list, in the provider's order (which is usually the order people know: BBC One before BBC Two), with each
 * station's other copies (HD, SD, a second feed) straight after its first, so one that will not play has its alternative beside it.
 */
fun SQLiteConnection.browseLiveList(id: String, sourceId: String? = null, limit: Int = 5000): List<ChannelRow> =
    channelsByIds(browseLiveListIds(id, sourceId, limit))

/** [browseLiveList]'s channel ids; with [onePerStation], each station's first copy alone. */
fun SQLiteConnection.browseLiveListIds(id: String, sourceId: String? = null, limit: Int = 5000, onePerStation: Boolean = false): List<String> {
    val ref = parseLiveListId(id) ?: return emptyList()
    val scopes = HashMap<String, LiveScope>()
    val rows = liveRows(ref.sourceId ?: sourceId).filter { row ->
        val scope = scopes.getOrPut(row.categoryId) { liveScopeOf(row.categoryRaw, row.tags) }
        scope.topic == ref.topic && scope.country == ref.country
    }
    val stations = LinkedHashMap<String, MutableList<String>>()
    for (row in rows) stations.getOrPut("${row.sourceId}\u0000${sameChannelKey(row.name)}") { mutableListOf() }.add(row.channelId)
    // A row on Home wants each station once (its first copy), not BBC One, BBC One HD and BBC One SD side by side.
    return (if (onePerStation) stations.values.map { it.first() } else stations.values.flatten()).distinct().take(limit)
}
