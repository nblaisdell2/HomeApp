package com.nblaisdell.home.data.repository

import com.nblaisdell.home.data.local.PlannedBlockDao
import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TodoDao
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceDao
import com.nblaisdell.home.data.local.TransactionRunner
import com.nblaisdell.home.data.sync.SyncScheduler
import com.nblaisdell.home.data.todo.Today
import com.nblaisdell.home.data.todo.TodoInstance
import com.nblaisdell.home.data.todo.clampBlock
import com.nblaisdell.home.data.todo.copyWeek
import com.nblaisdell.home.data.todo.plannedDateFor
import com.nblaisdell.home.data.todo.weekOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** What copying into a week did (HOME-79): blocks it created, and blocks it moved (as they were before). */
data class PlaceResult(val created: List<String> = emptyList(), val moved: List<PlannedBlockEntity> = emptyList()) {
    val count: Int get() = created.size + moved.size
}

/**
 * Time blocks on the weekly plan (HOME-5). Every write marks the block for upload and asks for a
 * sync. After each change the occurrence's planned day is moved to its earliest block (or back
 * to its own day when the last block goes), so the Plan tab counts it on the same day.
 */
@Singleton
class PlanRepository @Inject constructor(
    private val dao: PlannedBlockDao,
    private val todoDao: TodoDao,
    private val occurrenceDao: TodoOccurrenceDao,
    private val todoRepository: TodoRepository,
    private val transaction: TransactionRunner,
    private val syncScheduler: SyncScheduler,
    private val today: Today,
) {
    /** Plan blocks on the Monday-to-Sunday week starting [monday]. */
    fun week(monday: LocalDate): Flow<List<PlannedBlockEntity>> = dao.observeRange(monday, monday.plusDays(6))

    /** Plan blocks on days from [from] to [to], inclusive: the calendar's two months (HOME-6). */
    fun range(from: LocalDate, to: LocalDate): Flow<List<PlannedBlockEntity>> = dao.observeRange(from, to)

    /** Every live plan block. */
    val planned: Flow<List<PlannedBlockEntity>> = dao.observePlanned()

    /** The saved typical week (HOME-79). */
    val template: Flow<List<PlannedBlockEntity>> = dao.observeTemplate()

    /** One block, removed or not. */
    suspend fun block(id: String): PlannedBlockEntity? = dao.getById(id)

    /** Places [instance] on [date] at [startMinute] for [minutes]; returns the new block's id. */
    suspend fun place(instance: TodoInstance, date: LocalDate, startMinute: Int, minutes: Int): String {
        val id = UUID.randomUUID().toString()
        val (start, length) = clampBlock(startMinute, minutes)
        write(
            PlannedBlockEntity(
                id = id,
                todoId = instance.todo.id,
                occurrenceDate = if (instance.recurring) instance.date else null,
                date = date,
                startMinute = start,
                minutes = length,
                modifiedAt = 0,
            ),
        )
        return id
    }

    /** Moves and/or resizes a block. */
    suspend fun update(id: String, date: LocalDate, startMinute: Int, minutes: Int) {
        val existing = dao.getById(id)?.takeUnless { it.deleted } ?: return
        val (start, length) = clampBlock(startMinute, minutes)
        if (existing.date == date && existing.startMinute == start && existing.minutes == length) return
        write(existing.copy(date = date, startMinute = start, minutes = length))
    }

    /** Takes a block off the plan (a tombstone). Returns it, so the screen can offer Undo via [restore]. */
    suspend fun remove(id: String): PlannedBlockEntity? {
        val existing = dao.getById(id)?.takeUnless { it.deleted } ?: return null
        write(existing.copy(deleted = true))
        return existing
    }

    /** Puts a removed block back. */
    suspend fun restore(id: String) {
        val existing = dao.getById(id)?.takeIf { it.deleted } ?: return
        write(existing.copy(deleted = false))
    }

    // ---- Starting a week from last week or the typical week (HOME-79) ----

    /**
     * Copies last week's plan into the week starting [monday]; open one-offs' blocks move rather
     * than copy (see [copyWeek]). Returns what changed, for Undo ([undoPlace]).
     */
    suspend fun copyLastWeek(monday: LocalDate): PlaceResult {
        val source = dao.getPlannedBetween(monday.minusWeeks(1), monday.minusDays(1))
        return placeAll(monday, source)
    }

    /** Places the saved typical week into the week starting [monday]; returns what changed, for Undo. */
    suspend fun applyTemplate(monday: LocalDate): PlaceResult = placeAll(monday, dao.getTemplate())

    /**
     * Saves the week starting [monday] as the typical week, replacing the one saved before (its
     * rows are tombstoned). Returns how many blocks it holds.
     */
    suspend fun saveTemplate(monday: LocalDate): Int {
        val blocks = dao.getPlannedBetween(monday, monday.plusDays(6))
        transaction {
            dao.getTemplate().forEach { upsertPending(it.copy(deleted = true)) }
            blocks.forEach { block ->
                upsertPending(
                    PlannedBlockEntity(
                        id = UUID.randomUUID().toString(),
                        todoId = block.todoId,
                        template = true,
                        weekday = block.date!!.dayOfWeek.value,
                        startMinute = block.startMinute,
                        minutes = block.minutes,
                        modifiedAt = 0,
                    ),
                )
            }
        }
        syncScheduler.requestSync()
        return blocks.size
    }

    /**
     * Undo for a copy: removes the blocks it created and puts the ones it moved back where they
     * were (unless they've been changed since).
     */
    suspend fun undoPlace(result: PlaceResult) {
        val touched = transaction {
            val removed = result.created.mapNotNull { id ->
                dao.getById(id)?.takeUnless { it.deleted }?.also { upsertPending(it.copy(deleted = true)) }
            }
            val restored = result.moved.mapNotNull { before ->
                val now = dao.getById(before.id)?.takeUnless { it.deleted } ?: return@mapNotNull null
                now.also { upsertPending(now.copy(date = before.date, startMinute = before.startMinute, minutes = before.minutes)) }
            }
            removed + restored
        }
        syncScheduler.requestSync()
        touched.map { it.todoId to it.occurrenceDate }.distinct().forEach { (todoId, date) -> followPlannedDate(todoId, date) }
    }

    private suspend fun placeAll(monday: LocalDate, source: List<PlannedBlockEntity>): PlaceResult {
        val drafts = copyWeek(
            source = source,
            week = weekOf(monday),
            today = today.now(),
            todos = todoRepository.todos.first(),
            occurrences = todoRepository.occurrences.first(),
            existing = dao.getPlanned(),
        )
        if (drafts.isEmpty()) return PlaceResult()
        val blocks = drafts.map { draft ->
            val (start, length) = clampBlock(draft.startMinute, draft.minutes)
            draft.moves?.copy(date = draft.date, startMinute = start, minutes = length)
                ?: PlannedBlockEntity(
                    id = UUID.randomUUID().toString(),
                    todoId = draft.instance.todo.id,
                    occurrenceDate = if (draft.instance.recurring) draft.instance.date else null,
                    date = draft.date,
                    startMinute = start,
                    minutes = length,
                    modifiedAt = 0,
                )
        }
        transaction { blocks.forEach { upsertPending(it) } }
        syncScheduler.requestSync()
        blocks.map { it.todoId to it.occurrenceDate }.distinct().forEach { (todoId, date) -> followPlannedDate(todoId, date) }
        val movedIds = drafts.mapNotNull { it.moves?.id }.toSet()
        return PlaceResult(
            created = blocks.map { it.id }.filter { it !in movedIds },
            moved = drafts.mapNotNull { it.moves },
        )
    }

    private suspend fun write(block: PlannedBlockEntity) {
        transaction { upsertPending(block) }
        syncScheduler.requestSync()
        followPlannedDate(block.todoId, block.occurrenceDate)
    }

    /** Saves [block] for upload, with a modifiedAt after its last one. Call inside a transaction. */
    private suspend fun upsertPending(block: PlannedBlockEntity) {
        val previous = dao.getById(block.id)
        dao.upsert(
            block.copy(
                modifiedAt = maxOf(nextModifiedAt(previous?.modifiedAt ?: 0), today.millis()),
                serverVersion = previous?.serverVersion ?: block.serverVersion,
                pendingSync = true,
            ),
        )
    }

    /** Keeps the occurrence's planned day on its earliest block; see [plannedDateFor]. */
    private suspend fun followPlannedDate(todoId: String, occurrenceDate: LocalDate?) {
        val todo = todoDao.getById(todoId)?.takeUnless { it.deleted } ?: return
        val date = if (todo.recurrence != null) occurrenceDate ?: return else todo.dueDate
        val row = occurrenceDao.getById(TodoIds.occurrence(todo.id, occurrenceDate))?.takeUnless { it.deleted }
        val instance = TodoInstance(todo, date, row)
        val target = plannedDateFor(instance, dao.getForTodo(todoId))
        if (row?.plannedDate == target) return
        todoRepository.planOn(instance, target)
    }
}
