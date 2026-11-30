package com.nblaisdell.home.data.repository

import com.nblaisdell.home.data.local.EnforcementOverrideDao
import com.nblaisdell.home.data.local.EnforcementOverrideEntity
import com.nblaisdell.home.data.todo.OverrideKind
import com.nblaisdell.home.data.todo.Today
import com.nblaisdell.home.data.todo.TodoInstance
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** One logged override, with its to-do's title for display. */
data class OverrideLogEntry(val override: EnforcementOverrideEntity, val todoTitle: String?)

/**
 * Emergency overrides (HOME-75): getting past an alarm or block on purpose, with a reason. The
 * override is logged (and synced, like every table) and the occurrence released, which ends the
 * alarm or block on both devices (HOME-74).
 */
@Singleton
class OverrideRepository @Inject constructor(
    private val dao: EnforcementOverrideDao,
    private val todos: TodoRepository,
    private val today: Today,
) {
    /** The latest overrides, newest first, with their to-dos' titles (null once a to-do is deleted). */
    fun recent(limit: Int = RECENT_LIMIT): Flow<List<OverrideLogEntry>> =
        combine(dao.observeRecent(limit), todos.todos) { overrides, all ->
            val titles = all.associate { it.id to it.title }
            overrides.map { OverrideLogEntry(it, titles[it.todoId]) }
        }

    /** Overrides that happened from [fromMillis] until [toMillis], oldest first (for the weekly review, HOME-81). */
    fun between(fromMillis: Long, toMillis: Long): Flow<List<EnforcementOverrideEntity>> = dao.observeBetween(fromMillis, toMillis)

    /** Logs an override of [instance]'s [kind] and releases the occurrence. */
    suspend fun record(instance: TodoInstance, kind: OverrideKind, reason: String) {
        val now = today.millis()
        dao.upsert(
            EnforcementOverrideEntity(
                id = UUID.randomUUID().toString(),
                todoId = instance.todo.id,
                occurrenceId = instance.id,
                kind = kind,
                reason = reason.trim(),
                overriddenAt = now,
                modifiedAt = now,
                pendingSync = true,
            ),
        )
        // Also requests a sync, which uploads the override too.
        todos.releaseEnforcement(instance)
    }

    companion object {
        const val RECENT_LIMIT = 20
    }
}
