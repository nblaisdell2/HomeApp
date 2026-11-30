package com.nblaisdell.home.alarm

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.nblaisdell.home.MainActivity
import androidx.core.net.toUri
import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.todo.formatClock
import com.nblaisdell.home.data.todo.formatMinutes
import com.nblaisdell.home.ui.navigation.AppLink
import com.nblaisdell.home.ui.navigation.AppLinks
import java.time.LocalDate

/**
 * The alarm's ongoing notification (HOME-29) and reminders. The alarm channel has no sound of
 * its own: [EnforcementService] plays the sound on the alarm stream.
 */
object EnforcementNotifications {
    const val ALARM_NOTIFICATION_ID = 4_001
    private const val ALARM_CHANNEL = "alarms"
    private const val REMINDER_CHANNEL = "reminders"

    private fun ensureChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(ALARM_CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(ALARM_CHANNEL, "Alarms", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "A to-do's alarm while it's ringing"
                    setSound(null, null)
                    enableVibration(false)
                },
            )
        }
        if (manager.getNotificationChannel(REMINDER_CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(REMINDER_CHANNEL, "Reminders", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "A to-do's reminder at its due time"
                },
            )
        }
    }

    /**
     * The notification for the alarm on screen, or a placeholder while the service is still
     * deciding whether to ring ([alarm] null).
     *
     * Only a ringing alarm carries the full-screen intent (which opens [AlarmActivity] over the
     * lock screen), so updating it after Silence doesn't relaunch the alarm screen. Dismiss is
     * offered only once the delay is over (HOME-28).
     */
    fun alarm(context: Context, alarm: EnforcementState.ActiveAlarm?, more: Int = 0): Notification {
        ensureChannels(context)
        val openAlarm = PendingIntent.getActivity(
            context, 10,
            Intent(context, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(context, ALARM_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAlarm)
        if (alarm == null) return builder.setContentTitle("Alarm").build()

        builder.setContentTitle(alarm.todo.title)
            .setContentText(
                (if (alarm.silenced) "Silenced. Still active until dismissed." else "Ringing") +
                    (if (more > 0) " ($more more)" else ""),
            )
        if (!alarm.silenced) {
            builder.setFullScreenIntent(openAlarm, true)
            builder.addAction(0, "Silence", serviceAction(context, EnforcementService.ACTION_SILENCE, 11))
        }
        if (alarm.dismissRemainingMillis() == 0L) {
            builder.addAction(0, "Dismiss", serviceAction(context, EnforcementService.ACTION_DISMISS, 12))
        }
        return builder.build()
    }

    /**
     * While blocking to-dos are open (HOME-24). No full-screen intent: a window opening shouldn't
     * turn the screen on; the takeover covers the phone once it's in use, and tapping this opens it.
     */
    fun blocking(context: Context, blocks: List<EnforcementState.ActiveBlock>): Notification {
        ensureChannels(context)
        val open = PendingIntent.getActivity(
            context, 10,
            Intent(context, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val until = blocks.maxOfOrNull { it.endMillis }?.let(::timeOf)
        return NotificationCompat.Builder(context, ALARM_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle(blocks.joinToString { it.todo.title })
            .setContentText(if (until != null) "Blocking until $until, or until done" else "Blocking until done")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }

    internal fun timeOf(millis: Long): String =
        java.time.Instant.ofEpochMilli(millis).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
            .format(java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US))

    /** A plain notification at a Reminder to-do's due time; tapping it opens the app. */
    fun postReminder(context: Context, todo: TodoEntity) {
        ensureChannels(context)
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = NotificationCompat.Builder(context, REMINDER_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(todo.title)
            .setContentText("Reminder")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(open)
            .build()
        val manager = NotificationManagerCompat.from(context)
        if (manager.areNotificationsEnabled()) {
            @Suppress("MissingPermission") // checked just above
            manager.notify("reminder", todo.id.hashCode(), notification)
        }
    }

    // ---- Weekly planning (HOME-36, HOME-80) ----

    private fun ensurePlanningChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (manager.getNotificationChannel(PLANNING_CHANNEL) == null) {
            manager.createNotificationChannel(
                NotificationChannel(PLANNING_CHANNEL, "Planning", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "When a planned block starts, and the weekly planning reminder"
                },
            )
        }
    }

    private fun notify(context: Context, tag: String, id: Int, notification: Notification) {
        val manager = NotificationManagerCompat.from(context)
        if (manager.areNotificationsEnabled()) {
            @Suppress("MissingPermission") // checked just above
            manager.notify(tag, id, notification)
        }
    }

    private fun openApp(context: Context, link: AppLink, key: String) = PendingIntent.getActivity(
        context, 0, AppLinks.intent(context, link).setData("home://open/$key".toUri()),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /**
     * "7:00pm: Reading (1h) starts now" when a planned block starts (HOME-80). Start opens the
     * to-do list, Snooze 15 brings it back in a quarter hour, Reschedule opens the Week tab there.
     */
    fun postBlockStart(context: Context, todo: TodoEntity, block: PlannedBlockEntity) {
        ensurePlanningChannel(context)
        val snooze = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, PlanningActionReceiver::class.java)
                .setAction(PlanningActionReceiver.ACTION_SNOOZE)
                .setData("home://block/${block.id}/snooze".toUri())
                .putExtra(PlanningActionReceiver.EXTRA_BLOCK_ID, block.id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val start = openApp(context, AppLink.TodoList, "block/${block.id}/start")
        val reschedule = openApp(context, AppLink.Week(block.date!!), "block/${block.id}/reschedule")
        val notification = NotificationCompat.Builder(context, PLANNING_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle("${formatClock(block.startMinute)}: ${todo.title} (${formatMinutes(block.minutes)}) starts now")
            .setContentText("Planned until ${formatClock(block.endMinute)}")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(start)
            .addAction(0, "Start", start)
            .addAction(0, "Snooze 15 min", snooze)
            .addAction(0, "Reschedule", reschedule)
            .build()
        notify(context, BLOCK_TAG, block.id.hashCode(), notification)
    }

    fun cancelBlockStart(context: Context, blockId: String) {
        NotificationManagerCompat.from(context).cancel(BLOCK_TAG, blockId.hashCode())
    }

    /** "Plan your week" (HOME-36); tapping it opens last week's review (HOME-81), then planning. */
    fun postPlanReminder(context: Context, monday: LocalDate) {
        ensurePlanningChannel(context)
        val end = monday.plusDays(6)
        val range = "${monday.format(SHORT_DATE)} – ${end.format(SHORT_DATE)}"
        val notification = NotificationCompat.Builder(context, PLANNING_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_my_calendar)
            .setContentTitle("Plan your week")
            .setContentText("Put $range's to-dos into time blocks.")
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(openApp(context, AppLink.Review(monday), "plan/$monday"))
            .build()
        notify(context, PLAN_TAG, PLAN_ID, notification)
    }

    fun cancelPlanReminder(context: Context) {
        NotificationManagerCompat.from(context).cancel(PLAN_TAG, PLAN_ID)
    }

    private const val PLANNING_CHANNEL = "planning"
    private const val BLOCK_TAG = "block"
    private const val PLAN_TAG = "plan"
    private const val PLAN_ID = 4_101
    private val SHORT_DATE = java.time.format.DateTimeFormatter.ofPattern("MMM d", java.util.Locale.US)

    private fun serviceAction(context: Context, action: String, requestCode: Int) = PendingIntent.getService(
        context, requestCode, Intent(context, EnforcementService::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
