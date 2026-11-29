package com.nblaisdell.home.data.todo

import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class OccurrencesTest {
    private fun d(s: String) = LocalDate.parse(s)
    private val today = d("2026-11-28")
    private val daily = Recurrence(Frequency.DAILY, startsOn = d("2026-11-01"))

    private fun row(date: LocalDate?, status: OccurrenceStatus, todoId: String = "t1") = TodoOccurrenceEntity(
        id = TodoIds.occurrence(todoId, date),
        todoId = todoId,
        occurrenceDate = date,
        status = status,
        completedAt = if (status == OccurrenceStatus.DONE) 0L else null,
        modifiedAt = 1,
    )

    @Test
    fun `roll forward shows one occurrence due today after missed days, not one per day`() {
        assertEquals(today, openOccurrenceDate(daily, emptyList(), today))
    }

    @Test
    fun `roll forward moves on once today is done or skipped`() {
        assertEquals(d("2026-11-29"), openOccurrenceDate(daily, listOf(row(today, OccurrenceStatus.DONE)), today))
        assertEquals(d("2026-11-29"), openOccurrenceDate(daily, listOf(row(today, OccurrenceStatus.SKIPPED)), today))
    }

    @Test
    fun `finishing the next one early moves on one more`() {
        val rows = listOf(row(today, OccurrenceStatus.DONE), row(d("2026-11-29"), OccurrenceStatus.DONE))
        assertEquals(d("2026-11-30"), openOccurrenceDate(daily, rows, today))
    }

    @Test
    fun `an open row (step checked or plan moved) does not count as acted on`() {
        assertEquals(today, openOccurrenceDate(daily, listOf(row(today, OccurrenceStatus.OPEN)), today))
    }

    @Test
    fun `roll forward between occurrences shows the latest missed one`() {
        val weekly = Recurrence(Frequency.WEEKLY, weekdays = Recurrence.bit(java.time.DayOfWeek.MONDAY), startsOn = d("2026-11-01"))
        // Saturday: Monday the 23rd was missed, so it's still the open (overdue) one.
        assertEquals(d("2026-11-23"), openOccurrenceDate(weekly, emptyList(), today))
        assertEquals(d("2026-11-30"), openOccurrenceDate(weekly, listOf(row(d("2026-11-23"), OccurrenceStatus.DONE)), today))
    }

    @Test
    fun `carry over keeps the earliest missed occurrence until it is done`() {
        val bill = Recurrence(Frequency.MONTHLY, monthDay = 1, startsOn = d("2026-09-01"), carryOver = true)
        val rows = listOf(row(d("2026-09-01"), OccurrenceStatus.DONE))
        assertEquals(d("2026-10-01"), openOccurrenceDate(bill, rows, today))
        val paid = rows + row(d("2026-10-01"), OccurrenceStatus.DONE) + row(d("2026-11-01"), OccurrenceStatus.SKIPPED)
        assertEquals(d("2026-12-01"), openOccurrenceDate(bill, paid, today))
    }

    @Test
    fun `a rule that has ended has no open occurrence`() {
        assertNull(openOccurrenceDate(daily.copy(endsOn = d("2026-11-20")), emptyList(), today))
    }

    @Test
    fun `a rule that starts later opens on its first day`() {
        assertEquals(d("2026-12-07"), openOccurrenceDate(daily.copy(startsOn = d("2026-12-07")), emptyList(), today))
    }

    @Test
    fun `rows for dates no longer on the schedule are ignored`() {
        val weekly = Recurrence(Frequency.WEEKLY, weekdays = Recurrence.bit(java.time.DayOfWeek.SATURDAY), startsOn = d("2026-11-01"))
        // An old Friday row (from before the rule changed) doesn't satisfy Saturday.
        assertEquals(today, openOccurrenceDate(weekly, listOf(row(d("2026-11-27"), OccurrenceStatus.DONE)), today))
    }

    @Test
    fun `a one-off is the current instance until it is done, then shows as done`() {
        val todo = TodoEntity(id = "t1", title = "Dentist", type = TodoType.NEED, dueDate = d("2026-12-03"), modifiedAt = 1)
        val open = currentInstance(todo, emptyList(), today)!!
        assertEquals(OccurrenceStatus.OPEN, open.status)
        assertEquals(TodoIds.occurrence("t1", null), open.id)
        val done = currentInstance(todo, listOf(row(null, OccurrenceStatus.DONE)), today)!!
        assertTrue(done.isDone)
    }

    @Test
    fun `done today lists recurring occurrences completed today`() {
        val todo = TodoEntity(id = "t1", title = "Run", type = TodoType.HAVE, modifiedAt = 1).withRecurrence(daily)
        val noon = today.atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        val rows = listOf(row(today, OccurrenceStatus.DONE).copy(completedAt = noon))
        assertEquals(listOf(today), actedOn(todo, rows, today, ZoneOffset.UTC).map { it.date })
        assertEquals(emptyList<LocalDate?>(), actedOn(todo, rows, today.plusDays(1), ZoneOffset.UTC).map { it.date })
    }

    @Test
    fun `overdue means open and before today`() {
        val todo = TodoEntity(id = "t1", title = "x", type = TodoType.NEED, dueDate = d("2026-11-27"), modifiedAt = 1)
        assertTrue(TodoInstance(todo, todo.dueDate, null).isOverdue(today))
        assertTrue(!TodoInstance(todo, todo.dueDate, row(null, OccurrenceStatus.DONE)).isOverdue(today))
    }
}
