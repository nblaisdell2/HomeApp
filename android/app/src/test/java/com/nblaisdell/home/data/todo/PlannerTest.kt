package com.nblaisdell.home.data.todo

import com.nblaisdell.home.data.local.TimeBudgetEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class PlannerTest {
    private fun d(s: String) = LocalDate.parse(s)
    private val zone = ZoneOffset.UTC
    private val today = d("2026-11-26") // Thursday
    private val week = weekOf(today) // Mon 23 .. Sun 29

    private fun oneOff(id: String, minutes: Int?, due: LocalDate? = null, type: TodoType = TodoType.NEED) =
        TodoEntity(id = id, title = id, type = type, dueDate = due, estimateMinutes = minutes, modifiedAt = 1)

    private fun daily(id: String, minutes: Int, type: TodoType = TodoType.HAVE, target: Int? = null) =
        TodoEntity(id = id, title = id, type = type, estimateMinutes = minutes, weeklyTargetMinutes = target, modifiedAt = 1)
            .withRecurrence(Recurrence(Frequency.DAILY, startsOn = d("2026-11-01")))

    private fun done(todoId: String, date: LocalDate?, on: LocalDate, minutes: Int? = null) = TodoOccurrenceEntity(
        id = TodoIds.occurrence(todoId, date),
        todoId = todoId,
        occurrenceDate = date,
        status = OccurrenceStatus.DONE,
        completedAt = on.atTime(9, 0).toInstant(zone).toEpochMilli(),
        spentMinutes = minutes,
        modifiedAt = 1,
    )

    private fun planned(todoId: String, date: LocalDate?, day: LocalDate) = TodoOccurrenceEntity(
        id = TodoIds.occurrence(todoId, date),
        todoId = todoId,
        occurrenceDate = date,
        plannedDate = day,
        modifiedAt = 1,
    )

    private fun weekday(day: Int, minutes: Int) = TimeBudgetEntity(TodoIds.timeBudget(BudgetScope.WEEKDAY, "$day"), BudgetScope.WEEKDAY, "$day", minutes, 1)
    private fun override(date: String, minutes: Int) = TimeBudgetEntity(TodoIds.timeBudget(BudgetScope.DATE, date), BudgetScope.DATE, date, minutes, 1)
    private fun typeTarget(type: TodoType, minutes: Int) =
        TimeBudgetEntity(TodoIds.timeBudget(BudgetScope.TYPE, type.name.lowercase()), BudgetScope.TYPE, type.name.lowercase(), minutes, 1)

    private fun plan(
        todos: List<TodoEntity>,
        rows: List<TodoOccurrenceEntity> = emptyList(),
        budgets: List<TimeBudgetEntity> = emptyList(),
        dates: List<LocalDate> = week,
    ) = planFor(dates, today, todos, rows, budgets, zone)

    private fun Plan.day(date: String) = days.single { it.date == d(date) }

    @Test
    fun `available hours come from the date override, then the weekday, else unset`() {
        val budgets = listOf(weekday(4, 300), override("2026-11-26", 120))
        assertEquals(120, availableMinutes(d("2026-11-26"), budgets))
        assertEquals(300, availableMinutes(d("2026-12-03"), budgets))
        assertNull(availableMinutes(d("2026-11-27"), budgets))
    }

    @Test
    fun `left is available minus planned, by type, and goes negative when overbooked`() {
        val todos = listOf(
            oneOff("dentist", 60, due = today),
            oneOff("read", 90, due = today, type = TodoType.WANT),
        )
        val day = plan(todos, budgets = listOf(weekday(4, 120)), dates = listOf(today)).day("2026-11-26")
        assertEquals(mapOf(TodoType.NEED to 60, TodoType.HAVE to 0, TodoType.WANT to 90), day.minutesByType)
        assertEquals(150, day.plannedMinutes)
        assertEquals(-30, day.leftMinutes)
        assertTrue(day.overbooked)
    }

    @Test
    fun `recurring to-dos fill every remaining day, past days count only what was done`() {
        val run = daily("run", 30)
        val p = plan(listOf(run), rows = listOf(done("run", d("2026-11-24"), on = d("2026-11-24"), minutes = 25)))
        assertEquals(0, p.day("2026-11-23").plannedMinutes) // missed: counts nowhere
        assertEquals(25, p.day("2026-11-24").plannedMinutes) // done, with the minutes recorded
        assertEquals(0, p.day("2026-11-25").plannedMinutes) // missed
        assertEquals(30, p.day("2026-11-26").plannedMinutes) // today's open one
        assertEquals(30, p.day("2026-11-29").plannedMinutes)
        assertEquals(25 + 4 * 30, p.plannedMinutes)
    }

    @Test
    fun `an overdue one-off counts on today, a done one on the day it was done`() {
        val p = plan(
            listOf(oneOff("bills", 20, due = d("2026-11-20")), oneOff("laundry", 45, due = d("2026-11-27"))),
            rows = listOf(done("laundry", null, on = d("2026-11-25"))),
        )
        assertEquals(20, p.day("2026-11-26").plannedMinutes)
        assertEquals(45, p.day("2026-11-25").plannedMinutes)
        assertEquals(0, p.day("2026-11-27").plannedMinutes)
    }

    @Test
    fun `moving an occurrence to another day moves its minutes`() {
        val run = daily("run", 30)
        val p = plan(listOf(run), rows = listOf(planned("run", d("2026-11-27"), day = d("2026-11-29"))))
        assertEquals(0, p.day("2026-11-27").plannedMinutes)
        assertEquals(60, p.day("2026-11-29").plannedMinutes)
    }

    @Test
    fun `skipped occurrences never count`() {
        val skip = TodoOccurrenceEntity(TodoIds.occurrence("run", today), "run", today, OccurrenceStatus.SKIPPED, modifiedAt = 1)
        assertEquals(0, plan(listOf(daily("run", 30)), rows = listOf(skip), dates = listOf(today)).plannedMinutes)
    }

    @Test
    fun `undated one-offs go to the unplanned tray until planned`() {
        val todo = oneOff("closet", 120)
        assertEquals(listOf("closet"), plan(listOf(todo)).unplanned.map { it.todo.id })
        val p = plan(listOf(todo), rows = listOf(planned("closet", null, day = d("2026-11-28"))))
        assertTrue(p.unplanned.isEmpty())
        assertEquals(120, p.day("2026-11-28").plannedMinutes)
    }

    @Test
    fun `to-dos without an estimate are counted for the hint`() {
        val p = plan(listOf(oneOff("call mom", null, due = today)), dates = listOf(today))
        assertEquals(0, p.plannedMinutes)
        assertEquals(1, p.unestimated)
    }

    @Test
    fun `per to-do targets count only what was done, planned time separately`() {
        val read = daily("read", 30, type = TodoType.WANT, target = 240)
        val p = plan(listOf(read), rows = listOf(done("read", d("2026-11-23"), on = d("2026-11-23"))), dates = listOf(today))
        val target = p.todoTargets.single()
        assertEquals(240, target.targetMinutes)
        assertEquals(30, target.doneMinutes)
        assertEquals(4 * 30, target.plannedMinutes) // Thu-Sun still ahead
        assertFalse(target.onTrack)
        assertEquals(210, target.remainingMinutes)
    }

    @Test
    fun `per type targets cover the whole week even in the Today view`() {
        val p = plan(
            listOf(daily("gym", 60, type = TodoType.HAVE), oneOff("cook", 60, due = d("2026-11-23"), type = TodoType.HAVE)),
            rows = listOf(done("cook", null, on = d("2026-11-23"))),
            budgets = listOf(typeTarget(TodoType.HAVE, 300)),
            dates = listOf(today),
        )
        val have = p.typeTargets.single()
        assertEquals(TodoType.HAVE, have.type)
        assertEquals(60, have.doneMinutes)
        assertEquals(4 * 60, have.plannedMinutes)
        assertTrue(have.onTrack)
    }

    @Test
    fun `week totals add up the days`() {
        val p = plan(listOf(daily("run", 30)), budgets = (1..7).map { weekday(it, 60) })
        assertEquals(7 * 60, p.availableMinutes)
        assertEquals(4 * 30, p.plannedMinutes)
        assertEquals(7 * 60 - 4 * 30, p.leftMinutes)
        assertTrue(p.hoursSet)
        assertFalse(plan(listOf(daily("run", 30))).hoursSet)
    }

    @Test
    fun `formats minutes as hours and minutes`() {
        assertEquals("45m", formatMinutes(45))
        assertEquals("2h", formatMinutes(120))
        assertEquals("1h 30m", formatMinutes(-90))
    }
}
