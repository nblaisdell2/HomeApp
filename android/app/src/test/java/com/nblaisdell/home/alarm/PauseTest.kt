package com.nblaisdell.home.alarm

import com.nblaisdell.home.data.local.EnforcementPauseEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.Frequency
import com.nblaisdell.home.data.todo.Recurrence
import com.nblaisdell.home.data.todo.TodoType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class PauseTest {
    private val zone = ZoneId.of("America/New_York")
    private fun d(s: String) = LocalDate.parse(s)
    private fun millis(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private val daily = Recurrence(Frequency.DAILY, startsOn = d("2026-11-01"))
    private val now = millis("2026-11-29T08:00")

    private fun todo(enforcement: Enforcement, time: LocalTime? = LocalTime.of(7, 0)) = TodoEntity(
        id = "t1", title = "Wake up", type = TodoType.NEED, enforcement = enforcement, dueTime = time, modifiedAt = 1,
        enforceStart = if (enforcement == Enforcement.BLOCKING) LocalTime.of(6, 0) else null,
        enforceEnd = if (enforcement == Enforcement.BLOCKING) LocalTime.of(9, 0) else null,
    ).withRecurrence(daily)

    private fun pause(from: String, until: String, reminders: Boolean = false) =
        PauseSpan(millis(from), millis(until), reminders)

    @Test
    fun `pausedAt covers alarms and blocks always, reminders only when included`() {
        val p = listOf(pause("2026-11-29T00:00", "2026-12-01T00:00"))
        val t = millis("2026-11-30T07:00")
        assertTrue(pausedAt(p, t, TriggerKind.ALARM))
        assertTrue(pausedAt(p, t, TriggerKind.BLOCK))
        assertFalse(pausedAt(p, t, TriggerKind.REMINDER))
        assertTrue(pausedAt(listOf(pause("2026-11-29T00:00", "2026-12-01T00:00", reminders = true)), t, TriggerKind.REMINDER))
        // The end is exclusive: enforcement is back at the end instant.
        assertFalse(pausedAt(p, millis("2026-12-01T00:00"), TriggerKind.ALARM))
    }

    @Test
    fun `an alarm inside a pause is skipped to the first one after it`() {
        val p = listOf(pause("2026-11-29T12:00", "2026-12-02T00:00"))
        val trigger = nextTrigger(todo(Enforcement.ALARM), emptyList(), now, zone, p)
        assertEquals(d("2026-12-02"), trigger?.date)
    }

    @Test
    fun `a reminder inside a pause still fires unless the pause includes reminders`() {
        val reminder = todo(Enforcement.REMINDER)
        assertEquals(d("2026-11-30"), nextTrigger(reminder, emptyList(), now, zone, listOf(pause("2026-11-29T12:00", "2026-12-02T00:00")))?.date)
        assertEquals(
            d("2026-12-02"),
            nextTrigger(reminder, emptyList(), now, zone, listOf(pause("2026-11-29T12:00", "2026-12-02T00:00", reminders = true)))?.date,
        )
    }

    @Test
    fun `a fully paused block window is skipped`() {
        val p = listOf(pause("2026-11-29T12:00", "2026-12-01T00:00"))
        val w = nextBlockWindow(todo(Enforcement.BLOCKING), emptyList(), millis("2026-11-29T10:00"), zone, p)!!
        assertEquals(d("2026-12-01"), w.date)
        assertEquals(millis("2026-12-01T06:00"), w.startMillis)
    }

    @Test
    fun `a pause ending mid-window starts the block late`() {
        val p = listOf(pause("2026-11-29T00:00", "2026-11-29T07:30"))
        val w = nextBlockWindow(todo(Enforcement.BLOCKING), emptyList(), millis("2026-11-29T05:00"), zone, p)!!
        assertEquals(millis("2026-11-29T07:30"), w.startMillis)
        assertEquals(millis("2026-11-29T09:00"), w.endMillis)
    }

    @Test
    fun `a pause starting mid-window ends the open block early`() {
        val p = listOf(pause("2026-11-29T08:30", "2026-11-30T00:00"))
        val open = openBlocks(listOf(todo(Enforcement.BLOCKING)), emptyList(), now, zone, p).single()
        assertEquals(millis("2026-11-29T08:30"), open.endMillis)
        // Once it's paused, nothing is open.
        assertTrue(openBlocks(listOf(todo(Enforcement.BLOCKING)), emptyList(), millis("2026-11-29T08:45"), zone, p).isEmpty())
    }

    @Test
    fun `a pause in the middle of a window splits it, and the next part comes after`() {
        val p = listOf(pause("2026-11-29T07:00", "2026-11-29T08:00"))
        val w = nextBlockWindow(todo(Enforcement.BLOCKING), emptyList(), millis("2026-11-29T07:15"), zone, p)!!
        assertEquals(millis("2026-11-29T08:00"), w.startMillis)
        assertEquals(millis("2026-11-29T09:00"), w.endMillis)
    }

    @Test
    fun `cancelled pauses and ones resumed before they began don't count`() {
        val base = EnforcementPauseEntity(
            id = "p", startsAt = millis("2026-11-29T00:00"), endsAt = millis("2026-12-01T00:00"), includeReminders = false,
            reason = "Sick day", modifiedAt = 1,
        )
        assertEquals(1, listOf(base).toSpans().size)
        assertTrue(listOf(base.copy(deleted = true)).toSpans().isEmpty())
        assertTrue(listOf(base.copy(endsAt = base.startsAt)).toSpans().isEmpty())
    }

    @Test
    fun `a resumed pause ends at the resume time`() {
        val resumed = listOf(pause("2026-11-29T00:00", "2026-11-29T07:30"))
        assertNull(activePause(resumed, now))
        assertEquals(d("2026-11-30"), nextTrigger(todo(Enforcement.ALARM), emptyList(), now, zone, resumed)?.date)
    }

    @Test
    fun `unpausedParts handles overlapping and adjacent pauses`() {
        val parts = unpausedParts(
            0, 100,
            listOf(PauseSpan(10, 20, false), PauseSpan(15, 30, false), PauseSpan(30, 40, false), PauseSpan(90, 200, false)),
        )
        assertEquals(listOf(0L to 10L, 40L to 90L), parts)
        assertEquals(listOf(0L to 100L), unpausedParts(0, 100, emptyList()))
        assertTrue(unpausedParts(0, 100, listOf(PauseSpan(-5, 150, false))).isEmpty())
    }
}
