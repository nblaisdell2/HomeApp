package com.nblaisdell.home.alarm

import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TimeBudgetEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.todo.BudgetScope
import com.nblaisdell.home.data.todo.DEFAULT_PLAN_REMINDER_MINUTE
import com.nblaisdell.home.data.todo.PlanReminderSetting
import com.nblaisdell.home.data.todo.planReminderSetting
import com.nblaisdell.home.data.todo.weekToPlan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** The weekly planning reminder (HOME-36). */
class PlanReminderTest {
    private val zone = ZoneId.of("America/New_York")
    private fun d(s: String) = LocalDate.parse(s)
    private fun millis(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    private fun block(date: String, template: Boolean = false) = PlannedBlockEntity(
        id = "b-$date", todoId = "t", date = if (template) null else d(date), weekday = if (template) 1 else null,
        template = template, startMinute = 600, minutes = 60, modifiedAt = 1,
    )

    private fun row(minutes: Int, deleted: Boolean = false) = TimeBudgetEntity(
        TodoIds.timeBudget(BudgetScope.PLAN_REMINDER, "weekly"), BudgetScope.PLAN_REMINDER, "weekly", minutes, 1, deleted,
    )

    @Test
    fun `unset means on at Sunday 6pm, and a tombstone means off but keeps the time`() {
        assertEquals(PlanReminderSetting(true, DEFAULT_PLAN_REMINDER_MINUTE), planReminderSetting(null))
        assertEquals(DayOfWeek.SUNDAY, planReminderSetting(null).day)
        assertEquals(18 * 60, planReminderSetting(null).minuteOfDay)
        val off = planReminderSetting(row(1440 + 9 * 60, deleted = true))
        assertFalse(off.enabled)
        assertEquals(DayOfWeek.TUESDAY, off.day)
        assertEquals(PlanReminderSetting.of(DayOfWeek.TUESDAY, 9 * 60, enabled = false), off)
    }

    @Test
    fun `Sunday plans the coming week, and a Monday morning plans the same week`() {
        assertEquals(d("2026-11-30"), weekToPlan(d("2026-11-29"))) // Sun -> Mon 30
        assertEquals(d("2026-11-30"), weekToPlan(d("2026-11-30"))) // Mon -> its own week
        assertEquals(d("2026-12-07"), weekToPlan(d("2026-12-06")))
    }

    @Test
    fun `fires at the next Sunday 6pm for the week after it`() {
        val trigger = nextPlanReminder(PlanReminderSetting(), emptyList(), millis("2026-11-25T12:00"), zone)
        assertEquals(Trigger(PLAN_REMINDER_SLOT, TriggerKind.PLAN, d("2026-11-30"), millis("2026-11-29T18:00")), trigger)
    }

    @Test
    fun `once Sunday 6pm has passed, the next one is a week later`() {
        val trigger = nextPlanReminder(PlanReminderSetting(), emptyList(), millis("2026-11-29T18:00"), zone)!!
        assertEquals(millis("2026-12-06T18:00"), trigger.atMillis)
        assertEquals(d("2026-12-07"), trigger.date)
    }

    @Test
    fun `a week that already has a block is skipped, but template blocks don't count`() {
        val now = millis("2026-11-25T12:00")
        val planned = nextPlanReminder(PlanReminderSetting(), listOf(block("2026-12-02")), now, zone)!!
        assertEquals(d("2026-12-07"), planned.date)
        val templateOnly = nextPlanReminder(PlanReminderSetting(), listOf(block("x", template = true)), now, zone)!!
        assertEquals(d("2026-11-30"), templateOnly.date)
    }

    @Test
    fun `off means no reminder`() {
        assertNull(nextPlanReminder(PlanReminderSetting(enabled = false), emptyList(), millis("2026-11-25T12:00"), zone))
    }

    @Test
    fun `a pause that includes reminders skips that week's reminder`() {
        val now = millis("2026-11-25T12:00")
        val pause = PauseSpan(millis("2026-11-28T00:00"), millis("2026-12-01T00:00"), includeReminders = true)
        assertEquals(d("2026-12-07"), nextPlanReminder(PlanReminderSetting(), emptyList(), now, zone, listOf(pause))!!.date)
        val alarmsOnly = pause.copy(includeReminders = false)
        assertEquals(d("2026-11-30"), nextPlanReminder(PlanReminderSetting(), emptyList(), now, zone, listOf(alarmsOnly))!!.date)
    }

    @Test
    fun `a Monday 8am reminder plans that same week`() {
        val setting = PlanReminderSetting.of(DayOfWeek.MONDAY, 8 * 60)
        val trigger = nextPlanReminder(setting, emptyList(), millis("2026-11-29T20:00"), zone)!!
        assertEquals(millis("2026-11-30T08:00"), trigger.atMillis)
        assertEquals(d("2026-11-30"), trigger.date)
    }
}
