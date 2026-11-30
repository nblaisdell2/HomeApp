package com.nblaisdell.home.ui.screens.calendar

import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.todo.PlanItem
import com.nblaisdell.home.data.todo.describe
import com.nblaisdell.home.data.todo.formatMinutes
import com.nblaisdell.home.data.todo.plannedTimes
import com.nblaisdell.home.ui.screens.todo.TIME
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/* Text for the Calendar screen (HOME-6). Plain functions, so CalendarTextTest can pin them. */

private val DAY = DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US)
private val LONG_DAY = DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.US)
internal val MONTH: DateTimeFormatter = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US)

/** An Upcoming day's heading: "Today", "Tomorrow", or "Fri, Dec 4". */
internal fun dayTitle(date: LocalDate, today: LocalDate): String = when (date) {
    today -> "Today"
    today.plusDays(1) -> "Tomorrow"
    else -> date.format(DAY)
}

/** The selected day's heading: "Today · Thursday, Nov 26", "Tuesday, Dec 8". */
internal fun selectedDayTitle(date: LocalDate, today: LocalDate): String =
    if (date == today) "Today · ${date.format(LONG_DAY)}" else date.format(LONG_DAY)

/** What TalkBack reads for a day cell: "Tue, Dec 8, today, 3 items". */
internal fun dayDescription(date: LocalDate, today: LocalDate, count: Int): String = listOfNotNull(
    date.format(DAY),
    if (date == today) "today" else null,
    when (count) {
        0 -> "nothing on"
        1 -> "1 item"
        else -> "$count items"
    },
).joinToString(", ")

/**
 * A row's second line: when (its time, or All day), whether it's overdue, how it repeats, how
 * long it takes, and its planned blocks on [date]. "6:00 PM · Weekly on Tue · 1h · Planned 6:00pm–7:00pm"
 */
internal fun calendarDetails(item: PlanItem, date: LocalDate, today: LocalDate, blocks: Map<String, List<PlannedBlockEntity>>): String =
    listOfNotNull(
        item.todo.dueTime?.format(TIME) ?: "All day",
        item.instance.day?.takeIf { item.instance.isOverdue(today) }?.let { "Overdue since ${it.format(DAY)}" },
        item.todo.recurrence?.describe(),
        item.minutes?.let(::formatMinutes),
        plannedTimes(item.instance, date, blocks),
    ).joinToString(" · ")
