package com.nblaisdell.home.data.todo

import com.nblaisdell.home.data.local.EnforcementOverrideEntity
import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TimeBudgetEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

class WeeklyReviewTest {
    private val zone = ZoneOffset.UTC
    private fun d(s: String) = LocalDate.parse(s)
    private fun millis(s: String) = LocalDateTime.parse(s).toInstant(zone).toEpochMilli()
    private val week = weekOf(d("2026-11-23")) // Mon 23 .. Sun 29
    private val afterWeek = millis("2026-11-30T09:00")

    private fun oneOff(id: String, minutes: Int? = null, type: TodoType = TodoType.NEED, deleted: Boolean = false) =
        TodoEntity(id = id, title = id, type = type, estimateMinutes = minutes, modifiedAt = 1, deleted = deleted)

    private fun daily(id: String, minutes: Int = 30, target: Int? = null) =
        TodoEntity(id = id, title = id, type = TodoType.WANT, estimateMinutes = minutes, weeklyTargetMinutes = target, modifiedAt = 1)
            .withRecurrence(Recurrence(Frequency.DAILY, startsOn = d("2026-11-01")))

    private var n = 0
    private fun block(todoId: String, date: String, start: Int, minutes: Int, occurrence: String? = null) = PlannedBlockEntity(
        id = "b${n++}", todoId = todoId, occurrenceDate = occurrence?.let(::d), date = d(date),
        startMinute = start, minutes = minutes, modifiedAt = 1,
    )

    private fun done(todoId: String, occurrence: String?, on: String, spent: Int? = null) = TodoOccurrenceEntity(
        id = TodoIds.occurrence(todoId, occurrence?.let(::d)), todoId = todoId, occurrenceDate = occurrence?.let(::d),
        status = OccurrenceStatus.DONE, completedAt = millis(on), spentMinutes = spent, modifiedAt = 1,
    )

    private fun skipped(todoId: String, occurrence: String) = TodoOccurrenceEntity(
        id = TodoIds.occurrence(todoId, d(occurrence)), todoId = todoId, occurrenceDate = d(occurrence),
        status = OccurrenceStatus.SKIPPED, modifiedAt = 1,
    )

    private fun override(todoId: String, at: String) = EnforcementOverrideEntity(
        id = "o$at", todoId = todoId, occurrenceId = "occ", kind = OverrideKind.ALARM, reason = "Sick",
        overriddenAt = millis(at), modifiedAt = 1,
    )

    private fun review(
        todos: List<TodoEntity>,
        rows: List<TodoOccurrenceEntity> = emptyList(),
        blocks: List<PlannedBlockEntity> = emptyList(),
        overrides: List<EnforcementOverrideEntity> = emptyList(),
        budgets: List<TimeBudgetEntity> = emptyList(),
        now: Long = afterWeek,
    ) = weeklyReview(week, now, todos, rows, blocks, overrides, budgets, zone)

    private fun WeeklyReview.type(t: TodoType) = types.single { it.type == t }

    @Test
    fun `planned is block time and done is what was completed that week, by type`() {
        val todos = listOf(oneOff("taxes", 120), oneOff("call", 15, type = TodoType.HAVE), oneOff("walk", 60, type = TodoType.WANT))
        val r = review(
            todos,
            blocks = listOf(block("taxes", "2026-11-24", 1140, 90), block("taxes", "2026-11-25", 1140, 60), block("walk", "2026-11-26", 600, 60)),
            rows = listOf(
                done("taxes", null, "2026-11-25T20:00", spent = 150),
                done("call", null, "2026-11-27T10:00"), // no block, still counts as done (its estimate)
                done("walk", null, "2026-11-30T10:00"), // done the next week: not this week's
            ),
        )
        assertEquals(TypeReview(TodoType.NEED, 150, 150), r.type(TodoType.NEED))
        assertEquals(TypeReview(TodoType.HAVE, 0, 15), r.type(TodoType.HAVE))
        assertEquals(TypeReview(TodoType.WANT, 60, 0), r.type(TodoType.WANT))
        assertEquals(210, r.plannedMinutes)
        assertEquals(165, r.doneMinutes)
        assertEquals(d("2026-11-30"), r.nextWeek)
    }

    @Test
    fun `a block is missed when it ended and its occurrence isn't done, in time order`() {
        val todos = listOf(oneOff("taxes", 60), daily("read"))
        val r = review(
            todos,
            blocks = listOf(
                block("read", "2026-11-26", 19 * 60, 30, occurrence = "2026-11-26"), // not done: missed
                block("read", "2026-11-24", 19 * 60, 30, occurrence = "2026-11-24"), // done later that night
                block("read", "2026-11-25", 19 * 60, 30, occurrence = "2026-11-25"), // skipped: not missed
                block("taxes", "2026-11-23", 600, 60), // not done: missed
            ),
            rows = listOf(done("read", "2026-11-24", "2026-11-24T23:00"), skipped("read", "2026-11-25")),
        )
        assertEquals(listOf("taxes" to d("2026-11-23"), "read" to d("2026-11-26")), r.missed.map { it.todo.id to it.block.date })
        assertEquals("Mon 10:00am", r.missed.first().label())
    }

    @Test
    fun `mid-week, blocks that haven't ended yet aren't missed`() {
        val r = review(
            listOf(oneOff("taxes", 60)),
            blocks = listOf(block("taxes", "2026-11-26", 600, 60), block("taxes", "2026-11-27", 600, 60)),
            now = millis("2026-11-26T10:30"),
        )
        assertTrue(r.missed.isEmpty())
    }

    @Test
    fun `removed blocks, template rows and blocks of deleted to-dos are left out`() {
        val r = review(
            listOf(oneOff("gone", deleted = true), oneOff("taxes", 60)),
            blocks = listOf(
                block("gone", "2026-11-24", 600, 60),
                block("taxes", "2026-11-24", 700, 60).copy(deleted = true),
                PlannedBlockEntity(id = "t", todoId = "taxes", template = true, weekday = 2, startMinute = 600, minutes = 60, modifiedAt = 1),
            ),
        )
        assertEquals(0, r.plannedMinutes)
        assertTrue(r.missed.isEmpty())
    }

    @Test
    fun `overrides logged during the week are listed with their to-do, oldest first`() {
        val wake = oneOff("wake")
        val r = review(
            listOf(wake),
            overrides = listOf(
                override("wake", "2026-11-27T07:01"),
                override("wake", "2026-11-23T07:01"),
                override("wake", "2026-11-30T07:01"), // the next week
                override("gone", "2026-11-25T07:01"),
            ),
        )
        assertEquals(3, r.overrides.size)
        assertEquals(millis("2026-11-23T07:01"), r.overrides.first().override.overriddenAt)
        assertNull(r.overrides.single { it.override.todoId == "gone" }.todo)
    }

    @Test
    fun `a routine's streak counts done occurrences back from the week's end, passing over skips`() {
        val rows = listOf(
            done("read", "2026-11-29", "2026-11-29T20:00"),
            skipped("read", "2026-11-28"),
            done("read", "2026-11-27", "2026-11-27T20:00"),
            done("read", "2026-11-26", "2026-11-26T20:00"),
            // the 25th wasn't done, which ends the streak
            done("read", "2026-11-24", "2026-11-24T20:00"),
        )
        val routine = review(listOf(daily("read")), rows = rows).routines.single()
        assertEquals(3, routine.streak)
        assertEquals(4, routine.done)
        assertEquals(7, routine.scheduled)
    }

    @Test
    fun `mid-week, today's occurrence that isn't done yet doesn't break the streak`() {
        val rows = listOf(done("read", "2026-11-25", "2026-11-25T20:00"), done("read", "2026-11-24", "2026-11-24T20:00"))
        val routine = review(listOf(daily("read")), rows = rows, now = millis("2026-11-26T12:00")).routines.single()
        assertEquals(2, routine.streak)
    }

    @Test
    fun `routines are listed by streak, and one-offs aren't routines`() {
        val rows = listOf(done("b", "2026-11-29", "2026-11-29T20:00"), done("b", "2026-11-28", "2026-11-28T20:00"), done("a", "2026-11-29", "2026-11-29T20:00"))
        val r = review(listOf(daily("a"), daily("b"), oneOff("taxes")), rows = rows)
        assertEquals(listOf("b" to 2, "a" to 1), r.routines.map { it.todo.id to it.streak })
    }

    @Test
    fun `weekly targets show what got done that week`() {
        val read = daily("read", minutes = 30, target = 120)
        val rows = listOf(done("read", "2026-11-24", "2026-11-24T20:00"), done("read", "2026-11-26", "2026-11-26T20:00", spent = 45))
        val target = review(listOf(read), rows = rows).targets.single()
        assertEquals(120, target.targetMinutes)
        assertEquals(75, target.doneMinutes)
        assertEquals(0, target.plannedMinutes)
    }
}
