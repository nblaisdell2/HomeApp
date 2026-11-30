package com.nblaisdell.home.ui.screens.calendar

import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.todo.Frequency
import com.nblaisdell.home.data.todo.PlanItem
import com.nblaisdell.home.data.todo.Recurrence
import com.nblaisdell.home.data.todo.TodoInstance
import com.nblaisdell.home.data.todo.TodoType
import com.nblaisdell.home.data.todo.blocksByOccurrence
import com.nblaisdell.home.data.todo.describe
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime

class CalendarTextTest {
    private fun d(s: String) = LocalDate.parse(s)
    private val today = d("2026-11-26") // Thursday

    private fun item(todo: TodoEntity, date: LocalDate?, day: LocalDate) = PlanItem(TodoInstance(todo, date, null), day, todo.estimateMinutes)

    @Test
    fun `day headings say today and tomorrow, then the date`() {
        assertEquals("Today", dayTitle(today, today))
        assertEquals("Tomorrow", dayTitle(d("2026-11-27"), today))
        assertEquals("Fri, Dec 4", dayTitle(d("2026-12-04"), today))
        assertEquals("Today · Thursday, Nov 26", selectedDayTitle(today, today))
        assertEquals("Tuesday, Dec 8", selectedDayTitle(d("2026-12-08"), today))
    }

    @Test
    fun `day cells read the date and how much is on`() {
        assertEquals("Thu, Nov 26, today, nothing on", dayDescription(today, today, 0))
        assertEquals("Tue, Dec 8, 1 item", dayDescription(d("2026-12-08"), today, 1))
        assertEquals("Tue, Dec 8, 3 items", dayDescription(d("2026-12-08"), today, 3))
    }

    @Test
    fun `an untimed one-off is all day, and says when it was due if overdue`() {
        val renew = TodoEntity(id = "renew", title = "Renew", type = TodoType.NEED, dueDate = d("2026-11-20"), estimateMinutes = 30, modifiedAt = 1)
        assertEquals("All day · Overdue since Fri, Nov 20 · 30m", calendarDetails(item(renew, renew.dueDate, today), today, today, emptyMap()))
    }

    @Test
    fun `a timed recurring item shows its time, rule and planned blocks`() {
        val rule = Recurrence(Frequency.WEEKLY, weekdays = Recurrence.bit(DayOfWeek.TUESDAY), startsOn = d("2026-11-01"))
        val cls = TodoEntity(id = "class", title = "Class", type = TodoType.HAVE, dueTime = LocalTime.of(18, 0), modifiedAt = 1).withRecurrence(rule)
        val day = d("2026-12-01")
        val blocks = blocksByOccurrence(
            listOf(PlannedBlockEntity(id = "b", todoId = "class", occurrenceDate = day, date = day, startMinute = 18 * 60, minutes = 60, modifiedAt = 1)),
        )
        val details = calendarDetails(item(cls, day, day), day, today, blocks)
        assertEquals("6:00 PM · ${rule.describe()} · Planned 6:00pm–7:00pm", details)
    }
}
