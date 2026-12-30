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
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import com.nblaisdell.home.alarm.DEFAULT_DISMISS_DELAY_SECONDS
import com.nblaisdell.home.alarm.EnforcementReadiness
import com.nblaisdell.home.data.repository.TODO_TITLE_MAX
import com.nblaisdell.home.data.repository.TimeBudgetRepository
import com.nblaisdell.home.data.repository.TodoDraft
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.TodoType
import com.nblaisdell.home.data.todo.formatMinutes
import com.nblaisdell.home.ui.components.EnforcementPermissions
import com.nblaisdell.home.ui.components.rememberEnforcementReadiness
import com.nblaisdell.home.ui.screens.jira.JiraIssueLink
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
    /** Adding only: the due date to start with (the day picked on the calendar, HOME-6). */
    initialDueDate: LocalDate? = null,
    /** Adding only: starting values, e.g. from a Jira issue (HOME-92). */
    prefill: TodoDraft? = null,
    /** The Jira issue it's made from. Shows its key, and hides Repeats: closing the issue completes the to-do. */
    jiraIssueId: String? = null,
) {
    val editing = initial != null
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var form by remember { mutableStateOf(initial ?: prefill ?: TodoDraft(title = "", type = defaultType, dueDate = initialDueDate)) }
    var estimateText by remember { mutableStateOf(form.estimateMinutes?.takeIf { it !in ESTIMATES }?.toString() ?: "") }
    val titleFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (!editing && prefill == null) titleFocus.requestFocus() }

    val enforcementProblem = enforcementProblem(form)
    val canSave = form.title.isNotBlank() && enforcementProblem == null
    val readiness = rememberEnforcementReadiness()
    // After saving an alarm or blocking to-do, ask for whatever this device hasn't granted (HOME-25).
    var askPermissions by remember { mutableStateOf(false) }
    val save = {
        if (canSave) {
            onSave(form)
            val needsTakeover = form.enforcement == Enforcement.ALARM || form.enforcement == Enforcement.BLOCKING
            if (needsTakeover && readiness != null && !readiness.essentialGranted) askPermissions = true else onDismiss()
        }
    }
    if (askPermissions && readiness != null) {
        AlarmPermissionsDialog(readiness, onDone = onDismiss)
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (editing) "Edit to-do" else "Add to-do",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.weight(1f),
                )
                if (jiraIssueId != null) JiraIssueLink(jiraIssueId)
            }
            OutlinedTextField(
                value = form.title,
                onValueChange = { form = form.copy(title = it.take(TODO_TITLE_MAX)) },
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

            ScheduleFields(form, today, canRepeat = jiraIssueId == null, onChange = { form = it })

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
            EnforcementFields(form, onChange = { form = it })
            if (enforcementProblem != null) {
                Text(enforcementProblem, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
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
 * What each enforcement level does, and its settings (HOME-4): an alarm's dismiss delay
 * (HOME-28), a blocking to-do's window (HOME-24).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EnforcementFields(form: TodoDraft, onChange: (TodoDraft) -> Unit) {
    val hint = when (form.enforcement) {
        Enforcement.NONE -> return
        Enforcement.REMINDER -> "Sends a notification at the due time."
        Enforcement.ALARM -> "Rings at the due time and covers the screen until you dismiss it. Silence works at once."
        Enforcement.BLOCKING -> "Covers the screen with this to-do between these times until it's done."
    }
    Text(hint, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    when (form.enforcement) {
        Enforcement.ALARM -> {
            Text("Dismiss unlocks after", style = MaterialTheme.typography.bodyMedium)
            val selected = form.dismissDelaySeconds ?: DEFAULT_DISMISS_DELAY_SECONDS
            FlowRow(horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small)) {
                DISMISS_DELAYS.forEach { (seconds, label) ->
                    FilterChip(
                        selected = selected == seconds,
                        onClick = { onChange(form.copy(dismissDelaySeconds = seconds)) },
                        label = { Text(label) },
                    )
                }
            }
        }
        Enforcement.BLOCKING -> Row(verticalAlignment = Alignment.CenterVertically) {
            TimeChip("From", form.enforceStart, { onChange(form.copy(enforceStart = it)) })
            Spacer(Modifier.width(HomeTheme.spacing.small))
            TimeChip("Until", form.enforceEnd, { onChange(form.copy(enforceEnd = it)) })
        }
        else -> Unit
    }
}

private val DISMISS_DELAYS = listOf(0 to "Now", 30 to "30 s", 120 to "2 min", 300 to "5 min")

/** Why [draft]'s enforcement level can't be saved as it is, or null if it can. */
internal fun enforcementProblem(draft: TodoDraft): String? = when (draft.enforcement) {
    Enforcement.NONE -> null
    Enforcement.REMINDER, Enforcement.ALARM -> when {
        draft.dueTime == null -> "Set a time for the ${draft.enforcement.name.lowercase()}."
        draft.recurrence == null && draft.dueDate == null -> "Set a due date, or make it repeat."
        else -> null
    }
    Enforcement.BLOCKING ->
        if (draft.enforceStart == null || draft.enforceEnd == null) "Set when blocking starts and ends." else null
}

/** Shown after saving an alarm or blocking to-do on a device that hasn't granted what it needs. */
@Composable
private fun AlarmPermissionsDialog(initial: EnforcementReadiness, onDone: () -> Unit) {
    val context = LocalContext.current
    val resumed = rememberEnforcementReadiness() ?: initial
    var readiness by remember(resumed) { mutableStateOf(resumed) }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text("Let alarms take over") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small)) {
                Text(
                    "So it can't be missed, this device needs a few permissions. You can grant them later in Settings.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                EnforcementPermissions(readiness, onChanged = { readiness = EnforcementReadiness.of(context) })
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text(if (readiness.essentialGranted) "Done" else "Not now") } },
    )
}

/**
 * When it's due: a one-off has an optional date; a recurring to-do's schedule sets its days
 * (HOME-72). Either can have a time of day.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ScheduleFields(form: TodoDraft, today: LocalDate, canRepeat: Boolean, onChange: (TodoDraft) -> Unit) {
    if (canRepeat) {
        SectionLabel("Repeats")
        RecurrencePicker(form.recurrence, today) { rule ->
            onChange(form.copy(recurrence = rule, dueDate = if (rule != null) null else form.dueDate))
        }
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
