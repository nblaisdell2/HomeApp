package com.nblaisdell.home.alarm

import android.os.SystemClock
import android.util.Log
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.todo.TodoInstance
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalDate

/**
 * What [EnforcementService] is doing right now, for the alarm screen in the overlay and in
 * [AlarmActivity]. Only the service writes it; it lives as long as the process.
 */
object EnforcementState {

    /** A ringing (or silenced) alarm for one occurrence of [todo]. */
    data class ActiveAlarm(
        val todo: TodoEntity,
        /** The occurrence's scheduled day; null for a one-off. */
        val date: LocalDate?,
        val checkedStepIds: Set<String> = emptySet(),
        val silenced: Boolean = false,
        /** [SystemClock.elapsedRealtime] from which Dismiss is allowed (HOME-28). */
        val dismissAllowedAtElapsed: Long = 0,
    ) {
        val key: String get() = "${todo.id}/${date ?: "once"}"

        /** The occurrence, for writes through TodoRepository. */
        val instance: TodoInstance get() = TodoInstance(todo, date ?: todo.dueDate, null)

        fun dismissRemainingMillis(nowElapsed: Long = SystemClock.elapsedRealtime()): Long =
            (dismissAllowedAtElapsed - nowElapsed).coerceAtLeast(0L)
    }

    /** An open blocking window for one occurrence of [todo] (HOME-24), until [endMillis]. */
    data class ActiveBlock(
        val todo: TodoEntity,
        /** The occurrence's scheduled day; null for a one-off. */
        val date: LocalDate?,
        val endMillis: Long,
        val checkedStepIds: Set<String> = emptySet(),
    ) {
        val instance: TodoInstance get() = TodoInstance(todo, date ?: todo.dueDate, null)
    }

    data class State(
        /** Oldest first; the screen shows the first. */
        val alarms: List<ActiveAlarm> = emptyList(),
        /** Open blocking windows, ending soonest first. Shown when no alarm is ringing. */
        val blocks: List<ActiveBlock> = emptyList(),
        val overlayShown: Boolean = false,
        /** Why the takeover has stepped aside ("phone call", "emergency dial"), if it has. */
        val pausedReason: String? = null,
    ) {
        val current: ActiveAlarm? get() = alarms.firstOrNull()
        val active: Boolean get() = alarms.isNotEmpty() || blocks.isNotEmpty()
        val ringing: Boolean get() = alarms.any { !it.silenced }
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    internal fun update(change: (State) -> State) = _state.update(change)

    internal fun updateAlarm(key: String, change: (ActiveAlarm) -> ActiveAlarm) = _state.update { s ->
        s.copy(alarms = s.alarms.map { if (it.key == key) change(it) else it })
    }

    internal fun log(message: String) {
        Log.i("Enforcement", message)
    }
}
