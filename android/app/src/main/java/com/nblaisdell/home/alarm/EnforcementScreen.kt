package com.nblaisdell.home.alarm

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import kotlinx.coroutines.launch
import android.os.SystemClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Call
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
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
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.todo.TodoStep
import com.nblaisdell.home.data.todo.TodoType
import com.nblaisdell.home.ui.theme.HomeTheme
import kotlinx.coroutines.delay
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/**
 * The takeover, shared by the lock-screen [AlarmActivity] and the phone's overlay.
 *
 * - A ringing alarm (HOME-26): clock, the to-do's title and checkable steps, Silence, a Dismiss
 *   that unlocks after the delay, and Emergency call.
 * - Otherwise open blocking to-dos (HOME-24): each one checkable, with its steps, until done.
 *
 * Both have the emergency Override (HOME-75): hold it for 5 seconds, then type why.
 */
@Composable
fun EnforcementScreen(
    state: EnforcementState.State,
    onSilence: () -> Unit,
    onDismiss: () -> Unit,
    onEmergencyCall: () -> Unit,
    onToggleStep: (todoId: String, stepId: String) -> Unit,
    onComplete: (todoId: String) -> Unit,
    onOverride: (reason: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val spacing = HomeTheme.spacing
    val alarm = state.current
    // Ticks every second: drives the clock and the Dismiss countdown.
    val tick by produceState(SystemClock.elapsedRealtime()) {
        while (true) {
            value = SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    val now = remember(tick) { LocalTime.now() }
    Surface(
        modifier = modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .verticalScroll(rememberScrollState())
                .padding(spacing.large),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(spacing.medium, Alignment.CenterVertically),
        ) {
            Icon(
                if (alarm == null && state.blocks.isNotEmpty()) Icons.Outlined.Block else Icons.Outlined.Alarm,
                contentDescription = null,
                modifier = Modifier.size(72.dp),
            )
            Text(now.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)), style = MaterialTheme.typography.displayLarge)
            if (alarm == null) {
                if (state.blocks.isNotEmpty()) {
                    BlockingContent(state.blocks, onToggleStep, onComplete)
                    Spacer(Modifier.height(spacing.large))
                    OverrideControl(onOverride)
                }
                EmergencyCallButton(onEmergencyCall)
                return@Column
            }
            Text(alarm.todo.title, style = MaterialTheme.typography.headlineMedium, textAlign = TextAlign.Center)
            Text(
                if (alarm.silenced) "Silenced. This stays up until you dismiss it." else "Ringing",
                style = MaterialTheme.typography.bodyLarge,
                textAlign = TextAlign.Center,
            )
            if (state.alarms.size > 1) {
                Text("${state.alarms.size - 1} more after this one", style = MaterialTheme.typography.bodySmall)
            }
            if (alarm.todo.steps.isNotEmpty()) {
                Column(Modifier.widthIn(max = 360.dp).fillMaxWidth()) {
                    alarm.todo.steps.forEach { step ->
                        StepRow(step, checked = step.id in alarm.checkedStepIds, onToggle = { onToggleStep(alarm.todo.id, step.id) })
                    }
                }
            }
            Spacer(Modifier.height(spacing.large))
            val buttonWidth = Modifier
                .fillMaxWidth()
                .widthIn(max = 360.dp)
            if (!alarm.silenced) {
                Button(onClick = onSilence, modifier = buttonWidth) { Text("Silence") }
            }
            val remaining = alarm.dismissRemainingMillis(tick)
            FilledTonalButton(onClick = onDismiss, enabled = remaining == 0L, modifier = buttonWidth) {
                Text(if (remaining == 0L) "Dismiss" else "Dismiss in ${formatCountdown(remaining)}")
            }
            // Keyed per alarm, so a half-typed reason doesn't carry over to the next one.
            key(alarm.key) { OverrideControl(onOverride) }
            EmergencyCallButton(onEmergencyCall)
        }
    }
}

/** The open blocking to-dos: check each one off (or its steps) to lift the block. */
@Composable
private fun BlockingContent(
    blocks: List<EnforcementState.ActiveBlock>,
    onToggleStep: (todoId: String, stepId: String) -> Unit,
    onComplete: (todoId: String) -> Unit,
) {
    val until = EnforcementNotifications.timeOf(blocks.maxOf { it.endMillis })
    Text(
        if (blocks.size == 1) "Finish this to unlock" else "Finish these to unlock",
        style = MaterialTheme.typography.headlineMedium,
        textAlign = TextAlign.Center,
    )
    Text("Blocking until $until", style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
    Column(Modifier.widthIn(max = 420.dp).fillMaxWidth()) {
        blocks.forEach { block ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onComplete(block.todo.id) },
            ) {
                Checkbox(checked = false, onCheckedChange = { onComplete(block.todo.id) })
                Text(block.todo.title, style = MaterialTheme.typography.titleLarge)
            }
            Column(Modifier.padding(start = HomeTheme.spacing.large)) {
                block.todo.steps.forEach { step ->
                    StepRow(step, checked = step.id in block.checkedStepIds, onToggle = { onToggleStep(block.todo.id, step.id) })
                }
            }
        }
    }
}

/**
 * The emergency override (HOME-75), deliberately slow: hold for [OVERRIDE_HOLD_MILLIS], then
 * type a reason, which is logged. Never blocked by the dismiss delay.
 */
@Composable
private fun OverrideControl(onOverride: (String) -> Unit) {
    var askingReason by rememberSaveable { mutableStateOf(false) }
    var reason by rememberSaveable { mutableStateOf("") }
    val buttonWidth = Modifier
        .fillMaxWidth()
        .widthIn(max = 360.dp)
    if (!askingReason) {
        HoldToOverride(onHeld = { askingReason = true }, modifier = buttonWidth)
        return
    }
    Column(buttonWidth, verticalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small)) {
        OutlinedTextField(
            value = reason,
            onValueChange = { reason = it.take(500) },
            label = { Text("Why are you overriding?") },
            placeholder = { Text("e.g. sick day, real emergency") },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small)) {
            TextButton(onClick = { askingReason = false; reason = "" }) { Text("Cancel") }
            Spacer(Modifier.weight(1f))
            Button(onClick = { onOverride(reason.trim()) }, enabled = reason.isNotBlank()) { Text("Override") }
        }
        Text(
            "Overrides are logged with your reason.",
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

/** A button that has to be held down; letting go early resets it. */
@Composable
private fun HoldToOverride(onHeld: () -> Unit, modifier: Modifier = Modifier) {
    val progress = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val held by rememberUpdatedState(onHeld)
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
        color = MaterialTheme.colorScheme.primaryContainer,
        modifier = modifier
            .semantics { contentDescription = "Override: hold for five seconds" }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        val filling = scope.launch {
                            progress.animateTo(1f, tween(OVERRIDE_HOLD_MILLIS, easing = LinearEasing))
                            held()
                        }
                        tryAwaitRelease()
                        filling.cancel()
                        scope.launch { progress.snapTo(0f) }
                    },
                )
            },
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(vertical = HomeTheme.spacing.medium),
        ) {
            CircularProgressIndicator(progress = { progress.value }, modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Spacer(Modifier.size(HomeTheme.spacing.small))
            Text(if (progress.value > 0f) "Keep holding..." else "Hold 5 s to override", style = MaterialTheme.typography.labelLarge)
        }
    }
}

private const val OVERRIDE_HOLD_MILLIS = 5_000

@Composable
private fun EmergencyCallButton(onEmergencyCall: () -> Unit) {
    TextButton(onClick = onEmergencyCall) {
        Icon(Icons.Outlined.Call, contentDescription = null)
        Spacer(Modifier.size(HomeTheme.spacing.small))
        Text("Emergency call")
    }
}

@Composable
private fun StepRow(step: TodoStep, checked: Boolean, onToggle: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle),
    ) {
        Checkbox(checked = checked, onCheckedChange = { onToggle() })
        Text(step.title, style = MaterialTheme.typography.bodyLarge)
    }
}

/** 95_000 -> "1:35", rounded up so it never shows 0:00 while still locked. */
internal fun formatCountdown(millis: Long): String {
    val seconds = (millis + 999) / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}

@Preview(widthDp = 400, heightDp = 800)
@Composable
private fun EnforcementScreenPreview() {
    val todo = TodoEntity(
        id = "t", title = "Take medication", type = TodoType.NEED, modifiedAt = 0,
        steps = listOf(TodoStep("a", "Morning pills"), TodoStep("b", "Glass of water")),
    )
    HomeTheme {
        EnforcementScreen(
            EnforcementState.State(alarms = listOf(EnforcementState.ActiveAlarm(todo, null, checkedStepIds = setOf("a")))),
            {}, {}, {}, { _, _ -> }, {}, {},
        )
    }
}

@Preview(widthDp = 400, heightDp = 800)
@Composable
private fun BlockingScreenPreview() {
    val routine = TodoEntity(
        id = "r", title = "Morning routine", type = TodoType.NEED, modifiedAt = 0,
        steps = listOf(TodoStep("a", "Make bed"), TodoStep("b", "Brush teeth")),
    )
    HomeTheme {
        EnforcementScreen(
            EnforcementState.State(blocks = listOf(EnforcementState.ActiveBlock(routine, null, endMillis = 0, checkedStepIds = setOf("a")))),
            {}, {}, {}, { _, _ -> }, {}, {},
        )
    }
}
