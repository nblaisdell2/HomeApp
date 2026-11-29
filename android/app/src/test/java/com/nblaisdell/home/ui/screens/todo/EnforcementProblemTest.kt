package com.nblaisdell.home.ui.screens.todo

import com.nblaisdell.home.data.repository.TodoDraft
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.Frequency
import com.nblaisdell.home.data.todo.Recurrence
import com.nblaisdell.home.data.todo.TodoType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class EnforcementProblemTest {
    private val base = TodoDraft(title = "Wake up", type = TodoType.NEED)
    private val seven = LocalTime.of(7, 0)
    private val daily = Recurrence(Frequency.DAILY, startsOn = LocalDate.of(2026, 11, 1))

    @Test
    fun `no enforcement needs nothing`() {
        assertNull(enforcementProblem(base))
    }

    @Test
    fun `an alarm or reminder needs a time, and a one-off also needs a date`() {
        val alarm = base.copy(enforcement = Enforcement.ALARM)
        assertEquals("Set a time for the alarm.", enforcementProblem(alarm))
        assertEquals("Set a due date, or make it repeat.", enforcementProblem(alarm.copy(dueTime = seven)))
        assertNull(enforcementProblem(alarm.copy(dueTime = seven, dueDate = LocalDate.of(2026, 12, 1))))
        assertNull(enforcementProblem(alarm.copy(dueTime = seven, recurrence = daily)))
        assertEquals("Set a time for the reminder.", enforcementProblem(base.copy(enforcement = Enforcement.REMINDER)))
    }

    @Test
    fun `blocking needs both ends of its window`() {
        val blocking = base.copy(enforcement = Enforcement.BLOCKING, recurrence = daily)
        assertEquals("Set when blocking starts and ends.", enforcementProblem(blocking))
        assertEquals("Set when blocking starts and ends.", enforcementProblem(blocking.copy(enforceStart = seven)))
        assertNull(enforcementProblem(blocking.copy(enforceStart = seven, enforceEnd = LocalTime.of(9, 0))))
    }
}
