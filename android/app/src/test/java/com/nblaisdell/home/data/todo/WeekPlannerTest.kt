package com.nblaisdell.home.data.todo

import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TimeBudgetEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneOffset

class WeekPlannerTest {
    private fun d(s: String) = LocalDate.parse(s)
    private val zone = ZoneOffset.UTC
    private val today = d("2026-11-26") // Thursday
    private val week = weekOf(today) // Mon 23 .. Sun 29

    private fun oneOff(id: String, minutes: Int?, due: LocalDate? = null, type: TodoType = TodoType.NEED) =
        TodoEntity(id = id, title = id, type = type, dueDate = due, estimateMinutes = minutes, modifiedAt = 1)

    private fun daily(id: String, minutes: Int, type: TodoType = TodoType.HAVE) =
        TodoEntity(id = id, title = id, type = type, estimateMinutes = minutes, modifiedAt = 1)
            .withRecurrence(Recurrence(Frequency.DAILY, startsOn = d("2026-11-01")))

    private var nextId = 0
    private fun block(todoId: String, date: String, start: Int, minutes: Int, occurrence: String? = null, deleted: Boolean = false) =
        PlannedBlockEntity(
            id = "b${nextId++}", todoId = todoId, occurrenceDate = occurrence?.let(::d), date = d(date),
            startMinute = start, minutes = minutes, modifiedAt = 1, deleted = deleted,
        )

    private fun budget(scope: BudgetScope, key: String, minutes: Int) =
        TimeBudgetEntity(TodoIds.timeBudget(scope, key), scope, key, minutes, 1)

    private fun grid(
        todos: List<TodoEntity>,
        blocks: List<PlannedBlockEntity> = emptyList(),
        rows: List<TodoOccurrenceEntity> = emptyList(),
        budgets: List<TimeBudgetEntity> = emptyList(),
    ) = weekGrid(week, today, todos, rows, blocks, budgets, zone)

    private fun WeekGrid.day(date: String) = days.single { it.date == d(date) }

    @Test
    fun `snap rounds to the nearest quarter hour`() {
        assertEquals(600, snap(607))
        assertEquals(615, snap(608))
        assertEquals(0, snap(-7))
        assertEquals(1440, snap(1436))
    }

    @Test
    fun `clampBlock keeps a block inside one day with at least 15 minutes`() {
        assertEquals(1425 to 15, clampBlock(1430, 60))
        assertEquals(1380 to 60, clampBlock(1380, 90))
        assertEquals(0 to 15, clampBlock(-30, 5))
        assertEquals(600 to 90, clampBlock(600, 90))
    }

    @Test
    fun `a new block lasts the estimate, else half an hour`() {
        assertEquals(90, defaultBlockMinutes(oneOff("a", 90)))
        assertEquals(30, defaultBlockMinutes(oneOff("b", null)))
        assertEquals(15, defaultBlockMinutes(oneOff("c", 5)))
    }

    @Test
    fun `the day window comes from its settings, else 6am to 11pm, and ignores a backwards one`() {
        val budgets = listOf(
            budget(BudgetScope.DAY_START, "1", 7 * 60),
            budget(BudgetScope.DAY_END, "1", 22 * 60),
            budget(BudgetScope.DAY_START, "2", 23 * 60),
            budget(BudgetScope.DAY_END, "2", 8 * 60),
        )
        assertEquals(DayWindow(420, 1320), dayWindow(DayOfWeek.MONDAY, budgets))
        assertEquals(DayWindow(DEFAULT_DAY_START, DEFAULT_DAY_END), dayWindow(DayOfWeek.TUESDAY, budgets))
        assertEquals(DayWindow(DEFAULT_DAY_START, DEFAULT_DAY_END), dayWindow(DayOfWeek.WEDNESDAY, budgets))
    }

    @Test
    fun `formatClock shows 12-hour times`() {
        assertEquals("12:00am", formatClock(0))
        assertEquals("7:00pm", formatClock(19 * 60))
        assertEquals("12:30pm", formatClock(12 * 60 + 30))
        assertEquals("11:45pm", formatClock(1425))
    }

    @Test
    fun `blocks land on their day, and a placed occurrence leaves the tray`() {
        val todos = listOf(oneOff("taxes", 120), oneOff("dentist", 60, due = d("2026-11-27")))
        val g = grid(todos, blocks = listOf(block("taxes", "2026-11-28", 600, 120)))
        assertEquals(listOf("taxes"), g.day("2026-11-28").blocks.map { it.todo.id })
        assertEquals(listOf("dentist"), g.tray.map { it.todo.id })
        assertEquals(d("2026-11-27"), g.tray.single().day)
        assertEquals(60, g.tray.single().defaultMinutes)
    }

    @Test
    fun `a recurring to-do's occurrences are placed one by one`() {
        val todos = listOf(daily("read", 30))
        val g = grid(todos, blocks = listOf(block("read", "2026-11-27", 19 * 60, 30, occurrence = "2026-11-27")))
        assertEquals(1, g.day("2026-11-27").blocks.size)
        // Today, Saturday and Sunday are still in the tray; Friday is placed; past days aren't offered.
        assertEquals(listOf(d("2026-11-26"), d("2026-11-28"), d("2026-11-29")), g.tray.map { it.day })
    }

    @Test
    fun `one occurrence can have several blocks`() {
        val todos = listOf(oneOff("taxes", 180))
        val g = grid(todos, blocks = listOf(block("taxes", "2026-11-27", 1140, 90), block("taxes", "2026-11-28", 600, 90)))
        assertEquals(1, g.day("2026-11-27").blocks.size)
        assertEquals(1, g.day("2026-11-28").blocks.size)
        assertTrue(g.tray.isEmpty())
        assertEquals(180, g.summary.plannedMinutes)
    }

    @Test
    fun `removed blocks, blocks of deleted to-dos and other weeks' blocks don't show`() {
        val todos = listOf(oneOff("a", 30), oneOff("b", 30))
        val g = grid(
            todos,
            blocks = listOf(
                block("a", "2026-11-27", 600, 30, deleted = true),
                block("gone", "2026-11-27", 600, 30),
                block("b", "2026-12-01", 600, 30),
            ),
        )
        assertTrue(g.days.all { it.blocks.isEmpty() })
        // b is placed (next week), so it's not in this week's tray either.
        assertEquals(listOf("a"), g.tray.map { it.todo.id })
    }

    @Test
    fun `a skipped occurrence's block is left out, and a done one shows as done`() {
        val todos = listOf(daily("read", 30))
        val rows = listOf(
            TodoOccurrenceEntity(
                id = TodoIds.occurrence("read", d("2026-11-27")), todoId = "read", occurrenceDate = d("2026-11-27"),
                status = OccurrenceStatus.SKIPPED, modifiedAt = 1,
            ),
            TodoOccurrenceEntity(
                id = TodoIds.occurrence("read", d("2026-11-26")), todoId = "read", occurrenceDate = d("2026-11-26"),
                status = OccurrenceStatus.DONE, completedAt = today.atTime(20, 0).toInstant(zone).toEpochMilli(), modifiedAt = 1,
            ),
        )
        val g = grid(
            todos,
            rows = rows,
            blocks = listOf(
                block("read", "2026-11-27", 1140, 30, occurrence = "2026-11-27"),
                block("read", "2026-11-26", 1140, 30, occurrence = "2026-11-26"),
            ),
        )
        assertTrue(g.day("2026-11-27").blocks.isEmpty())
        assertTrue(g.day("2026-11-26").blocks.single().done)
    }

    @Test
    fun `overlapping blocks share lanes, and a separate block gets the whole width`() {
        val todos = listOf(oneOff("a", 60), oneOff("b", 60), oneOff("c", 60), oneOff("d", 60))
        val g = grid(
            todos,
            blocks = listOf(
                block("a", "2026-11-27", 600, 60), // 10:00-11:00
                block("b", "2026-11-27", 630, 60), // 10:30-11:30, overlaps a
                block("c", "2026-11-27", 660, 60), // 11:00-12:00, overlaps b only: reuses a's lane
                block("d", "2026-11-27", 780, 60), // 13:00, alone
            ),
        )
        val byTodo = g.day("2026-11-27").blocks.associateBy { it.todo.id }
        assertEquals(0 to 2, byTodo.getValue("a").let { it.lane to it.lanes })
        assertEquals(1 to 2, byTodo.getValue("b").let { it.lane to it.lanes })
        assertEquals(0 to 2, byTodo.getValue("c").let { it.lane to it.lanes })
        assertEquals(0 to 1, byTodo.getValue("d").let { it.lane to it.lanes })
    }

    @Test
    fun `the summary counts block minutes by type against the hours available`() {
        val todos = listOf(oneOff("run", 60, type = TodoType.WANT), oneOff("bills", 30, type = TodoType.HAVE))
        val budgets = listOf(budget(BudgetScope.WEEKDAY, "5", 60))
        val g = grid(
            todos,
            budgets = budgets,
            blocks = listOf(block("run", "2026-11-27", 600, 45), block("bills", "2026-11-27", 700, 30)),
        )
        val friday = g.summary.days.single { it.date == d("2026-11-27") }
        assertEquals(mapOf(TodoType.NEED to 0, TodoType.HAVE to 30, TodoType.WANT to 45), friday.minutesByType)
        assertEquals(-15, friday.leftMinutes)
        assertTrue(g.summary.overbooked)
    }

    @Test
    fun `the scroll range covers every window and any block outside one`() {
        val todos = listOf(oneOff("late", 60))
        val g = grid(todos, blocks = listOf(block("late", "2026-11-27", 23 * 60, 60)))
        assertEquals(DEFAULT_DAY_START, g.firstMinute)
        assertEquals(DAY_MINUTES, g.lastMinute)
    }

    @Test
    fun `the planned day follows the earliest block, and goes back to its own day without blocks`() {
        val read = daily("read", 30)
        val instance = TodoInstance(read, d("2026-11-27"), null)
        val blocks = listOf(
            block("read", "2026-11-29", 600, 30, occurrence = "2026-11-27"),
            block("read", "2026-11-28", 600, 30, occurrence = "2026-11-27"),
            block("read", "2026-11-26", 600, 30, occurrence = "2026-11-26"),
        )
        assertEquals(d("2026-11-28"), plannedDateFor(instance, blocks))
        assertNull(plannedDateFor(instance, listOf(block("read", "2026-11-27", 600, 30, occurrence = "2026-11-27"))))
        assertNull(plannedDateFor(instance, emptyList()))

        val taxes = oneOff("taxes", 60)
        assertEquals(d("2026-11-28"), plannedDateFor(TodoInstance(taxes, null, null), listOf(block("taxes", "2026-11-28", 0, 60))))
    }
}
