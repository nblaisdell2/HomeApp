package com.nblaisdell.home.data.todo

import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TimeBudgetEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZoneId

/*
 * The hourly week grid (HOME-5): to-do occurrences placed into time blocks. Pure: everything
 * comes in as arguments, so the layout rules are unit-tested in WeekPlannerTest.
 *
 * - Each day shows its window (day_start / day_end budgets, else 6:00 to 23:00); blocks outside
 *   it still show, and the grid can scroll past it.
 * - Blocks that overlap sit side by side in lanes.
 * - The tray holds every open occurrence this week (same rules as the Plan tab's placements)
 *   that has no block yet, plus undated one-offs.
 * - The header counts block minutes by type against the hours available.
 */

const val DAY_MINUTES = 1440
const val SNAP_MINUTES = 15
const val MIN_BLOCK_MINUTES = 15
const val DEFAULT_BLOCK_MINUTES = 30
const val DEFAULT_DAY_START = 6 * 60
const val DEFAULT_DAY_END = 23 * 60

/** The part of a day the grid shows by default, in minutes from midnight; [end] is exclusive. */
data class DayWindow(val start: Int, val end: Int) {
    val minutes: Int get() = end - start
}

/** [day]'s window: its day_start / day_end settings, else the default 6:00 to 23:00. */
fun dayWindow(day: DayOfWeek, budgets: Collection<TimeBudgetEntity>): DayWindow {
    fun setting(scope: BudgetScope) = budgets.firstOrNull { it.scope == scope && it.key == day.value.toString() && !it.deleted }?.minutes
    val start = setting(BudgetScope.DAY_START) ?: DEFAULT_DAY_START
    val end = setting(BudgetScope.DAY_END) ?: DEFAULT_DAY_END
    return if (start in 0 until end && end <= DAY_MINUTES) DayWindow(start, end) else DayWindow(DEFAULT_DAY_START, DEFAULT_DAY_END)
}

/** [minute] rounded to the nearest [step]. */
fun snap(minute: Int, step: Int = SNAP_MINUTES): Int = Math.floorDiv(minute + step / 2, step) * step

/** A block's start and length kept inside one day: starts by 23:45, at least 15 minutes, ends by midnight. */
fun clampBlock(startMinute: Int, minutes: Int): Pair<Int, Int> {
    val start = startMinute.coerceIn(0, DAY_MINUTES - MIN_BLOCK_MINUTES)
    return start to minutes.coerceIn(MIN_BLOCK_MINUTES, DAY_MINUTES - start)
}

/** How long a new block for [todo] is: its estimate, else half an hour. */
fun defaultBlockMinutes(todo: TodoEntity): Int = (todo.estimateMinutes ?: DEFAULT_BLOCK_MINUTES).coerceIn(MIN_BLOCK_MINUTES, DAY_MINUTES)

/** "7:00pm", "12:30am". */
fun formatClock(minute: Int): String {
    val m = Math.floorMod(minute, DAY_MINUTES)
    val h = m / 60
    val hour12 = if (h % 12 == 0) 12 else h % 12
    return "%d:%02d%s".format(hour12, m % 60, if (h < 12) "am" else "pm")
}

/** The occurrence a block belongs to, as the same key [TodoInstance.id] derives. */
fun PlannedBlockEntity.occurrenceKey(): Pair<String, LocalDate?> = todoId to occurrenceDate

private fun TodoInstance.key(): Pair<String, LocalDate?> = todo.id to (if (recurring) date else null)

/** One block on the grid. [lane] of [lanes] is its column among the blocks it overlaps. */
data class GridBlock(
    val block: PlannedBlockEntity,
    val instance: TodoInstance,
    val lane: Int,
    val lanes: Int,
) {
    val todo: TodoEntity get() = instance.todo
    val type: TodoType get() = instance.todo.type
    val done: Boolean get() = instance.isDone
}

data class GridDay(
    val date: LocalDate,
    val window: DayWindow,
    val blocks: List<GridBlock>,
)

/** An occurrence waiting to be placed. [day] is the day it's due or scheduled, if any. */
data class TrayItem(val instance: TodoInstance, val day: LocalDate?, val defaultMinutes: Int) {
    val todo: TodoEntity get() = instance.todo
}

data class WeekGrid(
    val days: List<GridDay>,
    val tray: List<TrayItem>,
    /** Block minutes per day against the hours available, in the Plan tab's shape for its header. */
    val summary: Plan,
) {
    /** The earliest start and latest end of any day's window or block, for the scroll range. */
    val firstMinute: Int get() = days.minOf { d -> minOf(d.window.start, d.blocks.minOfOrNull { it.block.startMinute } ?: DAY_MINUTES) }
    val lastMinute: Int get() = days.maxOf { d -> maxOf(d.window.end, d.blocks.maxOfOrNull { it.block.endMinute } ?: 0) }
}

/**
 * Assigns side-by-side lanes to [blocks] of one day: each block takes the first lane free at its
 * start, and every block in a run of overlapping blocks shares that run's lane count.
 */
internal fun <T> lanes(blocks: List<T>, start: (T) -> Int, end: (T) -> Int): List<Triple<T, Int, Int>> {
    val sorted = blocks.sortedWith(compareBy(start, { -end(it) }))
    val result = mutableListOf<Triple<T, Int, Int>>()
    var group = mutableListOf<Pair<T, Int>>()
    var groupEnd = Int.MIN_VALUE
    val laneEnds = mutableListOf<Int>()
    fun flush() {
        val count = (group.maxOfOrNull { it.second } ?: -1) + 1
        group.forEach { (b, lane) -> result += Triple(b, lane, count) }
        group = mutableListOf()
        laneEnds.clear()
    }
    for (b in sorted) {
        if (start(b) >= groupEnd) {
            flush()
            groupEnd = Int.MIN_VALUE
        }
        val lane = laneEnds.indexOfFirst { it <= start(b) }.takeIf { it >= 0 } ?: laneEnds.size.also { laneEnds += 0 }
        laneEnds[lane] = end(b)
        group += b to lane
        groupEnd = maxOf(groupEnd, end(b))
    }
    flush()
    return result
}

/**
 * The grid for [week] (Monday to Sunday). Blocks whose to-do is gone are left out; a block of an
 * occurrence that was skipped is left out too.
 */
fun weekGrid(
    week: List<LocalDate>,
    today: LocalDate,
    todos: Collection<TodoEntity>,
    occurrences: Collection<TodoOccurrenceEntity>,
    blocks: Collection<PlannedBlockEntity>,
    budgets: Collection<TimeBudgetEntity>,
    zone: ZoneId,
): WeekGrid {
    val todosById = todos.associateBy { it.id }
    val rowsByTodo = occurrences.groupBy { it.todoId }
    val range = week.first()..week.last()

    fun instanceOf(block: PlannedBlockEntity): TodoInstance? {
        val todo = todosById[block.todoId] ?: return null
        val rows = rowsByTodo[todo.id].orEmpty().filter { !it.deleted }
        return if (todo.recurrence == null) {
            TodoInstance(todo, todo.dueDate, rows.firstOrNull { it.occurrenceDate == null })
        } else {
            val date = block.occurrenceDate ?: return null
            TodoInstance(todo, date, rows.firstOrNull { it.occurrenceDate == date })
        }
    }

    val placed = blocks
        .filter { !it.deleted && !it.template && it.date != null && it.date in range }
        .mapNotNull { b -> instanceOf(b)?.takeIf { it.status != OccurrenceStatus.SKIPPED }?.let { b to it } }
    val blockedKeys = blocks.filter { !it.deleted && !it.template }.map { it.occurrenceKey() }.toSet()

    val days = week.map { date ->
        val ofDay = placed.filter { it.first.date == date }
        GridDay(
            date = date,
            window = dayWindow(date.dayOfWeek, budgets),
            blocks = lanes(ofDay, { it.first.startMinute }, { it.first.endMinute })
                .map { (pair, lane, count) -> GridBlock(pair.first, pair.second, lane, count) },
        )
    }

    val tray = todos
        .flatMap { placements(it, rowsByTodo[it.id].orEmpty(), range, today, zone) }
        .filter { !it.done && it.instance.key() !in blockedKeys }
        .map { TrayItem(it.instance, it.day, defaultBlockMinutes(it.todo)) }
        .sortedWith(compareBy<TrayItem, LocalDate?>(nullsLast()) { it.day }.thenBy { it.todo.type }.thenBy { it.todo.title.lowercase() })

    val base = planFor(week, today, todos, occurrences, budgets, zone)
    val summary = Plan(
        days = days.map { day ->
            DayPlan(
                date = day.date,
                availableMinutes = availableMinutes(day.date, budgets),
                items = day.blocks.map { PlanItem(it.instance, day.date, it.block.minutes) },
            )
        },
        unplanned = emptyList(),
        typeTargets = base.typeTargets,
        todoTargets = base.todoTargets,
    )
    return WeekGrid(days, tray, summary)
}

/**
 * The day an occurrence counts on once it has blocks: its earliest block's day, or null (its
 * own day) when it has none or that is its own day. Kept in [TodoOccurrenceEntity.plannedDate]
 * so the Plan tab and home summary agree with the grid.
 */
fun plannedDateFor(instance: TodoInstance, blocks: Collection<PlannedBlockEntity>): LocalDate? {
    val key = instance.todo.id to (if (instance.recurring) instance.date else null)
    val earliest = blocks.filter { !it.deleted && !it.template && it.occurrenceKey() == key }.mapNotNull { it.date }.minOrNull()
    return earliest?.takeIf { it != instance.date }
}
