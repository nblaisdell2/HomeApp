package com.nblaisdell.home.alarm

import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.Frequency
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.Recurrence
import com.nblaisdell.home.data.todo.TodoType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** Planned blocks' start reminders, and how they replace the due-time trigger (HOME-80). */
class BlockStartTest {
    private val zone = ZoneId.of("America/New_York")
    private fun d(s: String) = LocalDate.parse(s)
    private fun millis(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()
    private val now = millis("2026-11-30T12:00") // Monday noon

    private fun todo(
        enforcement: Enforcement,
        dueTime: LocalTime? = LocalTime.of(7, 0),
        dueDate: LocalDate? = null,
        rule: Recurrence? = null,
        enforceWindow: Pair<LocalTime, LocalTime>? = null,
    ) = TodoEntity(
        id = "t1", title = "Read", type = TodoType.WANT, dueDate = dueDate, dueTime = dueTime,
        enforcement = enforcement, enforceStart = enforceWindow?.first, enforceEnd = enforceWindow?.second, modifiedAt = 1,
    ).withRecurrence(rule)

    private val daily = Recurrence(Frequency.DAILY, startsOn = d("2026-11-01"))

    private fun block(id: String, date: String, start: Int, occurrence: String? = date, minutes: Int = 60, deleted: Boolean = false) =
        PlannedBlockEntity(
            id = id, todoId = "t1", occurrenceDate = occurrence?.let(::d), date = d(date),
            startMinute = start, minutes = minutes, modifiedAt = 1, deleted = deleted,
        )

    private fun row(date: LocalDate?, status: OccurrenceStatus = OccurrenceStatus.OPEN, releasedAt: Long? = null) =
        TodoOccurrenceEntity(
            id = TodoIds.occurrence("t1", date), todoId = "t1", occurrenceDate = date, status = status,
            releasedAt = releasedAt, modifiedAt = 1,
        )

    private fun triggers(
        t: TodoEntity,
        blocks: List<PlannedBlockEntity>,
        rows: List<TodoOccurrenceEntity> = emptyList(),
        pauses: List<PauseSpan> = emptyList(),
        snoozes: Map<String, Long> = emptyMap(),
    ) = nextTriggers(listOf(t), rows, now, zone, pauses, blocks, snoozes)

    @Test
    fun `an alarm's planned occurrence rings at its block start instead of its due time`() {
        // Tuesday's occurrence is planned for 7pm; Wednesday's isn't, so it keeps 7am.
        val t = todo(Enforcement.ALARM, rule = daily)
        val result = triggers(t, listOf(block("b1", "2026-12-01", 19 * 60)))
        assertEquals(listOf(Trigger("t1", TriggerKind.ALARM, d("2026-12-01"), millis("2026-12-01T19:00"), "b1")), result)

        // Tue 11pm is still before Wednesday's 7am, so the block wins the shared alarm slot.
        val late = triggers(t, listOf(block("b1", "2026-12-01", 23 * 60)))
        assertEquals(millis("2026-12-01T23:00"), late.single().atMillis)

        val blockedToday = triggers(t, listOf(block("b0", "2026-11-30", 13 * 60), block("b1", "2026-12-01", 12 * 60, occurrence = "2026-12-01")))
        assertEquals("b0", blockedToday.single().blockId)
    }

    @Test
    fun `occurrences without a block keep firing at their due time`() {
        val t = todo(Enforcement.ALARM, rule = daily)
        // Tuesday is planned for Friday evening; Tuesday's 7am alarm no longer fires, so Wednesday's is next.
        val result = triggers(t, listOf(block("b1", "2026-12-04", 19 * 60, occurrence = "2026-12-01")))
        assertEquals(Trigger("t1", TriggerKind.ALARM, d("2026-12-02"), millis("2026-12-02T07:00")), result.single())
    }

    @Test
    fun `a one-off's block replaces its due time`() {
        val t = todo(Enforcement.REMINDER, dueDate = d("2026-12-01"))
        val result = triggers(t, listOf(block("b1", "2026-12-03", 18 * 60, occurrence = null)))
        assertEquals(Trigger("t1", TriggerKind.REMINDER, null, millis("2026-12-03T18:00"), "b1"), result.single())
    }

    @Test
    fun `a to-do without enforcement gets a reminder at its block start`() {
        val t = todo(Enforcement.NONE, dueTime = null)
        val result = triggers(t, listOf(block("b1", "2026-12-01", 600, occurrence = null)))
        assertEquals(TriggerKind.REMINDER, result.single().kind)
        assertEquals(millis("2026-12-01T10:00"), result.single().atMillis)
    }

    @Test
    fun `a blocking to-do keeps its window and also gets a block-start reminder`() {
        val t = todo(Enforcement.BLOCKING, dueTime = null, rule = daily, enforceWindow = LocalTime.of(21, 0) to LocalTime.of(22, 0))
        val result = triggers(t, listOf(block("b1", "2026-11-30", 20 * 60)))
        assertEquals(setOf(TriggerKind.BLOCK, TriggerKind.REMINDER), result.map { it.kind }.toSet())
        assertEquals(millis("2026-11-30T20:00"), result.single { it.kind == TriggerKind.REMINDER }.atMillis)
        assertEquals(millis("2026-11-30T21:00"), result.single { it.kind == TriggerKind.BLOCK }.atMillis)
    }

    @Test
    fun `the earliest future block wins, and started, removed or template blocks don't fire`() {
        val t = todo(Enforcement.NONE, dueTime = null)
        val blocks = listOf(
            block("past", "2026-11-30", 9 * 60, occurrence = null),
            block("removed", "2026-11-30", 14 * 60, occurrence = null, deleted = true),
            block("later", "2026-12-02", 9 * 60, occurrence = null),
            block("next", "2026-12-01", 9 * 60, occurrence = null),
            block("template", "2026-11-30", 15 * 60, occurrence = null).copy(template = true, date = null, weekday = 1),
        )
        assertEquals("next", triggers(t, blocks).single().blockId)
    }

    @Test
    fun `done, skipped or overridden occurrences don't announce their blocks`() {
        val t = todo(Enforcement.NONE, dueTime = null, rule = daily)
        val blocks = listOf(block("b1", "2026-12-01", 600))
        assertTrue(triggers(t, blocks, rows = listOf(row(d("2026-12-01"), OccurrenceStatus.DONE))).isEmpty())
        assertTrue(triggers(t, blocks, rows = listOf(row(d("2026-12-01"), OccurrenceStatus.SKIPPED))).isEmpty())
        assertTrue(triggers(t, blocks, rows = listOf(row(d("2026-12-01"), releasedAt = 5))).isEmpty())
    }

    @Test
    fun `a pause skips block starts, reminders only when it includes them and alarms always`() {
        val pause = PauseSpan(millis("2026-12-01T00:00"), millis("2026-12-02T00:00"), includeReminders = false)
        val reminder = todo(Enforcement.REMINDER, dueTime = null)
        val alarm = todo(Enforcement.ALARM, dueTime = null)
        val blocks = listOf(block("b1", "2026-12-01", 600, occurrence = null), block("b2", "2026-12-02", 600, occurrence = null))
        assertEquals("b1", triggers(reminder, blocks, pauses = listOf(pause)).single().blockId)
        assertEquals("b2", triggers(reminder, blocks, pauses = listOf(pause.copy(includeReminders = true))).single().blockId)
        assertEquals("b2", triggers(alarm, blocks, pauses = listOf(pause)).single().blockId)
    }

    @Test
    fun `a snoozed block fires again at the snooze time, and a past snooze is ignored`() {
        val t = todo(Enforcement.NONE, dueTime = null)
        val blocks = listOf(block("b1", "2026-11-30", 11 * 60 + 50, occurrence = null), block("b2", "2026-12-01", 600, occurrence = null))
        val snoozed = triggers(t, blocks, snoozes = mapOf("b1" to millis("2026-11-30T12:05")))
        assertEquals(Trigger("t1", TriggerKind.REMINDER, null, millis("2026-11-30T12:05"), "b1"), snoozed.single())
        val expired = triggers(t, blocks, snoozes = mapOf("b1" to millis("2026-11-30T11:55")))
        assertEquals("b2", expired.single().blockId)
    }

    @Test
    fun `without blocks nothing changes`() {
        val t = todo(Enforcement.ALARM, rule = daily)
        assertEquals(listOfNotNull(nextTrigger(t, emptyList(), now, zone)), triggers(t, emptyList()))
    }
}
