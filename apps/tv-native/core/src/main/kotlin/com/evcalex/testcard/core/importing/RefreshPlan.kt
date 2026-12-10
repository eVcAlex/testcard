package com.evcalex.testcard.core.importing

import java.util.Calendar
import java.util.TimeZone

/** The hour (local time) the overnight refresh is asked for: the TV is idle, and the provider is quiet. */
const val OVERNIGHT_HOUR = 4

/** A source not refreshed for this long is refreshed soon after the app opens (the overnight one was missed: the TV was unplugged). */
const val CATALOGUE_STALE_MS = 36L * 60 * 60 * 1000

/** The next [OVERNIGHT_HOUR] o'clock after [now], at least an hour away, so a refresh just run is not asked again at once. */
fun nextOvernight(now: Long, zone: TimeZone = TimeZone.getDefault(), hour: Int = OVERNIGHT_HOUR): Long {
    val at = Calendar.getInstance(zone).apply {
        timeInMillis = now
        set(Calendar.HOUR_OF_DAY, hour)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    while (at.timeInMillis < now + 60 * 60 * 1000) at.add(Calendar.DAY_OF_MONTH, 1)
    return at.timeInMillis
}

/** Whether a source last refreshed at [lastRefreshedAt] should be refreshed now. A source never loaded is the setup's job, not this. */
fun catalogueStale(lastRefreshedAt: Long?, now: Long): Boolean = lastRefreshedAt != null && now - lastRefreshedAt > CATALOGUE_STALE_MS
