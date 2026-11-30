package com.nblaisdell.home.data.todo

import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TimeBudgetEntity
import java.time.DayOfWeek
import java.time.LocalDate

/*
 * The weekly planning reminder's setting (HOME-36). Stored as a time_budgets row (scope
 * plan_reminder, key "weekly") holding minutes from Monday 00:00. No row means on at the
 * default, Sunday 6pm; a tombstoned row means off (keeping the time for when it's turned on).
 */

/** Sunday 6pm, in minutes from Monday 00:00. */
const val DEFAULT_PLAN_REMINDER_MINUTE = 6 * 1440 + 18 * 60

/** When the reminder fires, as minutes from Monday 00:00, and whether it's on. */
data class PlanReminderSetting(val enabled: Boolean = true, val minuteOfWeek: Int = DEFAULT_PLAN_REMINDER_MINUTE) {
    val day: DayOfWeek get() = DayOfWeek.of(minuteOfWeek / DAY_MINUTES + 1)
    val minuteOfDay: Int get() = minuteOfWeek % DAY_MINUTES

    companion object {
        fun of(day: DayOfWeek, minuteOfDay: Int, enabled: Boolean = true) =
            PlanReminderSetting(enabled, (day.value - 1) * DAY_MINUTES + minuteOfDay)
    }
}

/** The setting stored in [row], which may be tombstoned (off) or missing (the default). */
fun planReminderSetting(row: TimeBudgetEntity?): PlanReminderSetting =
    if (row == null) PlanReminderSetting()
    else PlanReminderSetting(enabled = !row.deleted, minuteOfWeek = row.minutes.coerceIn(0, 7 * DAY_MINUTES - 1))

/** True once the week starting [monday] has a planned block, on either device. */
fun weekPlanned(monday: LocalDate, blocks: Collection<PlannedBlockEntity>): Boolean {
    val sunday = monday.plusDays(6)
    return blocks.any { !it.deleted && !it.template && it.date != null && it.date >= monday && it.date <= sunday }
}

/** The week a reminder on [date] asks to plan: the one starting after that day. Sunday plans the coming week. */
fun weekToPlan(date: LocalDate): LocalDate = date.plusDays(1).startOfWeek()
