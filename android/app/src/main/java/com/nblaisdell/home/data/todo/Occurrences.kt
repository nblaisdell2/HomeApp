package com.nblaisdell.home.data.todo

import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * Which occurrence of a to-do is current, and what counts where (HOME-22, HOME-72, HOME-73).
 * Pure functions over the to-do and its occurrence rows; nothing here writes.
 */

/** How far back a carry-over to-do looks for a missed occurrence; also the occurrence query window. */
const val LOOKBACK_DAYS = 400L

/**
 * One occurrence of a to-do: [date] is its scheduled day (a one-off's due date, possibly null),
 * [row] what has happened to it, if anything.
 */
data class TodoInstance(
    val todo: TodoEntity,
    val date: LocalDate?,
    val row: TodoOccurrenceEntity?,
) {
    val recurring: Boolean get() = todo.recurrence != null

    /** The occurrence row's id, whether or not it exists yet. */
    val id: String get() = TodoIds.occurrence(todo.id, if (recurring) date else null)

    val status: OccurrenceStatus get() = row?.status ?: OccurrenceStatus.OPEN
    val isDone: Boolean get() = status == OccurrenceStatus.DONE

    /** The day it's planned for: moved there, or its scheduled day. */
    val day: LocalDate? get() = row?.plannedDate ?: date

    /** Checked steps that still exist on the to-do. */
    val checkedStepIds: Set<String>
        get() = row?.checkedStepIds.orEmpty().toSet().intersect(todo.steps.map { it.id }.toSet())

    /** Minutes it takes, or counted once done. */
    val minutes: Int? get() = if (isDone) row?.spentMinutes ?: todo.estimateMinutes else todo.estimateMinutes

    fun isOverdue(today: LocalDate): Boolean = !isDone && status != OccurrenceStatus.SKIPPED && day != null && day!! < today
}

/**
 * The scheduled date of a recurring to-do's open occurrence on [today], or null if there is none
 * (the rule has ended, or every occurrence is done).
 *
 * - Roll forward (default): the latest occurrence on or before today if nobody acted on it,
 *   otherwise the next one nobody acted on. A daily routine missed for five days shows once,
 *   due today; the older days are simply missed.
 * - Carry over: the earliest occurrence nobody acted on, so a missed monthly bill stays overdue
 *   until it's done or skipped.
 *
 * Done and skipped rows count as acted on; open rows (a step checked, a plan move) don't.
 */
fun openOccurrenceDate(rule: Recurrence, rows: Collection<TodoOccurrenceEntity>, today: LocalDate): LocalDate? {
    val acted = rows.filter { it.status != OccurrenceStatus.OPEN }.mapNotNull { it.occurrenceDate }.toSet()
    if (rule.carryOver) {
        val from = maxOf(rule.startsOn, today.minusDays(LOOKBACK_DAYS))
        return generateSequence(rule.nextOnOrAfter(from)) { rule.nextAfter(it) }
            .take(MAX_SCAN)
            .firstOrNull { it !in acted }
    }
    if (rule.endsOn != null && rule.endsOn < today) return null
    val latest = rule.previousOrSame(today)
    if (latest != null && latest !in acted) return latest
    return generateSequence(rule.nextAfter(latest ?: rule.startsOn.minusDays(1))) { rule.nextAfter(it) }
        .take(MAX_SCAN)
        .firstOrNull { it !in acted }
}

private const val MAX_SCAN = 2_000

/**
 * The occurrence the to-do list shows for [todo]: a one-off's single occurrence (open or done),
 * or a recurring to-do's open occurrence. Null when a recurring to-do has none.
 */
fun currentInstance(todo: TodoEntity, rows: Collection<TodoOccurrenceEntity>, today: LocalDate): TodoInstance? {
    val rule = todo.recurrence
        ?: return TodoInstance(todo, todo.dueDate, rows.firstOrNull { it.occurrenceDate == null })
    val date = openOccurrenceDate(rule, rows, today) ?: return null
    return TodoInstance(todo, date, rows.firstOrNull { it.occurrenceDate == date })
}

/** Recurring occurrences completed or skipped on [day], for the list's "Done today" section. */
fun actedOn(
    todo: TodoEntity,
    rows: Collection<TodoOccurrenceEntity>,
    day: LocalDate,
    zone: ZoneId,
): List<TodoInstance> = rows
    .filter { it.status == OccurrenceStatus.DONE && it.completedAt?.let { at -> localDate(at, zone) } == day }
    .map { TodoInstance(todo, if (todo.recurrence != null) it.occurrenceDate else todo.dueDate, it) }

fun localDate(epochMillis: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()

/** The result of checking or unchecking one step: the new checked set and whether that completes it. */
data class StepToggle(val checkedStepIds: List<String>, val status: OccurrenceStatus)

/**
 * Checks or unchecks [stepId] (HOME-73). Checking the last unchecked step completes the
 * occurrence; unchecking a step on a completed occurrence reopens it. Ids of steps removed from
 * the to-do are dropped.
 */
fun toggleStep(steps: List<TodoStep>, checked: Collection<String>, stepId: String, current: OccurrenceStatus): StepToggle {
    val ids = steps.map { it.id }
    val now = checked.toMutableSet().apply { if (!add(stepId)) remove(stepId) }.filter { it in ids }
    val allDone = ids.isNotEmpty() && ids.all { it in now }
    val status = when {
        allDone -> OccurrenceStatus.DONE
        current == OccurrenceStatus.DONE -> OccurrenceStatus.OPEN
        else -> current
    }
    return StepToggle(ids.filter { it in now }, status)
}
