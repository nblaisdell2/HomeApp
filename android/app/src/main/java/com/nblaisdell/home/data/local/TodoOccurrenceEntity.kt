package com.nblaisdell.home.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.nblaisdell.home.data.todo.OccurrenceStatus
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate

/**
 * What happened to one occurrence of a to-do: done, skipped, moved to another day, or some steps
 * checked. A row exists only once an occurrence has been acted on; untouched occurrences are
 * computed from the to-do's schedule. The id is derived from (to-do, date) by [TodoIds], so
 * both devices write the same row for the same occurrence and last-write-wins settles it.
 */
@Entity(tableName = "todo_occurrences", indices = [Index("pending_sync"), Index("todo_id")])
data class TodoOccurrenceEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "todo_id") val todoId: String,
    /** Scheduled day; null for a one-off to-do (which has a single occurrence). */
    @ColumnInfo(name = "occurrence_date") val occurrenceDate: LocalDate? = null,
    val status: OccurrenceStatus = OccurrenceStatus.OPEN,
    @ColumnInfo(name = "completed_at") val completedAt: Long? = null,
    /** Day it was planned for, when moved off its scheduled day (HOME-78). */
    @ColumnInfo(name = "planned_date") val plannedDate: LocalDate? = null,
    /** The estimate when it was completed; counts toward weekly targets. */
    @ColumnInfo(name = "spent_minutes") val spentMinutes: Int? = null,
    @ColumnInfo(name = "checked_step_ids") val checkedStepIds: List<String> = emptyList(),
    /** When its alarm was silenced (HOME-27); synced so the other device goes quiet too. */
    @ColumnInfo(name = "silenced_at") val silencedAt: Long? = null,
    /**
     * When its alarm or block ended (dismissed, or overridden): it never rings or blocks again,
     * here or on the other device (HOME-74).
     */
    @ColumnInfo(name = "released_at") val releasedAt: Long? = null,
    @ColumnInfo(name = "modified_at") val modifiedAt: Long,
    val deleted: Boolean = false,
    @ColumnInfo(name = "server_version") val serverVersion: Long? = null,
    @ColumnInfo(name = "pending_sync") val pendingSync: Boolean = false,
)

@Dao
interface TodoOccurrenceDao {
    /**
     * Occurrences the list and planner need: one-offs, and recurring ones from [from] on (the
     * planner looks back a year at most), so a daily routine's history doesn't grow the query.
     */
    @Query(
        """SELECT * FROM todo_occurrences WHERE deleted = 0
           AND (occurrence_date IS NULL OR occurrence_date >= :from OR planned_date >= :from)""",
    )
    fun observeSince(from: LocalDate): Flow<List<TodoOccurrenceEntity>>

    /** Every occurrence of one to-do, newest first, for its history (HOME-72). */
    @Query(
        """SELECT * FROM todo_occurrences WHERE todo_id = :todoId AND deleted = 0
           ORDER BY occurrence_date DESC, completed_at DESC""",
    )
    fun observeForTodo(todoId: String): Flow<List<TodoOccurrenceEntity>>

    @Query("SELECT * FROM todo_occurrences WHERE todo_id = :todoId AND deleted = 0")
    suspend fun getForTodo(todoId: String): List<TodoOccurrenceEntity>

    @Query("SELECT * FROM todo_occurrences WHERE id = :id")
    suspend fun getById(id: String): TodoOccurrenceEntity?

    @Query("SELECT * FROM todo_occurrences WHERE pending_sync = 1")
    suspend fun getPending(): List<TodoOccurrenceEntity>

    @Upsert
    suspend fun upsert(occurrence: TodoOccurrenceEntity)

    @Query(
        """UPDATE todo_occurrences SET pending_sync = 0, server_version = :serverVersion
           WHERE id = :id AND modified_at = :uploadedModifiedAt""",
    )
    suspend fun markSynced(id: String, uploadedModifiedAt: Long, serverVersion: Long)
}
