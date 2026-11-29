package com.nblaisdell.home.ui.components

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.nblaisdell.home.alarm.EnforcementReadiness
import com.nblaisdell.home.ui.theme.HomeTheme

/** This device's alarm readiness, re-checked whenever the screen comes back from a settings page. */
@Composable
fun rememberEnforcementReadiness(): EnforcementReadiness? {
    if (LocalInspectionMode.current) return null
    val context = LocalContext.current
    var readiness by remember { mutableStateOf(EnforcementReadiness.of(context)) }
    LifecycleResumeEffect(Unit) {
        readiness = EnforcementReadiness.of(context)
        onPauseOrDispose { }
    }
    return readiness
}

/**
 * One row per permission alarms need, each with a Grant button that opens its setting (HOME-25).
 * Used in Settings and in the sheet shown when the first alarm is set up.
 */
@Composable
fun EnforcementPermissions(readiness: EnforcementReadiness, onChanged: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val requestNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { onChanged() }
    Column(modifier) {
        PermissionRow("Notifications", "Shows the alarm and reminders", readiness.notifications) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                context.open(EnforcementReadiness.notificationSettings(context))
            }
        }
        PermissionRow("Full-screen alarms", "Opens the alarm over the lock screen", readiness.fullScreenIntents) {
            EnforcementReadiness.fullScreenIntentSettings(context)?.let(context::open)
        }
        PermissionRow(
            "Display over other apps",
            "Covers whatever app is open until the alarm is dismissed",
            readiness.overlay,
        ) { context.open(EnforcementReadiness.overlaySettings(context)) }
        PermissionRow("Exact alarms", "Rings on time", readiness.exactAlarms) {
            EnforcementReadiness.exactAlarmSettings(context)?.let(context::open)
        }
        PermissionRow("Unrestricted battery", "Keeps alarms from being cut off", readiness.batteryUnrestricted) {
            context.open(EnforcementReadiness.batterySettings(context))
        }
    }
}

@Composable
private fun PermissionRow(label: String, detail: String, granted: Boolean, onGrant: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = HomeTheme.spacing.extraSmall)) {
        Icon(
            if (granted) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
            contentDescription = if (granted) "Granted" else "Not granted",
            tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        Column(
            Modifier
                .weight(1f)
                .padding(start = HomeTheme.spacing.small),
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!granted) TextButton(onClick = onGrant) { Text("Grant") }
    }
}

private fun Context.open(intent: Intent) {
    runCatching { startActivity(intent) }
}
