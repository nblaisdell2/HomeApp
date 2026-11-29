package com.nblaisdell.home.alarm

import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.todo.PlanReminderSetting
import com.nblaisdell.home.data.todo.startOfWeek
import com.nblaisdell.home.data.todo.weekPlanned
import com.nblaisdell.home.data.todo.weekToPlan
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/*
 * When the weekly planning reminder fires (HOME-36). Pure, so it's unit-tested in
 * PlanReminderTest; AlarmScheduler hands the result to AlarmManager like a to-do's trigger.
 */

/** The trigger slot's "to-do id" for the planning reminder. */
const val PLAN_REMINDER_SLOT = "plan"

/**
 * The next planning reminder after [nowMillis], as a PLAN trigger whose date is the Monday of the
 * week to plan, or null when it's off. Weeks already planned on either device, and reminders that
 * fall in a pause including reminders, are skipped.
 */
fun nextPlanReminder(
    setting: PlanReminderSetting,
    blocks: Collection<PlannedBlockEntity>,
    nowMillis: Long,
    zone: ZoneId,
    pauses: Collection<PauseSpan> = emptyList(),
): Trigger? {
    if (!setting.enabled) return null
    val monday = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().startOfWeek()
    val time = LocalTime.of(setting.minuteOfDay / 60, setting.minuteOfDay % 60)
    for (weeks in 0L..LOOKAHEAD_WEEKS) {
        val date = monday.plusWeeks(weeks).plusDays((setting.day.value - 1).toLong())
        val at = date.atTime(time).atZone(zone).toInstant().toEpochMilli()
        if (at <= nowMillis) continue
        val week = weekToPlan(date)
        if (weekPlanned(week, blocks) || pausedAt(pauses, at, TriggerKind.REMINDER)) continue
        return Trigger(PLAN_REMINDER_SLOT, TriggerKind.PLAN, week, at)
    }
    return null
}

private const val LOOKAHEAD_WEEKS = 8L
