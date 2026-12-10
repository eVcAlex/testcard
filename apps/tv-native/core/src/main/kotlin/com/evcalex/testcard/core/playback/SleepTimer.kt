package com.evcalex.testcard.core.playback

/** What the sleep timer can be set to, in the order pressing it steps through them. */
enum class SleepChoice(val label: String, val minutes: Int?) {
    Off("Off", null),
    Min30("30 min", 30),
    Min60("1 hour", 60),
    Min90("90 min", 90),
    Min120("2 hours", 120),
    EndOfProgramme("End of programme", null);

    /** The next choice; "End of programme" only where there is a programme to end with. */
    fun next(hasProgramme: Boolean): SleepChoice {
        val step = entries[(ordinal + 1) % entries.size]
        return if (step == EndOfProgramme && !hasProgramme) Off else step
    }
}

/** When the picture stops for [choice] set at [now], or null when off (or no programme end is known). */
fun sleepDeadline(choice: SleepChoice, now: Long, programmeEnd: Long?): Long? = when {
    choice == SleepChoice.EndOfProgramme -> programmeEnd?.takeIf { it > now }
    choice.minutes != null -> now + choice.minutes * 60_000L
    else -> null
}

/** The viewer is asked "Still watching?" this long before the timer stops the picture; any key keeps it going. */
const val SLEEP_WARNING_MS = 60_000L

/** What the Sleep key says it is set to: "Off", or the minutes left ("End of programme" says when). */
fun sleepLabel(choice: SleepChoice, at: Long?, now: Long = com.evcalex.testcard.core.nowMs()): String {
    if (choice == SleepChoice.Off || at == null) return "Off"
    val left = Math.max(1L, (at - now + 59_999) / 60_000)
    return if (left >= 60) "${left / 60} h ${left % 60} min left" else "$left min left"
}
