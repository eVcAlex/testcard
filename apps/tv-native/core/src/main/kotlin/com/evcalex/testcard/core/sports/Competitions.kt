package com.evcalex.testcard.core.sports

/**
 * How the Sports tab shows a competition: its name, the country (or region) it belongs to, a short mark for the rail and its sport.
 * Keyed like the leagues of `TidyKnowledge.kt`; "other" holds games whose competition the names do not say.
 */
class Competition(val key: String, val name: String, val country: String, val mark: String, val sport: String)

const val OTHER_COMPETITION = "other"

/** The sports the tab's chips offer, in their order. */
val SPORTS: List<String> = listOf(
    "Football", "American football", "Basketball", "Ice hockey", "Baseball", "Fighting", "Motorsport", "Rugby", "Cricket", "Darts",
    "Golf", "Tennis", "Other",
)

private val USA = "USA" to "USA"
private val WORLD = "World" to "WLD"

private fun c(key: String, name: String, where: Pair<String, String>, sport: String) = Competition(key, name, where.first, where.second, sport)

val COMPETITIONS: Map<String, Competition> = listOf(
    c("nfl", "NFL", USA, "American football"),
    c("ncaaf", "College Football", USA, "American football"),
    c("nba", "NBA", USA, "Basketball"),
    c("wnba", "WNBA", USA, "Basketball"),
    c("ncaab", "College Basketball", USA, "Basketball"),
    c("mlb", "MLB", USA, "Baseball"),
    c("milb", "MiLB", USA, "Baseball"),
    c("nhl", "NHL", USA, "Ice hockey"),
    c("mls", "MLS", USA, "Football"),
    c("epl", "Premier League", "England" to "ENG", "Football"),
    c("championship", "Championship", "England" to "ENG", "Football"),
    c("league-one", "League One", "England" to "ENG", "Football"),
    c("league-two", "League Two", "England" to "ENG", "Football"),
    c("fa-cup", "FA Cup", "England" to "ENG", "Football"),
    c("efl-cup", "Carabao Cup", "England" to "ENG", "Football"),
    c("scottish-premiership", "Scottish Premiership", "Scotland" to "SCO", "Football"),
    c("scottish-championship", "Scottish Championship", "Scotland" to "SCO", "Football"),
    c("scottish-cup", "Scottish Cup", "Scotland" to "SCO", "Football"),
    c("scottish-league-cup", "Scottish League Cup", "Scotland" to "SCO", "Football"),
    c("laliga", "La Liga", "Spain" to "ESP", "Football"),
    c("seriea", "Serie A", "Italy" to "ITA", "Football"),
    c("bundesliga", "Bundesliga", "Germany" to "GER", "Football"),
    c("ligue1", "Ligue 1", "France" to "FRA", "Football"),
    c("uefa", "UEFA competitions", "Europe" to "EUR", "Football"),
    c("primeira-liga", "Primeira Liga", "Portugal" to "POR", "Football"),
    c("eredivisie", "Eredivisie", "Netherlands" to "NED", "Football"),
    c("super-lig", "Süper Lig", "Turkey" to "TUR", "Football"),
    c("belgian-pro-league", "Belgian Pro League", "Belgium" to "BEL", "Football"),
    c("saudi-pro-league", "Saudi Pro League", "Saudi Arabia" to "KSA", "Football"),
    c("liga-mx", "Liga MX", "Mexico" to "MEX", "Football"),
    c("brasileirao", "Brasileirão", "Brazil" to "BRA", "Football"),
    c("liga-profesional", "Liga Profesional", "Argentina" to "ARG", "Football"),
    c("f1", "Formula 1", WORLD, "Motorsport"),
    c("motorsport", "Motorsport", WORLD, "Motorsport"),
    c("ufc", "UFC", WORLD, "Fighting"),
    c("boxing", "Boxing", WORLD, "Fighting"),
    c("wrestling", "Wrestling", WORLD, "Fighting"),
    c("tennis", "Tennis", WORLD, "Tennis"),
    c("golf", "Golf", WORLD, "Golf"),
    c("cricket", "Cricket", WORLD, "Cricket"),
    c("rugby", "Rugby", WORLD, "Rugby"),
    c("afl", "AFL", "Australia" to "AUS", "Rugby"),
    c("darts", "Darts", WORLD, "Darts"),
    c("highschool", "High School Sports", USA, "Other"),
    c(OTHER_COMPETITION, "Other events", "" to "", "Other"),
).associateBy { it.key }

/** The competition a game is filed under; one the names say nothing about is "Other events". */
fun competitionOf(event: SportsEvent): Competition = COMPETITIONS[event.league ?: OTHER_COMPETITION] ?: COMPETITIONS.getValue(OTHER_COMPETITION)

/** The favourite competitions a new viewer starts with, by the country their TV is set to; they change them from there. */
fun defaultFavourites(country: String?): List<String> = when (country?.uppercase()) {
    "GB", "UK", "IE" -> listOf("epl", "championship", "scottish-premiership", "uefa")
    "US", "CA" -> listOf("nfl", "nba", "nhl", "mlb", "ncaaf")
    else -> listOf("uefa")
}
