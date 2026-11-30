package com.nblaisdell.home.data.todo

import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneOffset

class CalendarTest {
    private fun d(s: String) = LocalDate.parse(s)
    private val zone = ZoneOffset.UTC
    private val today = d("2026-11-26") // Thursday
    private val range = calendarRange(today)

    private fun oneOff(id: String, due: LocalDate? = null, time: LocalTime? = null) =
        TodoEntity(id = id, title = id, type = TodoType.NEED, dueDate = due, dueTime = time, modifiedAt = 1)

    private fun recurring(id: String, rule: Recurrence, time: LocalTime? = null) =
        TodoEntity(id = id, title = id, type = TodoType.HAVE, dueTime = time, modifiedAt = 1).withRecurrence(rule)

    private val tuesdays = Recurrence(Frequency.WEEKLY, weekdays = Recurrence.bit(DayOfWeek.TUESDAY), startsOn = d("2026-11-01"))
    private val everyDay = Recurrence(Frequency.DAILY, startsOn = d("2026-11-01"))

    private fun row(
        todoId: String,
        date: LocalDate?,
        status: OccurrenceStatus = OccurrenceStatus.OPEN,
        doneOn: LocalDate? = null,
        plannedOn: LocalDate? = null,
    ) = TodoOccurrenceEntity(
        id = TodoIds.occurrence(todoId, date),
        todoId = todoId,
        occurrenceDate = date,
        status = status,
        completedAt = doneOn?.atTime(9, 0)?.toInstant(zone)?.toEpochMilli(),
        plannedDate = plannedOn,
        modifiedAt = 1,
    )

    private fun items(todos: List<TodoEntity>, rows: List<TodoOccurrenceEntity> = emptyList()) =
        calendarItems(todos, rows, range, today, zone)

    private fun Map<LocalDate, List<PlanItem>>.titlesOn(date: String) = this[d(date)].orEmpty().map { it.todo.title }

    @Test
    fun `the calendar covers this month and next`() {
        assertEquals(listOf(YearMonth.of(2026, 11), YearMonth.of(2026, 12)), calendarMonths(today))
        assertEquals(d("2026-11-01")..d("2026-12-31"), range)
    }

    @Test
    fun `a dated one-off shows on its due day, and undated ones show nowhere`() {
        val cal = items(listOf(oneOff("dentist", due = d("2026-12-08")), oneOff("someday")))
        assertEquals(listOf("dentist"), cal.titlesOn("2026-12-08"))
        assertEquals(setOf(d("2026-12-08")), cal.keys)
    }

    @Test
    fun `a one-off moved to another day shows on the planned day`() {
        val call = oneOff("call", due = d("2026-12-01"))
        val cal = items(listOf(call), listOf(row("call", null, plannedOn = d("2026-12-03"))))
        assertEquals(listOf("call"), cal.titlesOn("2026-12-03"))
        assertTrue(cal.titlesOn("2026-12-01").isEmpty())
    }

    @Test
    fun `a timed recurring to-do shows on each occurrence, the missed one overdue on today`() {
        val cal = items(listOf(recurring("class", tuesdays, time = LocalTime.of(18, 0))))
        // Tue Nov 24 was missed and is still the one to do, so it counts on today.
        val days = listOf("2026-11-26", "2026-12-01", "2026-12-08", "2026-12-15", "2026-12-22", "2026-12-29").map(::d)
        assertEquals(days.toSet(), cal.keys)
        assertEquals(d("2026-11-24"), cal.getValue(today).single().instance.date)
    }

    @Test
    fun `an untimed routine stays off the calendar`() {
        assertTrue(items(listOf(recurring("stretch", everyDay))).isEmpty())
    }

    @Test
    fun `a skipped occurrence is hidden`() {
        val cls = recurring("class", tuesdays, time = LocalTime.of(18, 0))
        val cal = items(listOf(cls), listOf(row("class", d("2026-12-08"), status = OccurrenceStatus.SKIPPED)))
        assertTrue(cal.titlesOn("2026-12-08").isEmpty())
        assertEquals(listOf("class"), cal.titlesOn("2026-12-15"))
    }

    @Test
    fun `done items show on the day they were done, past days included`() {
        val bill = oneOff("bill", due = d("2026-11-10"))
        val cls = recurring("class", tuesdays, time = LocalTime.of(18, 0))
        val cal = items(
            listOf(bill, cls),
            listOf(
                row("bill", null, OccurrenceStatus.DONE, doneOn = d("2026-11-12")),
                row("class", d("2026-11-17"), OccurrenceStatus.DONE, doneOn = d("2026-11-17")),
            ),
        )
        assertEquals(listOf("bill"), cal.titlesOn("2026-11-12"))
        assertTrue(cal.titlesOn("2026-11-10").isEmpty())
        assertEquals(listOf("class"), cal.titlesOn("2026-11-17"))
        assertTrue(cal.getValue(d("2026-11-12")).single().done)
    }

    @Test
    fun `an overdue one-off shows on today, not on its own day`() {
        val cal = items(listOf(oneOff("renew", due = d("2026-11-20"))))
        assertEquals(listOf("renew"), cal.titlesOn("2026-11-26"))
        assertTrue(cal.titlesOn("2026-11-20").isEmpty())
        assertTrue(cal.getValue(today).single().instance.isOverdue(today))
    }

    @Test
    fun `a day lists all-day items first, then by time, then by title`() {
        val day = d("2026-12-04")
        val cal = items(
            listOf(
                oneOff("lunch", due = day, time = LocalTime.of(12, 0)),
                oneOff("Breakfast", due = day, time = LocalTime.of(8, 0)),
                oneOff("pay rent", due = day),
                oneOff("buy gift", due = day),
            ),
        )
        assertEquals(listOf("buy gift", "pay rent", "Breakfast", "lunch"), cal.titlesOn("2026-12-04"))
    }

    @Test
    fun `month grids start on Monday and fill whole weeks`() {
        val dec = monthGrid(YearMonth.of(2026, 12)) // Dec 1 is a Tuesday
        assertEquals(35, dec.size)
        assertNull(dec[0])
        assertEquals(d("2026-12-01"), dec[1])
        assertEquals(d("2026-12-31"), dec[31])
        assertTrue(dec.drop(32).all { it == null })

        val nov = monthGrid(YearMonth.of(2026, 11)) // Nov 1 is a Sunday
        assertEquals(42, nov.size)
        assertEquals(d("2026-11-01"), nov[6])

        val feb = monthGrid(YearMonth.of(2027, 2)) // Feb 1 is a Monday, 28 days
        assertEquals(28, feb.size)
        assertTrue(feb.all { it != null })
    }

    @Test
    fun `upcoming covers a week from today, open items only except what was done today`() {
        val cal = items(
            listOf(
                oneOff("done today", due = today),
                oneOff("tomorrow", due = d("2026-11-27")),
                oneOff("in a week", due = d("2026-12-03")),
                oneOff("last day", due = d("2026-12-02")),
            ),
            listOf(row("done today", null, OccurrenceStatus.DONE, doneOn = today)),
        )
        val upcoming = upcomingDays(cal, today)
        assertEquals(listOf(today, d("2026-11-27"), d("2026-12-02")), upcoming.map { it.date })
        assertEquals(listOf("done today"), upcoming.first().items.map { it.todo.title })
        assertEquals(2, upcomingCount(upcoming))
    }

    @Test
    fun `planned times list the occurrence's blocks on that day`() {
        val cls = recurring("class", tuesdays, time = LocalTime.of(18, 0))
        val instance = TodoInstance(cls, d("2026-12-01"), null)
        fun block(id: String, date: String, start: Int, minutes: Int, occurrence: LocalDate? = d("2026-12-01")) =
            PlannedBlockEntity(id = id, todoId = "class", occurrenceDate = occurrence, date = d(date), startMinute = start, minutes = minutes, modifiedAt = 1)
        val blocks = blocksByOccurrence(
            listOf(
                block("b", "2026-12-01", 14 * 60, 30),
                block("a", "2026-12-01", 9 * 60, 60),
                block("other day", "2026-12-02", 9 * 60, 60),
                block("other occurrence", "2026-12-01", 7 * 60, 15, occurrence = d("2026-12-08")),
            ),
        )
        assertEquals("Planned 9:00am–10:00am, 2:00pm–2:30pm", plannedTimes(instance, d("2026-12-01"), blocks))
        assertNull(plannedTimes(instance, d("2026-12-03"), blocks))
    }
}
