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
import com.nblaisdell.home.data.todo.plannedDateFor
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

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

    private suspend fun write(block: PlannedBlockEntity) {
        transaction {
            val previous = dao.getById(block.id)
            dao.upsert(
                block.copy(
                    modifiedAt = maxOf(nextModifiedAt(previous?.modifiedAt ?: 0), today.millis()),
                    serverVersion = previous?.serverVersion ?: block.serverVersion,
                    pendingSync = true,
                ),
            )
        }
        syncScheduler.requestSync()
        followPlannedDate(block.todoId, block.occurrenceDate)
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
