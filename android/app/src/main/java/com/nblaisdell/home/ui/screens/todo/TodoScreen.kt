package com.nblaisdell.home.ui.screens.todo

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import com.nblaisdell.home.data.repository.TodoDraft
import com.nblaisdell.home.data.repository.toDraft
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nblaisdell.home.data.todo.TodoInstance
import com.nblaisdell.home.data.sync.SyncStatus
import com.nblaisdell.home.ui.components.EmptyState
import com.nblaisdell.home.ui.components.HomeScreenScaffold
import com.nblaisdell.home.ui.components.LoadingState
import com.nblaisdell.home.ui.components.SyncStatusIndicator
import com.nblaisdell.home.ui.theme.HomeTheme

@Composable
fun TodoScreen(viewModel: TodoViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    TodoContent(
        state,
        TodoActions(
            onAdd = viewModel::add,
            onUpdate = viewModel::update,
        ),
    )
}

/** Everything the To-Do screen can ask the ViewModel to do. */
data class TodoActions(
    val onAdd: (TodoDraft) -> Unit = {},
    val onUpdate: (id: String, TodoDraft) -> Unit = { _, _ -> },
)

@Composable
fun TodoContent(state: TodoUiState, actions: TodoActions) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val todosById = state.sections.flatMap { it.items }.associate { it.todo.id to it.todo }

    HomeScreenScaffold(
        title = "To-Do",
        actions = { SyncStatusIndicator(state.syncStatus) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("Add to-do") },
            )
        },
    ) {
        when {
            state.loading -> LoadingState()
            state.isEmpty -> EmptyState(
                title = "Nothing to do",
                message = "To-dos added here show up on your other device too.",
                icon = Icons.Outlined.Checklist,
                actionLabel = "Add to-do",
                onAction = { adding = true },
            )
            else -> TodoList(state, onOpen = { editingId = it.todo.id })
        }
    }

    if (adding) TodoSheet(onDismiss = { adding = false }, onSave = actions.onAdd)
    val editing = editingId?.let(todosById::get)
    if (editing != null) {
        TodoSheet(
            initial = editing.toDraft(),
            onDismiss = { editingId = null },
            onSave = { actions.onUpdate(editing.id, it) },
        )
    }
}

@Composable
private fun TodoList(state: TodoUiState, onOpen: (TodoInstance) -> Unit) {
    LazyColumn(Modifier.fillMaxSize()) {
        state.sections.forEach { section ->
            stickyHeader(key = "header-${section.key}") { SectionHeader(section) }
            items(section.items, key = { "${section.key}-${it.id}" }) { instance ->
                TodoRow(instance, state, onClick = { onOpen(instance) }, Modifier.animateItem())
                HorizontalDivider()
            }
        }
        item { Spacer(Modifier.height(FAB_CLEARANCE)) }
    }
}

@Composable
private fun TodoRow(instance: TodoInstance, state: TodoUiState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val overdue = instance.isOverdue(state.today)
    ListItem(
        modifier = modifier.clickable(onClickLabel = "Edit ${instance.todo.title}", onClick = onClick),
        headlineContent = { Text(instance.todo.title) },
        supportingContent = rowDetails(instance, state.today)?.let { details ->
            {
                Text(
                    details,
                    color = if (overdue) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
    )
}

/** Sticky section header with the section's count. */
@Composable
private fun SectionHeader(section: TodoSection) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.padding(horizontal = HomeTheme.spacing.medium, vertical = HomeTheme.spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                section.title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f),
            )
            Text(
                "${section.items.size}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Room below the last row so the FAB never covers it. */
private val FAB_CLEARANCE = 88.dp

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun TodoPreview() {
    HomeTheme {
        TodoContent(TodoUiState(loading = false, syncStatus = SyncStatus.Live), TodoActions())
    }
}
