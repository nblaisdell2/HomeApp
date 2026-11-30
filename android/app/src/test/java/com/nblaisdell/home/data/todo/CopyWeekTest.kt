package com.nblaisdell.home.data.todo

import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate

class CopyWeekTest {
    private fun d(s: String) = LocalDate.parse(s)
    private val lastWeek = weekOf(d("2026-11-23")) // Mon 23 .. Sun 29
    private val week = weekOf(d("2026-11-30")) // Mon 30 .. Sun Dec 6
    private val sunday = d("2026-11-29")

    private fun oneOff(id: String, due: LocalDate? = null, deleted: Boolean = false) =
        TodoEntity(id = id, title = id, type = TodoType.NEED, dueDate = due, modifiedAt = 1, deleted = deleted)

    private fun daily(id: String) = TodoEntity(id = id, title = id, type = TodoType.WANT, modifiedAt = 1)
        .withRecurrence(Recurrence(Frequency.DAILY, startsOn = d("2026-11-01")))

    private fun weekly(id: String, vararg days: DayOfWeek) = TodoEntity(id = id, title = id, type = TodoType.HAVE, modifiedAt = 1)
        .withRecurrence(Recurrence(Frequency.WEEKLY, startsOn = d("2026-11-01"), weekdays = Recurrence.mask(days.toList())))

    private var n = 0
    private fun block(todoId: String, date: String, start: Int, minutes: Int = 60, occurrence: String? = date) =
        PlannedBlockEntity(
            id = "b${n++}", todoId = todoId, occurrenceDate = occurrence?.let(::d), date = d(date),
            startMinute = start, minutes = minutes, modifiedAt = 1,
        )

    private fun templateBlock(todoId: String, weekday: Int, start: Int, minutes: Int = 60) =
        PlannedBlockEntity(id = "t${n++}", todoId = todoId, template = true, weekday = weekday, startMinute = start, minutes = minutes, modifiedAt = 1)

    private fun row(todoId: String, date: LocalDate?, status: OccurrenceStatus) = TodoOccurrenceEntity(
        id = TodoIds.occurrence(todoId, date), todoId = todoId, occurrenceDate = date, status = status, modifiedAt = 1,
    )

    private fun copy(
        source: List<PlannedBlockEntity>,
        todos: List<TodoEntity>,
        rows: List<TodoOccurrenceEntity> = emptyList(),
        existing: List<PlannedBlockEntity> = source,
        today: LocalDate = sunday,
    ) = copyWeek(source, week, today, todos, rows, existing)

    private fun List<BlockDraft>.summary() = map { "${it.instance.todo.id} ${it.date} ${it.startMinute}+${it.minutes} occ=${it.instance.date}" }

    @Test
    fun `last week's blocks land on the same weekday and time, following each occurrence`() {
        val source = listOf(
            block("read", "2026-11-24", 19 * 60, 30), // Tue
            block("read", "2026-11-26", 7 * 60, 30), // Thu
        )
        val drafts = copy(source, listOf(daily("read")))
        assertEquals(
            listOf(
                "read 2026-12-01 1140+30 occ=2026-12-01",
                "read 2026-12-03 420+30 occ=2026-12-03",
                // Every other day this week gets the usual slot: the latest block (Thu 7am).
                "read 2026-11-30 420+30 occ=2026-11-30",
                "read 2026-12-02 420+30 occ=2026-12-02",
                "read 2026-12-04 420+30 occ=2026-12-04",
                "read 2026-12-05 420+30 occ=2026-12-05",
                "read 2026-12-06 420+30 occ=2026-12-06",
            ),
            drafts.summary(),
        )
    }

    @Test
    fun `a moved occurrence keeps its move, and one the rule doesn't schedule this week is dropped`() {
        // Weekly on Tuesdays; last Tuesday's occurrence was done on Thursday.
        val gym = weekly("gym", DayOfWeek.TUESDAY)
        val moved = copy(listOf(block("gym", "2026-11-26", 600, occurrence = "2026-11-24")), listOf(gym))
        assertEquals(listOf("gym 2026-12-03 600+60 occ=2026-12-01"), moved.summary())

        // Monthly on the 24th: next week has no occurrence, so nothing is copied and there's no usual slot.
        val bills = TodoEntity(id = "bills", title = "bills", type = TodoType.HAVE, modifiedAt = 1)
            .withRecurrence(Recurrence(Frequency.MONTHLY, startsOn = d("2026-01-24"), monthDay = 24))
        assertTrue(copy(listOf(block("bills", "2026-11-24", 600)), listOf(bills)).isEmpty())
    }

    @Test
    fun `an open one-off's blocks move forward, split ones included, while recurring blocks are copied`() {
        val source = listOf(
            block("taxes", "2026-11-23", 1140, 90, occurrence = null),
            block("taxes", "2026-11-24", 1140, 90, occurrence = null),
            block("read", "2026-11-24", 600, 30),
        )
        val drafts = copy(source, listOf(oneOff("taxes"), daily("read")))
        val taxes = drafts.filter { it.instance.todo.id == "taxes" }
        assertEquals(source.take(2), taxes.map { it.moves })
        assertEquals(listOf(d("2026-11-30"), d("2026-12-01")), taxes.map { it.date })
        assertTrue(drafts.filter { it.instance.todo.id == "read" }.all { it.moves == null })
    }

    @Test
    fun `a template places a one-off with a new block, not by moving one`() {
        val drafts = copyWeek(listOf(templateBlock("taxes", 6, 600, 120)), week, sunday, listOf(oneOff("taxes")), emptyList(), emptyList())
        assertEquals(null, drafts.single().moves)
    }

    @Test
    fun `an open one-off carries forward, split blocks included, but done, skipped or deleted ones don't`() {
        val source = listOf(
            block("taxes", "2026-11-23", 1140, 90, occurrence = null),
            block("taxes", "2026-11-24", 1140, 90, occurrence = null),
            block("done", "2026-11-25", 600, occurrence = null),
            block("skipped", "2026-11-25", 700, occurrence = null),
            block("gone", "2026-11-25", 800, occurrence = null),
        )
        val todos = listOf(oneOff("taxes"), oneOff("done"), oneOff("skipped"), oneOff("gone", deleted = true))
        val rows = listOf(row("done", null, OccurrenceStatus.DONE), row("skipped", null, OccurrenceStatus.SKIPPED))
        assertEquals(
            listOf("taxes 2026-11-30 1140+90 occ=null", "taxes 2026-12-01 1140+90 occ=null"),
            copy(source, todos, rows).summary(),
        )
    }

    @Test
    fun `occurrences already placed this week aren't copied again`() {
        val source = listOf(block("read", "2026-11-24", 19 * 60, 30), block("taxes", "2026-11-24", 600, occurrence = null))
        val alreadyPlaced = listOf(
            block("read", "2026-12-01", 8 * 60, 30), // Tuesday's read, placed by hand
            block("taxes", "2026-12-02", 600, occurrence = null),
        )
        val drafts = copy(source, listOf(daily("read"), oneOff("taxes")), existing = source + alreadyPlaced)
        assertTrue(drafts.none { it.instance.todo.id == "taxes" })
        assertTrue(drafts.none { it.date == d("2026-12-01") })
        // Running it again with what it made in place adds nothing.
        val made = drafts.map { block(it.instance.todo.id, it.date.toString(), it.startMinute, it.minutes, it.instance.date?.toString()) }
        assertTrue(copy(source, listOf(daily("read"), oneOff("taxes")), existing = source + alreadyPlaced + made).isEmpty())
    }

    @Test
    fun `days already past are left alone when copying into the current week`() {
        val source = listOf(block("taxes", "2026-11-23", 600, occurrence = null), block("read", "2026-11-26", 600, 30))
        val drafts = copy(source, listOf(oneOff("taxes"), daily("read")), today = d("2026-12-03"))
        // Monday is past, so taxes isn't placed; read gets Thursday on, not Mon to Wed.
        assertEquals(listOf(d("2026-12-03"), d("2026-12-04"), d("2026-12-05"), d("2026-12-06")), drafts.map { it.date })
    }

    @Test
    fun `a template places each block on its weekday`() {
        val template = listOf(templateBlock("read", 2, 1140, 30), templateBlock("gym", 3, 1080), templateBlock("taxes", 6, 600, 120))
        val gym = weekly("gym", DayOfWeek.WEDNESDAY)
        val drafts = copyWeek(template, week, sunday, listOf(daily("read"), gym, oneOff("taxes")), emptyList(), emptyList())
        assertEquals(
            listOf(
                "read 2026-12-01 1140+30 occ=2026-12-01",
                "gym 2026-12-02 1080+60 occ=2026-12-02",
                "taxes 2026-12-05 600+120 occ=null",
            ),
            drafts.summary(),
        )
    }

    @Test
    fun `a template block for a day the rule doesn't schedule is skipped`() {
        val gym = weekly("gym", DayOfWeek.WEDNESDAY)
        assertTrue(copyWeek(listOf(templateBlock("gym", 4, 1080)), week, sunday, listOf(gym), emptyList(), emptyList()).isEmpty())
    }

    @Test
    fun `usual slots use the to-do's latest block before the week, and skip to-dos never placed`() {
        val existing = listOf(
            block("read", "2026-11-10", 6 * 60, 30),
            block("read", "2026-11-20", 21 * 60, 45), // the latest: 9pm for 45m
        )
        val drafts = copyWeek(emptyList(), week, sunday, listOf(daily("read"), daily("never")), emptyList(), existing)
        assertEquals(7, drafts.size)
        assertTrue(drafts.all { it.instance.todo.id == "read" && it.startMinute == 21 * 60 && it.minutes == 45 })
    }

    @Test
    fun `usual slots skip occurrences that are done or skipped`() {
        val rows = listOf(row("read", d("2026-12-01"), OccurrenceStatus.DONE), row("read", d("2026-12-02"), OccurrenceStatus.SKIPPED))
        val drafts = copyWeek(emptyList(), week, sunday, listOf(daily("read")), rows, listOf(block("read", "2026-11-20", 600, 30)))
        assertEquals(5, drafts.size)
        assertTrue(drafts.none { it.date == d("2026-12-01") || it.date == d("2026-12-02") })
    }
}
