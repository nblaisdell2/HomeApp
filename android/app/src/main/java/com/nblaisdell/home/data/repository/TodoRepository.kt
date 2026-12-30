package com.nblaisdell.home.data.repository

import com.nblaisdell.home.data.local.TodoDao
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoOccurrenceDao
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.local.TransactionRunner
import com.nblaisdell.home.data.sync.SyncScheduler
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.LOOKBACK_DAYS
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.Recurrence
import com.nblaisdell.home.data.todo.Today
import com.nblaisdell.home.data.todo.TodoInstance
import com.nblaisdell.home.data.todo.TodoStep
import com.nblaisdell.home.data.todo.TodoType
import com.nblaisdell.home.data.todo.isScheduled
import com.nblaisdell.home.data.todo.toggleStep
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** The longest title the API accepts. */
const val TODO_TITLE_MAX = 200

/** What the add/edit sheet produces (HOME-20, HOME-21). Blank optional text is stored as null. */
data class TodoDraft(
    val title: String,
    val type: TodoType,
    val notes: String? = null,
    val dueDate: LocalDate? = null,
    val dueTime: LocalTime? = null,
    val estimateMinutes: Int? = null,
    val enforcement: Enforcement = Enforcement.NONE,
    val enforceStart: LocalTime? = null,
    val enforceEnd: LocalTime? = null,
    /** Alarms only: seconds Dismiss stays locked after it fires (HOME-28). */
    val dismissDelaySeconds: Int? = null,
    val recurrence: Recurrence? = null,
    val weeklyTargetMinutes: Int? = null,
    val steps: List<TodoStep> = emptyList(),
)

/** The sheet's starting values when editing [this] to-do (HOME-21). */
fun TodoEntity.toDraft() = TodoDraft(
    title = title,
    type = type,
    notes = notes,
    dueDate = dueDate,
    dueTime = dueTime,
    estimateMinutes = estimateMinutes,
    enforcement = enforcement,
    enforceStart = enforceStart,
    enforceEnd = enforceEnd,
    dismissDelaySeconds = dismissDelaySeconds,
    recurrence = recurrence,
    weeklyTargetMinutes = weeklyTargetMinutes,
    steps = steps,
)

/**
 * Offline-first to-dos (HOME-3), on the same pattern as [ShoppingRepository]: screens read Room,
 * writes go to Room at once marked pending, and a background sync uploads them. Nothing is
 * hard-deleted, and every change to an occurrence returns the row it replaced so it can be undone.
 */
@Singleton
class TodoRepository @Inject constructor(
    private val todoDao: TodoDao,
    private val occurrenceDao: TodoOccurrenceDao,
    private val transaction: TransactionRunner,
    private val syncScheduler: SyncScheduler,
    private val today: Today,
) {
    val todos: Flow<List<TodoEntity>> = todoDao.observeActive()

    /** Occurrences the list and planner need, re-queried when the date rolls over. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val occurrences: Flow<List<TodoOccurrenceEntity>> =
        today.date.flatMapLatest { occurrenceDao.observeSince(it.minusDays(LOOKBACK_DAYS)) }

    fun history(todoId: String): Flow<List<TodoOccurrenceEntity>> = occurrenceDao.observeForTodo(todoId)

    suspend fun get(id: String): TodoEntity? = todoDao.getById(id)

    fun observe(id: String): Flow<TodoEntity?> = todoDao.observeById(id)

    suspend fun add(draft: TodoDraft): String {
        val id = UUID.randomUUID().toString()
        todoDao.upsert(TodoEntity(id = id, title = draft.title.trim(), type = draft.type, modifiedAt = today.millis()).withDraft(draft))
        syncScheduler.requestSync()
        return id
    }

    /**
     * Saves an edit. When the schedule itself changes, open occurrence rows that are no longer
     * on it (a step checked or a plan move on a day that's gone) are removed; done and skipped
     * rows stay as history.
     */
    suspend fun update(id: String, draft: TodoDraft) {
        transaction {
            val existing = todoDao.getById(id) ?: return@transaction
            val updated = existing.withDraft(draft).copy(
                modifiedAt = nextModifiedAt(existing.modifiedAt),
                pendingSync = true,
            )
            todoDao.upsert(updated)
            val rule = updated.recurrence
            if (rule != existing.recurrence) {
                for (row in occurrenceDao.getForTodo(id)) {
                    if (row.status != OccurrenceStatus.OPEN) continue
                    val date = row.occurrenceDate
                    val stillOnSchedule = if (rule == null) date == null else date != null && rule.isScheduled(date)
                    if (!stillOnSchedule) write(row) { it.copy(deleted = true) }
                }
            }
        }
        syncScheduler.requestSync()
    }

    suspend fun delete(id: String) = editTodo(id) { it.copy(deleted = true) }
    suspend fun restore(id: String) = editTodo(id) { it.copy(deleted = false) }

    /**
     * Marks an occurrence done, open again, or skipped (HOME-22, HOME-72). Completing records
     * the estimate as time spent and checks every step. Returns the row it replaced, for undo.
     */
    suspend fun setStatus(instance: TodoInstance, status: OccurrenceStatus): TodoOccurrenceEntity? =
        changeOccurrence(instance) { row ->
            val done = status == OccurrenceStatus.DONE
            row.copy(
                status = status,
                completedAt = if (done) today.millis() else null,
                spentMinutes = if (done) instance.todo.estimateMinutes else null,
                checkedStepIds = when {
                    done -> instance.todo.steps.map { it.id }
                    row.status == OccurrenceStatus.DONE -> emptyList()
                    else -> row.checkedStepIds
                },
            )
        }

    /** Checks or unchecks a step; the last one completes the occurrence (HOME-73). */
    suspend fun toggleStep(instance: TodoInstance, stepId: String): TodoOccurrenceEntity? =
        changeOccurrence(instance) { row ->
            val result = toggleStep(instance.todo.steps, row.checkedStepIds, stepId, row.status)
            val done = result.status == OccurrenceStatus.DONE
            row.copy(
                checkedStepIds = result.checkedStepIds,
                status = result.status,
                completedAt = if (done) row.completedAt ?: today.millis() else null,
                spentMinutes = if (done) row.spentMinutes ?: instance.todo.estimateMinutes else null,
            )
        }

    /** Records that this occurrence's alarm was silenced (HOME-27); the other device goes quiet too. */
    suspend fun silenceAlarm(instance: TodoInstance) {
        changeOccurrence(instance) { it.copy(silencedAt = it.silencedAt ?: today.millis()) }
    }

    /**
     * Ends this occurrence's alarm or block (dismissed, or overridden): it won't ring or block
     * again, here or on the other device (HOME-74). The to-do itself stays open.
     */
    suspend fun releaseEnforcement(instance: TodoInstance) {
        changeOccurrence(instance) { it.copy(releasedAt = it.releasedAt ?: today.millis()) }
    }

    /** Plans an occurrence for [day], or back on its own day when null (HOME-78). */
    suspend fun planOn(instance: TodoInstance, day: LocalDate?): TodoOccurrenceEntity? =
        changeOccurrence(instance) { it.copy(plannedDate = day?.takeIf { d -> d != instance.date }) }

    /** Puts an occurrence back the way it was before a change; [previous] null means it had no row. */
    suspend fun restoreOccurrence(instance: TodoInstance, previous: TodoOccurrenceEntity?) {
        transaction {
            val current = occurrenceDao.getById(instance.id) ?: return@transaction
            write(current) {
                previous?.copy(serverVersion = it.serverVersion) ?: it.copy(deleted = true)
            }
        }
        syncScheduler.requestSync()
    }

    private suspend fun changeOccurrence(
        instance: TodoInstance,
        change: (TodoOccurrenceEntity) -> TodoOccurrenceEntity,
    ): TodoOccurrenceEntity? {
        val previous = transaction {
            val existing = occurrenceDao.getById(instance.id)
            val base = existing?.takeUnless { it.deleted } ?: TodoOccurrenceEntity(
                id = instance.id,
                todoId = instance.todo.id,
                occurrenceDate = if (instance.recurring) instance.date else null,
                modifiedAt = existing?.modifiedAt ?: 0,
                serverVersion = existing?.serverVersion,
            )
            write(base, change)
            existing?.takeUnless { it.deleted }
        }
        syncScheduler.requestSync()
        return previous
    }

    private suspend fun write(row: TodoOccurrenceEntity, change: (TodoOccurrenceEntity) -> TodoOccurrenceEntity) {
        occurrenceDao.upsert(
            change(row).copy(
                id = row.id,
                modifiedAt = maxOf(nextModifiedAt(row.modifiedAt), today.millis()),
                pendingSync = true,
            ),
        )
    }

    private suspend fun editTodo(id: String, change: (TodoEntity) -> TodoEntity) {
        transaction {
            val existing = todoDao.getById(id) ?: return@transaction
            todoDao.upsert(change(existing).copy(modifiedAt = nextModifiedAt(existing.modifiedAt), pendingSync = true))
        }
        syncScheduler.requestSync()
    }
}

/** Copy with everything the sheet sets, marked for upload. The Jira link is left as it is. */
internal fun TodoEntity.withDraft(draft: TodoDraft): TodoEntity {
    val recurring = draft.recurrence != null
    return copy(
        title = draft.title.trim(),
        type = draft.type,
        notes = draft.notes?.trim()?.ifEmpty { null },
        dueDate = if (recurring) null else draft.dueDate,
        dueTime = draft.dueTime,
        estimateMinutes = draft.estimateMinutes?.takeIf { it > 0 },
        enforcement = draft.enforcement,
        // Only blocking uses a window (HOME-24); alarms and reminders ring at the due time.
        enforceStart = draft.enforceStart.takeIf { draft.enforceEnd != null && draft.enforcement == Enforcement.BLOCKING },
        enforceEnd = draft.enforceEnd.takeIf { draft.enforceStart != null && draft.enforcement == Enforcement.BLOCKING },
        dismissDelaySeconds = draft.dismissDelaySeconds?.takeIf { draft.enforcement == Enforcement.ALARM },
        weeklyTargetMinutes = if (recurring) draft.weeklyTargetMinutes?.takeIf { it > 0 } else null,
        steps = draft.steps.map { it.copy(title = it.title.trim()) }.filter { it.title.isNotEmpty() },
        pendingSync = true,
    ).withRecurrence(draft.recurrence)
}
