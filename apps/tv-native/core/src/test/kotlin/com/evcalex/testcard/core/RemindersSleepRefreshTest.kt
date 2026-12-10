package com.evcalex.testcard.core

import com.evcalex.testcard.core.db.Reminder
import com.evcalex.testcard.core.db.addReminder
import com.evcalex.testcard.core.db.dueReminders
import com.evcalex.testcard.core.db.readReminders
import com.evcalex.testcard.core.db.removeReminder
import com.evcalex.testcard.core.importing.catalogueStale
import com.evcalex.testcard.core.importing.nextOvernight
import com.evcalex.testcard.core.playback.SleepChoice
import com.evcalex.testcard.core.playback.sleepDeadline
import java.util.Calendar
import java.util.TimeZone
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RemindersSleepRefreshTest {
    private val minute = 60_000L

    @Test
    fun remindersAreKeptSoonestFirstOncePerProgrammeAndDropWhenOver() = runBlocking {
        val db = tempDb()
        val now = 1_000_000_000L
        val late = Reminder("c1", "Channel\u001fOne", "News\nat ten", now + 60 * minute, now + 90 * minute)
        val soon = Reminder("c2", "Two", "Film", now + 10 * minute, now + 120 * minute)
        db.write { c ->
            c.addReminder(late, now)
            c.addReminder(soon, now)
            c.addReminder(soon, now)
        }
        val back = db.read { it.readReminders(now) }
        assertEquals(listOf("c2", "c1"), back.map { it.channelId })
        // Separators in a provider's names cannot break the line apart.
        assertEquals("Channel One", back[1].channelName)
        assertEquals("News at ten", back[1].title)
        db.write { it.removeReminder(soon.key, now) }
        assertEquals(listOf("c1"), db.read { it.readReminders(now) }.map { it.channelId })
        assertTrue(db.read { it.readReminders(now + 91 * minute) }.isEmpty())
    }

    @Test
    fun aReminderIsDueAMinuteBeforeUntilHalfway() {
        val r = Reminder("c", "C", "T", 100 * minute, 160 * minute)
        assertTrue(dueReminders(listOf(r), 98 * minute).isEmpty())
        assertEquals(1, dueReminders(listOf(r), 99 * minute).size)
        assertEquals(1, dueReminders(listOf(r), 129 * minute).size)
        assertTrue(dueReminders(listOf(r), 130 * minute).isEmpty())
    }

    @Test
    fun sleepChoicesStepAndSetADeadline() {
        assertEquals(SleepChoice.Min30, SleepChoice.Off.next(true))
        assertEquals(SleepChoice.EndOfProgramme, SleepChoice.Min120.next(true))
        assertEquals(SleepChoice.Off, SleepChoice.Min120.next(false))
        assertEquals(SleepChoice.Off, SleepChoice.EndOfProgramme.next(true))
        assertEquals(1_000L + 30 * minute, sleepDeadline(SleepChoice.Min30, 1_000L, null))
        assertEquals(5_000L, sleepDeadline(SleepChoice.EndOfProgramme, 1_000L, 5_000L))
        assertNull(sleepDeadline(SleepChoice.EndOfProgramme, 1_000L, null))
        assertNull(sleepDeadline(SleepChoice.Off, 1_000L, 5_000L))
    }

    @Test
    fun theOvernightRefreshIsTheNextFourOClockAtLeastAnHourAway() {
        val zone = TimeZone.getTimeZone("Europe/London")
        fun at(day: Int, hour: Int, min: Int = 0) = Calendar.getInstance(zone).apply { clear(); set(2026, Calendar.MARCH, day, hour, min) }.timeInMillis
        assertEquals(at(10, 4), nextOvernight(at(9, 22), zone))
        assertEquals(at(10, 4), nextOvernight(at(10, 2), zone))
        // Just after a run (or within the hour before it): the next night's.
        assertEquals(at(11, 4), nextOvernight(at(10, 3, 30), zone))
        assertEquals(at(11, 4), nextOvernight(at(10, 4, 5), zone))
        assertFalse(catalogueStale(null, 10L * 24 * 60 * minute))
        assertFalse(catalogueStale(0L, 35 * 60 * minute))
        assertTrue(catalogueStale(0L, 37 * 60 * minute))
    }
}
