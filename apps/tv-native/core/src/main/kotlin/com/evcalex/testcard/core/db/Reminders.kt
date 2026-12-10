package com.evcalex.testcard.core.db

import androidx.sqlite.SQLiteConnection

/** A programme the viewer asked to be told about when it starts. This device's own list, not synced. */
data class Reminder(val channelId: String, val channelName: String, val title: String, val start: Long, val end: Long) {
    val key: String get() = "$channelId@$start"
}

/** Kept in `schema_meta` as one line per reminder: a handful at most, so a table of its own would only add a migration. */
private const val REMINDERS_KEY = "ui:reminders"
private const val FIELD = "\u001f"

/** The reminders, soonest first; any for a programme that has ended are left out. */
fun SQLiteConnection.readReminders(now: Long): List<Reminder> {
    val text = one("SELECT value FROM schema_meta WHERE key = ?", REMINDERS_KEY) { it.getText(0) } ?: return emptyList()
    return text.lineSequence().mapNotNull { line ->
        val parts = line.split(FIELD)
        if (parts.size != 5) return@mapNotNull null
        val start = parts[3].toLongOrNull() ?: return@mapNotNull null
        val end = parts[4].toLongOrNull() ?: return@mapNotNull null
        Reminder(parts[0], parts[1], parts[2], start, end)
    }.filter { it.end > now }.sortedBy { it.start }.toList()
}

private fun SQLiteConnection.writeReminders(reminders: List<Reminder>) {
    // Names and titles come from the provider: the separators are taken out so a line always splits back into five.
    fun clean(text: String) = text.replace(FIELD, " ").replace('\n', ' ').replace('\r', ' ')
    val text = reminders.joinToString("\n") { listOf(clean(it.channelId), clean(it.channelName), clean(it.title), it.start, it.end).joinToString(FIELD) }
    run("INSERT OR REPLACE INTO schema_meta (key, value) VALUES (?, ?)", REMINDERS_KEY, text)
}

/** Adds a reminder (one per programme), dropping those that have ended. */
fun SQLiteConnection.addReminder(reminder: Reminder, now: Long) {
    writeReminders(readReminders(now).filter { it.key != reminder.key } + reminder)
}

/** Takes a reminder away, by its [Reminder.key]. */
fun SQLiteConnection.removeReminder(key: String, now: Long) {
    writeReminders(readReminders(now).filter { it.key != key })
}

/** How long before a programme starts its reminder shows. */
const val REMIND_BEFORE_MS = 60_000L

/** The reminders due now: starting within [REMIND_BEFORE_MS], or started but less than half over (the app was opened late). */
fun dueReminders(reminders: List<Reminder>, now: Long): List<Reminder> =
    reminders.filter { now >= it.start - REMIND_BEFORE_MS && now < it.start + (it.end - it.start) / 2 }
