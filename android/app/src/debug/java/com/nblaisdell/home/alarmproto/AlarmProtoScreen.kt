package com.nblaisdell.home.alarmproto

import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.nblaisdell.home.alarmproto.AlarmProto.Phase
import com.nblaisdell.home.ui.theme.HomeTheme
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The alarm screen, shared by the lock-screen activity and the overlay window. */
@Composable
fun AlarmProtoScreen(
    state: AlarmProto.State,
    onSilence: () -> Unit,
    onDismiss: () -> Unit,
    onEmergencyCall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = HomeTheme.spacing
    // Ticks every second: drives the clock and the Dismiss countdown.
    val tick by produceState(SystemClock.elapsedRealtime()) {
        while (true) {
            value = SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    val now = remember(tick) { LocalTime.now() }
    val dismissRemaining = AlarmProto.dismissRemainingMillis(state, tick)
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(spacing.large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.medium, Alignment.CenterVertically),
        ) {
            Icon(Icons.Outlined.Alarm, contentDescription = null, modifier = Modifier.size(72.dp))
            Text(
                now.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)),
                style = MaterialTheme.typography.displayLarge,
            )
            Text(AlarmProto.TITLE, style = MaterialTheme.typography.headlineMedium)
            Text(
                if (state.phase == Phase.Silenced) "Silenced. This stays up until you dismiss it." else "Ringing",
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            Text("HOME-76 prototype", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(spacing.large))
            val buttonWidth = Modifier
                .fillMaxWidth()
                .widthIn(max = 360.dp)
            if (state.phase != Phase.Silenced) {
                Button(onClick = onSilence, modifier = buttonWidth) { Text("Silence") }
            }
            FilledTonalButton(onClick = onDismiss, enabled = dismissRemaining == 0L, modifier = buttonWidth) {
                Text(if (dismissRemaining == 0L) "Dismiss" else "Dismiss in ${formatCountdown(dismissRemaining)}")
            }
            TextButton(onClick = onEmergencyCall) {
                Icon(Icons.Outlined.Call, contentDescription = null)
                Spacer(Modifier.size(spacing.small))
                Text("Emergency call")
            }
        }
    }
}

/** 95_000 -> "1:35" (rounded up, so it never shows 0:00 while still locked). */
private fun formatCountdown(millis: Long): String {
    val seconds = (millis + 999) / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

@Preview(widthDp = 400, heightDp = 800)
@Composable
private fun AlarmProtoScreenPreview() {
    HomeTheme {
        AlarmProtoScreen(AlarmProto.State(phase = Phase.Ringing), {}, {}, {})
    }
}
