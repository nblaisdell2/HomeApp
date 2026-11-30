package com.nblaisdell.home.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.nblaisdell.home.data.repository.PauseRepository
import com.nblaisdell.home.data.repository.PlanRepository
import com.nblaisdell.home.data.repository.TimeBudgetRepository
import com.nblaisdell.home.data.repository.TodoRepository
import com.nblaisdell.home.data.todo.weekPlanned
import com.nblaisdell.home.di.ApplicationScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Receives a scheduled firing from AlarmManager (HOME-29). An alarm starts [EnforcementService],
 * which decides whether it still needs to ring; a reminder just posts a notification: the plain
 * one at a due time, or "starts now" when a planned block starts (HOME-80). The weekly planning
 * reminder (HOME-36) posts its own notification. Either way, the next firings are scheduled
 * afterwards.
 */
@AndroidEntryPoint
class EnforcementReceiver : BroadcastReceiver() {
    @Inject lateinit var scheduler: AlarmScheduler
    @Inject lateinit var todos: TodoRepository
    @Inject lateinit var pauses: PauseRepository
    @Inject lateinit var plans: PlanRepository
    @Inject lateinit var budgets: TimeBudgetRepository
    @Inject lateinit var planning: PlanningPrefs
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TRIGGER) return
        val trigger = AlarmScheduler.triggerFrom(intent) ?: return
        val (todoId, kind, date) = trigger
        Log.i(TAG, "Fired: $todoId $kind $date ${trigger.blockId.orEmpty()}")
        // Started at once: an exact alarm is what allows a foreground service to start from the background.
        when (kind) {
            TriggerKind.ALARM -> ContextCompat.startForegroundService(context, EnforcementService.fireIntent(context, todoId, date))
            // A window opened (or is open now): the service works out every open block itself.
            TriggerKind.BLOCK -> ContextCompat.startForegroundService(context, EnforcementService.blockCheckIntent(context))
            TriggerKind.REMINDER, TriggerKind.PLAN -> Unit
        }
        val pending = goAsync()
        scope.launch {
            try {
                when (kind) {
                    TriggerKind.REMINDER -> remind(context, trigger)
                    TriggerKind.PLAN -> askToPlan(context, trigger)
                    else -> Unit
                }
                scheduler.rescheduleAll(force = false)
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun remind(context: Context, trigger: Trigger) {
        val todo = todos.get(trigger.todoId) ?: return
        val row = occurrenceRow(todos.history(trigger.todoId).first(), trigger.date)
        if (pausedAt(pauses.currentSpans(), System.currentTimeMillis(), TriggerKind.REMINDER)) return
        val blockId = trigger.blockId
        if (blockId == null) {
            if (needsEnforcement(todo, row)) EnforcementNotifications.postReminder(context, todo)
            return
        }
        val block = plans.block(blockId)?.takeUnless { it.deleted || it.date == null } ?: return
        if (needsBlockStart(todo, row)) EnforcementNotifications.postBlockStart(context, todo, block)
    }

    private suspend fun askToPlan(context: Context, trigger: Trigger) {
        val week = trigger.date ?: return
        if (!budgets.planReminder.first().enabled || weekPlanned(week, plans.planned.first())) return
        if (pausedAt(pauses.currentSpans(), System.currentTimeMillis(), TriggerKind.REMINDER)) return
        EnforcementNotifications.postPlanReminder(context, week)
        planning.setNotifiedWeek(week)
    }

    companion object {
        private const val TAG = "EnforcementReceiver"
        const val ACTION_TRIGGER = "com.nblaisdell.home.alarm.TRIGGER"
        const val EXTRA_TODO_ID = "todoId"
        const val EXTRA_KIND = "kind"
        const val EXTRA_DATE = "date"
        const val EXTRA_BLOCK_ID = "blockId"
    }
}
