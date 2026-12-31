package com.nblaisdell.home.ui.screens.jira

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nblaisdell.home.data.jira.JiraStatusCategory
import com.nblaisdell.home.data.jira.PickState
import com.nblaisdell.home.data.jira.PickerEpic
import com.nblaisdell.home.data.jira.PickerIssue
import com.nblaisdell.home.data.jira.PickerProject
import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.data.local.JiraProjectSummary
import com.nblaisdell.home.data.local.JiraStatusEntity
import com.nblaisdell.home.data.repository.TodoDraft
import com.nblaisdell.home.ui.components.EmptyState
import com.nblaisdell.home.ui.components.HomeScreenScaffold
import com.nblaisdell.home.ui.components.LoadingState
import com.nblaisdell.home.ui.screens.settings.jiraIssuesText
import com.nblaisdell.home.ui.screens.todo.TodoSheet
import com.nblaisdell.home.ui.theme.HomeTheme
import kotlinx.coroutines.launch

@Composable
fun JiraPickerScreen(onBack: () -> Unit, viewModel: JiraPickerViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    JiraPickerContent(
        state,
        JiraPickerActions(
            onBack = onBack,
            onSearch = viewModel::search,
            onPick = viewModel::pick,
            onStopAdding = viewModel::stopAdding,
            onAdd = viewModel::add,
            onReopen = viewModel::reopen,
            onShowAll = viewModel::showAll,
            onSetWorking = viewModel::setWorkingOnEpic,
        ),
    )
}

/** Everything the picker can ask the ViewModel to do. */
data class JiraPickerActions(
    val onBack: () -> Unit = {},
    val onSearch: (String) -> Unit = {},
    val onPick: (JiraIssueEntity) -> Unit = {},
    val onStopAdding: () -> Unit = {},
    /** Saves the to-do; the callback gets false if the issue already had one and nothing was added. */
    val onAdd: (JiraIssueEntity, TodoDraft, (Boolean) -> Unit) -> Unit = { _, _, _ -> },
    val onReopen: (JiraIssueEntity, () -> Unit) -> Unit = { _, _ -> },
    /** Leaves the single-epic view (HOME-93). */
    val onShowAll: () -> Unit = {},
    val onSetWorking: (epicId: String, Boolean) -> Unit = { _, _ -> },
)

/**
 * Picks a story, task or subtask to add as a to-do (HOME-92). Stays open after each one, with the
 * search and scroll position kept, so several can be added in a row.
 */
@Composable
fun JiraPickerContent(state: JiraPickerUiState, actions: JiraPickerActions) {
    var query by rememberSaveable { mutableStateOf("") }
    var openIds by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var reopening by remember { mutableStateOf<JiraIssueEntity?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun tell(message: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }

    fun search(text: String) {
        query = text
        actions.onSearch(text)
    }

    fun setWorking(epic: JiraIssueEntity, working: Boolean) {
        actions.onSetWorking(epic.id, working)
        tell(if (working) "Working on ${epic.title}" else "Stopped working on ${epic.title}. Its to-dos stay.")
    }

    HomeScreenScaffold(
        title = "Add from Jira",
        navigationIcon = {
            IconButton(onClick = actions.onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) {
        when {
            state.loading -> LoadingState()
            !state.hasActiveProjects -> EmptyState(
                title = "No active projects",
                message = "Turn on the projects you're working on in Settings, under Jira.",
                icon = Icons.Outlined.Checklist,
            )
            else -> Column(Modifier.fillMaxSize()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = ::search,
                    label = { Text("Search by key or title") },
                    singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    trailingIcon = if (query.isEmpty()) null else {
                        { IconButton(onClick = { search("") }) { Icon(Icons.Filled.Clear, contentDescription = "Clear search") } }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = HomeTheme.spacing.medium, vertical = HomeTheme.spacing.small),
                )
                if (state.onlyEpic) {
                    Row(Modifier.padding(horizontal = HomeTheme.spacing.medium), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Showing one epic",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = actions.onShowAll) { Text("Show all") }
                    }
                }
                if (state.projects.isEmpty() && query.isBlank()) {
                    EmptyState(title = "Nothing left to add", message = "This epic has no open issues.", icon = Icons.Outlined.Checklist)
                } else if (state.projects.isEmpty()) {
                    EmptyState(title = "No matches", message = "No open issue has that key or title.", icon = Icons.Outlined.SearchOff)
                } else {
                    LazyColumn(Modifier.fillMaxSize()) {
                        state.projects.forEach { project ->
                            pickerProject(
                                project,
                                state.status,
                                openIds = openIds,
                                onSetWorking = ::setWorking,
                                onToggle = { id -> openIds = if (id in openIds) openIds - id else openIds + id },
                                onClick = { row ->
                                    when (row.state) {
                                        PickState.AVAILABLE -> actions.onPick(row.issue)
                                        PickState.DONE_HERE -> reopening = row.issue
                                        PickState.ON_LIST -> Unit
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    state.adding?.let { (issue, draft) ->
        TodoSheet(
            onDismiss = actions.onStopAdding,
            onSave = { saved -> actions.onAdd(issue, saved) { added -> tell(addResultText(issue.key, added)) } },
            prefill = draft,
            jiraIssueId = issue.id,
            today = state.today,
        )
    }
    reopening?.let { issue ->
        AlertDialog(
            onDismissRequest = { reopening = null },
            title = { Text("Reopen ${issue.key}?") },
            text = { Text("You finished this to-do, but the issue is still open in Jira. Reopening puts it back on your list.") },
            confirmButton = {
                TextButton(onClick = {
                    actions.onReopen(issue) { tell("Reopened ${issue.key}") }
                    reopening = null
                }) { Text("Reopen") }
            },
            dismissButton = { TextButton(onClick = { reopening = null }) { Text("Cancel") } },
        )
    }
}

internal fun addResultText(key: String, added: Boolean) =
    if (added) "Added $key to your to-dos" else "$key already has a to-do, so this one wasn't saved"

private fun LazyListScope.pickerProject(
    project: PickerProject,
    status: JiraStatusEntity?,
    openIds: List<String>,
    onSetWorking: (JiraIssueEntity, Boolean) -> Unit,
    onToggle: (String) -> Unit,
    onClick: (PickerIssue) -> Unit,
) {
    stickyHeader(key = "project-${project.project.id}") { ProjectHeader(project.project.name) }
    if (project.epics.isEmpty()) {
        item(key = "none-${project.project.id}") {
            Text(
                jiraIssuesText(project.project, status),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(HomeTheme.spacing.medium),
            )
        }
    }
    project.epics.forEach { epic ->
        item(key = "epic-${project.project.id}-${epic.epic?.id}") { EpicHeader(epic, onSetWorking) }
        epic.issues.forEach { row ->
            val open = row.expanded || row.issue.id in openIds
            item(key = row.issue.id) {
                IssueRow(row, open, onToggle = { onToggle(row.issue.id) }, onClick = { onClick(row) })
                HorizontalDivider()
            }
            if (open) {
                row.subtasks.forEach { subtask ->
                    item(key = subtask.issue.id) {
                        IssueRow(
                            subtask,
                            open = false,
                            onToggle = {},
                            onClick = { onClick(subtask) },
                            modifier = Modifier.padding(start = HomeTheme.spacing.extraLarge),
                        )
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun ProjectHeader(name: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Text(
            name,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(horizontal = HomeTheme.spacing.medium, vertical = HomeTheme.spacing.small),
        )
    }
}

@Composable
private fun EpicHeader(epic: PickerEpic, onSetWorking: (JiraIssueEntity, Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = HomeTheme.spacing.medium)
            .padding(top = HomeTheme.spacing.medium, bottom = HomeTheme.spacing.extraSmall),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            epic.epic?.title ?: "No epic",
            style = MaterialTheme.typography.labelLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        val issue = epic.epic ?: return@Row
        if (epic.working) {
            Text("Working on", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
            TextButton(
                onClick = { onSetWorking(issue, false) },
                modifier = Modifier.semantics { contentDescription = "Stop working on ${issue.title}" },
            ) { Text("Stop") }
        } else if (epic.canStart) {
            TextButton(
                onClick = { onSetWorking(issue, true) },
                modifier = Modifier.semantics { contentDescription = "Work on ${issue.title}" },
            ) { Text("Work on this epic") }
        }
    }
}

@Composable
private fun IssueRow(
    row: PickerIssue,
    open: Boolean,
    onToggle: () -> Unit,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val muted = row.closed || row.state != PickState.AVAILABLE
    val clickable = !row.closed && row.state != PickState.ON_LIST
    ListItem(
        modifier = modifier.clickable(
            enabled = clickable,
            onClickLabel = if (row.state == PickState.DONE_HERE) "Reopen ${row.issue.key}" else "Add ${row.issue.key}",
            onClick = onClick,
        ),
        headlineContent = {
            Text(
                row.issue.title,
                color = if (muted) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
        },
        supportingContent = { Text(pickerDetails(row)) },
        // Always-open rows (a search match, or a closed story) have nothing to toggle.
        trailingContent = if (row.subtasks.isEmpty() || row.expanded) null else {
            {
                IconButton(onClick = onToggle) {
                    Icon(
                        if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                        contentDescription = "${if (open) "Hide" else "Show"} subtasks of ${row.issue.key}",
                    )
                }
            }
        },
    )
}

/** "HOME-92 · In Progress · 3 subtasks · On your list". */
internal fun pickerDetails(row: PickerIssue): String = listOfNotNull(
    row.issue.key,
    row.issue.status,
    row.subtasks.size.takeIf { it > 0 }?.let { "$it ${if (it == 1) "subtask" else "subtasks"}" },
    when {
        // The issue is closed, so whatever its to-do says no longer matters here.
        row.closed -> null
        row.state == PickState.ON_LIST -> "On your list"
        row.state == PickState.DONE_HERE -> "Done here, still open in Jira"
        else -> null
    },
).joinToString(" · ")

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun JiraPickerPreview() {
    fun issue(id: String, title: String, level: Int = 0) = JiraIssueEntity(
        id = id, projectId = "1", key = "HOME-$id", title = title, type = "Story", hierarchyLevel = level,
        status = "To Do", statusCategory = JiraStatusCategory.TODO, url = "",
    )
    HomeTheme {
        JiraPickerContent(
            JiraPickerUiState(
                loading = false,
                hasActiveProjects = true,
                projects = listOf(
                    PickerProject(
                        JiraProjectSummary("1", "HOME", "Home", active = true),
                        listOf(
                            PickerEpic(
                                issue("89", "E11 Jira Work Items", level = 1),
                                working = true,
                                issues = listOf(
                                    PickerIssue(issue("92", "Add Jira stories to the to-do list"), PickState.ON_LIST),
                                    PickerIssue(
                                        issue("93", "Suggest the next story in an epic"),
                                        subtasks = listOf(PickerIssue(issue("94", "Card on the list"))),
                                    ),
                                ),
                            ),
                            PickerEpic(null, working = false, listOf(PickerIssue(issue("12", "Fix the wall mount"), PickState.DONE_HERE))),
                        ),
                    ),
                ),
            ),
            JiraPickerActions(),
        )
    }
}
