package com.evcalex.testcard.core.db

import androidx.sqlite.SQLiteConnection
import com.evcalex.testcard.core.nowMs

/**
 * What Home leads with (native TV only): live TV (the channels you watch, then what is on now) or films and series (where you left
 * off, then what is new). [Auto] picks by what the profile has been watching lately.
 */
enum class HomeFocus(val id: String, val label: String) {
    Auto("auto", "Automatic"),
    Live("live", "Live TV"),
    Watch("watch", "Films & series");

    companion object {
        fun of(id: String?): HomeFocus = entries.firstOrNull { it.id == id } ?: Auto
    }
}

/** Kept with the profile, beside its caption and audio choices (see `PROFILE_META_KEYS`). */
const val HOME_FOCUS_KEY = "ui:home"

/** How far back [Auto] looks. */
const val HOME_FOCUS_DAYS = 14

fun SQLiteConnection.readHomeFocus(): HomeFocus =
    try { HomeFocus.of(one("SELECT value FROM schema_meta WHERE key = ?", HOME_FOCUS_KEY) { it.getText(0) }) } catch (_: Exception) { HomeFocus.Auto }

fun SQLiteConnection.writeHomeFocus(focus: HomeFocus) {
    if (focus == HomeFocus.Auto) run("DELETE FROM schema_meta WHERE key = ?", HOME_FOCUS_KEY)
    else run("INSERT OR REPLACE INTO schema_meta (key, value) VALUES (?, ?)", HOME_FOCUS_KEY, focus.id)
}

/**
 * The focus Home is drawn with: the choice, or for [HomeFocus.Auto] whichever the profile has played more of in the last
 * [HOME_FOCUS_DAYS] days, channels against films and shows. Live TV when it is even, and for a new profile, since a channel
 * is the quickest thing to start.
 */
fun SQLiteConnection.resolveHomeFocus(chosen: HomeFocus = readHomeFocus(), now: Long = nowMs()): HomeFocus {
    if (chosen != HomeFocus.Auto) return chosen
    val since = now - HOME_FOCUS_DAYS * 24L * 60 * 60 * 1000
    val channels = one("SELECT COUNT(*) FROM recents WHERE played_at >= ?", since) { it.getLong(0) } ?: 0L
    val titles = (one("SELECT COUNT(*) FROM movie_recents WHERE played_at >= ?", since) { it.getLong(0) } ?: 0L) +
        (one("SELECT COUNT(*) FROM series_recents WHERE played_at >= ?", since) { it.getLong(0) } ?: 0L)
    return if (titles > channels) HomeFocus.Watch else HomeFocus.Live
}
