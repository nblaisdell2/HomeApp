package com.nblaisdell.home.debugtools

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nblaisdell.home.alarmproto.AlarmProto
import com.nblaisdell.home.alarmproto.AlarmProto.Phase
import com.nblaisdell.home.ui.components.SectionCard
import com.nblaisdell.home.ui.theme.HomeTheme

/** Debug-build extras shown in Settings. Release builds use a no-op version of this object. */
object DebugTools {
    @Composable
    fun SettingsSection() {
        if (LocalInspectionMode.current) return
        AlarmPrototypeCard()
    }
}

@Composable
private fun AlarmPrototypeCard() {
    val context = LocalContext.current
    val state by AlarmProto.state.collectAsStateWithLifecycle()
    var readiness by remember { mutableStateOf(AlarmProto.readiness(context)) }
    LifecycleResumeEffect(Unit) {
        readiness = AlarmProto.readiness(context) // after coming back from a settings screen
        onPauseOrDispose { }
    }
    val requestNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        readiness = AlarmProto.readiness(context)
    }

    SectionCard(title = "Phone soft-lock prototype (HOME-76)", icon = Icons.Outlined.Alarm) {
        Text(
            "Debug builds only. Rings a test alarm, covers whatever app is open, and logs what " +
                "happens when you try to get away from it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        PermissionRow("Notifications", readiness.notifications) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            } else {
                context.openSettings(
                    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                )
            }
        }
        PermissionRow("Full-screen alarms", readiness.fullScreenIntents) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                context.openSettings(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, context.packageUri()))
            }
        }
        PermissionRow("Display over other apps", readiness.overlay) {
            context.openSettings(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, context.packageUri()))
        }
        PermissionRow("Exact alarms", readiness.exactAlarms) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.openSettings(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, context.packageUri()))
            }
        }
        Text("Dismiss unlocks after", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small)) {
            listOf(0L to "Now", 30_000L to "30 s", 120_000L to "2 min", 300_000L to "5 min").forEach { (millis, label) ->
                FilterChip(
                    selected = state.dismissDelayMillis == millis,
                    onClick = { AlarmProto.setDismissDelay(millis) },
                    label = { Text(label) },
                    enabled = state.phase == Phase.Idle,
                )
            }
        }
        Text(
            when (state.phase) {
                Phase.Idle -> "No test alarm."
                Phase.Scheduled -> "Scheduled. Lock the phone or switch to another app now."
                Phase.Ringing -> "Ringing."
                Phase.Silenced -> "Silenced, still active."
            } + (state.overlayPausedReason?.let { " Overlay paused for $it." } ?: ""),
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small)) {
            Button(onClick = { AlarmProto.schedule(context) }, enabled = state.phase == Phase.Idle) {
                Text("Test alarm in 10 s")
            }
            OutlinedButton(onClick = { AlarmProto.cancel(context) }, enabled = state.phase != Phase.Idle) {
                Text("Stop")
            }
        }
        if (state.log.isNotEmpty()) {
            Text("Log (newest first)", style = MaterialTheme.typography.titleSmall)
            state.log.take(20).forEach {
                Text(it, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            }
        }
    }
}

@Composable
private fun PermissionRow(label: String, granted: Boolean, onGrant: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            if (granted) Icons.Outlined.CheckCircle else Icons.Outlined.ErrorOutline,
            contentDescription = if (granted) "Granted" else "Not granted",
            tint = if (granted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
        )
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .weight(1f)
                .padding(start = HomeTheme.spacing.small),
        )
        if (!granted) TextButton(onClick = onGrant) { Text("Grant") }
    }
}

private fun Context.packageUri(): Uri = Uri.fromParts("package", packageName, null)

private fun Context.openSettings(intent: Intent) {
    runCatching { startActivity(intent) }
        .onFailure { AlarmProto.log("Couldn't open settings: ${it.message}") }
}
