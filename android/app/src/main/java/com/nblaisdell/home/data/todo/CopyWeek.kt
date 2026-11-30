package com.nblaisdell.home.data.todo

import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/*
 * Starting a week from last week's plan or the saved "typical week" (HOME-79). Pure, so the rules
 * are unit-tested in CopyWeekTest; PlanRepository writes what these return.
 *
 * - Each source block lands on the same weekday and time in the target week. Days already past
 *   (before today) are left alone.
 * - A recurring to-do's block follows its occurrence: last week's Tuesday occurrence becomes this
 *   week's, and is only copied if the rule schedules it. A template block (no occurrence) places
 *   the occurrence on its weekday, if there is one.
 * - A one-off still open from last week moves forward: its block itself moves to this week
 *   rather than being copied, so it isn't left behind as missed. Done, skipped and deleted
 *   to-dos stay where they are. A template places a one-off with a new block.
 * - An occurrence that already has a block in the target week isn't copied again, so running it
 *   twice, or after planning by hand, doesn't double up. A one-off split over several blocks
 *   copies all of them.
 * - Then every recurring occurrence this week that's still unplaced goes in its usual slot: the
 *   time and length of that to-do's most recent block.
 */

/** A block to create, or with [moves] set, an existing block to move to [date] and [startMinute]. */
data class BlockDraft(
    val instance: TodoInstance,
    val date: LocalDate,
    val startMinute: Int,
    val minutes: Int,
    val moves: PlannedBlockEntity? = null,
)

/**
 * The blocks to create in [week] (Monday to Sunday) from [source]: last week's plan blocks, or
 * the template rows. [existing] is every live plan block, for the duplicate check and usual slots.
 */
fun copyWeek(
    source: Collection<PlannedBlockEntity>,
    week: List<LocalDate>,
    today: LocalDate,
    todos: Collection<TodoEntity>,
    occurrences: Collection<TodoOccurrenceEntity>,
    existing: Collection<PlannedBlockEntity>,
): List<BlockDraft> {
    val monday = week.first()
    val sunday = week.last()
    val todosById = todos.filter { !it.deleted }.associateBy { it.id }
    val rowsByTodo = occurrences.filter { !it.deleted }.groupBy { it.todoId }
    val live = existing.filter { !it.deleted && !it.template && it.date != null }
    // Occurrences (to-do id, occurrence date) already placed in the target week.
    val placed = live.filter { it.date!! in monday..sunday }.map { it.todoId to it.occurrenceDate }.toSet()

    fun instance(todo: TodoEntity, occurrenceDate: LocalDate?): TodoInstance? {
        val rows = rowsByTodo[todo.id].orEmpty()
        val instance = if (todo.recurrence == null) {
            TodoInstance(todo, todo.dueDate, rows.firstOrNull { it.occurrenceDate == null })
        } else {
            val date = occurrenceDate ?: return null
            if (!todo.recurrence!!.isScheduled(date)) return null
            TodoInstance(todo, date, rows.firstOrNull { it.occurrenceDate == date })
        }
        return instance.takeIf { it.status == OccurrenceStatus.OPEN }
    }

    fun TodoInstance.key(): Pair<String, LocalDate?> = todo.id to (if (recurring) date else null)

    val drafts = mutableListOf<BlockDraft>()
    for (block in source.filter { !it.deleted }.sortedWith(compareBy({ it.date ?: LocalDate.MIN }, { it.weekday }, { it.startMinute }))) {
        val todo = todosById[block.todoId] ?: continue
        val (date, occurrenceDate) = if (block.template) {
            val day = monday.plusDays(((block.weekday ?: continue) - 1).toLong())
            day to day
        } else {
            val from = block.date ?: continue
            val offset = ChronoUnit.WEEKS.between(from.startOfWeek(), monday)
            from.plusWeeks(offset) to block.occurrenceDate?.plusWeeks(offset)
        }
        if (date < today || date !in monday..sunday) continue
        val target = instance(todo, if (todo.recurrence == null) null else occurrenceDate) ?: continue
        if (target.key() in placed) continue
        // A one-off's own block from last week moves forward; a recurring one is a new occurrence.
        val moves = block.takeIf { !it.template && !target.recurring }
        drafts += BlockDraft(target, date, block.startMinute, block.minutes, moves)
    }

    // Usual slots: recurring occurrences this week that are still unplaced.
    val draftKeys = drafts.map { it.instance.key() }.toSet()
    for (todo in todosById.values.filter { it.recurrence != null }.sortedBy { it.title.lowercase() }) {
        val usual = live.filter { it.todoId == todo.id && it.date!! < monday }.maxWithOrNull(compareBy({ it.date }, { it.startMinute }))
            ?: continue
        for (date in todo.recurrence!!.datesIn(maxOf(monday, today), sunday)) {
            val target = instance(todo, date) ?: continue
            if (target.key() in placed || target.key() in draftKeys) continue
            drafts += BlockDraft(target, date, usual.startMinute, usual.minutes)
        }
    }
    return drafts
}
