package com.nblaisdell.home.ui.screens.todo

import com.nblaisdell.home.data.jira.JiraStatusCategory
import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.TodoInstance
import com.nblaisdell.home.data.todo.TodoType
import com.nblaisdell.home.data.todo.actedOn
import com.nblaisdell.home.data.todo.currentInstance
import com.nblaisdell.home.data.todo.describe
import com.nblaisdell.home.data.todo.formatMinutes
import com.nblaisdell.home.data.todo.localDate
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/** A list section: one per to-do type for what's on now, then Upcoming, then Done today. */
data class TodoSection(val key: String, val title: String, val items: List<TodoInstance>)

/**
 * The to-do list (HOME-19). Each to-do shows once: a one-off until it's done, a recurring one
 * as its current occurrence. Anything due today, overdue or undated is grouped by type
 * (Need / Have / Want); later dates go to Upcoming; what was finished today stays visible at
 * the bottom so a mis-tap is easy to spot.
 */
internal fun listSections(
    todos: Collection<TodoEntity>,
    occurrences: Collection<TodoOccurrenceEntity>,
    today: LocalDate,
    zone: ZoneId,
): List<TodoSection> {
    val rowsByTodo = occurrences.groupBy { it.todoId }
    val current = todos.mapNotNull { currentInstance(it, rowsByTodo[it.id].orEmpty(), today) }
    val open = current.filter { it.status == OccurrenceStatus.OPEN }
    val doneToday = todos.flatMap { todo ->
        val rows = rowsByTodo[todo.id].orEmpty()
        if (todo.recurrence != null) actedOn(todo, rows, today, zone)
        else current.filter { it.todo.id == todo.id && it.isDone && it.row?.completedAt?.let { at -> localDate(at, zone) } == today }
    }

    val now = open.filter { it.day == null || it.day!! <= today }
    val upcoming = open.filter { it.day != null && it.day!! > today }
    return buildList {
        for (type in TodoType.entries) {
            val items = now.filter { it.todo.type == type }.sortedWith(listOrder(today))
            if (items.isNotEmpty()) add(TodoSection(type.name, type.label, items))
        }
        if (upcoming.isNotEmpty()) add(TodoSection(UPCOMING, "Upcoming", upcoming.sortedWith(listOrder(today))))
        if (doneToday.isNotEmpty()) {
            add(TodoSection(DONE, "Done today", doneToday.sortedByDescending { it.row?.completedAt ?: 0 }))
        }
    }
}

internal const val UPCOMING = "upcoming"
internal const val DONE = "done"

/** Overdue first, then by day and time (undated last), then by title. */
internal fun listOrder(today: LocalDate): Comparator<TodoInstance> =
    compareByDescending<TodoInstance> { it.isOverdue(today) }
        .thenBy(nullsLast()) { it.day }
        .thenBy(nullsLast()) { it.todo.dueTime }
        .thenBy { it.todo.title.lowercase() }

internal val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)
private val DAY = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)

/** "Today", "Tomorrow", "Overdue · Tue, Nov 24", "Fri, Dec 4", with the time when set. */
internal fun dueLabel(instance: TodoInstance, today: LocalDate): String? {
    val day = instance.day
    val time = instance.todo.dueTime?.format(TIME)
    val dayText = when {
        day == null -> null
        day == today -> "Today"
        day == today.plusDays(1) -> "Tomorrow"
        day < today -> "Overdue · ${day.format(DAY)}"
        else -> day.format(DAY)
    }
    return listOfNotNull(dayText, time).joinToString(" ").ifEmpty { null }
}

/**
 * Second line of a row: when, how it repeats, how long, and checklist progress. A finished to-do
 * also says when its [jiraIssue] is closed, since that may be what completed it (HOME-92).
 */
internal fun rowDetails(instance: TodoInstance, today: LocalDate, jiraIssue: JiraIssueEntity? = null): String? {
    val steps = instance.todo.steps
    return listOfNotNull(
        dueLabel(instance, today),
        instance.todo.recurrence?.describe(),
        instance.minutes?.let(::formatMinutes),
        if (steps.isNotEmpty()) "${instance.checkedStepIds.size}/${steps.size} steps" else null,
        if (instance.isDone && jiraIssue?.statusCategory == JiraStatusCategory.DONE) "Closed in Jira" else null,
    ).joinToString(" · ").ifEmpty { null }
}
