package com.nblaisdell.home.data.todo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.TUESDAY
import java.time.DayOfWeek.WEDNESDAY
import java.time.LocalDate

class RecurrenceTest {
    private fun d(s: String) = LocalDate.parse(s)

    @Test
    fun `daily every day and every 3 days count from the anchor`() {
        val daily = Recurrence(Frequency.DAILY, startsOn = d("2026-11-28"))
        assertEquals(listOf(d("2026-11-28"), d("2026-11-29"), d("2026-11-30")), daily.datesIn(d("2026-11-20"), d("2026-11-30")))

        val every3 = Recurrence(Frequency.DAILY, interval = 3, startsOn = d("2026-11-28"))
        assertEquals(listOf(d("2026-11-28"), d("2026-12-01"), d("2026-12-04")), every3.datesIn(d("2026-11-28"), d("2026-12-05")))
        assertFalse(every3.isScheduled(d("2026-11-29")))
        assertEquals(d("2026-12-01"), every3.nextAfter(d("2026-11-28")))
        assertEquals(d("2026-12-01"), every3.previousOrSame(d("2026-12-03")))
    }

    @Test
    fun `nothing before startsOn or after endsOn`() {
        val rule = Recurrence(Frequency.DAILY, startsOn = d("2026-12-01"), endsOn = d("2026-12-03"))
        assertNull(rule.previousOrSame(d("2026-11-30")))
        assertEquals(d("2026-12-01"), rule.nextAfter(d("2026-11-01")))
        assertNull(rule.nextAfter(d("2026-12-03")))
        assertEquals(d("2026-12-03"), rule.previousOrSame(d("2027-01-01")))
        assertFalse(rule.isScheduled(d("2026-12-04")))
    }

    @Test
    fun `weekly on Monday, Wednesday and Friday`() {
        val rule = Recurrence(Frequency.WEEKLY, weekdays = Recurrence.mask(listOf(MONDAY, WEDNESDAY, FRIDAY)), startsOn = d("2026-11-25"))
        assertEquals(
            listOf(d("2026-11-25"), d("2026-11-27"), d("2026-11-30"), d("2026-12-02")),
            rule.datesIn(d("2026-11-23"), d("2026-12-02")),
        )
        assertEquals(d("2026-11-30"), rule.nextAfter(d("2026-11-27")))
        assertEquals(d("2026-11-27"), rule.previousOrSame(d("2026-11-29")))
    }

    @Test
    fun `every 2 weeks on Tuesday keeps its parity across a year boundary`() {
        // Anchor on a Thursday: the anchor's week (starting Mon 2026-12-14) is week 0.
        val rule = Recurrence(Frequency.WEEKLY, interval = 2, weekdays = Recurrence.bit(TUESDAY), startsOn = d("2026-12-17"))
        assertFalse(rule.isScheduled(d("2026-12-15"))) // before startsOn, though in week 0
        assertTrue(rule.isScheduled(d("2026-12-29")))
        assertFalse(rule.isScheduled(d("2027-01-05")))
        assertTrue(rule.isScheduled(d("2027-01-12")))
        assertEquals(d("2027-01-12"), rule.nextAfter(d("2026-12-29")))
        assertEquals(d("2026-12-29"), rule.previousOrSame(d("2027-01-11")))
    }

    @Test
    fun `monthly on the 31st clamps to short months without drifting`() {
        val rule = Recurrence(Frequency.MONTHLY, monthDay = 31, startsOn = d("2027-01-01"))
        assertEquals(
            listOf(d("2027-01-31"), d("2027-02-28"), d("2027-03-31"), d("2027-04-30")),
            rule.datesIn(d("2027-01-01"), d("2027-05-01")),
        )
        val leap = Recurrence(Frequency.MONTHLY, monthDay = 31, startsOn = d("2028-02-01"))
        assertEquals(d("2028-02-29"), leap.nextOnOrAfter(d("2028-02-01")))
        assertEquals(d("2027-02-28"), rule.previousOrSame(d("2027-03-30")))
    }

    @Test
    fun `every 3 months counts from the anchor month`() {
        val rule = Recurrence(Frequency.MONTHLY, interval = 3, monthDay = 15, startsOn = d("2026-11-20"))
        // November's 15th is before startsOn; the next is three months on.
        assertEquals(d("2027-02-15"), rule.nextOnOrAfter(d("2026-11-20")))
        assertEquals(d("2027-05-15"), rule.nextAfter(d("2027-02-15")))
        assertNull(rule.previousOrSame(d("2027-02-14")))
    }

    @Test
    fun `nextAfter and previousOrSame agree with isScheduled for a year`() {
        val rules = listOf(
            Recurrence(Frequency.DAILY, interval = 4, startsOn = d("2026-01-03")),
            Recurrence(Frequency.WEEKLY, interval = 3, weekdays = Recurrence.mask(listOf(MONDAY, FRIDAY)), startsOn = d("2026-01-07")),
            Recurrence(Frequency.MONTHLY, interval = 2, monthDay = 30, startsOn = d("2026-01-01")),
        )
        for (rule in rules) {
            val scheduled = generateSequence(d("2026-01-01")) { it.plusDays(1) }.takeWhile { it.year == 2026 }.filter(rule::isScheduled).toList()
            assertEquals(scheduled, rule.datesIn(d("2026-01-01"), d("2026-12-31")))
            for (date in scheduled) assertEquals(date, rule.previousOrSame(date))
            for ((a, b) in scheduled.zipWithNext()) {
                assertEquals(b, rule.nextAfter(a))
                assertEquals(a, rule.previousOrSame(b.minusDays(1)))
            }
        }
    }

    @Test
    fun `describes rules in words`() {
        assertEquals("Every day", Recurrence(Frequency.DAILY, startsOn = d("2026-01-01")).describe())
        assertEquals("Every 3 days", Recurrence(Frequency.DAILY, interval = 3, startsOn = d("2026-01-01")).describe())
        assertEquals("Weekdays", Recurrence(Frequency.WEEKLY, weekdays = Recurrence.WEEKDAYS, startsOn = d("2026-01-01")).describe())
        assertEquals(
            "Every 2 weeks on Mon, Fri",
            Recurrence(Frequency.WEEKLY, interval = 2, weekdays = Recurrence.mask(listOf(MONDAY, FRIDAY)), startsOn = d("2026-01-01")).describe(),
        )
        assertEquals("Monthly on the 1st", Recurrence(Frequency.MONTHLY, monthDay = 1, startsOn = d("2026-01-01")).describe())
        assertEquals("11th", ordinal(11))
        assertEquals("22nd", ordinal(22))
    }

    @Test
    fun `weeks start on Monday`() {
        assertEquals(d("2026-11-23"), d("2026-11-29").startOfWeek()) // Sunday belongs to the week before
        assertEquals(d("2026-11-30"), d("2026-11-30").startOfWeek())
        assertEquals(7, weekOf(d("2026-11-28")).size)
    }
}
