package com.nblaisdell.home.data.repository

import com.nblaisdell.home.data.local.TimeBudgetDao
import com.nblaisdell.home.data.local.TimeBudgetEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TransactionRunner
import com.nblaisdell.home.data.sync.SyncScheduler
import com.nblaisdell.home.data.todo.BudgetScope
import com.nblaisdell.home.data.todo.PlanReminderSetting
import com.nblaisdell.home.data.todo.Today
import com.nblaisdell.home.data.todo.TodoType
import com.nblaisdell.home.data.todo.planReminderSetting
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.DayOfWeek
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Hours available and weekly targets (HOME-78). Each setting has a fixed id per (scope, key),
 * so the phone and the tablet edit the same row; clearing a setting tombstones it.
 */
@Singleton
class TimeBudgetRepository @Inject constructor(
    private val dao: TimeBudgetDao,
    private val transaction: TransactionRunner,
    private val syncScheduler: SyncScheduler,
    private val today: Today,
) {
    val budgets: Flow<List<TimeBudgetEntity>> = dao.observeActive()

    suspend fun setWeekday(day: DayOfWeek, minutes: Int?) = set(BudgetScope.WEEKDAY, day.value.toString(), minutes)
    suspend fun setDate(date: LocalDate, minutes: Int?) = set(BudgetScope.DATE, date.toString(), minutes)
    suspend fun setTypeTarget(type: TodoType, minutes: Int?) = set(BudgetScope.TYPE, type.name.lowercase(), minutes)

    /**
     * Where the week grid shows [day] starting and ending (HOME-5), in minutes from midnight;
     * null clears it back to the default window.
     */
    suspend fun setDayWindow(day: DayOfWeek, window: IntRange?) {
        set(BudgetScope.DAY_START, day.value.toString(), window?.first)
        set(BudgetScope.DAY_END, day.value.toString(), window?.last)
    }

    /** The weekly planning reminder (HOME-36); on at Sunday 6pm until it's been set. */
    val planReminder: Flow<PlanReminderSetting> =
        dao.observeById(TodoIds.timeBudget(BudgetScope.PLAN_REMINDER, PLAN_REMINDER_KEY)).map(::planReminderSetting)

    /** Turns the planning reminder on or off and sets when it fires. Off is stored as a tombstone. */
    suspend fun setPlanReminder(setting: PlanReminderSetting) =
        set(BudgetScope.PLAN_REMINDER, PLAN_REMINDER_KEY, setting.minuteOfWeek, deleted = !setting.enabled)

    /** Sets a budget, or removes it when [minutes] is null (or [deleted], keeping the minutes). */
    private suspend fun set(scope: BudgetScope, key: String, minutes: Int?, deleted: Boolean = minutes == null) {
        val id = TodoIds.timeBudget(scope, key)
        transaction {
            val existing = dao.getById(id)
            if (existing == null && minutes == null) return@transaction
            val modifiedAt = maxOf(nextModifiedAt(existing?.modifiedAt ?: 0), today.millis())
            val max = when (scope) {
                BudgetScope.TYPE -> WEEK_MINUTES
                BudgetScope.PLAN_REMINDER -> WEEK_MINUTES - 1
                else -> DAY_MINUTES
            }
            dao.upsert(
                TimeBudgetEntity(
                    id = id,
                    scope = scope,
                    key = key,
                    minutes = (minutes ?: existing?.minutes ?: 0).coerceIn(0, max),
                    modifiedAt = modifiedAt,
                    deleted = deleted,
                    serverVersion = existing?.serverVersion,
                    pendingSync = true,
                ),
            )
        }
        syncScheduler.requestSync()
    }

    companion object {
        const val DAY_MINUTES = 1440
        const val WEEK_MINUTES = 10080
        const val PLAN_REMINDER_KEY = "weekly"
    }
}
