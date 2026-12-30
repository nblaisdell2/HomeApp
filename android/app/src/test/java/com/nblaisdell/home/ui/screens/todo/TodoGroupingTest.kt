package com.nblaisdell.home.ui.screens.todo

import com.nblaisdell.home.data.jira.JiraStatusCategory
import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.todo.Frequency
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.Recurrence
import com.nblaisdell.home.data.todo.TodoInstance
import com.nblaisdell.home.data.todo.TodoStep
import com.nblaisdell.home.data.todo.TodoType
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

class TodoGroupingTest {
    private val today = LocalDate.parse("2026-11-28")
    private val zone = ZoneOffset.UTC

    private fun todo(id: String, type: TodoType = TodoType.NEED, due: LocalDate? = null, time: LocalTime? = null) =
        TodoEntity(id = id, title = id, type = type, dueDate = due, dueTime = time, modifiedAt = 1)

    private fun daily(id: String) = todo(id, TodoType.HAVE).withRecurrence(Recurrence(Frequency.DAILY, startsOn = today.minusDays(10)))

    private fun doneAt(todoId: String, date: LocalDate?, on: LocalDate) = TodoOccurrenceEntity(
        id = TodoIds.occurrence(todoId, date),
        todoId = todoId,
        occurrenceDate = date,
        status = OccurrenceStatus.DONE,
        completedAt = on.atTime(8, 0).toInstant(zone).toEpochMilli(),
        modifiedAt = 1,
    )

    private fun sections(todos: List<TodoEntity>, rows: List<TodoOccurrenceEntity> = emptyList()) =
        listSections(todos, rows, today, zone).associate { s -> s.key to s.items.map { it.todo.id } }

    @Test
    fun `groups what's on now by type in Need, Have, Want order, then Upcoming`() {
        val result = sections(
            listOf(
                todo("read", TodoType.WANT),
                todo("dentist", TodoType.NEED, due = today.plusDays(3)),
                daily("gym"),
                todo("bills", TodoType.NEED, due = today),
            ),
        )
        assertEquals(listOf("NEED", "HAVE", "WANT", UPCOMING), result.keys.toList())
        assertEquals(listOf("bills"), result["NEED"])
        assertEquals(listOf("gym"), result["HAVE"])
        assertEquals(listOf("dentist"), result[UPCOMING])
    }

    @Test
    fun `overdue first, then by day and time, undated last, then by title`() {
        val result = sections(
            listOf(
                todo("b-undated"),
                todo("a-undated"),
                todo("today-late", due = today, time = LocalTime.of(18, 0)),
                todo("today-early", due = today, time = LocalTime.of(7, 0)),
                todo("overdue", due = today.minusDays(2)),
            ),
        )
        assertEquals(listOf("overdue", "today-early", "today-late", "a-undated", "b-undated"), result["NEED"])
    }

    @Test
    fun `done one-offs and today's completed occurrences move to Done today`() {
        val result = sections(
            listOf(todo("laundry", due = today), daily("gym"), todo("old", due = today.minusDays(3))),
            listOf(doneAt("laundry", null, today), doneAt("gym", today, today), doneAt("old", null, today.minusDays(3))),
        )
        assertEquals(listOf("gym"), result[UPCOMING]) // tomorrow's occurrence
        assertEquals(setOf("laundry", "gym"), result[DONE]!!.toSet())
        assertEquals(null, result["NEED"]) // "old" was done days ago: gone from the list
    }

    @Test
    fun `row details say when, how it repeats, how long and step progress`() {
        val routine = daily("routine").copy(
            estimateMinutes = 30,
            dueTime = LocalTime.of(6, 30),
            steps = listOf(TodoStep("a", "Teeth"), TodoStep("b", "Bed")),
        )
        val checked = TodoOccurrenceEntity(TodoIds.occurrence("routine", today), "routine", today, checkedStepIds = listOf("a"), modifiedAt = 1)
        assertEquals(
            "Today 6:30 AM · Every day · 30m · 1/2 steps",
            rowDetails(TodoInstance(routine, today, checked), today),
        )
        assertEquals("Overdue · Wed, Nov 25", dueLabel(TodoInstance(todo("x"), today.minusDays(3), null), today))
        assertEquals("Tomorrow", dueLabel(TodoInstance(todo("x"), today.plusDays(1), null), today))
    }

    @Test
    fun `a finished row says when its Jira issue is closed`() {
        fun issue(category: JiraStatusCategory) = JiraIssueEntity(
            id = "1", projectId = "1", key = "HOME-92", title = "t", type = "Story", hierarchyLevel = 0,
            status = "s", statusCategory = category, url = "",
        )
        val row = TodoOccurrenceEntity(TodoIds.occurrence("x", null), "x", status = OccurrenceStatus.DONE, modifiedAt = 1)
        val done = TodoInstance(todo("x"), null, row)
        val open = TodoInstance(todo("x"), null, null)
        assertEquals("Closed in Jira", rowDetails(done, today, issue(JiraStatusCategory.DONE)))
        assertEquals(null, rowDetails(done, today, issue(JiraStatusCategory.TODO)))
        assertEquals(null, rowDetails(open, today, issue(JiraStatusCategory.DONE)))
    }
}
