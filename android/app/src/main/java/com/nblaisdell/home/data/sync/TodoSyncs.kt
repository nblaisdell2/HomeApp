package com.nblaisdell.home.data.sync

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
