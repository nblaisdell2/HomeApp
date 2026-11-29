package com.nblaisdell.home.data.todo

import com.nblaisdell.home.data.local.TimeBudgetEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import java.time.LocalDate
import java.time.ZoneId

/*
 * The time budget (HOME-78): Evercent for hours. Each day has hours available; planned to-dos
 * use them up by type, and whatever is left is still "to budget". Pure: everything comes in as
 * arguments, so the rules below are unit-tested in PlannerTest.
 *
 * Where an occurrence counts:
 * - done: on the day it was completed, with the minutes recorded then;
 * - skipped: nowhere;
 * - open: on the day it's planned for (moved there, else its scheduled or due day). If that day
 *   has passed, it's overdue and counts on today, but only if it's still the to-do's current
 *   occurrence; older missed occurrences of a recurring to-do count nowhere;
 * - open with no day at all: the Unplanned tray.
 */

/** One occurrence placed in the plan. [minutes] is null when the to-do has no estimate. */
data class PlanItem(val instance: TodoInstance, val day: LocalDate?, val minutes: Int?) {
    val todo: TodoEntity get() = instance.todo
    val type: TodoType get() = instance.todo.type
    val done: Boolean get() = instance.isDone
}

data class DayPlan(
    val date: LocalDate,
    /** Null when no hours are set for this day (neither an override nor its weekday). */
    val availableMinutes: Int?,
    val items: List<PlanItem>,
) {
    val minutesByType: Map<TodoType, Int> =
        TodoType.entries.associateWith { type -> items.filter { it.type == type }.sumOf { it.minutes ?: 0 } }
    val plannedMinutes: Int = minutesByType.values.sum()
    val doneMinutes: Int = items.filter { it.done }.sumOf { it.minutes ?: 0 }
    val leftMinutes: Int = (availableMinutes ?: 0) - plannedMinutes
    val overbooked: Boolean = leftMinutes < 0
    val unestimated: Int = items.count { it.minutes == null }
}

/** Progress toward a weekly target. [done] has been completed this week; [planned] is still ahead. */
data class TargetProgress(
    val label: String,
    val type: TodoType,
    val targetMinutes: Int,
    val doneMinutes: Int,
    val plannedMinutes: Int,
    val todoId: String? = null,
) {
    val remainingMinutes: Int get() = (targetMinutes - doneMinutes).coerceAtLeast(0)
    val onTrack: Boolean get() = doneMinutes + plannedMinutes >= targetMinutes
}

data class Plan(
    val days: List<DayPlan>,
    /** Open one-offs with no due or planned day, to be placed on a day. */
    val unplanned: List<PlanItem>,
    val typeTargets: List<TargetProgress>,
    val todoTargets: List<TargetProgress>,
) {
    val availableMinutes: Int = days.sumOf { it.availableMinutes ?: 0 }
    val minutesByType: Map<TodoType, Int> =
        TodoType.entries.associateWith { type -> days.sumOf { it.minutesByType.getValue(type) } }
    val plannedMinutes: Int = minutesByType.values.sum()
    val leftMinutes: Int = availableMinutes - plannedMinutes
    val overbooked: Boolean = leftMinutes < 0
    val hoursSet: Boolean = days.any { it.availableMinutes != null }
    val unestimated: Int = days.sumOf { it.unestimated }
}

/** Minutes available on [date]: its override, else its weekday's setting, else null (not set). */
fun availableMinutes(date: LocalDate, budgets: Collection<TimeBudgetEntity>): Int? =
    budgets.firstOrNull { it.scope == BudgetScope.DATE && it.key == date.toString() }?.minutes
        ?: budgets.firstOrNull { it.scope == BudgetScope.WEEKDAY && it.key == date.dayOfWeek.value.toString() }?.minutes

/** Every occurrence of [todo] that counts somewhere in [days] (or is unplanned), with its day. */
fun placements(
    todo: TodoEntity,
    rows: Collection<TodoOccurrenceEntity>,
    days: ClosedRange<LocalDate>,
    today: LocalDate,
    zone: ZoneId,
): List<PlanItem> {
    val rule = todo.recurrence
    val open = rule?.let { openOccurrenceDate(it, rows, today) }
    val instances = if (rule == null) {
        listOf(TodoInstance(todo, todo.dueDate, rows.firstOrNull { it.occurrenceDate == null }))
    } else {
        val byDate = rows.filter { it.occurrenceDate != null }.associateBy { it.occurrenceDate!! }
        val dates = (rule.datesIn(days.start, days.endInclusive) + byDate.keys + listOfNotNull(open)).toSortedSet()
        dates.map { TodoInstance(todo, it, byDate[it]) }
            .filter { it.date == open || it.row != null || it.date!! >= today }
    }
    return instances.mapNotNull { instance ->
        val day = when (instance.status) {
            OccurrenceStatus.SKIPPED -> return@mapNotNull null
            OccurrenceStatus.DONE -> instance.row?.completedAt?.let { localDate(it, zone) } ?: instance.day
            OccurrenceStatus.OPEN -> when {
                instance.day == null -> null
                instance.day!! >= today -> instance.day
                // Overdue: counts today if it's still the one to do, otherwise it was missed.
                rule == null || instance.date == open -> today
                else -> return@mapNotNull null
            }
        }
        // Past days count only what was actually done.
        if (day != null && day < today && !instance.isDone) return@mapNotNull null
        if (day != null && day !in days) return@mapNotNull null
        if (day == null && (instance.isDone || rule != null)) return@mapNotNull null
        PlanItem(instance, day, instance.minutes)
    }
}

/**
 * The plan for [dates] (one day, or a Monday-to-Sunday week): what's planned each day against
 * the hours available, plus progress toward weekly targets for the week containing them.
 */
fun planFor(
    dates: List<LocalDate>,
    today: LocalDate,
    todos: Collection<TodoEntity>,
    occurrences: Collection<TodoOccurrenceEntity>,
    budgets: Collection<TimeBudgetEntity>,
    zone: ZoneId,
): Plan {
    val range = dates.min()..dates.max()
    val week = weekOf(range.start).let { it.first()..it.last() }
    val rowsByTodo = occurrences.groupBy { it.todoId }

    val items = todos.flatMap { placements(it, rowsByTodo[it.id].orEmpty(), range, today, zone) }
    val days = dates.map { date -> DayPlan(date, availableMinutes(date, budgets), items.filter { it.day == date }) }

    // Targets always cover the whole week, even in the Today view.
    val weekItems = todos.associateWith { placements(it, rowsByTodo[it.id].orEmpty(), week, today, zone) }
    fun progress(label: String, type: TodoType, target: Int, of: List<PlanItem>, todoId: String? = null) = TargetProgress(
        label = label,
        type = type,
        targetMinutes = target,
        doneMinutes = of.filter { it.done }.sumOf { it.minutes ?: 0 },
        plannedMinutes = of.filter { !it.done && it.day != null }.sumOf { it.minutes ?: 0 },
        todoId = todoId,
    )
    val typeTargets = TodoType.entries.mapNotNull { type ->
        val target = budgets.firstOrNull { it.scope == BudgetScope.TYPE && it.key == type.name.lowercase() }
            ?.minutes?.takeIf { it > 0 } ?: return@mapNotNull null
        progress(type.label, type, target, weekItems.filterKeys { it.type == type }.values.flatten())
    }
    val todoTargets = todos
        .filter { it.recurrence != null && (it.weeklyTargetMinutes ?: 0) > 0 }
        .sortedBy { it.title.lowercase() }
        .map { progress(it.title, it.type, it.weeklyTargetMinutes!!, weekItems.getValue(it), it.id) }

    return Plan(
        days = days,
        unplanned = items.filter { it.day == null },
        typeTargets = typeTargets,
        todoTargets = todoTargets,
    )
}

/** "1h 30m", "45m", "2h". Negative values are shown as their size. */
fun formatMinutes(minutes: Int): String {
    val m = kotlin.math.abs(minutes)
    val h = m / 60
    val rest = m % 60
    return when {
        h == 0 -> "${rest}m"
        rest == 0 -> "${h}h"
        else -> "${h}h ${rest}m"
    }
}
