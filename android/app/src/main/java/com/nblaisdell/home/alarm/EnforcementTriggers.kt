package com.nblaisdell.home.alarm

import com.nblaisdell.home.data.local.EnforcementPauseEntity
import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.nextOnOrAfter
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/*
 * When each to-do's alarm or reminder fires (HOME-25, HOME-29), and when its blocking window is
 * open (HOME-24), allowing for pauses (HOME-88). Pure functions over the to-do and its
 * occurrence rows, so they're unit-tested without Android; AlarmScheduler hands the results to
 * AlarmManager.
 */

/** Dismiss delay for an alarm that hasn't set its own (HOME-28). */
const val DEFAULT_DISMISS_DELAY_SECONDS = 120

/** ALARM, REMINDER and BLOCK belong to a to-do; PLAN is the weekly planning reminder (HOME-36). */
enum class TriggerKind { ALARM, REMINDER, BLOCK, PLAN }

/**
 * One scheduled firing: [date] is the occurrence it belongs to (null for a one-off, whose single
 * occurrence has no date), [atMillis] the wall-clock instant it fires. For a block, [atMillis] is
 * the window's start, which is in the past while the window is open (AlarmManager then fires at
 * once). [blockId] is set when it fires because a planned block starts (HOME-80). For PLAN,
 * [date] is the Monday of the week to plan.
 */
data class Trigger(
    val todoId: String,
    val kind: TriggerKind,
    val date: LocalDate?,
    val atMillis: Long,
    val blockId: String? = null,
) {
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
 *
 * Occurrences in [blocked] (the ones with a planned block, see [blockedOccurrences]) don't fire
 * at their due time: their block start does instead (HOME-80, [nextBlockStart]). Blocking
 * windows are unaffected.
 */
fun nextTrigger(
    todo: TodoEntity,
    rows: Collection<TodoOccurrenceEntity>,
    nowMillis: Long,
    zone: ZoneId,
    pauses: Collection<PauseSpan> = emptyList(),
    blocked: Set<LocalDate?> = emptySet(),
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
        if (null in blocked) return null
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
        .firstOrNull {
            it !in blocked && at(it) > nowMillis && needsEnforcement(todo, byDate[it]) && !pausedAt(pauses, at(it), kind)
        }
        ?.let { Trigger(todo.id, kind, it, at(it)) }
}

/**
 * Every to-do's next triggers: its own (due time or blocking window) and the next start of one
 * of its planned blocks. When both fire the same way (the same AlarmManager slot), the earlier
 * wins; a blocking to-do can have both its window and a block-start reminder. [snoozes] maps a
 * block id to when its snoozed reminder fires again.
 */
fun nextTriggers(
    todos: Collection<TodoEntity>,
    rows: Collection<TodoOccurrenceEntity>,
    nowMillis: Long,
    zone: ZoneId,
    pauses: Collection<PauseSpan> = emptyList(),
    blocks: Collection<PlannedBlockEntity> = emptyList(),
    snoozes: Map<String, Long> = emptyMap(),
): List<Trigger> {
    val rowsByTodo = rows.groupBy { it.todoId }
    val blocksByTodo = blocks.filter { !it.deleted && !it.template && it.date != null }.groupBy { it.todoId }
    return todos.flatMap { todo ->
        val todoRows = rowsByTodo[todo.id].orEmpty()
        val todoBlocks = blocksByTodo[todo.id].orEmpty()
        val own = nextTrigger(todo, todoRows, nowMillis, zone, pauses, blockedOccurrences(todo, todoBlocks))
        val start = nextBlockStart(todo, todoRows, todoBlocks, nowMillis, zone, pauses, snoozes)
        when {
            start == null -> listOfNotNull(own)
            own == null -> listOf(start)
            own.kind == start.kind -> listOf(if (start.atMillis < own.atMillis) start else own)
            else -> listOf(own, start)
        }
    }
}

// ---- Planned blocks (HOME-80) ----

/** The occurrences of [todo] that have a planned block: their dates, or null for a one-off. */
fun blockedOccurrences(todo: TodoEntity, blocks: Collection<PlannedBlockEntity>): Set<LocalDate?> =
    blocks.filter { it.todoId == todo.id && !it.deleted && !it.template }
        .map { if (todo.recurrence != null) it.occurrenceDate else null }
        .toSet()

/**
 * True while a planned block of this occurrence should still announce its start: the to-do
 * exists and the occurrence hasn't been completed, skipped or overridden. Unlike
 * [needsEnforcement], to-dos without enforcement count too (they get a notification).
 */
fun needsBlockStart(todo: TodoEntity?, row: TodoOccurrenceEntity?): Boolean =
    todo != null && !todo.deleted &&
        (row == null || row.deleted || (row.status == OccurrenceStatus.OPEN && row.releasedAt == null))

/** How a block start fires: the full alarm for an alarm to-do, a notification for everything else. */
fun blockStartKind(todo: TodoEntity): TriggerKind =
    if (todo.enforcement == Enforcement.ALARM) TriggerKind.ALARM else TriggerKind.REMINDER

/** When [block] starts, as an instant. */
fun blockStartMillis(block: PlannedBlockEntity, zone: ZoneId): Long =
    block.date!!.atTime(LocalTime.of(block.startMinute / 60, block.startMinute % 60)).atZone(zone).toInstant().toEpochMilli()

/**
 * The next time one of [todo]'s planned [blocks] starts after [nowMillis] (or a snoozed one
 * fires again), while its occurrence still needs it and no pause covers it. Null if none will.
 */
fun nextBlockStart(
    todo: TodoEntity,
    rows: Collection<TodoOccurrenceEntity>,
    blocks: Collection<PlannedBlockEntity>,
    nowMillis: Long,
    zone: ZoneId,
    pauses: Collection<PauseSpan> = emptyList(),
    snoozes: Map<String, Long> = emptyMap(),
): Trigger? {
    if (todo.deleted) return null
    val kind = blockStartKind(todo)
    val recurring = todo.recurrence != null
    return blocks
        .filter { it.todoId == todo.id && !it.deleted && !it.template && it.date != null }
        .mapNotNull { block ->
            if (recurring && block.occurrenceDate == null) return@mapNotNull null
            val occurrenceDate = if (recurring) block.occurrenceDate else null
            if (!needsBlockStart(todo, occurrenceRow(rows, occurrenceDate))) return@mapNotNull null
            val at = snoozes[block.id]?.takeIf { it > nowMillis } ?: blockStartMillis(block, zone)
            if (at <= nowMillis || pausedAt(pauses, at, kind)) null else Trigger(todo.id, kind, occurrenceDate, at, block.id)
        }
        .minByOrNull { it.atMillis }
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
