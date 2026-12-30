package com.nblaisdell.home.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

/**
 * One time block on the weekly plan (HOME-5): an occurrence of a to-do placed at [startMinute]
 * (minutes from local midnight) for [minutes] on [date]. [todoId] + [occurrenceDate] name the
 * occurrence the same way [TodoOccurrenceEntity] does (null date for a one-off), so a block can
 * exist before the occurrence has a row. An occurrence can have several blocks.
 *
 * Template rows ([template] true) make up the saved "typical week" (HOME-79): they have an ISO
 * [weekday] instead of a [date], and no [occurrenceDate]. Blocks never cross midnight. Removing a
 * block tombstones it. Synced with the same last-write-wins bookkeeping as [StoreEntity].
 */
@Entity(tableName = "planned_blocks", indices = [Index("pending_sync"), Index("date"), Index("todo_id")])
data class PlannedBlockEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "todo_id") val todoId: String,
    @ColumnInfo(name = "occurrence_date") val occurrenceDate: LocalDate? = null,
    val template: Boolean = false,
    val date: LocalDate? = null,
    val weekday: Int? = null,
    @ColumnInfo(name = "start_minute") val startMinute: Int,
    val minutes: Int,
    @ColumnInfo(name = "modified_at") val modifiedAt: Long,
    val deleted: Boolean = false,
    @ColumnInfo(name = "server_version") val serverVersion: Long? = null,
    @ColumnInfo(name = "pending_sync") val pendingSync: Boolean = false,
) {
    val endMinute: Int get() = startMinute + minutes
}

@Dao
interface PlannedBlockDao {
    /** Live plan blocks on days from [from] to [to], inclusive. */
    @Query(
        """SELECT * FROM planned_blocks WHERE deleted = 0 AND template = 0 AND date BETWEEN :from AND :to
           ORDER BY date, start_minute""",
    )
    fun observeRange(from: LocalDate, to: LocalDate): Flow<List<PlannedBlockEntity>>

    /** Every live plan block (not template rows), for reminders and "usual slot" lookups. */
    @Query("SELECT * FROM planned_blocks WHERE deleted = 0 AND template = 0")
    fun observePlanned(): Flow<List<PlannedBlockEntity>>

    /** The saved typical week. */
    @Query("SELECT * FROM planned_blocks WHERE deleted = 0 AND template = 1 ORDER BY weekday, start_minute")
    fun observeTemplate(): Flow<List<PlannedBlockEntity>>

    @Query("SELECT * FROM planned_blocks WHERE deleted = 0 AND template = 0 AND todo_id = :todoId")
    suspend fun getForTodo(todoId: String): List<PlannedBlockEntity>

    /** Every live block of a to-do, the saved typical week's included. */
    @Query("SELECT * FROM planned_blocks WHERE deleted = 0 AND todo_id = :todoId")
    suspend fun getAllForTodo(todoId: String): List<PlannedBlockEntity>

    /** Live plan blocks on days from [from] to [to], inclusive. */
    @Query("SELECT * FROM planned_blocks WHERE deleted = 0 AND template = 0 AND date BETWEEN :from AND :to")
    suspend fun getPlannedBetween(from: LocalDate, to: LocalDate): List<PlannedBlockEntity>

    @Query("SELECT * FROM planned_blocks WHERE deleted = 0 AND template = 0")
    suspend fun getPlanned(): List<PlannedBlockEntity>

    @Query("SELECT * FROM planned_blocks WHERE deleted = 0 AND template = 1")
    suspend fun getTemplate(): List<PlannedBlockEntity>

    @Query("SELECT * FROM planned_blocks WHERE id = :id")
    suspend fun getById(id: String): PlannedBlockEntity?

    @Query("SELECT * FROM planned_blocks WHERE pending_sync = 1")
    suspend fun getPending(): List<PlannedBlockEntity>

    @Upsert
    suspend fun upsert(block: PlannedBlockEntity)

    /** Marks an uploaded block as accepted, unless it was changed again meanwhile. */
    @Query(
        """UPDATE planned_blocks SET pending_sync = 0, server_version = :serverVersion
           WHERE id = :id AND modified_at = :uploadedModifiedAt""",
    )
    suspend fun markSynced(id: String, uploadedModifiedAt: Long, serverVersion: Long)
}
