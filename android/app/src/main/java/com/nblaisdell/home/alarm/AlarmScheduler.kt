package com.nblaisdell.home.alarm

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri
import android.os.Build
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import com.nblaisdell.home.MainActivity
import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.repository.PauseRepository
import com.nblaisdell.home.data.repository.PlanRepository
import com.nblaisdell.home.data.repository.TimeBudgetRepository
import com.nblaisdell.home.data.repository.TodoRepository
import com.nblaisdell.home.data.todo.PlanReminderSetting
import com.nblaisdell.home.data.todo.weekPlanned
import com.nblaisdell.home.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps AlarmManager in step with the to-dos (HOME-25, HOME-29): every to-do with an alarm or
 * reminder has its next firing scheduled, and nothing else does. Runs whenever a to-do or an
 * occurrence changes (here or synced from the other device), on every process start, and from
 * [RescheduleReceiver] after a reboot, an app update or a clock / time-zone change.
 *
 * Each to-do and kind gets its own PendingIntent (its data URI is the [Trigger.key]), so moving
 * one alarm never touches another. What's scheduled is remembered in the settings DataStore so
 * a slot whose to-do has gone can still be cancelled after a process restart.
 */
@Singleton
class AlarmScheduler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val todos: TodoRepository,
    private val pauses: PauseRepository,
    private val plans: PlanRepository,
    private val budgets: TimeBudgetRepository,
    private val planning: PlanningPrefs,
    private val settings: DataStore<Preferences>,
    @ApplicationScope private val scope: CoroutineScope,
) {
    private val alarmManager = context.getSystemService(AlarmManager::class.java)
    private val mutex = Mutex()

    /** Everything the schedule depends on. */
    private data class Inputs(
        val todos: List<TodoEntity>,
        val occurrences: List<TodoOccurrenceEntity>,
        val pauses: List<PauseSpan>,
        val blocks: List<PlannedBlockEntity>,
        val snoozes: Map<String, Long>,
        val planReminder: PlanReminderSetting,
    )

    @OptIn(FlowPreview::class)
    fun start() {
        scope.launch {
            val todoInputs = combine(todos.todos, todos.occurrences, pauses.spans) { t, o, p -> Triple(t, o, p) }
            val planInputs = combine(plans.planned, planning.snoozes, budgets.planReminder) { b, s, r -> Triple(b, s, r) }
            combine(todoInputs, planInputs) { (t, o, p), (b, s, r) -> Inputs(t, o, p, b, s, r) }
                .debounce(DEBOUNCE_MS)
                .collect { inputs ->
                    apply(triggersFor(inputs))
                    clearPlanReminderIfDone(inputs)
                }
        }
    }

    /**
     * Recomputes everything now. [force] re-sets unchanged slots too: after a reboot (the system
     * dropped every alarm) or a clock change. Without it, only slots whose time moved are set,
     * e.g. after an alarm fires and its next occurrence is due.
     */
    suspend fun rescheduleAll(force: Boolean = true) {
        val inputs = Inputs(
            todos.todos.first(), todos.occurrences.first(), pauses.currentSpans(),
            plans.planned.first(), planning.snoozes.first(), budgets.planReminder.first(),
        )
        apply(triggersFor(inputs), force)
    }

    /** Each to-do's triggers (block starts included, HOME-80) and the weekly planning reminder (HOME-36). */
    private fun triggersFor(inputs: Inputs): List<Trigger> {
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        return nextTriggers(inputs.todos, inputs.occurrences, now, zone, inputs.pauses, inputs.blocks, inputs.snoozes) +
            listOfNotNull(nextPlanReminder(inputs.planReminder, inputs.blocks, now, zone, inputs.pauses))
    }

    /**
     * Takes the planning reminder off screen once its week has a block (planned here or on the
     * other device) or the reminder was turned off.
     */
    private suspend fun clearPlanReminderIfDone(inputs: Inputs) {
        val week = planning.notifiedWeek() ?: return
        if (!inputs.planReminder.enabled || weekPlanned(week, inputs.blocks)) {
            EnforcementNotifications.cancelPlanReminder(context)
            planning.setNotifiedWeek(null)
        }
    }

    /**
     * Schedules [triggers] and cancels every other slot. Slots whose time is unchanged are left
     * alone, unless [force] (the clock changed, or the system dropped every alarm on reboot).
     */
    private suspend fun apply(triggers: List<Trigger>, force: Boolean = false) = mutex.withLock {
        val previous = settings.data.first()[SCHEDULED].orEmpty()
            .mapNotNull { entry -> entry.substringBeforeLast('@').let { key -> key to entry } }
            .toMap()
        val wanted = triggers.associateBy { it.key }

        for ((key, entry) in previous) {
            if (key !in wanted) {
                alarmManager.cancel(pendingIntent(key, null))
                Log.i(TAG, "Cancelled $entry")
            }
        }
        for ((key, trigger) in wanted) {
            if (!force && previous[key] == entry(trigger)) continue
            schedule(trigger)
        }
        settings.edit { it[SCHEDULED] = wanted.values.map(::entry).toSet() }
    }

    private fun schedule(trigger: Trigger) {
        val operation = pendingIntent(trigger.key, trigger)
        val exact = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()
        when {
            !exact -> {
                // Without exact alarms (only possible on Android 12, where it's revocable) it may
                // be late; Settings shows the permission as missing.
                alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger.atMillis, operation)
            }
            trigger.kind == TriggerKind.ALARM -> {
                // setAlarmClock: exact, survives Doze, and shows in the system clock UI.
                val show = PendingIntent.getActivity(
                    context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
                )
                alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(trigger.atMillis, show), operation)
            }
            else -> alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, trigger.atMillis, operation)
        }
        Log.i(TAG, "Scheduled ${entry(trigger)} (exact: $exact)")
    }

    /** The slot for [key]. Extras don't count toward PendingIntent identity, so [trigger] may be null to cancel. */
    private fun pendingIntent(key: String, trigger: Trigger?): PendingIntent {
        val intent = Intent(context, EnforcementReceiver::class.java)
            .setAction(EnforcementReceiver.ACTION_TRIGGER)
            .setData("home://enforce/$key".toUri())
        if (trigger != null) {
            intent.putExtra(EnforcementReceiver.EXTRA_TODO_ID, trigger.todoId)
                .putExtra(EnforcementReceiver.EXTRA_KIND, trigger.kind.name)
                .putExtra(EnforcementReceiver.EXTRA_DATE, trigger.date?.toString())
                .putExtra(EnforcementReceiver.EXTRA_BLOCK_ID, trigger.blockId)
        }
        return PendingIntent.getBroadcast(
            context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }

    /** What's remembered per slot; a block-start reminder includes its block, so switching blocks re-sets the slot. */
    private fun entry(trigger: Trigger) = "${trigger.key}@${trigger.atMillis}" + trigger.blockId?.let { "#$it" }.orEmpty()

    companion object {
        private const val TAG = "AlarmScheduler"
        private const val DEBOUNCE_MS = 300L
        private val SCHEDULED = stringSetPreferencesKey("enforcement.scheduled")

        /** Reads a trigger back from the receiver's intent (its time isn't carried, so it's 0). */
        fun triggerFrom(intent: Intent): Trigger? {
            val todoId = intent.getStringExtra(EnforcementReceiver.EXTRA_TODO_ID) ?: return null
            val kind = intent.getStringExtra(EnforcementReceiver.EXTRA_KIND)
                ?.let { runCatching { TriggerKind.valueOf(it) }.getOrNull() } ?: return null
            val date = intent.getStringExtra(EnforcementReceiver.EXTRA_DATE)?.let(LocalDate::parse)
            return Trigger(todoId, kind, date, 0, intent.getStringExtra(EnforcementReceiver.EXTRA_BLOCK_ID))
        }
    }
}
