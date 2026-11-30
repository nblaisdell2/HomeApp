package com.nblaisdell.home.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.nblaisdell.home.data.todo.BudgetScope
import kotlinx.coroutines.flow.Flow

/**
 * One time budget setting (HOME-78), meaning depends on [scope]:
 * - WEEKDAY: minutes available on an ISO weekday, [key] "1" (Monday) to "7" (Sunday);
 * - DATE: an override for one day, [key] "YYYY-MM-DD";
 * - TYPE: weekly target minutes for a to-do type, [key] "need" / "have" / "want".
 *
 * The id is derived from (scope, key) by [TodoIds], so both devices edit the same row.
 */
@Entity(tableName = "time_budgets", indices = [Index("pending_sync")])
data class TimeBudgetEntity(
    @PrimaryKey val id: String,
    val scope: BudgetScope,
    val key: String,
    val minutes: Int,
    @ColumnInfo(name = "modified_at") val modifiedAt: Long,
    val deleted: Boolean = false,
    @ColumnInfo(name = "server_version") val serverVersion: Long? = null,
    @ColumnInfo(name = "pending_sync") val pendingSync: Boolean = false,
)

@Dao
interface TimeBudgetDao {
    @Query("SELECT * FROM time_budgets WHERE deleted = 0")
    fun observeActive(): Flow<List<TimeBudgetEntity>>

    @Query("SELECT * FROM time_budgets WHERE id = :id")
    suspend fun getById(id: String): TimeBudgetEntity?

    /** One setting, tombstoned or not (a tombstone can mean "off", as for the planning reminder). */
    @Query("SELECT * FROM time_budgets WHERE id = :id")
    fun observeById(id: String): Flow<TimeBudgetEntity?>

    @Query("SELECT * FROM time_budgets WHERE pending_sync = 1")
    suspend fun getPending(): List<TimeBudgetEntity>

    @Upsert
    suspend fun upsert(budget: TimeBudgetEntity)

    @Query(
        """UPDATE time_budgets SET pending_sync = 0, server_version = :serverVersion
           WHERE id = :id AND modified_at = :uploadedModifiedAt""",
    )
    suspend fun markSynced(id: String, uploadedModifiedAt: Long, serverVersion: Long)
}
