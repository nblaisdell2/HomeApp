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
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class BlockWindowsTest {
    private val zone = ZoneId.of("America/New_York")
    private fun d(s: String) = LocalDate.parse(s)
    private fun millis(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private val daily = Recurrence(Frequency.DAILY, startsOn = d("2026-11-01"))

    private fun blocking(
        from: LocalTime? = LocalTime.of(6, 0),
        until: LocalTime? = LocalTime.of(9, 0),
        rule: Recurrence? = daily,
        dueDate: LocalDate? = null,
        id: String = "t1",
    ) = TodoEntity(
        id = id, title = "Morning routine", type = TodoType.NEED, enforcement = Enforcement.BLOCKING,
        enforceStart = from, enforceEnd = until, dueDate = dueDate, modifiedAt = 1,
    ).withRecurrence(rule)

    private fun row(date: LocalDate?, status: OccurrenceStatus = OccurrenceStatus.OPEN, releasedAt: Long? = null, todoId: String = "t1") =
        TodoOccurrenceEntity(
            id = TodoIds.occurrence(todoId, date), todoId = todoId, occurrenceDate = date, status = status,
            completedAt = if (status == OccurrenceStatus.DONE) 0L else null, releasedAt = releasedAt, modifiedAt = 1,
        )

    @Test
    fun `a daily window is open between its times, and next is tomorrow after it ends`() {
        val t = blocking()
        val open = nextBlockWindow(t, emptyList(), millis("2026-11-29T07:00"), zone)!!
        assertEquals(BlockWindow("t1", d("2026-11-29"), millis("2026-11-29T06:00"), millis("2026-11-29T09:00")), open)
        assertEquals(true, open.isOpen(millis("2026-11-29T07:00")))
        val before = nextBlockWindow(t, emptyList(), millis("2026-11-29T05:00"), zone)!!
        assertEquals(false, before.isOpen(millis("2026-11-29T05:00")))
        assertEquals(millis("2026-11-29T06:00"), before.startMillis)
        assertEquals(d("2026-11-30"), nextBlockWindow(t, emptyList(), millis("2026-11-29T09:00"), zone)?.date)
    }

    @Test
    fun `completing, skipping or overriding today's occurrence ends today's block`() {
        val t = blocking()
        val now = millis("2026-11-29T07:00")
        for (r in listOf(row(d("2026-11-29"), OccurrenceStatus.DONE), row(d("2026-11-29"), OccurrenceStatus.SKIPPED), row(d("2026-11-29"), releasedAt = 1))) {
            assertEquals(d("2026-11-30"), nextBlockWindow(t, listOf(r), now, zone)?.date)
        }
    }

    @Test
    fun `a window past midnight belongs to the day it starts and is open after midnight`() {
        val t = blocking(from = LocalTime.of(22, 0), until = LocalTime.of(2, 0))
        val w = nextBlockWindow(t, emptyList(), millis("2026-11-30T01:00"), zone)!!
        assertEquals(d("2026-11-29"), w.date)
        assertEquals(millis("2026-11-30T02:00"), w.endMillis)
        assertEquals(true, w.isOpen(millis("2026-11-30T01:00")))
    }

    @Test
    fun `only scheduled days block`() {
        val weekdays = Recurrence(Frequency.WEEKLY, weekdays = Recurrence.WEEKDAYS, startsOn = d("2026-11-02"))
        // 2026-11-29 is a Sunday.
        assertEquals(DayOfWeek.SUNDAY, d("2026-11-29").dayOfWeek)
        val w = nextBlockWindow(blocking(rule = weekdays), emptyList(), millis("2026-11-29T07:00"), zone)!!
        assertEquals(d("2026-11-30"), w.date)
    }

    @Test
    fun `a one-off with a due date blocks that day only`() {
        val t = blocking(rule = null, dueDate = d("2026-12-01"))
        assertEquals(millis("2026-12-01T06:00"), nextBlockWindow(t, emptyList(), millis("2026-11-29T07:00"), zone)?.startMillis)
        assertNull(nextBlockWindow(t, emptyList(), millis("2026-12-01T09:00"), zone))
        assertNull(nextBlockWindow(t, listOf(row(null, OccurrenceStatus.DONE)), millis("2026-11-29T07:00"), zone))
    }

    @Test
    fun `a one-off without a date blocks every day until done, and an override lasts one window`() {
        val t = blocking(rule = null)
        val now = millis("2026-11-29T07:00")
        assertEquals(millis("2026-11-29T06:00"), nextBlockWindow(t, emptyList(), now, zone)?.startMillis)
        val overriddenToday = row(null, releasedAt = millis("2026-11-29T06:30"))
        assertEquals(millis("2026-11-30T06:00"), nextBlockWindow(t, listOf(overriddenToday), now, zone)?.startMillis)
        // Yesterday's override doesn't release today.
        val overriddenYesterday = row(null, releasedAt = millis("2026-11-28T06:30"))
        assertEquals(millis("2026-11-29T06:00"), nextBlockWindow(t, listOf(overriddenYesterday), now, zone)?.startMillis)
        assertNull(nextBlockWindow(t, listOf(row(null, OccurrenceStatus.DONE)), now, zone))
    }

    @Test
    fun `no window, not blocking, or deleted means no block`() {
        val now = millis("2026-11-29T07:00")
        assertNull(nextBlockWindow(blocking(from = null), emptyList(), now, zone))
        assertNull(nextBlockWindow(blocking().copy(enforcement = Enforcement.ALARM), emptyList(), now, zone))
        assertNull(nextBlockWindow(blocking().copy(deleted = true), emptyList(), now, zone))
    }

    @Test
    fun `openBlocks lists the open ones, ending soonest first`() {
        val now = millis("2026-11-29T07:00")
        val long = blocking(id = "long", until = LocalTime.of(10, 0))
        val short = blocking(id = "short", until = LocalTime.of(8, 0))
        val later = blocking(id = "later", from = LocalTime.of(18, 0), until = LocalTime.of(20, 0))
        assertEquals(listOf("short", "long"), openBlocks(listOf(long, short, later), emptyList(), now, zone).map { it.todoId })
    }

    @Test
    fun `the block trigger is the window start, in the past while it's open`() {
        val t = blocking()
        assertEquals(
            Trigger("t1", TriggerKind.BLOCK, d("2026-11-29"), millis("2026-11-29T06:00")),
            nextTrigger(t, emptyList(), millis("2026-11-29T07:00"), zone),
        )
        assertEquals(millis("2026-11-30T06:00"), nextTrigger(t, emptyList(), millis("2026-11-29T09:30"), zone)?.atMillis)
    }
}
