package com.nblaisdell.home.ui.screens.todo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.nblaisdell.home.data.repository.TimeBudgetRepository
import com.nblaisdell.home.data.repository.TodoDraft
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.TodoType
import com.nblaisdell.home.data.todo.formatMinutes
import com.nblaisdell.home.ui.theme.HomeTheme
import java.time.LocalDate

/** Quick picks for the estimate; anything else can be typed. */
private val ESTIMATES = listOf(15, 30, 45, 60, 90, 120)

/**
 * Add/edit form in a bottom sheet (HOME-20, HOME-21): name, type, optional due date and time,
 * how long it takes (for the time budget), and how hard the app should push for it.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TodoSheet(
    onDismiss: () -> Unit,
    onSave: (TodoDraft) -> Unit,
    initial: TodoDraft? = null,
    defaultType: TodoType = TodoType.NEED,
    today: LocalDate = LocalDate.now(),
    onDelete: (() -> Unit)? = null,
    onShowHistory: (() -> Unit)? = null,
) {
    val editing = initial != null
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var form by remember { mutableStateOf(initial ?: TodoDraft(title = "", type = defaultType)) }
    var estimateText by remember { mutableStateOf(form.estimateMinutes?.takeIf { it !in ESTIMATES }?.toString() ?: "") }
    val titleFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (!editing) titleFocus.requestFocus() }

    val canSave = form.title.isNotBlank()
    val save = {
        if (canSave) {
            onSave(form)
            onDismiss()
        }
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = HomeTheme.spacing.large)
                .padding(bottom = HomeTheme.spacing.large)
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(HomeTheme.spacing.medium),
        ) {
            Text(if (editing) "Edit to-do" else "Add to-do", style = MaterialTheme.typography.titleLarge)
            OutlinedTextField(
                value = form.title,
                onValueChange = { form = form.copy(title = it) },
                label = { Text("What") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                modifier = Modifier.fillMaxWidth().focusRequester(titleFocus),
            )

            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                TodoType.entries.forEachIndexed { index, type ->
                    SegmentedButton(
                        selected = form.type == type,
                        onClick = { form = form.copy(type = type) },
                        shape = SegmentedButtonDefaults.itemShape(index, TodoType.entries.size),
                    ) { Text(type.label) }
                }
            }

            ScheduleFields(form, today, onChange = { form = it })

            SectionLabel("How long")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small)) {
                ESTIMATES.forEach { minutes ->
                    FilterChip(
                        selected = form.estimateMinutes == minutes,
                        onClick = {
                            form = form.copy(estimateMinutes = if (form.estimateMinutes == minutes) null else minutes)
                            estimateText = ""
                        },
                        label = { Text(formatMinutes(minutes)) },
                    )
                }
                OutlinedTextField(
                    value = estimateText,
                    onValueChange = { text ->
                        estimateText = text.filter(Char::isDigit).take(4)
                        form = form.copy(estimateMinutes = estimateText.toIntOrNull()?.takeIf { it in 1..1440 })
                    },
                    label = { Text("Minutes") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(HomeTheme.spacing.extraLarge * 4),
                )
            }

            if (form.recurrence != null) {
                SectionLabel("Weekly target")
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MinutesStepper(
                        form.weeklyTargetMinutes ?: 0,
                        onChange = { form = form.copy(weeklyTargetMinutes = it.takeIf { m -> m > 0 }) },
                        max = TimeBudgetRepository.WEEK_MINUTES,
                    )
                    Spacer(Modifier.width(HomeTheme.spacing.small))
                    Text(
                        "a week, e.g. Exercise 5h. Progress shows on the Plan tab.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            SectionLabel("Steps")
            StepsEditor(form.steps, onChange = { form = form.copy(steps = it) })

            SectionLabel("Enforcement")
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                Enforcement.entries.forEachIndexed { index, level ->
                    SegmentedButton(
                        selected = form.enforcement == level,
                        onClick = { form = form.copy(enforcement = level) },
                        shape = SegmentedButtonDefaults.itemShape(index, Enforcement.entries.size),
                    ) { Text(level.label) }
                }
            }
            if (form.enforcement != Enforcement.NONE) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Active", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.width(HomeTheme.spacing.small))
                    TimeChip("From", form.enforceStart, { form = form.copy(enforceStart = it) })
                    Spacer(Modifier.width(HomeTheme.spacing.small))
                    TimeChip("Until", form.enforceEnd, { form = form.copy(enforceEnd = it) })
                }
                Text(
                    if (form.enforceStart == null || form.enforceEnd == null) "Set both times for a window, or leave both empty for all day."
                    else "Reminders, alarms and blocking arrive with the Alarms feature; this is saved for it.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            OutlinedTextField(
                value = form.notes.orEmpty(),
                onValueChange = { form = form.copy(notes = it) },
                label = { Text("Notes") },
                minLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (onDelete != null) {
                    TextButton(
                        onClick = {
                            onDelete()
                            onDismiss()
                        },
                        colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    ) { Text("Delete") }
                }
                if (onShowHistory != null && form.recurrence != null) {
                    TextButton(onClick = onShowHistory) { Text("History") }
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = onDismiss) { Text("Cancel") }
                Spacer(Modifier.width(HomeTheme.spacing.small))
                Button(onClick = save, enabled = canSave) { Text(if (editing) "Save" else "Add") }
            }
        }
    }
}

/**
 * When it's due: a one-off has an optional date; a recurring to-do's schedule sets its days
 * (HOME-72). Either can have a time of day.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleFields(form: TodoDraft, today: LocalDate, onChange: (TodoDraft) -> Unit) {
    SectionLabel("Repeats")
    RecurrencePicker(form.recurrence, today) { rule ->
        onChange(form.copy(recurrence = rule, dueDate = if (rule != null) null else form.dueDate))
    }
    SectionLabel("When")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small)) {
        if (form.recurrence == null) DateChip("Due date", form.dueDate, { onChange(form.copy(dueDate = it)) })
        TimeChip("Time", form.dueTime, { onChange(form.copy(dueTime = it)) })
    }
}

@Composable
internal fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
