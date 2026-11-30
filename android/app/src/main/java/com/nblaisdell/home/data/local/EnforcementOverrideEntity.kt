package com.nblaisdell.home.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.nblaisdell.home.data.todo.OverrideKind
import kotlinx.coroutines.flow.Flow

/**
 * An emergency override (HOME-75): an alarm or block got past with a long-press and a typed
 * reason. Kept as a log so overrides stay a conscious exception; shown in Settings. Synced with
 * the same last-write-wins bookkeeping as [StoreEntity].
 */
@Entity(tableName = "enforcement_overrides", indices = [Index("pending_sync")])
data class EnforcementOverrideEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "todo_id") val todoId: String,
    /** The occurrence whose alarm or block it released. */
    @ColumnInfo(name = "occurrence_id") val occurrenceId: String,
    val kind: OverrideKind,
    val reason: String,
    @ColumnInfo(name = "overridden_at") val overriddenAt: Long,
    /** The device it happened on, filled in by the server; null until it has synced. */
    @ColumnInfo(name = "device_name") val deviceName: String? = null,
    @ColumnInfo(name = "modified_at") val modifiedAt: Long,
    val deleted: Boolean = false,
    @ColumnInfo(name = "server_version") val serverVersion: Long? = null,
    @ColumnInfo(name = "pending_sync") val pendingSync: Boolean = false,
)

@Dao
interface EnforcementOverrideDao {
    /** The latest overrides, newest first. */
    @Query("SELECT * FROM enforcement_overrides WHERE deleted = 0 ORDER BY overridden_at DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<EnforcementOverrideEntity>>

    /** Overrides that happened from [fromMillis] until (not including) [toMillis] (HOME-81). */
    @Query(
        """SELECT * FROM enforcement_overrides WHERE deleted = 0 AND overridden_at >= :fromMillis AND overridden_at < :toMillis
           ORDER BY overridden_at""",
    )
    fun observeBetween(fromMillis: Long, toMillis: Long): Flow<List<EnforcementOverrideEntity>>

    @Query("SELECT * FROM enforcement_overrides WHERE id = :id")
    suspend fun getById(id: String): EnforcementOverrideEntity?

    @Query("SELECT * FROM enforcement_overrides WHERE pending_sync = 1")
    suspend fun getPending(): List<EnforcementOverrideEntity>

    @Upsert
    suspend fun upsert(override: EnforcementOverrideEntity)

    /** Marks an uploaded override as accepted, unless it was edited again meanwhile. */
    @Query(
        """UPDATE enforcement_overrides SET pending_sync = 0, server_version = :serverVersion
           WHERE id = :id AND modified_at = :uploadedModifiedAt""",
    )
    suspend fun markSynced(id: String, uploadedModifiedAt: Long, serverVersion: Long)
}
