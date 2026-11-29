package com.nblaisdell.home.data.repository

import com.nblaisdell.home.alarm.PauseSpan
import com.nblaisdell.home.alarm.toSpans
import com.nblaisdell.home.data.local.EnforcementPauseDao
import com.nblaisdell.home.data.local.EnforcementPauseEntity
import com.nblaisdell.home.data.sync.SyncCoordinator
import com.nblaisdell.home.data.sync.SyncScheduler
import com.nblaisdell.home.data.todo.Today
import com.nblaisdell.home.di.ApplicationScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sick-day / vacation mode (HOME-88): periods when enforcement is paused on both devices.
 * Changes are synced at once (not left to WorkManager), so the other device's alarm or block
 * reacts within about a second, like the takeover's own buttons.
 */
@Singleton
class PauseRepository @Inject constructor(
    private val dao: EnforcementPauseDao,
    private val syncScheduler: SyncScheduler,
    private val sync: SyncCoordinator,
    private val today: Today,
    @ApplicationScope private val scope: CoroutineScope,
) {
    /** Every pause not cancelled, newest start first. */
    val pauses: Flow<List<EnforcementPauseEntity>> = dao.observeAll()

    val spans: Flow<List<PauseSpan>> = pauses.map { it.toSpans() }

    suspend fun currentSpans(): List<PauseSpan> = dao.getAll().toSpans()

    /**
     * Pauses enforcement from [startsAt] (null: now) until [endsAt]. Returns the pause's id.
     */
    suspend fun start(startsAt: Long?, endsAt: Long, includeReminders: Boolean, reason: String): String {
        val now = today.millis()
        val id = UUID.randomUUID().toString()
        dao.upsert(
            EnforcementPauseEntity(
                id = id,
                startsAt = startsAt ?: now,
                endsAt = endsAt,
                includeReminders = includeReminders,
                reason = reason.trim(),
                modifiedAt = now,
                pendingSync = true,
            ),
        )
        push()
        return id
    }

    /** Ends a pause now ("Resume now"); a pause that hasn't started yet is cancelled instead. */
    suspend fun resume(id: String) {
        val pause = dao.getById(id) ?: return
        val now = today.millis()
        if (pause.startsAt >= now) return cancel(id)
        if (pause.endsAt <= now) return
        dao.upsert(pause.copy(endsAt = now, modifiedAt = maxOf(now, pause.modifiedAt + 1), pendingSync = true))
        push()
    }

    /** Cancels a pause (a tombstone, so it disappears on both devices). */
    suspend fun cancel(id: String) {
        val pause = dao.getById(id) ?: return
        dao.upsert(pause.copy(deleted = true, modifiedAt = maxOf(today.millis(), pause.modifiedAt + 1), pendingSync = true))
        push()
    }

    private fun push() {
        syncScheduler.requestSync() // retried by WorkManager if this attempt is offline
        scope.launch { sync.syncNow() }
    }
}
