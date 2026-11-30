package com.nblaisdell.home.data.todo

import com.nblaisdell.home.data.local.EnforcementOverrideEntity
import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TimeBudgetEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/*
 * How a week went (HOME-81): shown right before planning the next one. Pure, so the rules are
 * unit-tested in WeeklyReviewTest.
 *
 * - Planned is the time in that week's blocks; done is what was completed that week (the minutes
 *   recorded at completion, else the estimate), by type, whether it had a block or not.
 * - A block is missed once it has ended and its occurrence still isn't done (completing it later
 *   still counts). Skipped occurrences aren't missed: skipping is a decision.
 * - Overrides are the emergency overrides logged during the week.
 * - A routine's streak is how many of its scheduled occurrences in a row, up to the end of the
 *   week, were done; skipped ones are passed over. Only to-dos that repeat are listed.
 */

/** Planned and done minutes for one type. */
data class TypeReview(val type: TodoType, val plannedMinutes: Int, val doneMinutes: Int)

/** A block whose time passed without its to-do getting done. */
data class MissedBlock(val block: PlannedBlockEntity, val todo: TodoEntity)

/** An override logged during the week, with its to-do (null once the to-do is deleted). */
data class ReviewOverride(val override: EnforcementOverrideEntity, val todo: TodoEntity?)

/** A repeating to-do's record: [streak] done in a row, and [done] of [scheduled] this week. */
data class RoutineReview(val todo: TodoEntity, val streak: Int, val done: Int, val scheduled: Int)

data class WeeklyReview(
    val week: List<LocalDate>,
    val types: List<TypeReview>,
    /** Weekly targets (per type and per routine) and how much of each got done. */
    val targets: List<TargetProgress>,
    val missed: List<MissedBlock>,
    val overrides: List<ReviewOverride>,
    val routines: List<RoutineReview>,
) {
    val plannedMinutes: Int = types.sumOf { it.plannedMinutes }
    val doneMinutes: Int = types.sumOf { it.doneMinutes }

    /** The week the review leads into. */
    val nextWeek: LocalDate get() = week.first().plusWeeks(1)
}

/** The review of [week] (Monday to Sunday) as of [nowMillis]. */
fun weeklyReview(
    week: List<LocalDate>,
    nowMillis: Long,
    todos: Collection<TodoEntity>,
    occurrences: Collection<TodoOccurrenceEntity>,
    blocks: Collection<PlannedBlockEntity>,
    overrides: Collection<EnforcementOverrideEntity>,
    budgets: Collection<TimeBudgetEntity>,
    zone: ZoneId,
): WeeklyReview {
    val range = week.first()..week.last()
    val todosById = todos.associateBy { it.id }
    val rows = occurrences.filter { !it.deleted }
    val rowsByTodo = rows.groupBy { it.todoId }
    fun day(millis: Long) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    fun rowFor(todo: TodoEntity, occurrenceDate: LocalDate?) =
        rowsByTodo[todo.id].orEmpty().firstOrNull { it.occurrenceDate == (if (todo.recurrence != null) occurrenceDate else null) }

    val weekBlocks = blocks
        .filter { !it.deleted && !it.template && it.date != null && it.date in range }
        .mapNotNull { block -> todosById[block.todoId]?.takeUnless { it.deleted }?.let { block to it } }

    val doneRows = rows.filter { it.status == OccurrenceStatus.DONE && it.completedAt != null && day(it.completedAt) in range }
        .mapNotNull { row -> todosById[row.todoId]?.let { row to it } }

    val types = TodoType.entries.map { type ->
        TypeReview(
            type = type,
            plannedMinutes = weekBlocks.filter { it.second.type == type }.sumOf { it.first.minutes },
            doneMinutes = doneRows.filter { it.second.type == type }.sumOf { (row, todo) -> row.spentMinutes ?: todo.estimateMinutes ?: 0 },
        )
    }

    val missed = weekBlocks
        .filter { (block, todo) ->
            val end = block.date!!.atStartOfDay(zone).plusMinutes(block.endMinute.toLong()).toInstant().toEpochMilli()
            val status = rowFor(todo, block.occurrenceDate)?.status ?: OccurrenceStatus.OPEN
            end <= nowMillis && status == OccurrenceStatus.OPEN
        }
        .sortedWith(compareBy({ it.first.date }, { it.first.startMinute }))
        .map { (block, todo) -> MissedBlock(block, todo) }

    val start = week.first().atStartOfDay(zone).toInstant().toEpochMilli()
    val end = week.last().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val weekOverrides = overrides
        .filter { !it.deleted && it.overriddenAt in start until end }
        .sortedBy { it.overriddenAt }
        .map { ReviewOverride(it, todosById[it.todoId]) }

    val routines = todos
        .filter { !it.deleted && it.recurrence != null }
        .mapNotNull { todo -> routineReview(todo, rowsByTodo[todo.id].orEmpty(), week, day(nowMillis)) }
        .sortedWith(compareByDescending<RoutineReview> { it.streak }.thenBy { it.todo.title.lowercase() })

    // Targets as the Plan tab counts them, looking back from the end of the week.
    val asOf = minOf(week.last().plusDays(1), day(nowMillis).plusDays(1))
    val plan = planFor(week, asOf, todos, occurrences, budgets, zone)

    return WeeklyReview(week, types, plan.typeTargets + plan.todoTargets, missed, weekOverrides, routines)
}

/**
 * [todo]'s streak up to the end of [week] (or [today], if earlier), and how it did that week; null
 * if it wasn't scheduled that week. An occurrence today that isn't done yet doesn't break the
 * streak; the day isn't over.
 */
internal fun routineReview(
    todo: TodoEntity,
    rows: Collection<TodoOccurrenceEntity>,
    week: List<LocalDate>,
    today: LocalDate,
): RoutineReview? {
    val rule = todo.recurrence ?: return null
    val statusByDate = rows.filter { !it.deleted && it.occurrenceDate != null }.associate { it.occurrenceDate!! to it.status }
    val scheduled = rule.datesIn(week.first(), week.last())
    if (scheduled.isEmpty()) return null
    val done = scheduled.count { statusByDate[it] == OccurrenceStatus.DONE }

    var streak = 0
    var date: LocalDate? = rule.previousOrSame(minOf(week.last(), today))
    var looked = 0
    while (date != null && looked < MAX_STREAK_SCAN) {
        when (statusByDate[date]) {
            OccurrenceStatus.DONE -> streak++
            OccurrenceStatus.SKIPPED -> Unit
            else -> if (date != today) break
        }
        looked++
        date = rule.previousOrSame(date.minusDays(1))
    }
    return RoutineReview(todo, streak, done, scheduled.size)
}

/** "Tue 7:00pm". */
fun MissedBlock.label(): String =
    "${block.date!!.dayOfWeek.shortName()} ${formatClock(block.startMinute)}"

private const val MAX_STREAK_SCAN = 400

