package com.nblaisdell.home.ui.screens.alarms

import com.nblaisdell.home.alarm.DEFAULT_DISMISS_DELAY_SECONDS
import com.nblaisdell.home.alarm.PauseSpan
import com.nblaisdell.home.alarm.nextBlockWindow
import com.nblaisdell.home.alarm.nextTrigger
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.describe
import com.nblaisdell.home.ui.screens.todo.TIME
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * What the Alarms screen lists (HOME-30): every to-do with an enforcement level, grouped by
 * level, soonest first. Pure, so it's unit-tested.
 */

data class AlarmRow(
    val todo: TodoEntity,
    /** When it next fires (a block: its next window starts), or null if it never will. */
    val nextMillis: Long?,
    /** "Next: Tomorrow 7:00 AM", "No upcoming alarm", "Blocking now, until 9:00 AM". */
    val whenLabel: String,
    /** How it repeats, the dismiss delay, the checklist. */
    val details: String,
)

data class AlarmSection(val level: Enforcement, val title: String, val rows: List<AlarmRow>)

private val SECTION_ORDER = listOf(Enforcement.ALARM, Enforcement.BLOCKING, Enforcement.REMINDER)
private val DAY = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)

fun alarmSections(
    todos: Collection<TodoEntity>,
    occurrences: Collection<TodoOccurrenceEntity>,
    nowMillis: Long,
    zone: ZoneId,
    pauses: Collection<PauseSpan> = emptyList(),
): List<AlarmSection> {
    val rowsByTodo = occurrences.groupBy { it.todoId }
    val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()

    fun dayAndTime(millis: Long): String {
        val at = Instant.ofEpochMilli(millis).atZone(zone)
        val day = when (at.toLocalDate()) {
            today -> "Today"
            today.plusDays(1) -> "Tomorrow"
            else -> at.toLocalDate().format(DAY)
        }
        return "$day ${at.toLocalTime().format(TIME)}"
    }

    fun timeOf(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toLocalTime().format(TIME)

    fun row(todo: TodoEntity): AlarmRow {
        val next = nextTrigger(todo, rowsByTodo[todo.id].orEmpty(), nowMillis, zone, pauses)?.atMillis
        val label = when (todo.enforcement) {
            Enforcement.BLOCKING -> {
                val window = nextBlockWindow(todo, rowsByTodo[todo.id].orEmpty(), nowMillis, zone, pauses)
                when {
                    todo.enforceStart == null || todo.enforceEnd == null -> "No window set"
                    window == null -> "No upcoming block"
                    window.isOpen(nowMillis) -> "Blocking now, until ${timeOf(window.endMillis)}"
                    else -> "Next: ${dayAndTime(window.startMillis)} to ${timeOf(window.endMillis)}"
                }
            }
            else -> next?.let { "Next: ${dayAndTime(it)}" } ?: "No upcoming ${todo.enforcement.label.lowercase()}"
        }
        val repeat = todo.recurrence?.describe() ?: todo.dueDate?.let { "Once, ${it.format(DAY)}" } ?: "Once"
        val delay = if (todo.enforcement == Enforcement.ALARM) {
            val seconds = todo.dismissDelaySeconds ?: DEFAULT_DISMISS_DELAY_SECONDS
            if (seconds == 0) "Dismiss right away" else "Dismiss after ${formatDelay(seconds)}"
        } else null
        val steps = todo.steps.size.takeIf { it > 0 }?.let { if (it == 1) "1 step" else "$it steps" }
        return AlarmRow(todo, next, label, listOfNotNull(repeat, delay, steps).joinToString(" · "))
    }

    val byLevel = todos.filter { !it.deleted && it.enforcement != Enforcement.NONE }.groupBy { it.enforcement }
    return SECTION_ORDER.mapNotNull { level ->
        val rows = byLevel[level]?.map(::row)?.sortedWith(
            compareBy<AlarmRow, Long?>(nullsLast()) { it.nextMillis }
                .thenBy(nullsLast()) { it.todo.enforceStart }
                .thenBy { it.todo.title.lowercase() },
        )
        rows?.takeIf { it.isNotEmpty() }?.let { AlarmSection(level, sectionTitle(level), it) }
    }
}

private fun sectionTitle(level: Enforcement) = when (level) {
    Enforcement.ALARM -> "Alarms"
    Enforcement.BLOCKING -> "Blocking"
    Enforcement.REMINDER -> "Reminders"
    Enforcement.NONE -> ""
}

/** 30 -> "30 s", 120 -> "2 min", 90 -> "1 min 30 s". */
internal fun formatDelay(seconds: Int): String {
    val m = seconds / 60
    val s = seconds % 60
    return listOfNotNull(m.takeIf { it > 0 }?.let { "$it min" }, s.takeIf { it > 0 }?.let { "$it s" }).joinToString(" ")
}
