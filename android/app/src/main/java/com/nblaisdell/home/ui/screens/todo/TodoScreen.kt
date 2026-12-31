package com.nblaisdell.home.ui.screens.todo

import androidx.compose.material.icons.outlined.Alarm
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.IconButton
import com.nblaisdell.home.data.todo.toggleStep
import androidx.compose.material.icons.outlined.SkipNext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.ui.graphics.vector.ImageVector
import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.data.local.TodoEntity
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Checkbox
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.repository.PlaceResult
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.todo.OccurrenceStatus
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
import com.nblaisdell.home.ui.screens.jira.JiraKeyButton
import com.nblaisdell.home.ui.screens.jira.addResultText
import com.nblaisdell.home.ui.theme.HomeTheme

@Composable
fun TodoScreen(
    onOpenHours: () -> Unit = {},
    onOpenAlarms: () -> Unit = {},
    /** Opens the Jira picker, on one epic when given its id. */
    onAddFromJira: (epicId: String?) -> Unit = {},
    onOpenReview: (java.time.LocalDate) -> Unit = {},
    viewModel: TodoViewModel = hiltViewModel(),
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    TodoContent(
        state,
        TodoActions(
            onAdd = viewModel::add,
            onUpdate = viewModel::update,
            onDelete = viewModel::delete,
            onRestore = viewModel::restore,
            onSetStatus = viewModel::setStatus,
            onRestoreOccurrence = viewModel::restoreOccurrence,
            historyFor = viewModel::history,
            onToggleStep = viewModel::toggleStep,
            onSelectTab = viewModel::selectTab,
            onOpenAlarms = onOpenAlarms,
            onAddFromJira = onAddFromJira,
            next = NextStoryActions(
                onStartAdding = viewModel::startAddingNext,
                onStopAdding = viewModel::stopAddingNext,
                onAdd = viewModel::addNext,
                onSnooze = viewModel::snoozeEpic,
                onSetWorking = viewModel::setWorkingOnEpic,
            ),
            plan = PlanActions(
                onSelectDay = viewModel::selectPlanDay,
                onPlanOn = viewModel::planOn,
                onSetDayMinutes = viewModel::setDayMinutes,
                onOpenHours = onOpenHours,
            ),
            week = WeekActions(
                onSelectWeek = viewModel::selectWeek,
                onPlace = viewModel::placeBlock,
                onUpdate = viewModel::updateBlock,
                onOpenHours = onOpenHours,
                onOpenReview = onOpenReview,
            ),
            onRemoveBlock = viewModel::removeBlock,
            onRestoreBlock = viewModel::restoreBlock,
            onCopyLastWeek = viewModel::copyLastWeek,
            onApplyTemplate = viewModel::applyTemplate,
            onSaveTemplate = viewModel::saveTemplate,
            onUndoPlace = viewModel::undoPlace,
        ),
    )
}

/** Everything the To-Do screen can ask the ViewModel to do. */
data class TodoActions(
    val onAdd: (TodoDraft) -> Unit = {},
    val onUpdate: (id: String, TodoDraft) -> Unit = { _, _ -> },
    val onDelete: (id: String) -> Unit = {},
    val onRestore: (id: String) -> Unit = {},
    /** Changes an occurrence's status; the callback gets the row it replaced, for Undo. */
    val onSetStatus: (TodoInstance, OccurrenceStatus, (TodoOccurrenceEntity?) -> Unit) -> Unit = { _, _, _ -> },
    val onRestoreOccurrence: (TodoInstance, TodoOccurrenceEntity?) -> Unit = { _, _ -> },
    /** Done and skipped occurrences of one to-do, newest first (HOME-72). */
    val historyFor: (todoId: String) -> Flow<List<TodoOccurrenceEntity>> = { emptyFlow() },
    val onToggleStep: (TodoInstance, stepId: String, (TodoOccurrenceEntity?) -> Unit) -> Unit = { _, _, _ -> },
    val onSelectTab: (TodoTab) -> Unit = {},
    /** Opens the Alarms screen (HOME-30). */
    val onOpenAlarms: () -> Unit = {},
    /** Opens the Jira picker (HOME-92), on one epic when given its id. */
    val onAddFromJira: (epicId: String?) -> Unit = {},
    val next: NextStoryActions = NextStoryActions(),
    val plan: PlanActions = PlanActions(),
    /** The Week tab (HOME-5). Removing a block and opening a to-do are wired up by [TodoContent]. */
    val week: WeekActions = WeekActions(),
    /** Takes a block off the plan; the callback gets it, for Undo. */
    val onRemoveBlock: (blockId: String, (PlannedBlockEntity?) -> Unit) -> Unit = { _, _ -> },
    val onRestoreBlock: (blockId: String) -> Unit = {},
    /** Fills the shown week from last week (HOME-79); the callback gets what changed, for Undo. */
    val onCopyLastWeek: ((PlaceResult) -> Unit) -> Unit = {},
    /** Fills the shown week from the typical week; the callback gets what changed, for Undo. */
    val onApplyTemplate: ((PlaceResult) -> Unit) -> Unit = {},
    /** Saves the shown week as the typical week; the callback gets how many blocks it holds. */
    val onSaveTemplate: ((Int) -> Unit) -> Unit = {},
    val onUndoPlace: (PlaceResult) -> Unit = {},
)

/** What the next-story card can ask for (HOME-93). */
data class NextStoryActions(
    val onStartAdding: (JiraIssueEntity) -> Unit = {},
    val onStopAdding: () -> Unit = {},
    /** Saves the to-do; the callback gets false if the issue already had one and nothing was added. */
    val onAdd: (JiraIssueEntity, TodoDraft, (Boolean) -> Unit) -> Unit = { _, _, _ -> },
    /** Hides an epic's suggestions until tomorrow, or shows them again when false. */
    val onSnooze: (epicId: String, Boolean) -> Unit = { _, _ -> },
    val onSetWorking: (epicId: String, Boolean) -> Unit = { _, _ -> },
)

@Composable
fun TodoContent(state: TodoUiState, actions: TodoActions) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var historyId by rememberSaveable { mutableStateOf<String?>(null) }
    val todosById = state.sections.flatMap { it.items }.associate { it.todo.id to it.todo }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    /** Shows [message] with Undo; [undo] runs if it's tapped. Replaces any snackbar showing. */
    fun offerUndo(message: String, undo: () -> Unit) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) undo()
        }
    }

    /** Shows [message] alone. Replaces any snackbar showing. */
    fun tell(message: String) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            snackbar.showSnackbar(message)
        }
    }

    /** After copying into the week (HOME-79): how many blocks were placed, with Undo. */
    fun offerPlaced(result: PlaceResult, from: String) {
        if (result.count == 0) {
            tell("Nothing to place $from")
            return
        }
        val moved = if (result.moved.isEmpty()) "" else ", ${result.moved.size} moved forward"
        offerUndo("Placed ${result.count} ${if (result.count == 1) "block" else "blocks"} $from$moved") { actions.onUndoPlace(result) }
    }

    /** Deletes (HOME-23), then offers Undo: deletes are tombstones, so Undo just restores. */
    fun deleteWithUndo(todo: TodoEntity) {
        actions.onDelete(todo.id)
        offerUndo("Deleted ${todo.title}") { actions.onRestore(todo.id) }
    }

    /** Swipe on a recurring row (HOME-72): skips this occurrence, with Undo. */
    fun skipWithUndo(instance: TodoInstance) {
        actions.onSetStatus(instance, OccurrenceStatus.SKIPPED) { previous ->
            offerUndo("Skipped ${instance.todo.title}") { actions.onRestoreOccurrence(instance, previous) }
        }
    }

    /** A checklist step (HOME-73). Checking the last one completes the to-do, so that offers Undo. */
    fun toggleStep(instance: TodoInstance, stepId: String) {
        val completes = !instance.isDone &&
            toggleStep(instance.todo.steps, instance.checkedStepIds, stepId, instance.status).status == OccurrenceStatus.DONE
        actions.onToggleStep(instance, stepId) { previous ->
            if (completes) offerUndo("Done: ${instance.todo.title}") { actions.onRestoreOccurrence(instance, previous) }
        }
    }

    /** Checkbox (HOME-22): completes, or reopens a finished one, with Undo either way. */
    fun toggleDone(instance: TodoInstance) {
        val status = if (instance.isDone) OccurrenceStatus.OPEN else OccurrenceStatus.DONE
        actions.onSetStatus(instance, status) { previous ->
            val verb = if (status == OccurrenceStatus.DONE) "Done" else "Reopened"
            offerUndo("$verb: ${instance.todo.title}") { actions.onRestoreOccurrence(instance, previous) }
        }
    }

    val nextCard: (@Composable () -> Unit)? = state.nextStory?.let { next ->
        {
            NextStoryCard(
                next,
                onAdd = { actions.next.onStartAdding(next.issue) },
                onPickAnother = { actions.onAddFromJira(next.epic.id) },
                onNotNow = {
                    actions.next.onSnooze(next.epic.id, true)
                    offerUndo("Hidden until tomorrow") { actions.next.onSnooze(next.epic.id, false) }
                },
                onStop = {
                    actions.next.onSetWorking(next.epic.id, false)
                    offerUndo("Stopped working on ${next.epic.title}") { actions.next.onSetWorking(next.epic.id, true) }
                },
                modifier = Modifier.padding(HomeTheme.spacing.medium),
            )
        }
    }

    HomeScreenScaffold(
        title = "To-Do",
        actions = {
            SyncStatusIndicator(state.syncStatus)
            IconButton(onClick = actions.onOpenAlarms) { Icon(Icons.Outlined.Alarm, contentDescription = "Alarms") }
        },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            if (state.tab == TodoTab.LIST) {
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small),
                ) {
                    if (state.canAddFromJira) {
                        SmallFloatingActionButton(
                            onClick = { actions.onAddFromJira(null) },
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        ) {
                            Text(
                                "Jira",
                                style = MaterialTheme.typography.labelLarge,
                                modifier = Modifier
                                    .padding(horizontal = HomeTheme.spacing.medium)
                                    .semantics { contentDescription = "Add from Jira" },
                            )
                        }
                    }
                    ExtendedFloatingActionButton(
                        onClick = { adding = true },
                        icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                        text = { Text("Add to-do") },
                    )
                }
            }
        },
    ) {
        Column(Modifier.fillMaxSize()) {
            PrimaryTabRow(selectedTabIndex = state.tab.ordinal) {
                Tab(selected = state.tab == TodoTab.LIST, onClick = { actions.onSelectTab(TodoTab.LIST) }, text = { Text("List") })
                Tab(selected = state.tab == TodoTab.PLAN, onClick = { actions.onSelectTab(TodoTab.PLAN) }, text = { Text("Plan") })
                Tab(selected = state.tab == TodoTab.WEEK, onClick = { actions.onSelectTab(TodoTab.WEEK) }, text = { Text("Week") })
            }
            when {
                state.loading -> LoadingState()
                state.tab == TodoTab.PLAN && state.plan != null ->
                    PlanTab(state.today, state.planDay, state.plan, state.budgets, actions.plan)
                state.tab == TodoTab.WEEK && state.week != null ->
                    WeekTab(
                        today = state.today,
                        zone = state.zone,
                        weekStart = state.weekStart,
                        grid = state.week,
                        actions = actions.week.copy(
                            onRemove = { block ->
                                actions.onRemoveBlock(block.block.id) { removed ->
                                    if (removed != null) {
                                        offerUndo("Removed ${block.todo.title} from the plan") { actions.onRestoreBlock(removed.id) }
                                    }
                                }
                            },
                            onOpenTodo = { editingId = it },
                            onCopyLastWeek = { actions.onCopyLastWeek { result -> offerPlaced(result, "from last week") } },
                            onApplyTemplate = { actions.onApplyTemplate { result -> offerPlaced(result, "from your typical week") } },
                            onSaveTemplate = {
                                actions.onSaveTemplate { count ->
                                    tell("Saved as your typical week ($count ${if (count == 1) "block" else "blocks"})")
                                }
                            },
                        ),
                        hasTemplate = state.hasTemplate,
                    )
                state.isEmpty -> {
                    nextCard?.invoke()
                    EmptyState(
                        title = "Nothing to do",
                        message = "To-dos added here show up on your other device too.",
                        icon = Icons.Outlined.Checklist,
                        actionLabel = "Add to-do",
                        onAction = { adding = true },
                    )
                }
                else -> TodoList(
                    state,
                    nextCard = nextCard,
                    onOpen = { editingId = it.todo.id },
                    onToggleDone = ::toggleDone,
                    onToggleStep = ::toggleStep,
                    onSwipe = { if (it.recurring) skipWithUndo(it) else deleteWithUndo(it.todo) },
                )
            }
        }
    }

    if (adding) TodoSheet(onDismiss = { adding = false }, onSave = actions.onAdd, today = state.today)
    state.addingNext?.let { (issue, draft) ->
        TodoSheet(
            onDismiss = actions.next.onStopAdding,
            onSave = { saved -> actions.next.onAdd(issue, saved) { added -> tell(addResultText(issue.key, added)) } },
            prefill = draft,
            jiraIssueId = issue.id,
            today = state.today,
        )
    }
    val editing = editingId?.let(todosById::get)
    if (editing != null) {
        TodoSheet(
            initial = editing.toDraft(),
            jiraIssueId = editing.jiraIssueId,
            onDismiss = { editingId = null },
            onSave = { actions.onUpdate(editing.id, it) },
            today = state.today,
            onDelete = { deleteWithUndo(editing) },
            onShowHistory = { historyId = editing.id },
        )
    }
    val historyTodo = historyId?.let(todosById::get)
    if (historyTodo != null) {
        val history by remember(historyTodo.id) { actions.historyFor(historyTodo.id) }.collectAsStateWithLifecycle(emptyList())
        TodoHistorySheet(historyTodo.title, history, state.zone, onDismiss = { historyId = null })
    }
}

@Composable
private fun TodoList(
    state: TodoUiState,
    nextCard: (@Composable () -> Unit)?,
    onOpen: (TodoInstance) -> Unit,
    onToggleDone: (TodoInstance) -> Unit,
    onToggleStep: (TodoInstance, String) -> Unit,
    onSwipe: (TodoInstance) -> Unit,
) {
    val listState = rememberLazyListState()
    // A new first item appears above what's showing, so at the top of the list, scroll up to it.
    LaunchedEffect(state.nextStory?.issue?.id) {
        val atTop = listState.firstVisibleItemIndex <= 1 && listState.firstVisibleItemScrollOffset == 0
        if (state.nextStory != null && atTop) listState.scrollToItem(0)
    }
    LazyColumn(Modifier.fillMaxSize(), state = listState) {
        if (nextCard != null) item(key = "next-story") { nextCard() }
        state.sections.forEach { section ->
            stickyHeader(key = "header-${section.key}") { SectionHeader(section) }
            items(section.items, key = { "${section.key}-${it.id}" }) { instance ->
                TodoRow(
                    instance,
                    state,
                    onClick = { onOpen(instance) },
                    onToggleDone = { onToggleDone(instance) },
                    onToggleStep = { onToggleStep(instance, it) },
                    onSwipe = { onSwipe(instance) },
                    modifier = Modifier.animateItem(),
                )
                HorizontalDivider()
            }
        }
        item { Spacer(Modifier.height(if (state.canAddFromJira) TWO_FABS_CLEARANCE else FAB_CLEARANCE)) }
    }
}

@Composable
private fun TodoRow(
    instance: TodoInstance,
    state: TodoUiState,
    onClick: () -> Unit,
    onToggleDone: () -> Unit,
    onToggleStep: (String) -> Unit,
    onSwipe: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val overdue = instance.isOverdue(state.today)
    var expanded by rememberSaveable(instance.id) { mutableStateOf(false) }
    val steps = instance.todo.steps
    val jiraIssue = instance.todo.jiraIssueId?.let(state.jiraIssues::get)
    // A fresh swipe state for each version of the row. When Undo brings a swiped row back, the
    // list may still hold its old composition (exit animation), whose state is "dismissed": that
    // would keep the row hidden and report the dismissal again, deleting it a second time.
    val dismissState = key(instance.todo.modifiedAt, instance.row?.modifiedAt) { rememberSwipeToDismissBoxState() }
    SwipeToDismissBox(
        state = dismissState,
        modifier = modifier,
        enableDismissFromStartToEnd = false,
        gesturesEnabled = !instance.isDone,
        onDismiss = { if (it == SwipeToDismissBoxValue.EndToStart) onSwipe() },
        backgroundContent = {
            val colors = MaterialTheme.colorScheme
            if (instance.recurring) {
                SwipeBackground(Icons.Outlined.SkipNext, "Skip", colors.secondaryContainer, colors.onSecondaryContainer)
            } else {
                SwipeBackground(Icons.Outlined.Delete, "Delete", colors.errorContainer, colors.onErrorContainer)
            }
        },
    ) {
        Column(Modifier.background(MaterialTheme.colorScheme.surface)) {
            ListItem(
                trailingContent = if (steps.isEmpty() && jiraIssue == null) null else {
                    {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (jiraIssue != null) JiraKeyButton(jiraIssue)
                            if (steps.isNotEmpty()) {
                                IconButton(onClick = { expanded = !expanded }) {
                                    Icon(
                                        if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                        contentDescription = if (expanded) "Hide steps" else "Show steps",
                                    )
                                }
                            }
                        }
                    }
                },
                modifier = Modifier
                    .heightIn(min = 64.dp)
                    .clickable(onClickLabel = "Edit ${instance.todo.title}", onClick = onClick),
                leadingContent = {
                    Checkbox(
                        checked = instance.isDone,
                        onCheckedChange = { onToggleDone() },
                        modifier = Modifier.semantics {
                            contentDescription = if (instance.isDone) "Mark ${instance.todo.title} not done" else "Complete ${instance.todo.title}"
                        },
                    )
                },
                headlineContent = {
                    Text(
                        instance.todo.title,
                        textDecoration = if (instance.isDone) TextDecoration.LineThrough else null,
                        color = if (instance.isDone) MaterialTheme.colorScheme.onSurfaceVariant else Color.Unspecified,
                    )
                },
                supportingContent = rowDetails(instance, state.today, jiraIssue)?.let { details ->
                    {
                        Text(
                            details,
                            color = if (overdue) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )
            if (expanded) {
                val checked = instance.checkedStepIds
                steps.forEach { step ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clickable(onClickLabel = "Check ${step.title}") { onToggleStep(step.id) }
                            .padding(start = HomeTheme.spacing.extraLarge + HomeTheme.spacing.medium, end = HomeTheme.spacing.medium),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = step.id in checked, onCheckedChange = null)
                        Spacer(Modifier.width(HomeTheme.spacing.small))
                        Text(
                            step.title,
                            style = MaterialTheme.typography.bodyLarge,
                            textDecoration = if (step.id in checked) TextDecoration.LineThrough else null,
                        )
                    }
                }
                Spacer(Modifier.height(HomeTheme.spacing.small))
            }
        }
    }
}

/** The colour band revealed under a row while it's swiped. */
@Composable
private fun SwipeBackground(icon: ImageVector, label: String, container: Color, content: Color) {
    Row(
        Modifier
            .fillMaxSize()
            .background(container)
            .padding(horizontal = HomeTheme.spacing.large),
        horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small, Alignment.End),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, color = content, style = MaterialTheme.typography.labelLarge)
        Icon(icon, contentDescription = null, tint = content)
    }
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
private val TWO_FABS_CLEARANCE = 144.dp

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun TodoPreview() {
    HomeTheme {
        TodoContent(TodoUiState(loading = false, syncStatus = SyncStatus.Live), TodoActions())
    }
}
