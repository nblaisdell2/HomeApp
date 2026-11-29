package com.nblaisdell.home.alarm

import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.nextOnOrAfter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * When each to-do's alarm or reminder fires (HOME-25, HOME-29). Pure functions over the to-do
 * and its occurrence rows, so they're unit-tested without Android; AlarmScheduler hands the
 * results to AlarmManager.
 */

/** Dismiss delay for an alarm that hasn't set its own (HOME-28). */
const val DEFAULT_DISMISS_DELAY_SECONDS = 120

enum class TriggerKind { ALARM, REMINDER }

/**
 * One scheduled firing: [date] is the occurrence it belongs to (null for a one-off, whose single
 * occurrence has no date), [atMillis] the wall-clock instant it fires.
 */
data class Trigger(val todoId: String, val kind: TriggerKind, val date: LocalDate?, val atMillis: Long) {
    /** Identifies the AlarmManager slot: one per to-do and kind, replaced when the time moves. */
    val key: String get() = "$todoId/${kind.name.lowercase()}"
}

private fun Enforcement.triggerKind(): TriggerKind? = when (this) {
    Enforcement.ALARM -> TriggerKind.ALARM
    Enforcement.REMINDER -> TriggerKind.REMINDER
    Enforcement.NONE, Enforcement.BLOCKING -> null
}

/**
 * True while an occurrence still needs its alarm or reminder: the to-do still has one, and the
 * occurrence hasn't been completed, skipped, dismissed or overridden.
 */
fun needsEnforcement(todo: TodoEntity?, row: TodoOccurrenceEntity?): Boolean =
    todo != null && !todo.deleted && todo.enforcement != Enforcement.NONE &&
        (row == null || row.deleted || (row.status == OccurrenceStatus.OPEN && row.releasedAt == null))

/** True while an alarm should ring (or keep ringing) for this occurrence of [todo]. */
fun shouldRing(todo: TodoEntity?, row: TodoOccurrenceEntity?): Boolean =
    todo?.enforcement == Enforcement.ALARM && needsEnforcement(todo, row)

/**
 * The next time [todo] fires after [nowMillis], or null if it never will: it has no alarm or
 * reminder, no due time, a one-off with no due date, or every remaining occurrence is done.
 * An occurrence fires on its scheduled day at the to-do's due time; a moved (planned) occurrence
 * keeps its alarm on the scheduled day.
 */
fun nextTrigger(
    todo: TodoEntity,
    rows: Collection<TodoOccurrenceEntity>,
    nowMillis: Long,
    zone: ZoneId,
): Trigger? {
    if (todo.deleted) return null
    val kind = todo.enforcement.triggerKind() ?: return null
    val time = todo.dueTime ?: return null
    fun at(date: LocalDate) = date.atTime(time).atZone(zone).toInstant().toEpochMilli()

    val rule = todo.recurrence
    if (rule == null) {
        val date = todo.dueDate ?: return null
        val row = rows.firstOrNull { it.occurrenceDate == null && !it.deleted }
        val fireAt = at(date)
        return if (fireAt > nowMillis && needsEnforcement(todo, row)) Trigger(todo.id, kind, null, fireAt) else null
    }

    val byDate = rows.filter { !it.deleted && it.occurrenceDate != null }.associateBy { it.occurrenceDate }
    // Start the day before, in case the zone puts today's local date behind the instant's.
    val start = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().minusDays(1)
    return generateSequence(rule.nextOnOrAfter(start)) { rule.nextOnOrAfter(it.plusDays(1)) }
        .take(MAX_SCAN)
        .firstOrNull { at(it) > nowMillis && needsEnforcement(todo, byDate[it]) }
        ?.let { Trigger(todo.id, kind, it, at(it)) }
}

/** Every to-do's next trigger. */
fun nextTriggers(
    todos: Collection<TodoEntity>,
    rows: Collection<TodoOccurrenceEntity>,
    nowMillis: Long,
    zone: ZoneId,
): List<Trigger> {
    val rowsByTodo = rows.groupBy { it.todoId }
    return todos.mapNotNull { nextTrigger(it, rowsByTodo[it.id].orEmpty(), nowMillis, zone) }
}

/** The occurrence row [trigger]-style (to-do, date) refers to, if one exists. */
fun occurrenceRow(rows: Collection<TodoOccurrenceEntity>, date: LocalDate?): TodoOccurrenceEntity? =
    rows.firstOrNull { !it.deleted && it.occurrenceDate == date }

private const val MAX_SCAN = 1_000
