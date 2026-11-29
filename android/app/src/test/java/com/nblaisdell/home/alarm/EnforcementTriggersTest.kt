package com.nblaisdell.home.alarm

import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.Frequency
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.Recurrence
import com.nblaisdell.home.data.todo.TodoType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class EnforcementTriggersTest {
    private val zone = ZoneId.of("America/New_York")
    private fun d(s: String) = LocalDate.parse(s)
    private fun millis(s: String, z: ZoneId = zone) = LocalDateTime.parse(s).atZone(z).toInstant().toEpochMilli()

    private fun todo(
        enforcement: Enforcement = Enforcement.ALARM,
        dueTime: LocalTime? = LocalTime.of(7, 0),
        dueDate: LocalDate? = null,
        rule: Recurrence? = null,
    ) = TodoEntity(
        id = "t1", title = "Wake up", type = TodoType.NEED, dueDate = dueDate, dueTime = dueTime,
        enforcement = enforcement, modifiedAt = 1,
    ).withRecurrence(rule)

    private fun row(
        date: LocalDate?,
        status: OccurrenceStatus = OccurrenceStatus.OPEN,
        releasedAt: Long? = null,
        deleted: Boolean = false,
    ) = TodoOccurrenceEntity(
        id = TodoIds.occurrence("t1", date), todoId = "t1", occurrenceDate = date, status = status,
        completedAt = if (status == OccurrenceStatus.DONE) 0L else null, releasedAt = releasedAt,
        modifiedAt = 1, deleted = deleted,
    )

    private val daily = Recurrence(Frequency.DAILY, startsOn = d("2026-11-01"))

    @Test
    fun `a one-off alarm fires at its due date and time`() {
        val t = todo(dueDate = d("2026-12-01"))
        val trigger = nextTrigger(t, emptyList(), millis("2026-11-29T12:00"), zone)
        assertEquals(Trigger("t1", TriggerKind.ALARM, null, millis("2026-12-01T07:00")), trigger)
    }

    @Test
    fun `a one-off that has passed, or has no date or time, never fires`() {
        val now = millis("2026-12-01T07:00")
        assertNull(nextTrigger(todo(dueDate = d("2026-12-01")), emptyList(), now, zone))
        assertNull(nextTrigger(todo(dueDate = null), emptyList(), now, zone))
        assertNull(nextTrigger(todo(dueDate = d("2026-12-05"), dueTime = null), emptyList(), now, zone))
    }

    @Test
    fun `a done, skipped or dismissed one-off doesn't fire`() {
        val t = todo(dueDate = d("2026-12-01"))
        val now = millis("2026-11-29T12:00")
        assertNull(nextTrigger(t, listOf(row(null, OccurrenceStatus.DONE)), now, zone))
        assertNull(nextTrigger(t, listOf(row(null, OccurrenceStatus.SKIPPED)), now, zone))
        assertNull(nextTrigger(t, listOf(row(null, releasedAt = 5)), now, zone))
        // A tombstoned row (an undone change) is no state at all.
        assertEquals(millis("2026-12-01T07:00"), nextTrigger(t, listOf(row(null, releasedAt = 5, deleted = true)), now, zone)?.atMillis)
    }

    @Test
    fun `a daily alarm fires today if the time is still ahead, otherwise tomorrow`() {
        val t = todo(rule = daily)
        assertEquals(d("2026-11-29"), nextTrigger(t, emptyList(), millis("2026-11-29T06:59"), zone)?.date)
        assertEquals(d("2026-11-30"), nextTrigger(t, emptyList(), millis("2026-11-29T07:00"), zone)?.date)
    }

    @Test
    fun `occurrences already done or dismissed are skipped`() {
        val t = todo(rule = daily)
        val rows = listOf(row(d("2026-11-30"), OccurrenceStatus.DONE), row(d("2026-12-01"), releasedAt = 1))
        val trigger = nextTrigger(t, rows, millis("2026-11-29T08:00"), zone)
        assertEquals(d("2026-12-02"), trigger?.date)
        assertEquals(millis("2026-12-02T07:00"), trigger?.atMillis)
    }

    @Test
    fun `an open row with a step checked still rings`() {
        val t = todo(rule = daily)
        assertEquals(d("2026-11-30"), nextTrigger(t, listOf(row(d("2026-11-30"))), millis("2026-11-29T08:00"), zone)?.date)
    }

    @Test
    fun `weekly and monthly rules fire on their scheduled days`() {
        val weekly = Recurrence(
            Frequency.WEEKLY, weekdays = Recurrence.mask(listOf(DayOfWeek.WEDNESDAY)), startsOn = d("2026-11-01"),
        )
        assertEquals(d("2026-12-02"), nextTrigger(todo(rule = weekly), emptyList(), millis("2026-11-29T08:00"), zone)?.date)
        val monthly = Recurrence(Frequency.MONTHLY, monthDay = 31, startsOn = d("2026-01-31"))
        assertEquals(d("2026-11-30"), nextTrigger(todo(rule = monthly), emptyList(), millis("2026-11-29T08:00"), zone)?.date)
    }

    @Test
    fun `an ended rule never fires`() {
        val ended = daily.copy(endsOn = d("2026-11-28"))
        assertNull(nextTrigger(todo(rule = ended), emptyList(), millis("2026-11-29T08:00"), zone))
    }

    @Test
    fun `the due time is local wall-clock time, across a DST change`() {
        val t = todo(rule = daily)
        // US clocks fall back on 2026-11-01 and spring forward on 2027-03-14.
        assertEquals(millis("2027-03-14T07:00"), nextTrigger(t, emptyList(), millis("2027-03-13T08:00"), zone)?.atMillis)
        assertEquals(millis("2027-03-15T07:00"), nextTrigger(t, emptyList(), millis("2027-03-14T08:00"), zone)?.atMillis)
    }

    @Test
    fun `a time-zone change moves the alarm to 7 am local in the new zone`() {
        val tokyo = ZoneId.of("Asia/Tokyo")
        val now = millis("2026-11-29T12:00", tokyo)
        assertEquals(millis("2026-11-30T07:00", tokyo), nextTrigger(todo(rule = daily), emptyList(), now, tokyo)?.atMillis)
    }

    @Test
    fun `reminders get their own kind, and none or blocking get no trigger`() {
        val now = millis("2026-11-29T06:00")
        assertEquals(TriggerKind.REMINDER, nextTrigger(todo(Enforcement.REMINDER, rule = daily), emptyList(), now, zone)?.kind)
        assertNull(nextTrigger(todo(Enforcement.NONE, rule = daily), emptyList(), now, zone))
        assertNull(nextTrigger(todo(Enforcement.BLOCKING, rule = daily), emptyList(), now, zone))
    }

    @Test
    fun `a deleted to-do never fires`() {
        assertNull(nextTrigger(todo(rule = daily).copy(deleted = true), emptyList(), millis("2026-11-29T06:00"), zone))
    }

    @Test
    fun `shouldRing stays quiet once the other device completed, skipped or dismissed it (HOME-74)`() {
        val t = todo(rule = daily)
        val day = d("2026-11-29")
        assertTrue(shouldRing(t, null))
        assertTrue(shouldRing(t, row(day)))
        // Silenced elsewhere still rings here (the screen stays up; only the sound stops).
        assertTrue(shouldRing(t, row(day).copy(silencedAt = 1)))
        assertFalse(shouldRing(t, row(day, OccurrenceStatus.DONE)))
        assertFalse(shouldRing(t, row(day, OccurrenceStatus.SKIPPED)))
        assertFalse(shouldRing(t, row(day, releasedAt = 1)))
    }

    @Test
    fun `shouldRing stops when the alarm is removed or the to-do deleted`() {
        assertFalse(shouldRing(todo(Enforcement.REMINDER, rule = daily), null))
        assertFalse(shouldRing(todo(Enforcement.NONE, rule = daily), null))
        assertFalse(shouldRing(todo(rule = daily).copy(deleted = true), null))
        assertFalse(shouldRing(null, null))
    }

    @Test
    fun `needsEnforcement follows the to-do and its occurrence`() {
        val t = todo(rule = daily)
        assertTrue(needsEnforcement(t, null))
        assertTrue(needsEnforcement(t, row(d("2026-11-29"))))
        assertFalse(needsEnforcement(t, row(d("2026-11-29"), OccurrenceStatus.DONE)))
        assertFalse(needsEnforcement(t, row(d("2026-11-29"), releasedAt = 1)))
        assertFalse(needsEnforcement(t.copy(enforcement = Enforcement.NONE), null))
        assertFalse(needsEnforcement(null, null))
    }
}
