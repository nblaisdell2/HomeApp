package com.nblaisdell.home.alarm

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat

/**
 * What alarms need from this device, and where to grant each (HOME-25, HOME-87). Checked when
 * the first alarm is set up and shown in Settings.
 */
data class EnforcementReadiness(
    val notifications: Boolean,
    /** Opens the alarm over the lock screen (Android 14+ can revoke it). */
    val fullScreenIntents: Boolean,
    /** "Display over other apps": the phone's soft lock. Without it the alarm is a notification. */
    val overlay: Boolean,
    val exactAlarms: Boolean,
    /** Some phones kill background apps aggressively; being exempt keeps alarms reliable. */
    val batteryUnrestricted: Boolean,
) {
    /** What an alarm can't work properly without; battery is recommended but not asked for every time. */
    val essentialGranted: Boolean get() = notifications && fullScreenIntents && overlay && exactAlarms
    val allGranted: Boolean get() = essentialGranted && batteryUnrestricted

    companion object {
        fun of(context: Context): EnforcementReadiness {
            val notificationManager = context.getSystemService(NotificationManager::class.java)
            return EnforcementReadiness(
                notifications = NotificationManagerCompat.from(context).areNotificationsEnabled(),
                fullScreenIntents = Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE ||
                    notificationManager.canUseFullScreenIntent(),
                overlay = Settings.canDrawOverlays(context),
                exactAlarms = Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                    context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms(),
                batteryUnrestricted = context.getSystemService(PowerManager::class.java)
                    .isIgnoringBatteryOptimizations(context.packageName),
            )
        }

        private fun Context.packageUri(): Uri = Uri.fromParts("package", packageName, null)

        fun notificationSettings(context: Context) = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)

        /** Null below Android 14, where it's always allowed. */
        fun fullScreenIntentSettings(context: Context): Intent? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, context.packageUri())
            } else null

        fun overlaySettings(context: Context) = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, context.packageUri())

        /** Null below Android 12, where it's always allowed. */
        fun exactAlarmSettings(context: Context): Intent? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, context.packageUri())
            } else null

        /** Asks to be exempted from battery optimization (the system shows its own dialog). */
        @SuppressLint("BatteryLife") // a sideloaded alarm app; this is exactly the case it's for
        fun batterySettings(context: Context) =
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, context.packageUri())
    }
}
