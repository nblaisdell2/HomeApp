package com.nblaisdell.home.ui.screens.alarms

import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.Frequency
import com.nblaisdell.home.data.todo.Recurrence
import com.nblaisdell.home.data.todo.TodoStep
import com.nblaisdell.home.data.todo.TodoType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class AlarmsGroupingTest {
    private val zone = ZoneId.of("America/New_York")
    private val now = LocalDateTime.parse("2026-11-29T08:00").atZone(zone).toInstant().toEpochMilli()
    private val daily = Recurrence(Frequency.DAILY, startsOn = LocalDate.of(2026, 11, 1))

    private fun todo(
        id: String,
        title: String,
        enforcement: Enforcement,
        dueTime: LocalTime? = null,
        rule: Recurrence? = daily,
        dueDate: LocalDate? = null,
    ) = TodoEntity(id = id, title = title, type = TodoType.NEED, enforcement = enforcement, dueTime = dueTime, dueDate = dueDate, modifiedAt = 0)
        .withRecurrence(rule)

    @Test
    fun `groups by level in a fixed order and leaves out none and deleted`() {
        val sections = alarmSections(
            listOf(
                todo("r", "Water plants", Enforcement.REMINDER, LocalTime.of(18, 0)),
                todo("b", "Morning routine", Enforcement.BLOCKING).copy(enforceStart = LocalTime.of(6, 0), enforceEnd = LocalTime.of(9, 0)),
                todo("a", "Wake up", Enforcement.ALARM, LocalTime.of(7, 0)),
                todo("n", "Laundry", Enforcement.NONE, LocalTime.of(7, 0)),
                todo("d", "Old alarm", Enforcement.ALARM, LocalTime.of(7, 0)).copy(deleted = true),
            ),
            emptyList(), now, zone,
        )
        assertEquals(listOf("Alarms", "Blocking", "Reminders"), sections.map { it.title })
        assertEquals(listOf("a"), sections[0].rows.map { it.todo.id })
    }

    @Test
    fun `alarms are soonest first and say when they next fire`() {
        val rows = alarmSections(
            listOf(
                todo("late", "Pills", Enforcement.ALARM, LocalTime.of(21, 0)),
                todo("tomorrow", "Wake up", Enforcement.ALARM, LocalTime.of(7, 0)),
                todo("past", "Dentist", Enforcement.ALARM, LocalTime.of(9, 0), rule = null, dueDate = LocalDate.of(2026, 11, 28)),
            ),
            emptyList(), now, zone,
        ).single().rows
        assertEquals(listOf("late", "tomorrow", "past"), rows.map { it.todo.id })
        assertEquals("Next: Today 9:00 PM", rows[0].whenLabel)
        assertEquals("Next: Tomorrow 7:00 AM", rows[1].whenLabel)
        assertEquals("No upcoming alarm", rows[2].whenLabel)
        assertNull(rows[2].nextMillis)
    }

    @Test
    fun `a dismissed occurrence moves the next alarm on a day`() {
        val wake = todo("a", "Wake up", Enforcement.ALARM, LocalTime.of(21, 0))
        val dismissed = TodoOccurrenceEntity(
            id = TodoIds.occurrence("a", LocalDate.of(2026, 11, 29)), todoId = "a",
            occurrenceDate = LocalDate.of(2026, 11, 29), releasedAt = 1, modifiedAt = 1,
        )
        val row = alarmSections(listOf(wake), listOf(dismissed), now, zone).single().rows.single()
        assertEquals("Next: Tomorrow 9:00 PM", row.whenLabel)
    }

    @Test
    fun `details show the repeat, the dismiss delay and the steps`() {
        val wake = todo("a", "Wake up", Enforcement.ALARM, LocalTime.of(7, 0)).copy(
            dismissDelaySeconds = 30, steps = listOf(TodoStep("s1", "Stretch"), TodoStep("s2", "Water")),
        )
        assertEquals("Every day · Dismiss after 30 s · 2 steps", alarmSections(listOf(wake), emptyList(), now, zone).single().rows.single().details)
        val once = todo("b", "Dentist", Enforcement.ALARM, LocalTime.of(9, 0), rule = null, dueDate = LocalDate.of(2026, 12, 3))
        assertEquals("Once, Thu, Dec 3 · Dismiss after 2 min", alarmSections(listOf(once), emptyList(), now, zone).single().rows.single().details)
        val now0 = wake.copy(dismissDelaySeconds = 0, steps = emptyList())
        assertEquals("Every day · Dismiss right away", alarmSections(listOf(now0), emptyList(), now, zone).single().rows.single().details)
    }

    @Test
    fun `blocking shows when it's next on, or that it's on now`() {
        val routine = todo("b", "Morning routine", Enforcement.BLOCKING).copy(enforceStart = LocalTime.of(6, 0), enforceEnd = LocalTime.of(9, 0))
        // now is 8:00 AM, inside today's window.
        assertEquals("Blocking now, until 9:00 AM", alarmSections(listOf(routine), emptyList(), now, zone).single().rows.single().whenLabel)
        val evening = routine.copy(enforceStart = LocalTime.of(18, 0), enforceEnd = LocalTime.of(20, 0))
        assertEquals("Next: Today 6:00 PM to 8:00 PM", alarmSections(listOf(evening), emptyList(), now, zone).single().rows.single().whenLabel)
        assertEquals("No window set", alarmSections(listOf(routine.copy(enforceEnd = null)), emptyList(), now, zone).single().rows.single().whenLabel)
    }

    @Test
    fun `formatDelay`() {
        assertEquals("30 s", formatDelay(30))
        assertEquals("2 min", formatDelay(120))
        assertEquals("1 min 30 s", formatDelay(90))
    }
}
