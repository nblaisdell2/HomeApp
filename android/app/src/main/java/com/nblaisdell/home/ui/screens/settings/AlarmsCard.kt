package com.nblaisdell.home.ui.screens.settings

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.nblaisdell.home.alarm.EnforcementReadiness
import com.nblaisdell.home.ui.components.EnforcementPermissions
import com.nblaisdell.home.ui.components.SectionCard
import com.nblaisdell.home.ui.components.rememberEnforcementReadiness

/**
 * What alarms need on this device (HOME-25, HOME-87), with a hint when the phone's soft lock is
 * off because "Display over other apps" isn't granted.
 */
@Composable
fun AlarmsCard(onManage: () -> Unit) {
    val context = LocalContext.current
    val remembered = rememberEnforcementReadiness() ?: return
    var readiness by remember(remembered) { mutableStateOf(remembered) }
    SectionCard(title = "Alarms", icon = Icons.Outlined.Alarm) {
        Text(
            when {
                !readiness.overlay ->
                    "Phone enforcement is off: alarms show as a notification and keep ringing, but " +
                        "don't cover other apps. Grant \"Display over other apps\" to turn it on."
                readiness.allGranted -> "Alarms are ready on this device."
                else -> "Grant the missing permissions so alarms ring on time and can't be missed."
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (readiness.overlay) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
        )
        EnforcementPermissions(readiness, onChanged = { readiness = EnforcementReadiness.of(context) })
        OutlinedButton(onClick = onManage) { Text("Manage alarms") }
        HorizontalDivider()
        PauseSection()
    }
}
