package com.nblaisdell.home.ui.screens.hours

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nblaisdell.home.data.local.TimeBudgetEntity
import com.nblaisdell.home.data.repository.TimeBudgetRepository
import com.nblaisdell.home.data.todo.BudgetScope
import com.nblaisdell.home.data.todo.TodoType
import com.nblaisdell.home.data.todo.formatMinutes
import com.nblaisdell.home.data.todo.DEFAULT_DAY_END
import com.nblaisdell.home.data.todo.DEFAULT_DAY_START
import com.nblaisdell.home.data.todo.DayWindow
import com.nblaisdell.home.data.todo.PlanReminderSetting
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Switch
import com.nblaisdell.home.data.todo.dayWindow
import com.nblaisdell.home.data.todo.formatClock
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.nblaisdell.home.ui.components.HomeScreenScaffold
import com.nblaisdell.home.ui.screens.todo.MinutesStepper
import com.nblaisdell.home.ui.theme.HomeTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import javax.inject.Inject

@HiltViewModel
class AvailableHoursViewModel @Inject constructor(private val repository: TimeBudgetRepository) : ViewModel() {
    val budgets: StateFlow<List<TimeBudgetEntity>> =
        repository.budgets.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    fun setWeekday(day: DayOfWeek, minutes: Int) {
        viewModelScope.launch { repository.setWeekday(day, minutes) }
    }

    /** Weekly target for a type; 0 removes it. */
    fun setTypeTarget(type: TodoType, minutes: Int) {
        viewModelScope.launch { repository.setTypeTarget(type, minutes.takeIf { it > 0 }) }
    }

    /** Where the week grid shows [day] (HOME-5); null goes back to the default window. */
    fun setDayWindow(day: DayOfWeek, window: DayWindow?) {
        viewModelScope.launch { repository.setDayWindow(day, window?.let { it.start..it.end }) }
    }

    val planReminder: StateFlow<PlanReminderSetting> =
        repository.planReminder.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), PlanReminderSetting())

    /** The weekly planning reminder (HOME-36): on or off, and its day and time. */
    fun setPlanReminder(setting: PlanReminderSetting) {
        viewModelScope.launch { repository.setPlanReminder(setting) }
    }
}

/**
 * Hours available on each weekday (HOME-78): the time the plan fills up, like income in
 * Evercent. Synced, so the phone and the wall tablet plan against the same hours. Single days
 * can be overridden from the plan's day view. Also the weekly target for each to-do type.
 */
@Composable
fun AvailableHoursScreen(onBack: () -> Unit, viewModel: AvailableHoursViewModel = hiltViewModel()) {
    val budgets by viewModel.budgets.collectAsStateWithLifecycle()
    val planReminder by viewModel.planReminder.collectAsStateWithLifecycle()
    AvailableHoursContent(
        budgets,
        onBack,
        onSetWeekday = viewModel::setWeekday,
        onSetTypeTarget = viewModel::setTypeTarget,
        onSetDayWindow = viewModel::setDayWindow,
        planReminder = planReminder,
        onSetPlanReminder = viewModel::setPlanReminder,
    )
}

@Composable
internal fun AvailableHoursContent(
    budgets: List<TimeBudgetEntity>,
    onBack: () -> Unit,
    onSetWeekday: (DayOfWeek, Int) -> Unit,
    onSetTypeTarget: (TodoType, Int) -> Unit = { _, _ -> },
    onSetDayWindow: (DayOfWeek, DayWindow?) -> Unit = { _, _ -> },
    planReminder: PlanReminderSetting = PlanReminderSetting(),
    onSetPlanReminder: (PlanReminderSetting) -> Unit = {},
) {
    var editingReminder by remember { mutableStateOf(false) }
    fun weekday(day: DayOfWeek) = budgets.firstOrNull { it.scope == BudgetScope.WEEKDAY && it.key == day.value.toString() }?.minutes
    fun typeTarget(type: TodoType) = budgets.firstOrNull { it.scope == BudgetScope.TYPE && it.key == type.name.lowercase() }?.minutes
    val total = DayOfWeek.entries.sumOf { weekday(it) ?: 0 }
    var editingWindow by remember { mutableStateOf<DayOfWeek?>(null) }

    HomeScreenScaffold(
        title = "Available hours",
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        },
    ) {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = HomeTheme.spacing.small),
            verticalArrangement = Arrangement.spacedBy(HomeTheme.spacing.extraSmall),
        ) {
            item {
                ListItem(
                    headlineContent = { Text("Free time each day") },
                    supportingContent = {
                        Text("Hours left for to-dos after work and sleep. ${formatMinutes(total)} a week in total.")
                    },
                )
            }
            items(DayOfWeek.entries) { day ->
                ListItem(
                    headlineContent = { Text(day.name.lowercase().replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.titleMedium) },
                    // Whole hours here; a single day can be fine-tuned in half hours from the plan.
                    trailingContent = { MinutesStepper(weekday(day) ?: 0, onChange = { onSetWeekday(day, it) }, step = 60) },
                )
            }
            item {
                HorizontalDivider(Modifier.padding(vertical = HomeTheme.spacing.small))
                ListItem(
                    headlineContent = { Text("Weekly targets") },
                    supportingContent = {
                        Text("How much time each kind of to-do should get in a week. Leave at None for no target.")
                    },
                )
            }
            items(TodoType.entries) { type ->
                ListItem(
                    headlineContent = { Text(type.label, style = MaterialTheme.typography.titleMedium) },
                    trailingContent = {
                        MinutesStepper(
                            typeTarget(type) ?: 0,
                            onChange = { onSetTypeTarget(type, it) },
                            max = TimeBudgetRepository.WEEK_MINUTES,
                            step = 60,
                        )
                    },
                )
            }
            item {
                HorizontalDivider(Modifier.padding(vertical = HomeTheme.spacing.small))
                ListItem(
                    headlineContent = { Text("Week grid hours") },
                    supportingContent = {
                        Text("The part of each day the Week tab shows. You can still scroll outside it.")
                    },
                )
            }
            items(DayOfWeek.entries) { day ->
                val window = dayWindow(day, budgets)
                ListItem(
                    headlineContent = { Text(day.name.lowercase().replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.titleMedium) },
                    trailingContent = {
                        Text("${formatClock(window.start)} – ${formatClock(window.end)}", style = MaterialTheme.typography.bodyLarge)
                    },
                    modifier = Modifier.clickable(onClickLabel = "Change") { editingWindow = day },
                )
            }
            item {
                HorizontalDivider(Modifier.padding(vertical = HomeTheme.spacing.small))
                ListItem(
                    headlineContent = { Text("Weekly planning reminder") },
                    supportingContent = {
                        Text(
                            if (planReminder.enabled) {
                                "${dayName(planReminder.day)}s at ${formatClock(planReminder.minuteOfDay)}, on both devices, unless the week is already planned."
                            } else {
                                "Off"
                            },
                        )
                    },
                    trailingContent = {
                        Switch(
                            checked = planReminder.enabled,
                            onCheckedChange = { onSetPlanReminder(planReminder.copy(enabled = it)) },
                        )
                    },
                    modifier = Modifier.clickable(onClickLabel = "Change the day and time") { editingReminder = true },
                )
            }
        }
    }

    if (editingReminder) {
        PlanReminderDialog(
            initial = planReminder,
            onSave = { onSetPlanReminder(it.copy(enabled = true)) },
            onDismiss = { editingReminder = false },
        )
    }

    editingWindow?.let { day ->
        DayWindowDialog(
            day = day,
            initial = dayWindow(day, budgets),
            onSave = { onSetDayWindow(day, it) },
            onReset = { onSetDayWindow(day, null) },
            onDismiss = { editingWindow = null },
        )
    }
}

/** Start and end of one weekday on the week grid, in half-hour steps. */
@Composable
private fun DayWindowDialog(
    day: DayOfWeek,
    initial: DayWindow,
    onSave: (DayWindow) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    var start by remember { mutableIntStateOf(initial.start) }
    var end by remember { mutableIntStateOf(initial.end) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(day.name.lowercase().replaceFirstChar(Char::uppercase)) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                ClockStepper("From", start, onChange = { start = it }, min = 0, max = end - 60)
                ClockStepper("Until", end, onChange = { end = it }, min = start + 60, max = 1440)
                TextButton(onClick = {
                    onReset()
                    onDismiss()
                }) { Text("Use ${formatClock(DEFAULT_DAY_START)} – ${formatClock(DEFAULT_DAY_END)}") }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(DayWindow(start, end))
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun dayName(day: DayOfWeek) = day.name.lowercase().replaceFirstChar(Char::uppercase)

/** The planning reminder's day and time, in half-hour steps. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlanReminderDialog(initial: PlanReminderSetting, onSave: (PlanReminderSetting) -> Unit, onDismiss: () -> Unit) {
    var day by remember { mutableStateOf(initial.day) }
    var minute by remember { mutableIntStateOf(initial.minuteOfDay) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Planning reminder") },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small)) {
                    DayOfWeek.entries.forEach { d ->
                        FilterChip(selected = d == day, onClick = { day = d }, label = { Text(dayName(d).take(3)) })
                    }
                }
                ClockStepper("At", minute, onChange = { minute = it }, min = 0, max = 1410)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(PlanReminderSetting.of(day, minute))
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun ClockStepper(label: String, minute: Int, onChange: (Int) -> Unit, min: Int, max: Int) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.width(56.dp))
        IconButton(onClick = { onChange((minute - 30).coerceAtLeast(min)) }, enabled = minute - 30 >= min) {
            Icon(Icons.Filled.Remove, contentDescription = "Earlier")
        }
        Text(
            if (minute == 1440) "midnight" else formatClock(minute),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(112.dp),
        )
        IconButton(onClick = { onChange((minute + 30).coerceAtMost(max)) }, enabled = minute + 30 <= max) {
            Icon(Icons.Filled.Add, contentDescription = "Later")
        }
    }
}
