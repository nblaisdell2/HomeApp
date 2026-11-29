package com.nblaisdell.home.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nblaisdell.home.data.local.EnforcementPauseEntity
import com.nblaisdell.home.data.repository.PauseRepository
import com.nblaisdell.home.ui.screens.todo.DateChip
import com.nblaisdell.home.ui.screens.todo.TimeChip
import com.nblaisdell.home.ui.theme.HomeTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDateTime
import java.time.ZoneId
import javax.inject.Inject

/** The pause that's on now (if any) and the scheduled ones, for the Alarms card (HOME-88). */
data class PauseState(
    val active: EnforcementPauseEntity? = null,
    val upcoming: List<EnforcementPauseEntity> = emptyList(),
)

@HiltViewModel
class PauseViewModel @Inject constructor(private val repository: PauseRepository) : ViewModel() {
    /** Re-checks every 30 s, so a pause that starts or ends while the screen is open shows it. */
    private val ticks = flow {
        while (true) {
            emit(Unit)
            delay(30_000)
        }
    }

    val state: StateFlow<PauseState> = combine(repository.pauses, ticks) { pauses, _ ->
        val now = System.currentTimeMillis()
        PauseState(
            active = pauses.filter { it.startsAt <= now && now < it.endsAt }.maxByOrNull { it.endsAt },
            upcoming = pauses.filter { it.startsAt > now }.sortedBy { it.startsAt },
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PauseState())

    fun start(form: PauseForm, zone: ZoneId) {
        val end = form.endAt() ?: return
        viewModelScope.launch {
            repository.start(
                startsAt = form.startAt()?.atZone(zone)?.toInstant()?.toEpochMilli(),
                endsAt = end.atZone(zone).toInstant().toEpochMilli(),
                includeReminders = form.includeReminders,
                reason = form.reason,
            )
        }
    }

    fun resume(id: String) {
        viewModelScope.launch { repository.resume(id) }
    }

    fun cancel(id: String) {
        viewModelScope.launch { repository.cancel(id) }
    }
}

/**
 * Sick-day / vacation mode in the Alarms card (HOME-88): what's paused now, what's scheduled, and
 * the button to pause.
 */
@Composable
fun PauseSection(viewModel: PauseViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var sheetOpen by rememberSaveable { mutableStateOf(false) }
    val zone = ZoneId.systemDefault()

    state.active?.let { pause ->
        Text(pausedUntilText(pause.endsAt, pause.includeReminders, zone), style = MaterialTheme.typography.titleSmall)
        Text("“${pause.reason}”", style = MaterialTheme.typography.bodySmall)
        Button(onClick = { viewModel.resume(pause.id) }) { Text("Resume now") }
    }
    state.upcoming.forEach { pause ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    "Pause scheduled: ${formatWhen(pause.startsAt, zone)} to ${formatWhen(pause.endsAt, zone)}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text("“${pause.reason}”", style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = { viewModel.cancel(pause.id) }) { Text("Cancel") }
        }
    }
    OutlinedButton(onClick = { sheetOpen = true }) { Text("Pause enforcement") }
    if (sheetOpen) {
        PauseSheet(
            onDismiss = { sheetOpen = false },
            onSave = { viewModel.start(it, zone) },
        )
    }
}

/** Sets up a pause: when it starts (now or later), when it ends, reminders or not, and why. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun PauseSheet(onDismiss: () -> Unit, onSave: (PauseForm) -> Unit) {
    val now = remember { LocalDateTime.now() }
    var form by remember { mutableStateOf(PauseForm().endingMorningAfter(1, now)) }
    val problem = pauseProblem(form, LocalDateTime.now())
    val spacing = HomeTheme.spacing

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = spacing.large)
                .padding(bottom = spacing.large)
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(spacing.medium),
        ) {
            Text("Pause enforcement", style = MaterialTheme.typography.titleLarge)
            Text(
                "Alarms and blocking stay off on both devices until the pause ends. Good for a sick day or a vacation.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Text("Starts", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(spacing.small)) {
                FilterChip(selected = form.startNow, onClick = { form = form.copy(startNow = true) }, label = { Text("Now") })
                FilterChip(
                    selected = !form.startNow,
                    onClick = {
                        form = form.copy(
                            startNow = false,
                            startDate = form.startDate ?: now.toLocalDate().plusDays(1),
                            startTime = form.startTime ?: java.time.LocalTime.of(18, 0),
                        )
                    },
                    label = { Text("Later") },
                )
            }
            if (!form.startNow) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(spacing.small)) {
                    DateChip("Date", form.startDate, { form = form.copy(startDate = it) }, clearable = false)
                    TimeChip("Time", form.startTime, { form = form.copy(startTime = it) }, clearable = false)
                }
            }

            Text("Ends", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(spacing.small)) {
                listOf(1L to "Next morning", 3L to "In 3 days", 7L to "In a week").forEach { (days, label) ->
                    FilterChip(
                        selected = form == form.endingMorningAfter(days, now),
                        onClick = { form = form.endingMorningAfter(days, now) },
                        label = { Text(label) },
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(spacing.small)) {
                DateChip("Date", form.endDate, { form = form.copy(endDate = it) }, clearable = false)
                TimeChip("Time", form.endTime, { form = form.copy(endTime = it) }, clearable = false)
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = form.includeReminders, onCheckedChange = { form = form.copy(includeReminders = it) })
                Column {
                    Text("Pause reminders too", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Off: reminders still notify; only alarms and blocking pause.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            OutlinedTextField(
                value = form.reason,
                onValueChange = { form = form.copy(reason = it.take(500)) },
                label = { Text("Why?") },
                placeholder = { Text("e.g. sick day, vacation") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth(),
            )
            if (problem != null && form.reason.isNotBlank()) {
                Text(problem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Spacer(Modifier.width(spacing.small))
                Button(
                    onClick = {
                        onSave(form)
                        onDismiss()
                    },
                    enabled = problem == null,
                ) { Text(if (form.startNow) "Pause now" else "Schedule pause") }
            }
        }
    }
}
