package com.nblaisdell.home.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.nblaisdell.home.data.repository.PauseRepository
import com.nblaisdell.home.data.repository.TodoRepository
import com.nblaisdell.home.di.ApplicationScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Receives a to-do's scheduled firing from AlarmManager (HOME-29). An alarm starts
 * [EnforcementService], which decides whether it still needs to ring; a reminder just posts a
 * notification. Either way, the to-do's next firing is scheduled afterwards.
 */
@AndroidEntryPoint
class EnforcementReceiver : BroadcastReceiver() {
    @Inject lateinit var scheduler: AlarmScheduler
    @Inject lateinit var todos: TodoRepository
    @Inject lateinit var pauses: PauseRepository
    @Inject @ApplicationScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_TRIGGER) return
        val (todoId, kind, date) = AlarmScheduler.triggerFrom(intent) ?: return
        Log.i(TAG, "Fired: $todoId $kind $date")
        // Started at once: an exact alarm is what allows a foreground service to start from the background.
        when (kind) {
            TriggerKind.ALARM -> ContextCompat.startForegroundService(context, EnforcementService.fireIntent(context, todoId, date))
            // A window opened (or is open now): the service works out every open block itself.
            TriggerKind.BLOCK -> ContextCompat.startForegroundService(context, EnforcementService.blockCheckIntent(context))
            TriggerKind.REMINDER -> Unit
        }
        val pending = goAsync()
        scope.launch {
            try {
                if (kind == TriggerKind.REMINDER) {
                    val todo = todos.get(todoId)
                    val row = occurrenceRow(todos.history(todoId).first(), date)
                    val paused = pausedAt(pauses.currentSpans(), System.currentTimeMillis(), TriggerKind.REMINDER)
                    if (todo != null && needsEnforcement(todo, row) && !paused) EnforcementNotifications.postReminder(context, todo)
                }
                scheduler.rescheduleAll(force = false)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "EnforcementReceiver"
        const val ACTION_TRIGGER = "com.nblaisdell.home.alarm.TRIGGER"
        const val EXTRA_TODO_ID = "todoId"
        const val EXTRA_KIND = "kind"
        const val EXTRA_DATE = "date"
    }
}
