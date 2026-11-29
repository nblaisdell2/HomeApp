package com.nblaisdell.home.data.sync

import com.nblaisdell.home.data.local.EnforcementPauseDao
import com.nblaisdell.home.data.local.EnforcementPauseEntity
import com.nblaisdell.home.data.local.PlannedBlockDao
import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.remote.generated.model.EnforcementPause
import com.nblaisdell.home.data.remote.generated.model.PlannedBlock
import com.nblaisdell.home.data.remote.generated.model.EnforcementOverride
import com.nblaisdell.home.data.local.EnforcementOverrideEntity
import com.nblaisdell.home.data.local.EnforcementOverrideDao
import com.nblaisdell.home.data.local.SyncStateDao
import com.nblaisdell.home.data.local.TimeBudgetDao
import com.nblaisdell.home.data.local.TimeBudgetEntity
import com.nblaisdell.home.data.local.TodoDao
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoOccurrenceDao
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.local.TransactionRunner
import com.nblaisdell.home.data.remote.bodyOrThrow
import com.nblaisdell.home.data.remote.generated.api.TodosApi
import com.nblaisdell.home.data.remote.generated.model.TimeBudget
import com.nblaisdell.home.data.remote.generated.model.Todo
import com.nblaisdell.home.data.remote.generated.model.TodoOccurrence
import java.util.UUID

/** To-do definitions (HOME-3). Pushed before their occurrences. */
internal class TodoSync(
    private val api: TodosApi,
    private val dao: TodoDao,
    syncStateDao: SyncStateDao,
    transaction: TransactionRunner,
) : CursorSync<TodoEntity, Todo>(syncStateDao, transaction, CURSOR) {
    override suspend fun pending() = dao.getPending()
    override fun TodoEntity.key() = id
    override fun TodoEntity.modified() = modifiedAt
    override suspend fun getLocal(id: String) = dao.getById(id)

    override suspend fun upload(local: TodoEntity): Uploaded<Todo> {
        val result = api.upsertTodo(UUID.fromString(local.id), local.toUpsert()).bodyOrThrow()
        return Uploaded(result.applied, result.todo)
    }

    override suspend fun markSynced(local: TodoEntity, server: Todo) =
        dao.markSynced(local.id, local.modifiedAt, server.version)

    override suspend fun adopt(server: Todo) = dao.upsert(server.toEntity())
    override suspend fun merge(local: TodoEntity?, server: Todo) {
        mergeServerTodo(local, server)?.let { dao.upsert(it) }
    }

    override fun Todo.serverKey() = id.toString()
    override suspend fun fetch(since: Long) =
        api.listTodoChanges(since = since).bodyOrThrow().let { ChangePage(it.todos, it.cursor, it.hasMore) }

    companion object {
        const val CURSOR = "todos.cursor"
    }
}

/** Done, skipped, planned or partly checked occurrences of to-dos (HOME-22, HOME-72, HOME-73). */
internal class TodoOccurrenceSync(
    private val api: TodosApi,
    private val dao: TodoOccurrenceDao,
    syncStateDao: SyncStateDao,
    transaction: TransactionRunner,
) : CursorSync<TodoOccurrenceEntity, TodoOccurrence>(syncStateDao, transaction, CURSOR) {
    override suspend fun pending() = dao.getPending()
    override fun TodoOccurrenceEntity.key() = id
    override fun TodoOccurrenceEntity.modified() = modifiedAt
    override suspend fun getLocal(id: String) = dao.getById(id)

    override suspend fun upload(local: TodoOccurrenceEntity): Uploaded<TodoOccurrence> {
        val result = api.upsertTodoOccurrence(UUID.fromString(local.id), local.toUpsert()).bodyOrThrow()
        return Uploaded(result.applied, result.occurrence)
    }

    override suspend fun markSynced(local: TodoOccurrenceEntity, server: TodoOccurrence) =
        dao.markSynced(local.id, local.modifiedAt, server.version)

    override suspend fun adopt(server: TodoOccurrence) = dao.upsert(server.toEntity())
    override suspend fun merge(local: TodoOccurrenceEntity?, server: TodoOccurrence) {
        mergeServerOccurrence(local, server)?.let { dao.upsert(it) }
    }

    override fun TodoOccurrence.serverKey() = id.toString()
    override suspend fun fetch(since: Long) =
        api.listTodoOccurrenceChanges(since = since).bodyOrThrow()
            .let { ChangePage(it.occurrences, it.cursor, it.hasMore) }

    companion object {
        const val CURSOR = "todo_occurrences.cursor"
    }
}

/** Available hours and weekly targets (HOME-78). */
internal class TimeBudgetSync(
    private val api: TodosApi,
    private val dao: TimeBudgetDao,
    syncStateDao: SyncStateDao,
    transaction: TransactionRunner,
) : CursorSync<TimeBudgetEntity, TimeBudget>(syncStateDao, transaction, CURSOR) {
    override suspend fun pending() = dao.getPending()
    override fun TimeBudgetEntity.key() = id
    override fun TimeBudgetEntity.modified() = modifiedAt
    override suspend fun getLocal(id: String) = dao.getById(id)

    override suspend fun upload(local: TimeBudgetEntity): Uploaded<TimeBudget> {
        val result = api.upsertTimeBudget(UUID.fromString(local.id), local.toUpsert()).bodyOrThrow()
        return Uploaded(result.applied, result.budget)
    }

    override suspend fun markSynced(local: TimeBudgetEntity, server: TimeBudget) =
        dao.markSynced(local.id, local.modifiedAt, server.version)

    override suspend fun adopt(server: TimeBudget) = dao.upsert(server.toEntity())
    override suspend fun merge(local: TimeBudgetEntity?, server: TimeBudget) {
        mergeServerBudget(local, server)?.let { dao.upsert(it) }
    }

    override fun TimeBudget.serverKey() = id.toString()
    override suspend fun fetch(since: Long) =
        api.listTimeBudgetChanges(since = since).bodyOrThrow().let { ChangePage(it.budgets, it.cursor, it.hasMore) }

    companion object {
        const val CURSOR = "time_budgets.cursor"
    }
}

/** The emergency override log (HOME-75). Pushed after the occurrences it released. */
internal class EnforcementOverrideSync(
    private val api: TodosApi,
    private val dao: EnforcementOverrideDao,
    syncStateDao: SyncStateDao,
    transaction: TransactionRunner,
) : CursorSync<EnforcementOverrideEntity, EnforcementOverride>(syncStateDao, transaction, CURSOR) {
    override suspend fun pending() = dao.getPending()
    override fun EnforcementOverrideEntity.key() = id
    override fun EnforcementOverrideEntity.modified() = modifiedAt
    override suspend fun getLocal(id: String) = dao.getById(id)

    override suspend fun upload(local: EnforcementOverrideEntity): Uploaded<EnforcementOverride> {
        val result = api.upsertEnforcementOverride(UUID.fromString(local.id), local.toUpsert()).bodyOrThrow()
        return Uploaded(result.applied, result.override)
    }

    override suspend fun markSynced(local: EnforcementOverrideEntity, server: EnforcementOverride) =
        dao.markSynced(local.id, local.modifiedAt, server.version)

    override suspend fun adopt(server: EnforcementOverride) = dao.upsert(server.toEntity())
    override suspend fun merge(local: EnforcementOverrideEntity?, server: EnforcementOverride) {
        mergeServerOverride(local, server)?.let { dao.upsert(it) }
    }

    override fun EnforcementOverride.serverKey() = id.toString()
    override suspend fun fetch(since: Long) =
        api.listEnforcementOverrideChanges(since = since).bodyOrThrow()
            .let { ChangePage(it.overrides, it.cursor, it.hasMore) }

    companion object {
        const val CURSOR = "enforcement_overrides.cursor"
    }
}

/** Sick-day / vacation pauses (HOME-88). */
internal class EnforcementPauseSync(
    private val api: TodosApi,
    private val dao: EnforcementPauseDao,
    syncStateDao: SyncStateDao,
    transaction: TransactionRunner,
) : CursorSync<EnforcementPauseEntity, EnforcementPause>(syncStateDao, transaction, CURSOR) {
    override suspend fun pending() = dao.getPending()
    override fun EnforcementPauseEntity.key() = id
    override fun EnforcementPauseEntity.modified() = modifiedAt
    override suspend fun getLocal(id: String) = dao.getById(id)

    override suspend fun upload(local: EnforcementPauseEntity): Uploaded<EnforcementPause> {
        val result = api.upsertEnforcementPause(UUID.fromString(local.id), local.toUpsert()).bodyOrThrow()
        return Uploaded(result.applied, result.pause)
    }

    override suspend fun markSynced(local: EnforcementPauseEntity, server: EnforcementPause) =
        dao.markSynced(local.id, local.modifiedAt, server.version)

    override suspend fun adopt(server: EnforcementPause) = dao.upsert(server.toEntity())
    override suspend fun merge(local: EnforcementPauseEntity?, server: EnforcementPause) {
        mergeServerPause(local, server)?.let { dao.upsert(it) }
    }

    override fun EnforcementPause.serverKey() = id.toString()
    override suspend fun fetch(since: Long) =
        api.listEnforcementPauseChanges(since = since).bodyOrThrow()
            .let { ChangePage(it.pauses, it.cursor, it.hasMore) }

    companion object {
        const val CURSOR = "enforcement_pauses.cursor"
    }
}

/** Time blocks on the weekly plan and the saved typical week (HOME-5). Pushed after the to-dos they place. */
internal class PlannedBlockSync(
    private val api: TodosApi,
    private val dao: PlannedBlockDao,
    syncStateDao: SyncStateDao,
    transaction: TransactionRunner,
) : CursorSync<PlannedBlockEntity, PlannedBlock>(syncStateDao, transaction, CURSOR) {
    override suspend fun pending() = dao.getPending()
    override fun PlannedBlockEntity.key() = id
    override fun PlannedBlockEntity.modified() = modifiedAt
    override suspend fun getLocal(id: String) = dao.getById(id)

    override suspend fun upload(local: PlannedBlockEntity): Uploaded<PlannedBlock> {
        val result = api.upsertPlannedBlock(UUID.fromString(local.id), local.toUpsert()).bodyOrThrow()
        return Uploaded(result.applied, result.block)
    }

    override suspend fun markSynced(local: PlannedBlockEntity, server: PlannedBlock) =
        dao.markSynced(local.id, local.modifiedAt, server.version)

    override suspend fun adopt(server: PlannedBlock) = dao.upsert(server.toEntity())
    override suspend fun merge(local: PlannedBlockEntity?, server: PlannedBlock) {
        mergeServerBlock(local, server)?.let { dao.upsert(it) }
    }

    override fun PlannedBlock.serverKey() = id.toString()
    override suspend fun fetch(since: Long) =
        api.listPlannedBlockChanges(since = since).bodyOrThrow().let { ChangePage(it.blocks, it.cursor, it.hasMore) }

    companion object {
        const val CURSOR = "planned_blocks.cursor"
    }
}
