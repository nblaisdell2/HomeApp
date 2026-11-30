package com.nblaisdell.home.data.todo

import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/*
 * The calendar (HOME-6): this month and next, built from dated to-dos. Pure: everything comes in
 * as arguments, so the rules are unit-tested in CalendarTest.
 *
 * What shows where follows the plan (see placements in Planner.kt): a to-do sits on the day it's
 * planned for, else its due or scheduled day; done ones on the day they were done; an overdue
 * one on today. Past days show only what was done. Recurring to-dos show only when they have a
 * time (a class, a weekly call); untimed routines would put a dot on every day.
 */

/** How many days the Upcoming list covers, today included. */
const val UPCOMING_DAYS = 7

/** The months the calendar shows: this one and the next. */
fun calendarMonths(today: LocalDate): List<YearMonth> = YearMonth.from(today).let { listOf(it, it.plusMonths(1)) }

/** First day of this month to the last day of next month. */
fun calendarRange(today: LocalDate): ClosedRange<LocalDate> =
    calendarMonths(today).let { it.first().atDay(1)..it.last().atEndOfMonth() }

/** Whether [todo] belongs on the calendar: a one-off with a day, or a recurring one with a time. */
fun onCalendar(todo: TodoEntity): Boolean = todo.recurrence == null || todo.dueTime != null

/** Untimed (all-day) first, then by time, then by title. */
val calendarOrder: Comparator<PlanItem> =
    compareBy<PlanItem, LocalTime?>(nullsFirst()) { it.todo.dueTime }.thenBy { it.todo.title.lowercase() }

/** Everything on the calendar in [range], by day. Days with nothing on them are absent. */
fun calendarItems(
    todos: Collection<TodoEntity>,
    occurrences: Collection<TodoOccurrenceEntity>,
    range: ClosedRange<LocalDate>,
    today: LocalDate,
    zone: ZoneId,
): Map<LocalDate, List<PlanItem>> {
    val rowsByTodo = occurrences.groupBy { it.todoId }
    return todos
        .filter(::onCalendar)
        .flatMap { placements(it, rowsByTodo[it.id].orEmpty(), range, today, zone) }
        .filter { it.day != null }
        .groupBy { it.day!! }
        .mapValues { (_, items) -> items.sortedWith(calendarOrder) }
}

/** One day of the Upcoming list. */
data class CalendarDay(val date: LocalDate, val items: List<PlanItem>)

/**
 * The Upcoming list: today and the days after it, open items only (plus what was done today, so
 * a mis-tap is easy to spot). Days with nothing left are dropped.
 */
fun upcomingDays(itemsByDay: Map<LocalDate, List<PlanItem>>, today: LocalDate, days: Int = UPCOMING_DAYS): List<CalendarDay> =
    (0L until days).map(today::plusDays).mapNotNull { date ->
        val items = itemsByDay[date].orEmpty().filter { !it.done || date == today }
        if (items.isEmpty()) null else CalendarDay(date, items)
    }

/** How many open items Upcoming holds, for the home tile. */
fun upcomingCount(days: List<CalendarDay>): Int = days.sumOf { day -> day.items.count { !it.done } }

/**
 * [month] laid out in Monday-to-Sunday weeks: its days in order, with nulls before the 1st and
 * after the last day to fill the first and last weeks. Always a multiple of 7 long.
 */
fun monthGrid(month: YearMonth): List<LocalDate?> {
    val first = month.atDay(1)
    val lead = ChronoUnit.DAYS.between(first.startOfWeek(), first).toInt()
    val cells = List<LocalDate?>(lead) { null } + (1..month.lengthOfMonth()).map(month::atDay)
    return cells + List((7 - cells.size % 7) % 7) { null }
}

/** Plan blocks by the occurrence they belong to, keyed like [TodoInstance.id]. */
fun blocksByOccurrence(blocks: Collection<PlannedBlockEntity>): Map<String, List<PlannedBlockEntity>> = blocks
    .filter { !it.deleted && !it.template && it.date != null }
    .groupBy { TodoIds.occurrence(it.todoId, it.occurrenceDate) }
    .mapValues { (_, list) -> list.sortedWith(compareBy({ it.date }, { it.startMinute })) }

/** "Planned 9:00am–10:00am, 2:00pm–2:30pm" for [instance]'s blocks on [date], or null if none. */
fun plannedTimes(instance: TodoInstance, date: LocalDate, blocks: Map<String, List<PlannedBlockEntity>>): String? =
    blocks[instance.id].orEmpty()
        .filter { it.date == date }
        .takeIf { it.isNotEmpty() }
        ?.joinToString(", ", prefix = "Planned ") { "${formatClock(it.startMinute)}–${formatClock(it.endMinute)}" }
