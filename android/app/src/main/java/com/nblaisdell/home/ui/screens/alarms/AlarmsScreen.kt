package com.nblaisdell.home.ui.screens.alarms

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.NotificationsActive
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.repository.TodoDraft
import com.nblaisdell.home.data.repository.toDraft
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.TodoType
import com.nblaisdell.home.ui.components.EmptyState
import com.nblaisdell.home.ui.components.HomeScreenScaffold
import com.nblaisdell.home.ui.components.LoadingState
import com.nblaisdell.home.ui.screens.settings.pausedUntilText
import com.nblaisdell.home.ui.screens.todo.TodoSheet
import com.nblaisdell.home.ui.theme.HomeTheme
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

@Composable
fun AlarmsScreen(onBack: () -> Unit, viewModel: AlarmsViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    AlarmsContent(
        state = state,
        onBack = onBack,
        actions = AlarmsActions(
            onUpdate = viewModel::update,
            onRemoveAlarm = viewModel::removeAlarm,
            onDelete = viewModel::delete,
            onRestore = viewModel::restore,
        ),
    )
}

data class AlarmsActions(
    val onUpdate: (id: String, TodoDraft) -> Unit = { _, _ -> },
    /** Turns enforcement off, keeping the to-do; the callback gets the old draft for Undo. */
    val onRemoveAlarm: (id: String, (TodoDraft) -> Unit) -> Unit = { _, _ -> },
    val onDelete: (id: String) -> Unit = {},
    val onRestore: (id: String) -> Unit = {},
)

/**
 * Every alarm, blocking window and reminder, soonest first (HOME-30). Tap one to edit its to-do
 * in the usual sheet; the menu removes just the alarm, or deletes the to-do. Both can be undone.
 */
@Composable
fun AlarmsContent(state: AlarmsUiState, onBack: () -> Unit, actions: AlarmsActions) {
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val todosById = state.sections.flatMap { it.rows }.associate { it.todo.id to it.todo }

    fun offerUndo(message: String, undo: () -> Unit) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            if (snackbar.showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Long) == SnackbarResult.ActionPerformed) {
                undo()
            }
        }
    }

    fun removeAlarm(todo: TodoEntity) {
        actions.onRemoveAlarm(todo.id) { previous ->
            offerUndo("${todo.enforcement.label} removed from ${todo.title}") { actions.onUpdate(todo.id, previous) }
        }
    }

    fun delete(todo: TodoEntity) {
        actions.onDelete(todo.id)
        offerUndo("Deleted ${todo.title}") { actions.onRestore(todo.id) }
    }

    HomeScreenScaffold(
        title = "Alarms",
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) {
        when {
            state.loading -> LoadingState()
            state.sections.isEmpty() -> EmptyState(
                title = "No alarms",
                message = "Set a to-do's enforcement to Reminder, Alarm or Blocking and it shows up here.",
                icon = Icons.Outlined.Alarm,
            )
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = HomeTheme.spacing.small)) {
                state.pause?.let { pause ->
                    item(key = "pause") {
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = HomeTheme.spacing.medium, vertical = HomeTheme.spacing.small),
                        ) {
                            Text(
                                pausedUntilText(pause.endMillis, pause.includeReminders, ZoneId.systemDefault()) +
                                    ". Nothing below rings or blocks until then; resume it in Settings.",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(HomeTheme.spacing.medium),
                            )
                        }
                    }
                }
                state.sections.forEach { section ->
                    item(key = "header-${section.level}") {
                        Text(
                            section.title,
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(horizontal = HomeTheme.spacing.medium, vertical = HomeTheme.spacing.small),
                        )
                    }
                    items(section.rows, key = { it.todo.id }) { row ->
                        AlarmListItem(
                            row,
                            onOpen = { editingId = row.todo.id },
                            onRemoveAlarm = { removeAlarm(row.todo) },
                            onDelete = { delete(row.todo) },
                        )
                    }
                }
            }
        }
    }

    val editing = editingId?.let(todosById::get)
    if (editing != null) {
        TodoSheet(
            initial = editing.toDraft(),
            jiraIssueId = editing.jiraIssueId,
            onDismiss = { editingId = null },
            onSave = { actions.onUpdate(editing.id, it) },
            today = state.today,
            onDelete = { delete(editing) },
        )
    }
}

@Composable
private fun AlarmListItem(row: AlarmRow, onOpen: () -> Unit, onRemoveAlarm: () -> Unit, onDelete: () -> Unit) {
    var menuOpen by remember { mutableStateOf(false) }
    ListItem(
        modifier = Modifier.clickable(onClick = onOpen),
        leadingContent = {
            Icon(
                when (row.todo.enforcement) {
                    Enforcement.BLOCKING -> Icons.Outlined.Block
                    Enforcement.REMINDER -> Icons.Outlined.NotificationsActive
                    else -> Icons.Outlined.Alarm
                },
                contentDescription = row.todo.enforcement.label,
            )
        },
        headlineContent = { Text(row.todo.title) },
        supportingContent = { Text("${row.whenLabel}\n${row.details}") },
        trailingContent = {
            Box {
                IconButton(onClick = { menuOpen = true }) { Icon(Icons.Outlined.MoreVert, contentDescription = "More") }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Remove ${row.todo.enforcement.label.lowercase()}") },
                        onClick = { menuOpen = false; onRemoveAlarm() },
                    )
                    DropdownMenuItem(
                        text = { Text("Delete to-do") },
                        onClick = { menuOpen = false; onDelete() },
                    )
                }
            }
        },
    )
}

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun AlarmsPreview() {
    val wake = TodoEntity(
        id = "a", title = "Wake up", type = TodoType.NEED, enforcement = Enforcement.ALARM,
        dueTime = LocalTime.of(7, 0), modifiedAt = 0,
    )
    val routine = TodoEntity(
        id = "b", title = "Morning routine", type = TodoType.NEED, enforcement = Enforcement.BLOCKING,
        enforceStart = LocalTime.of(6, 0), enforceEnd = LocalTime.of(9, 0), modifiedAt = 0,
    )
    HomeTheme {
        AlarmsContent(
            AlarmsUiState(
                loading = false,
                sections = listOf(
                    AlarmSection(Enforcement.ALARM, "Alarms", listOf(AlarmRow(wake, 0, "Next: Tomorrow 7:00 AM", "Every day · Dismiss after 2 min"))),
                    AlarmSection(Enforcement.BLOCKING, "Blocking", listOf(AlarmRow(routine, null, "6:00 AM to 9:00 AM", "Weekdays"))),
                ),
                today = LocalDate.of(2026, 11, 29),
            ),
            onBack = {},
            actions = AlarmsActions(),
        )
    }
}
