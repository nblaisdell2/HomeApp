package com.nblaisdell.home.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * A period when enforcement is paused on both devices (HOME-88): a sick day or a vacation. Alarms
 * and blocking don't happen between [startsAt] and [endsAt]; reminders don't either when
 * [includeReminders]. "Resume now" moves [endsAt] to the present; cancelling a scheduled pause
 * tombstones it. Synced with the same last-write-wins bookkeeping as [StoreEntity].
 */
@Entity(tableName = "enforcement_pauses", indices = [Index("pending_sync")])
data class EnforcementPauseEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "starts_at") val startsAt: Long,
    @ColumnInfo(name = "ends_at") val endsAt: Long,
    @ColumnInfo(name = "include_reminders") val includeReminders: Boolean,
    val reason: String,
    /** The device it was set on, filled in by the server; null until it has synced. */
    @ColumnInfo(name = "device_name") val deviceName: String? = null,
    @ColumnInfo(name = "modified_at") val modifiedAt: Long,
    val deleted: Boolean = false,
    @ColumnInfo(name = "server_version") val serverVersion: Long? = null,
    @ColumnInfo(name = "pending_sync") val pendingSync: Boolean = false,
)

@Dao
interface EnforcementPauseDao {
    /** Every pause that hasn't been cancelled, newest start first. Few rows: one per sick day or trip. */
    @Query("SELECT * FROM enforcement_pauses WHERE deleted = 0 ORDER BY starts_at DESC")
    fun observeAll(): Flow<List<EnforcementPauseEntity>>

    @Query("SELECT * FROM enforcement_pauses WHERE deleted = 0")
    suspend fun getAll(): List<EnforcementPauseEntity>

    @Query("SELECT * FROM enforcement_pauses WHERE id = :id")
    suspend fun getById(id: String): EnforcementPauseEntity?

    @Query("SELECT * FROM enforcement_pauses WHERE pending_sync = 1")
    suspend fun getPending(): List<EnforcementPauseEntity>

    @Upsert
    suspend fun upsert(pause: EnforcementPauseEntity)

    /** Marks an uploaded pause as accepted, unless it was changed again meanwhile. */
    @Query(
        """UPDATE enforcement_pauses SET pending_sync = 0, server_version = :serverVersion
           WHERE id = :id AND modified_at = :uploadedModifiedAt""",
    )
    suspend fun markSynced(id: String, uploadedModifiedAt: Long, serverVersion: Long)
}
