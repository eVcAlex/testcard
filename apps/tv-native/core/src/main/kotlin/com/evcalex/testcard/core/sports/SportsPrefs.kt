package com.evcalex.testcard.core.sports

import androidx.sqlite.SQLiteConnection
import com.evcalex.testcard.core.db.one
import com.evcalex.testcard.core.db.run

/** A team the viewer follows: its name as ESPN writes it ("Hull", "Spurs") and its crest. */
data class FollowedTeam(val name: String, val logo: String?)

/**
 * The viewer's Sports choices: the teams they follow, their competitions (null until they change the ones their country starts
 * them with) and whether scores show. A profile's own.
 */
data class SportsPrefs(
    val teams: List<FollowedTeam> = emptyList(),
    val competitions: List<String>? = null,
    val showScores: Boolean = false,
) {
    fun follows(side: String) = teams.any { sameSide(it.name, side) }

    /** Whether one of the viewer's teams plays in the game. */
    fun followsAny(e: SportsEvent) = e.sides?.let { (a, b) -> follows(a) || follows(b) } ?: false

    fun toggleTeam(name: String, logo: String?) =
        if (follows(name)) copy(teams = teams.filterNot { sameSide(it.name, name) }) else copy(teams = teams + FollowedTeam(name, logo))
}

/** Kept in `schema_meta`, a profile's own (see `PROFILE_META_KEYS`). */
const val SPORTS_PREFS_KEY = "ui:sports"
private const val FIELD = "\u001f"

/** One line a setting: "scores", "competitions", then a line a team. */
fun SQLiteConnection.readSportsPrefs(): SportsPrefs {
    val text = one("SELECT value FROM schema_meta WHERE key = ?", SPORTS_PREFS_KEY) { it.getText(0) } ?: return SportsPrefs()
    var prefs = SportsPrefs()
    val teams = ArrayList<FollowedTeam>()
    for (line in text.lineSequence()) {
        val parts = line.split(FIELD)
        when (parts.firstOrNull()) {
            "scores" -> prefs = prefs.copy(showScores = parts.getOrNull(1) == "1")
            "competitions" -> prefs = prefs.copy(competitions = parts.drop(1).filter { it.isNotBlank() })
            "team" -> parts.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { teams += FollowedTeam(it, parts.getOrNull(2)?.ifBlank { null }) }
        }
    }
    return prefs.copy(teams = teams)
}

fun SQLiteConnection.writeSportsPrefs(prefs: SportsPrefs) {
    fun clean(text: String) = text.replace(FIELD, " ").replace('\n', ' ').replace('\r', ' ')
    val lines = buildList {
        add("scores$FIELD${if (prefs.showScores) 1 else 0}")
        prefs.competitions?.let { add((listOf("competitions") + it.map(::clean)).joinToString(FIELD)) }
        for (t in prefs.teams) add(listOf("team", clean(t.name), clean(t.logo ?: "")).joinToString(FIELD))
    }
    run("INSERT OR REPLACE INTO schema_meta (key, value) VALUES (?, ?)", SPORTS_PREFS_KEY, lines.joinToString("\n"))
}

