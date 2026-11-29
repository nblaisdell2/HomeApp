package com.nblaisdell.home.alarmproto

import android.app.AlarmManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.nblaisdell.home.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/**
 * HOME-76 prototype: how hard can the phone be locked while an alarm rings?
 *
 * Flow: [schedule] sets an exact alarm with `setAlarmClock()`. [AlarmProtoReceiver] starts
 * [AlarmProtoService], which plays the alarm sound, posts a full-screen-intent notification
 * (opens [AlarmProtoActivity] over the lock screen) and, with "Display over other apps", covers
 * whatever app is open with a full-screen overlay. Everything it observes goes into [state] and
 * logcat (tag `AlarmProto`) so the escape routes can be checked on a real phone.
 *
 * In-process state only: this is a throwaway prototype, not the HOME-87 implementation.
 */
object AlarmProto {
    const val TAG = "AlarmProto"
    const val TITLE = "Test alarm"

    enum class Phase { Idle, Scheduled, Ringing, Silenced }

    data class State(
        val phase: Phase = Phase.Idle,
        val firesAtMillis: Long? = null,
        /** How long after firing Dismiss stays locked (Silence works at once). HOME-28. */
        val dismissDelayMillis: Long = 2 * 60_000L,
        /** `SystemClock.elapsedRealtime()` when Dismiss unlocks; set when the alarm fires. */
        val dismissAllowedAtElapsed: Long? = null,
        val overlayShown: Boolean = false,
        /** Why the overlay is hidden while the alarm is active (call, emergency dial), if it is. */
        val overlayPausedReason: String? = null,
        val log: List<String> = emptyList(),
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state

    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss")

    fun update(transform: (State) -> State) = _state.update(transform)

    fun setDismissDelay(millis: Long) = _state.update { it.copy(dismissDelayMillis = millis) }

    /** Milliseconds until Dismiss unlocks (0 once it has). */
    fun dismissRemainingMillis(state: State, nowElapsed: Long = SystemClock.elapsedRealtime()): Long =
        ((state.dismissAllowedAtElapsed ?: 0L) - nowElapsed).coerceAtLeast(0L)

    /** Adds a line to the on-screen log (newest first, capped) and to logcat. */
    fun log(message: String) {
        Log.i(TAG, message)
        val line = "${LocalTime.now().format(timeFormat)}  $message"
        _state.update { it.copy(log = (listOf(line) + it.log).take(40)) }
    }

    fun schedule(context: Context, delayMillis: Long = 10_000): Boolean {
        val alarmManager = context.getSystemService(AlarmManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !alarmManager.canScheduleExactAlarms()) {
            log("Can't schedule exact alarms (permission missing)")
            return false
        }
        val triggerAt = System.currentTimeMillis() + delayMillis
        val showIntent = PendingIntent.getActivity(
            context, 1, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        alarmManager.setAlarmClock(AlarmManager.AlarmClockInfo(triggerAt, showIntent), fireIntent(context))
        _state.update {
            State(phase = Phase.Scheduled, firesAtMillis = triggerAt, dismissDelayMillis = it.dismissDelayMillis, log = it.log)
        }
        log("Scheduled with setAlarmClock() for ${delayMillis / 1000} s from now")
        return true
    }

    /** Cancels a scheduled alarm and stops a ringing one, ignoring the dismiss delay (debug). */
    fun cancel(context: Context) {
        context.getSystemService(AlarmManager::class.java).cancel(fireIntent(context))
        if (_state.value.phase == Phase.Scheduled) {
            _state.update { it.copy(phase = Phase.Idle, firesAtMillis = null) }
            log("Scheduled alarm cancelled")
        }
        if (_state.value.phase == Phase.Ringing || _state.value.phase == Phase.Silenced) {
            context.startService(AlarmProtoService.intent(context, AlarmProtoService.ACTION_FORCE_STOP))
        }
    }

    private fun fireIntent(context: Context) = PendingIntent.getBroadcast(
        context, 0, Intent(context, AlarmProtoReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** What the prototype needs, and whether this device has granted it. */
    data class Readiness(
        val notifications: Boolean,
        val fullScreenIntents: Boolean,
        val overlay: Boolean,
        val exactAlarms: Boolean,
    )

    fun readiness(context: Context): Readiness {
        val notificationManager = context.getSystemService(NotificationManager::class.java)
        return Readiness(
            notifications = NotificationManagerCompat.from(context).areNotificationsEnabled(),
            fullScreenIntents = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
                notificationManager.canUseFullScreenIntent(),
            overlay = Settings.canDrawOverlays(context),
            exactAlarms = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms(),
        )
    }
}
