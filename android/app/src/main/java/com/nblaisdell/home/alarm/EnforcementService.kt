package com.nblaisdell.home.alarm

import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.core.app.ServiceCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import com.nblaisdell.home.data.repository.TodoRepository
import com.nblaisdell.home.data.sync.LiveUpdates
import com.nblaisdell.home.data.sync.SyncCoordinator
import com.nblaisdell.home.data.repository.OverrideRepository
import com.nblaisdell.home.data.repository.PauseRepository
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.OverrideKind
import com.nblaisdell.home.di.ApplicationScope
import com.nblaisdell.home.ui.theme.HomeTheme
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/**
 * The alarm engine (HOME-87): keeps a to-do's alarm going from the moment it fires until it's
 * dismissed, completed, or ended on the other device.
 *
 * - A foreground service of type systemExempted (allowed with USE_EXACT_ALARM).
 * - Sound on the alarm stream, and audio focus held while any alarm is active ([AlarmSound]).
 * - A full-screen-intent notification, which opens [AlarmActivity] when the phone is locked or
 *   the screen is off ([EnforcementNotifications]).
 * - With "Display over other apps", an overlay above every app while the phone is in use
 *   ([OverlayWindow]). It steps aside for phone calls ([CallWatcher]) and the emergency dialer.
 * - Silence stops the sound at once; Dismiss is refused until the to-do's delay is over.
 * - It watches each alarm's to-do and occurrence in Room, so completing it (here, or synced from
 *   the other device), or a dismiss or silence synced from the other device, takes effect.
 *
 * Blocking (HOME-24): while a blocking to-do's window is open, the same takeover shows the open
 * blocking to-dos, checkable, with no sound but holding audio focus so media stays paused. It
 * ends when they're all done or their windows close. An alarm takes priority over blocking.
 *
 * A pause (HOME-88, sick-day / vacation mode) keeps it quiet: an alarm firing inside one doesn't
 * ring, and starting one (here or on the other device) ends any alarm or block on screen.
 *
 * Both devices schedule alarms locally, so they ring offline. To keep them in step (HOME-74):
 * - Before ringing, it syncs (at most [CHECK_TIMEOUT_MS]) and stays quiet if the occurrence was
 *   completed or dismissed elsewhere. Offline or slow, it rings anyway.
 * - While any alarm is active it holds the live connection open ([LiveUpdates.hold]), so a
 *   remote dismiss or completion ends it within about a second, without waiting out the dismiss
 *   delay; a remote silence stops just the sound.
 * - Its own silence and dismiss are pushed at once, so the other device hears about them as fast.
 *
 * It's the lifecycle and saved-state owner of the overlay's ComposeView.
 */
@AndroidEntryPoint
class EnforcementService : Service(), LifecycleOwner, SavedStateRegistryOwner {

    @Inject lateinit var todos: TodoRepository

    /**
     * For writes (silence, dismiss, steps): they must finish even when ending the last alarm
     * stops this service and cancels [scope].
     */
    @Inject @ApplicationScope lateinit var appScope: CoroutineScope
    @Inject lateinit var sync: SyncCoordinator
    @Inject lateinit var liveUpdates: LiveUpdates
    @Inject lateinit var overrides: OverrideRepository
    @Inject lateinit var pauses: PauseRepository

    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val notificationManager by lazy { getSystemService(NotificationManager::class.java) }

    private val sound by lazy { AlarmSound(this, handler) { state.active && !calls.inCall } }
    private val calls by lazy { CallWatcher(this) { refresh() } }
    private val overlay by lazy { OverlayWindow(this, this) }

    /** Per alarm key: the job watching its to-do and occurrence. */
    private val watchers = mutableMapOf<String, Job>()
    private var holdingLiveUpdates = false

    /** Follows every blocking to-do while the service runs; [blockTick] makes it re-check the clock. */
    private var blockWatcher: Job? = null
    private val blockTick = MutableStateFlow(0)
    private var emergencyPaused = false
    private val endEmergencyPause = Runnable {
        emergencyPaused = false
        EnforcementState.log("Emergency pause over")
        refresh()
    }

    private val state: EnforcementState.State get() = EnforcementState.state.value

    override fun onCreate() {
        super.onCreate()
        savedStateController.performAttach()
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_FIRE -> {
                // Foreground at once: a service started from the background must do so quickly.
                startInForeground()
                val todoId = intent.getStringExtra(EXTRA_TODO_ID)
                val date = intent.getStringExtra(EXTRA_DATE)?.let(LocalDate::parse)
                if (todoId != null) scope.launch { fire(todoId, date) } else stopIfIdle()
            }
            ACTION_SILENCE -> silence()
            ACTION_DISMISS -> dismiss()
            ACTION_EMERGENCY -> emergencyCall()
            ACTION_BLOCK_CHECK -> {
                startInForeground()
                scope.launch { checkBlocks() }
            }
            ACTION_TOGGLE_STEP -> {
                val todoId = intent.getStringExtra(EXTRA_TODO_ID)
                val stepId = intent.getStringExtra(EXTRA_STEP_ID)
                if (todoId != null && stepId != null) toggleStep(todoId, stepId)
            }
            ACTION_COMPLETE -> intent.getStringExtra(EXTRA_TODO_ID)?.let(::complete)
            ACTION_OVERRIDE -> intent.getStringExtra(EXTRA_REASON)?.takeIf { it.isNotBlank() }?.let(::override)
            else -> stopIfIdle()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        teardown()
        scope.cancel()
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
        super.onDestroy()
    }

    /** Starts ringing for one occurrence, unless it no longer needs it (done, dismissed, alarm removed). */
    private suspend fun fire(todoId: String, date: LocalDate?) {
        // Has the other device already completed or dismissed it? Ring anyway if we can't tell in time.
        val checked = withTimeoutOrNull(CHECK_TIMEOUT_MS) { sync.syncNow() }
        EnforcementState.log("Pre-ring sync: ${checked ?: "timed out"}")
        val todo = todos.get(todoId)
        val row = occurrenceRow(todos.history(todoId).first(), date)
        val paused = pausedAt(pauses.currentSpans(), System.currentTimeMillis(), TriggerKind.ALARM)
        if (todo == null || !shouldRing(todo, row) || paused) {
            EnforcementState.log("Not ringing $todoId/$date: ${if (paused) "paused" else "no longer needed"}")
            stopIfIdle()
            return
        }
        val delayMillis = (todo.dismissDelaySeconds ?: DEFAULT_DISMISS_DELAY_SECONDS) * 1_000L
        val alarm = EnforcementState.ActiveAlarm(
            todo = todo,
            date = date,
            checkedStepIds = row?.checkedStepIds.orEmpty().toSet(),
            dismissAllowedAtElapsed = SystemClock.elapsedRealtime() + delayMillis,
        )
        if (state.alarms.any { it.key == alarm.key }) return
        EnforcementState.update { it.copy(alarms = it.alarms + alarm) }
        EnforcementState.log("Ringing ${todo.title} ($date). Dismiss locked for ${delayMillis / 1000} s")
        holdLiveUpdates()
        watch(alarm)
        calls.start()
        refresh()
        if (delayMillis > 0) {
            scope.launch {
                delay(delayMillis)
                notifyCurrent() // gains its Dismiss action
            }
        }
    }

    /**
     * A blocking window opened, or might have (HOME-24). The first time, syncs like an alarm does
     * (the other device may have completed it) and starts following every blocking to-do;
     * after that, just re-checks.
     */
    private suspend fun checkBlocks() {
        if (blockWatcher != null) {
            blockTick.value++
            return
        }
        val checked = withTimeoutOrNull(CHECK_TIMEOUT_MS) { sync.syncNow() }
        EnforcementState.log("Pre-block sync: ${checked ?: "timed out"}")
        if (blockWatcher != null) return
        blockWatcher = scope.launch {
            combine(todos.todos, todos.occurrences, pauses.spans, blockTick) { t, o, p, _ -> Triple(t, o, p) }.collectLatest { (allTodos, rows, spans) ->
                val now = System.currentTimeMillis()
                val windows = openBlocks(allTodos, rows, now, ZoneId.systemDefault(), spans)
                val byId = allTodos.associateBy { it.id }
                val rowsByTodo = rows.groupBy { it.todoId }
                val blocks = windows.mapNotNull { w ->
                    val todo = byId[w.todoId] ?: return@mapNotNull null
                    val row = occurrenceRow(rowsByTodo[w.todoId].orEmpty(), w.date)
                    EnforcementState.ActiveBlock(todo, w.date, w.endMillis, row?.checkedStepIds.orEmpty().toSet())
                }
                val before = state.blocks.map { it.todo.id }
                EnforcementState.update { it.copy(blocks = blocks) }
                if (blocks.map { it.todo.id } != before) {
                    EnforcementState.log("Blocking: ${blocks.joinToString { it.todo.title }.ifEmpty { "nothing" }}")
                }
                if (blocks.isEmpty()) {
                    if (state.active) refresh() else stopIfIdle()
                    return@collectLatest
                }
                holdLiveUpdates()
                calls.start()
                refresh()
                // Re-check when the first open window closes.
                delay(blocks.minOf { it.endMillis } - now + 500)
                blockTick.value++
            }
        }
    }

    /** Marks a blocking to-do's occurrence done from the takeover; the watcher then lifts its block. */
    private fun complete(todoId: String) {
        val block = state.blocks.firstOrNull { it.todo.id == todoId } ?: return
        writeAndPush { todos.setStatus(block.instance, OccurrenceStatus.DONE) }
    }

    /**
     * The emergency override (HOME-75): gets past what's on screen, the current alarm (even while
     * Dismiss is still locked) or every open block, and logs it with [reason].
     */
    private fun override(reason: String) {
        val alarm = state.current
        if (alarm != null) {
            EnforcementState.log("Overridden: ${alarm.todo.title}")
            end(alarm.key, "overridden")
            writeAndPush { overrides.record(alarm.instance, OverrideKind.ALARM, reason) }
            return
        }
        val blocks = state.blocks
        if (blocks.isEmpty()) return
        EnforcementState.log("Overridden: ${blocks.joinToString { it.todo.title }}")
        // The block watcher lifts them once their occurrences are released.
        writeAndPush { blocks.forEach { overrides.record(it.instance, OverrideKind.BLOCKING, reason) } }
    }

    private fun holdLiveUpdates() {
        if (holdingLiveUpdates) return
        liveUpdates.hold()
        holdingLiveUpdates = true
    }

    /** Follows the alarm's to-do and occurrence: completion, removal or a remote dismiss ends it. */
    private fun watch(alarm: EnforcementState.ActiveAlarm) {
        watchers[alarm.key] = scope.launch {
            combine(todos.observe(alarm.todo.id), todos.history(alarm.todo.id), pauses.spans) { todo, rows, spans ->
                Triple(todo, occurrenceRow(rows, alarm.date), spans)
            }.collectLatest { (todo, row, spans) ->
                if (todo == null || !shouldRing(todo, row)) {
                    end(alarm.key, "completed, dismissed or removed")
                    return@collectLatest
                }
                if (pausedAt(spans, System.currentTimeMillis(), TriggerKind.ALARM)) {
                    end(alarm.key, "paused")
                    return@collectLatest
                }
                val silencedElsewhere = row?.silencedAt != null
                if (silencedElsewhere && state.alarms.any { it.key == alarm.key && !it.silenced }) {
                    EnforcementState.log("Silenced on the other device")
                }
                EnforcementState.updateAlarm(alarm.key) {
                    it.copy(
                        todo = todo,
                        checkedStepIds = row?.checkedStepIds.orEmpty().toSet(),
                        silenced = it.silenced || silencedElsewhere,
                    )
                }
                refresh()
                // A pause that starts later ends it then: a scheduled one, or one set "now" on the
                // other device by a clock a little ahead of this one's.
                val now = System.currentTimeMillis()
                val nextPause = spans.filter { it.startMillis > now }.minOfOrNull { it.startMillis } ?: return@collectLatest
                EnforcementState.log("A pause starts in ${(nextPause - now) / 1000} s; this alarm ends then")
                delay(nextPause - now + PAUSE_RECHECK_SLACK_MS)
                end(alarm.key, "paused")
            }
        }
    }

    private fun silence() {
        val alarm = state.current ?: return stopIfIdle()
        if (alarm.silenced) return
        EnforcementState.updateAlarm(alarm.key) { it.copy(silenced = true) }
        EnforcementState.log("Silenced; the alarm screen stays up")
        refresh()
        writeAndPush { todos.silenceAlarm(alarm.instance) }
    }

    private fun dismiss() {
        val alarm = state.current ?: return stopIfIdle()
        val remaining = alarm.dismissRemainingMillis()
        if (remaining > 0) {
            EnforcementState.log("Dismiss refused: ${(remaining + 999) / 1000} s left")
            return
        }
        end(alarm.key, "dismissed")
        writeAndPush { todos.releaseEnforcement(alarm.instance) }
    }

    private fun toggleStep(todoId: String, stepId: String) {
        val instance = state.alarms.firstOrNull { it.todo.id == todoId }?.instance
            ?: state.blocks.firstOrNull { it.todo.id == todoId }?.instance
            ?: return
        // Checking the last step completes the to-do, which ends its alarm or block.
        writeAndPush { todos.toggleStep(instance, stepId) }
    }

    /**
     * Saves a change and syncs it straight away rather than waiting for WorkManager, so the other
     * device's alarm reacts within about a second. Runs in the app scope: ending the last alarm
     * stops this service, and the write must still finish.
     */
    private fun writeAndPush(write: suspend () -> Unit) {
        appScope.launch {
            write()
            sync.syncNow()
        }
    }

    /** Opens the dialer, then steps aside for a while (longer if a call starts). */
    private fun emergencyCall() {
        if (!state.active) return
        EnforcementState.log("Emergency call: opening the dialer")
        // Start the dialer while the overlay is still visible: a visible window is what allows a
        // background service to start an activity.
        runCatching { startActivity(Intent(Intent.ACTION_DIAL).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            .onFailure { EnforcementState.log("Couldn't open the dialer: ${it.message}") }
        emergencyPaused = true
        handler.removeCallbacks(endEmergencyPause)
        handler.postDelayed(endEmergencyPause, EMERGENCY_PAUSE_MILLIS)
        refresh()
    }

    /** Removes one alarm; the last one stops the service. */
    private fun end(key: String, reason: String) {
        if (state.alarms.none { it.key == key }) return
        watchers.remove(key)?.cancel()
        EnforcementState.update { s -> s.copy(alarms = s.alarms.filterNot { it.key == key }) }
        EnforcementState.log("Alarm $key over ($reason)")
        if (state.active) refresh() else stopIfIdle()
    }

    /** Shows or hides the takeover and sound for the current alarms and call / emergency state. */
    private fun refresh() {
        if (!state.active) return
        val pausedFor = when {
            calls.inCall -> "phone call"
            emergencyPaused -> "emergency dial"
            else -> null
        }
        if (pausedFor == null) {
            // Overlay first: preparing the sound takes about a second.
            val shown = overlay.show { OverlayContent() }
            sound.takeFocus()
            if (state.ringing) sound.start() else sound.stop()
            EnforcementState.update { it.copy(overlayShown = shown, pausedReason = null) }
        } else {
            sound.stop()
            overlay.hide("paused for $pausedFor")
            // Keep focus through the emergency pause; a call takes it anyway.
            if (!calls.inCall) sound.takeFocus()
            EnforcementState.update { it.copy(overlayShown = false, pausedReason = pausedFor) }
        }
        notifyCurrent()
    }

    @Composable
    private fun OverlayContent() {
        HomeTheme {
            val s by EnforcementState.state.collectAsState()
            EnforcementScreen(
                state = s,
                // Posted, so the overlay isn't removed from inside its own click handler.
                onSilence = { handler.post(::silence) },
                onDismiss = { handler.post(::dismiss) },
                onEmergencyCall = { handler.post(::emergencyCall) },
                onToggleStep = { todoId, stepId -> handler.post { toggleStep(todoId, stepId) } },
                onComplete = { todoId -> handler.post { complete(todoId) } },
                onOverride = { reason -> handler.post { override(reason) } },
            )
        }
    }

    private fun currentNotification() = when {
        state.current != null -> EnforcementNotifications.alarm(this, state.current, state.alarms.size - 1)
        state.blocks.isNotEmpty() -> EnforcementNotifications.blocking(this, state.blocks)
        else -> EnforcementNotifications.alarm(this, null)
    }

    private fun startInForeground() {
        val notification = currentNotification()
        val id = EnforcementNotifications.ALARM_NOTIFICATION_ID
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(id, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        } else {
            startForeground(id, notification)
        }
    }

    private fun notifyCurrent() {
        if (!state.active) return
        notificationManager.notify(EnforcementNotifications.ALARM_NOTIFICATION_ID, currentNotification())
    }

    private fun stopIfIdle() {
        if (state.active) return
        teardown()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun teardown() {
        if (holdingLiveUpdates) {
            liveUpdates.release()
            holdingLiveUpdates = false
        }
        watchers.values.forEach { it.cancel() }
        watchers.clear()
        blockWatcher?.cancel()
        blockWatcher = null
        EnforcementState.update { EnforcementState.State() }
        sound.release()
        overlay.hide("alarm over")
        calls.stop()
        handler.removeCallbacksAndMessages(null)
        emergencyPaused = false
    }

    companion object {
        const val ACTION_FIRE = "com.nblaisdell.home.alarm.FIRE"
        const val ACTION_SILENCE = "com.nblaisdell.home.alarm.SILENCE"
        const val ACTION_DISMISS = "com.nblaisdell.home.alarm.DISMISS"
        const val ACTION_EMERGENCY = "com.nblaisdell.home.alarm.EMERGENCY"
        const val ACTION_TOGGLE_STEP = "com.nblaisdell.home.alarm.TOGGLE_STEP"
        const val ACTION_BLOCK_CHECK = "com.nblaisdell.home.alarm.BLOCK_CHECK"
        const val ACTION_COMPLETE = "com.nblaisdell.home.alarm.COMPLETE"
        const val ACTION_OVERRIDE = "com.nblaisdell.home.alarm.OVERRIDE"
        private const val EXTRA_REASON = "reason"
        private const val EXTRA_TODO_ID = "todoId"
        private const val EXTRA_DATE = "date"
        private const val EXTRA_STEP_ID = "stepId"
        private const val EMERGENCY_PAUSE_MILLIS = 60_000L

        /** How long to wait for the pre-ring sync before ringing anyway (HOME-74). */
        const val CHECK_TIMEOUT_MS = 2_000L

        /** Past a pause's start before re-checking, so the check lands inside it. */
        private const val PAUSE_RECHECK_SLACK_MS = 50L

        fun fireIntent(context: Context, todoId: String, date: LocalDate?) =
            Intent(context, EnforcementService::class.java)
                .setAction(ACTION_FIRE)
                .putExtra(EXTRA_TODO_ID, todoId)
                .putExtra(EXTRA_DATE, date?.toString())

        fun intent(context: Context, action: String) = Intent(context, EnforcementService::class.java).setAction(action)

        fun toggleStepIntent(context: Context, todoId: String, stepId: String) =
            intent(context, ACTION_TOGGLE_STEP).putExtra(EXTRA_TODO_ID, todoId).putExtra(EXTRA_STEP_ID, stepId)

        fun completeIntent(context: Context, todoId: String) = intent(context, ACTION_COMPLETE).putExtra(EXTRA_TODO_ID, todoId)

        fun blockCheckIntent(context: Context) = intent(context, ACTION_BLOCK_CHECK)

        fun overrideIntent(context: Context, reason: String) = intent(context, ACTION_OVERRIDE).putExtra(EXTRA_REASON, reason)
    }
}
