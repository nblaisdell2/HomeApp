package com.nblaisdell.home.alarm

import com.nblaisdell.home.data.local.EnforcementPauseEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.nextOnOrAfter
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * When each to-do's alarm or reminder fires (HOME-25, HOME-29), and when its blocking window is
 * open (HOME-24), allowing for pauses (HOME-88). Pure functions over the to-do and its
 * occurrence rows, so they're unit-tested without Android; AlarmScheduler hands the results to
 * AlarmManager.
 */

/** Dismiss delay for an alarm that hasn't set its own (HOME-28). */
const val DEFAULT_DISMISS_DELAY_SECONDS = 120

enum class TriggerKind { ALARM, REMINDER, BLOCK }

/**
 * One scheduled firing: [date] is the occurrence it belongs to (null for a one-off, whose single
 * occurrence has no date), [atMillis] the wall-clock instant it fires. For a block, [atMillis] is
 * the window's start, which is in the past while the window is open (AlarmManager then fires at
 * once).
 */
data class Trigger(val todoId: String, val kind: TriggerKind, val date: LocalDate?, val atMillis: Long) {
    /** Identifies the AlarmManager slot: one per to-do and kind, replaced when the time moves. */
    val key: String get() = "$todoId/${kind.name.lowercase()}"
}

private fun Enforcement.triggerKind(): TriggerKind? = when (this) {
    Enforcement.ALARM -> TriggerKind.ALARM
    Enforcement.REMINDER -> TriggerKind.REMINDER
    Enforcement.BLOCKING -> TriggerKind.BLOCK
    Enforcement.NONE -> null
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

// ---- Pauses (HOME-88) ----

/**
 * A period when enforcement is paused (sick day, vacation): alarms and blocking don't happen
 * from [startMillis] until [endMillis], and reminders don't either when [includeReminders].
 */
data class PauseSpan(val startMillis: Long, val endMillis: Long, val includeReminders: Boolean)

/** The pauses that still count: not cancelled, and with an end after their start. */
fun Collection<EnforcementPauseEntity>.toSpans(): List<PauseSpan> =
    filter { !it.deleted && it.endsAt > it.startsAt }.map { PauseSpan(it.startsAt, it.endsAt, it.includeReminders) }

/** True when a pause covers [millis] for [kind]: always for alarms and blocks, for reminders only if included. */
fun pausedAt(pauses: Collection<PauseSpan>, millis: Long, kind: TriggerKind): Boolean =
    pauses.any { millis >= it.startMillis && millis < it.endMillis && (kind != TriggerKind.REMINDER || it.includeReminders) }

/** The pause covering [millis] that ends last (pauses may overlap), or null. */
fun activePause(pauses: Collection<PauseSpan>, millis: Long): PauseSpan? =
    pauses.filter { millis >= it.startMillis && millis < it.endMillis }.maxByOrNull { it.endMillis }

/** The parts of [start, end) that no pause covers, in order. */
internal fun unpausedParts(start: Long, end: Long, pauses: Collection<PauseSpan>): List<Pair<Long, Long>> {
    val parts = mutableListOf<Pair<Long, Long>>()
    var from = start
    for (pause in pauses.filter { it.endMillis > start && it.startMillis < end }.sortedBy { it.startMillis }) {
        if (pause.startMillis > from) parts += from to pause.startMillis
        from = maxOf(from, pause.endMillis)
        if (from >= end) break
    }
    if (from < end) parts += from to end
    return parts
}

/**
 * The next time [todo] fires after [nowMillis], or null if it never will: it has no alarm or
 * reminder, no due time, a one-off with no due date, or every remaining occurrence is done.
 * An occurrence fires on its scheduled day at the to-do's due time; a moved (planned) occurrence
 * keeps its alarm on the scheduled day. A blocking to-do "fires" when its next open window starts.
 * An occurrence that falls inside a pause is skipped (it doesn't ring once the pause ends).
 */
fun nextTrigger(
    todo: TodoEntity,
    rows: Collection<TodoOccurrenceEntity>,
    nowMillis: Long,
    zone: ZoneId,
    pauses: Collection<PauseSpan> = emptyList(),
): Trigger? {
    if (todo.deleted) return null
    val kind = todo.enforcement.triggerKind() ?: return null
    if (kind == TriggerKind.BLOCK) {
        return nextBlockWindow(todo, rows, nowMillis, zone, pauses)?.let { Trigger(todo.id, kind, it.date, it.startMillis) }
    }
    val time = todo.dueTime ?: return null
    fun at(date: LocalDate) = date.atTime(time).atZone(zone).toInstant().toEpochMilli()

    val rule = todo.recurrence
    if (rule == null) {
        val date = todo.dueDate ?: return null
        val row = rows.firstOrNull { it.occurrenceDate == null && !it.deleted }
        val fireAt = at(date)
        val fires = fireAt > nowMillis && needsEnforcement(todo, row) && !pausedAt(pauses, fireAt, kind)
        return if (fires) Trigger(todo.id, kind, null, fireAt) else null
    }

    val byDate = rows.filter { !it.deleted && it.occurrenceDate != null }.associateBy { it.occurrenceDate }
    // Start the day before, in case the zone puts today's local date behind the instant's.
    val start = localDay(nowMillis, zone).minusDays(1)
    return generateSequence(rule.nextOnOrAfter(start)) { rule.nextOnOrAfter(it.plusDays(1)) }
        .take(MAX_SCAN)
        .firstOrNull { at(it) > nowMillis && needsEnforcement(todo, byDate[it]) && !pausedAt(pauses, at(it), kind) }
        ?.let { Trigger(todo.id, kind, it, at(it)) }
}

/** Every to-do's next trigger. */
fun nextTriggers(
    todos: Collection<TodoEntity>,
    rows: Collection<TodoOccurrenceEntity>,
    nowMillis: Long,
    zone: ZoneId,
    pauses: Collection<PauseSpan> = emptyList(),
): List<Trigger> {
    val rowsByTodo = rows.groupBy { it.todoId }
    return todos.mapNotNull { nextTrigger(it, rowsByTodo[it.id].orEmpty(), nowMillis, zone, pauses) }
}

/** The occurrence row [trigger]-style (to-do, date) refers to, if one exists. */
fun occurrenceRow(rows: Collection<TodoOccurrenceEntity>, date: LocalDate?): TodoOccurrenceEntity? =
    rows.firstOrNull { !it.deleted && it.occurrenceDate == date }

// ---- Blocking (HOME-24) ----

/**
 * One blocking window of [todoId]: from [startMillis] until [endMillis]. [date] is the occurrence
 * it belongs to (null for a one-off).
 */
data class BlockWindow(val todoId: String, val date: LocalDate?, val startMillis: Long, val endMillis: Long) {
    fun isOpen(nowMillis: Long): Boolean = nowMillis in startMillis until endMillis
}

/**
 * The window [todo] blocks on [day]: its From time that day until its Until time, the next day
 * when Until is earlier (or equal), e.g. 22:00 to 02:00. Null without both times.
 */
fun blockWindowOn(todo: TodoEntity, day: LocalDate, occurrenceDate: LocalDate?, zone: ZoneId): BlockWindow? {
    val from = todo.enforceStart ?: return null
    val until = todo.enforceEnd ?: return null
    val start = day.atTime(from).atZone(zone).toInstant().toEpochMilli()
    val endDay = if (until > from) day else day.plusDays(1)
    val end = endDay.atTime(until).atZone(zone).toInstant().toEpochMilli()
    return BlockWindow(todo.id, occurrenceDate, start, end)
}

/**
 * True while the occurrence still blocks in [window]: not completed or skipped, and not released
 * (by an override). A one-off without a due date blocks every day until it's done, so a release
 * only counts for the window it happened in.
 */
private fun stillBlocks(row: TodoOccurrenceEntity?, window: BlockWindow, undated: Boolean): Boolean {
    if (row == null || row.deleted) return true
    if (row.status != OccurrenceStatus.OPEN) return false
    val released = row.releasedAt ?: return true
    return undated && released < window.startMillis
}

/**
 * The first window of a blocking [todo] that hasn't ended by [nowMillis] and still blocks: the
 * open one, if any, or the next. Recurring to-dos block on their scheduled days; a one-off on
 * its due date, or every day until it's done if it has none. A pause cuts the paused part out
 * of a window: a block starts when a pause ends, and ends when one starts.
 */
fun nextBlockWindow(
    todo: TodoEntity,
    rows: Collection<TodoOccurrenceEntity>,
    nowMillis: Long,
    zone: ZoneId,
    pauses: Collection<PauseSpan> = emptyList(),
): BlockWindow? {
    if (todo.deleted || todo.enforcement != Enforcement.BLOCKING) return null
    if (todo.enforceStart == null || todo.enforceEnd == null) return null
    // From yesterday: last night's window may still be open.
    val yesterday = localDay(nowMillis, zone).minusDays(1)
    val rule = todo.recurrence
    if (rule != null) {
        val byDate = rows.filter { !it.deleted && it.occurrenceDate != null }.associateBy { it.occurrenceDate }
        return generateSequence(rule.nextOnOrAfter(yesterday)) { rule.nextOnOrAfter(it.plusDays(1)) }
            .take(MAX_SCAN)
            .mapNotNull { blockWindowOn(todo, it, it, zone) }
            .filter { it.endMillis > nowMillis && stillBlocks(byDate[it.date], it, undated = false) }
            .firstNotNullOfOrNull { it.firstUnpaused(nowMillis, pauses) }
    }
    val row = rows.firstOrNull { it.occurrenceDate == null && !it.deleted }
    val dueDate = todo.dueDate
    val days = if (dueDate != null) sequenceOf(dueDate) else generateSequence(yesterday) { it.plusDays(1) }.take(3)
    return days.mapNotNull { blockWindowOn(todo, it, null, zone) }
        .filter { it.endMillis > nowMillis && stillBlocks(row, it, undated = dueDate == null) }
        .firstNotNullOfOrNull { it.firstUnpaused(nowMillis, pauses) }
}

/** The first part of this window, not covered by a pause, that hasn't ended by [nowMillis]. */
private fun BlockWindow.firstUnpaused(nowMillis: Long, pauses: Collection<PauseSpan>): BlockWindow? =
    unpausedParts(startMillis, endMillis, pauses)
        .firstOrNull { (_, end) -> end > nowMillis }
        ?.let { (start, end) -> copy(startMillis = start, endMillis = end) }

/** The blocking windows open at [nowMillis], one per to-do, ending soonest first. */
fun openBlocks(
    todos: Collection<TodoEntity>,
    rows: Collection<TodoOccurrenceEntity>,
    nowMillis: Long,
    zone: ZoneId,
    pauses: Collection<PauseSpan> = emptyList(),
): List<BlockWindow> {
    val rowsByTodo = rows.groupBy { it.todoId }
    return todos.mapNotNull { nextBlockWindow(it, rowsByTodo[it.id].orEmpty(), nowMillis, zone, pauses) }
        .filter { it.isOpen(nowMillis) }
        .sortedBy { it.endMillis }
}

private fun localDay(millis: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

private const val MAX_SCAN = 1_000
