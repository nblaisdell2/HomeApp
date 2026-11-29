package com.nblaisdell.home.data.todo

import kotlinx.serialization.Serializable
import java.time.DayOfWeek
import java.time.LocalDate

/** Need to do (appointments, laundry, routines), have to do (exercise, cooking), want to do (reading, gaming). */
enum class TodoType(val label: String) {
    NEED("Need to do"),
    HAVE("Have to do"),
    WANT("Want to do"),
}

/**
 * How hard the app pushes for a to-do. Stored and editable now; enforcing it (reminders, alarms,
 * screen takeover) is the Alarms & Enforcement epic (HOME-4).
 */
enum class Enforcement(val label: String) {
    NONE("None"),
    REMINDER("Reminder"),
    ALARM("Alarm"),
    BLOCKING("Blocking"),
}

enum class Frequency { DAILY, WEEKLY, MONTHLY }

enum class OccurrenceStatus { OPEN, DONE, SKIPPED }

/** What an emergency override got past (HOME-75). */
enum class OverrideKind { ALARM, BLOCKING }

/** What a [com.nblaisdell.home.data.local.TimeBudgetEntity] row means; see its `key`. */
enum class BudgetScope { WEEKDAY, DATE, TYPE, DAY_START, DAY_END, PLAN_REMINDER }

/** One checklist step (HOME-73). Its checked state lives on each occurrence. */
@Serializable
data class TodoStep(val id: String, val title: String)

/**
 * A repeat rule (HOME-72). The schedule is fixed to [startsOn]: "every 2 weeks" counts weeks
 * from the week containing [startsOn], "every 3 days" counts days from it.
 *
 * @param weekdays weekly only: bitmask of [DayOfWeek]s, Monday = 1 ... Sunday = 64.
 * @param monthDay monthly only: day of month, clamped to shorter months (31 → Feb 28).
 * @param carryOver true: a missed occurrence stays open until done or skipped.
 *   false: only the latest one shows, and older missed dates are just missed.
 */
data class Recurrence(
    val freq: Frequency,
    val interval: Int = 1,
    val weekdays: Int = 0,
    val monthDay: Int? = null,
    val startsOn: LocalDate,
    val endsOn: LocalDate? = null,
    val carryOver: Boolean = false,
) {
    companion object {
        fun bit(day: DayOfWeek) = 1 shl (day.value - 1)
        fun mask(days: Collection<DayOfWeek>) = days.fold(0) { acc, d -> acc or bit(d) }
        val WEEKDAYS = mask(DayOfWeek.entries.take(5))
    }
}

fun Recurrence.hasDay(day: DayOfWeek) = weekdays and Recurrence.bit(day) != 0
