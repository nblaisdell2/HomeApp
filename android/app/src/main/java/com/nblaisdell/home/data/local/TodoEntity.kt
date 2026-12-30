package com.nblaisdell.home.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.Frequency
import com.nblaisdell.home.data.todo.Recurrence
import com.nblaisdell.home.data.todo.TodoStep
import com.nblaisdell.home.data.todo.TodoType
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.time.LocalTime

/**
 * A to-do's definition (HOME-3): what it is, when it's due or how it repeats, and its checklist.
 * What happened to each occurrence (done, skipped, planned, steps checked) is in
 * [TodoOccurrenceEntity], so completing on one device never overwrites an edit on the other.
 * Synced with the same last-write-wins bookkeeping as [StoreEntity].
 */
@Entity(tableName = "todos", indices = [Index("pending_sync")])
data class TodoEntity(
    @PrimaryKey val id: String,
    val title: String,
    val type: TodoType,
    val notes: String? = null,
    /** One-off to-dos only. */
    @ColumnInfo(name = "due_date") val dueDate: LocalDate? = null,
    @ColumnInfo(name = "due_time") val dueTime: LocalTime? = null,
    @ColumnInfo(name = "estimate_minutes") val estimateMinutes: Int? = null,
    val enforcement: Enforcement = Enforcement.NONE,
    @ColumnInfo(name = "enforce_start") val enforceStart: LocalTime? = null,
    @ColumnInfo(name = "enforce_end") val enforceEnd: LocalTime? = null,
    /** Alarms only: how long Dismiss stays locked after it fires (HOME-28); null = the default. */
    @ColumnInfo(name = "dismiss_delay_seconds") val dismissDelaySeconds: Int? = null,
    /** Null for a one-off to-do; the other rec_ columns are then unused. */
    @ColumnInfo(name = "rec_freq") val recFreq: Frequency? = null,
    @ColumnInfo(name = "rec_interval") val recInterval: Int? = null,
    @ColumnInfo(name = "rec_weekdays") val recWeekdays: Int? = null,
    @ColumnInfo(name = "rec_month_day") val recMonthDay: Int? = null,
    @ColumnInfo(name = "rec_starts_on") val recStartsOn: LocalDate? = null,
    @ColumnInfo(name = "rec_ends_on") val recEndsOn: LocalDate? = null,
    @ColumnInfo(name = "rec_carry_over") val recCarryOver: Boolean = false,
    @ColumnInfo(name = "weekly_target_minutes") val weeklyTargetMinutes: Int? = null,
    val steps: List<TodoStep> = emptyList(),
    /** The Jira issue it was made from ([JiraIssueEntity.id]). */
    @ColumnInfo(name = "jira_issue_id") val jiraIssueId: String? = null,
    @ColumnInfo(name = "modified_at") val modifiedAt: Long,
    val deleted: Boolean = false,
    @ColumnInfo(name = "server_version") val serverVersion: Long? = null,
    @ColumnInfo(name = "pending_sync") val pendingSync: Boolean = false,
) {
    val recurrence: Recurrence?
        get() = recFreq?.let { freq ->
            Recurrence(
                freq = freq,
                interval = recInterval ?: 1,
                weekdays = recWeekdays ?: 0,
                monthDay = recMonthDay,
                startsOn = recStartsOn ?: LocalDate.EPOCH,
                endsOn = recEndsOn,
                carryOver = recCarryOver,
            )
        }

    /** Copy with [rule] in the flattened rec_ columns (null makes it a one-off). */
    fun withRecurrence(rule: Recurrence?) = copy(
        recFreq = rule?.freq,
        recInterval = rule?.interval,
        recWeekdays = rule?.weekdays?.takeIf { rule.freq == Frequency.WEEKLY },
        recMonthDay = rule?.monthDay?.takeIf { rule.freq == Frequency.MONTHLY },
        recStartsOn = rule?.startsOn,
        recEndsOn = rule?.endsOn,
        recCarryOver = rule?.carryOver ?: false,
    )
}

@Dao
interface TodoDao {
    @Query("SELECT * FROM todos WHERE deleted = 0")
    fun observeActive(): Flow<List<TodoEntity>>

    @Query("SELECT * FROM todos WHERE id = :id")
    suspend fun getById(id: String): TodoEntity?

    @Query("SELECT * FROM todos WHERE id = :id")
    fun observeById(id: String): Flow<TodoEntity?>

    @Query("SELECT * FROM todos WHERE pending_sync = 1")
    suspend fun getPending(): List<TodoEntity>

    @Upsert
    suspend fun upsert(todo: TodoEntity)

    /** Marks an uploaded edit as accepted, unless the to-do was edited again meanwhile. */
    @Query(
        """UPDATE todos SET pending_sync = 0, server_version = :serverVersion
           WHERE id = :id AND modified_at = :uploadedModifiedAt""",
    )
    suspend fun markSynced(id: String, uploadedModifiedAt: Long, serverVersion: Long)
}
