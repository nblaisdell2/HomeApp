package com.nblaisdell.home.ui.screens.calendar

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.repository.TodoDraft
import com.nblaisdell.home.data.repository.toDraft
import com.nblaisdell.home.data.sync.SyncStatus
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.PlanItem
import com.nblaisdell.home.data.todo.TodoInstance
import com.nblaisdell.home.data.todo.UPCOMING_DAYS
import com.nblaisdell.home.data.todo.WEEK_START
import com.nblaisdell.home.data.todo.monthGrid
import com.nblaisdell.home.ui.components.HomeScreenScaffold
import com.nblaisdell.home.ui.components.LoadingState
import com.nblaisdell.home.ui.components.SyncStatusIndicator
import com.nblaisdell.home.ui.screens.todo.TodoSheet
import com.nblaisdell.home.ui.screens.todo.typeColor
import com.nblaisdell.home.ui.theme.HomeTheme
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.TextStyle
import java.util.Locale

@Composable
fun CalendarScreen(viewModel: CalendarViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    CalendarContent(
        state,
        CalendarActions(
            onSelectDay = viewModel::selectDay,
            onAdd = viewModel::add,
            onUpdate = viewModel::update,
            onDelete = viewModel::delete,
            onRestore = viewModel::restore,
            onSetStatus = viewModel::setStatus,
            onRestoreOccurrence = viewModel::restoreOccurrence,
        ),
    )
}

/** Everything the Calendar screen can ask the ViewModel to do. */
data class CalendarActions(
    val onSelectDay: (LocalDate?) -> Unit = {},
    val onAdd: (TodoDraft) -> Unit = {},
    val onUpdate: (id: String, TodoDraft) -> Unit = { _, _ -> },
    val onDelete: (id: String) -> Unit = {},
    val onRestore: (id: String) -> Unit = {},
    /** Changes an occurrence's status; the callback gets the row it replaced, for Undo. */
    val onSetStatus: (TodoInstance, OccurrenceStatus, (TodoOccurrenceEntity?) -> Unit) -> Unit = { _, _, _ -> },
    val onRestoreOccurrence: (TodoInstance, TodoOccurrenceEntity?) -> Unit = { _, _ -> },
)

/**
 * The calendar (HOME-6): this month and next with a dot per item on each day (HOME-37), and below
 * it either the coming week (HOME-38) or, once a day is tapped, everything on that day (HOME-39).
 * Dated to-dos land here by themselves (HOME-40); there is nothing calendar-only to enter.
 */
@Composable
fun CalendarContent(state: CalendarUiState, actions: CalendarActions) {
    var adding by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun offerUndo(message: String, undo: () -> Unit) {
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar(message, actionLabel = "Undo", duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) undo()
        }
    }

    fun toggleDone(instance: TodoInstance) {
        val status = if (instance.isDone) OccurrenceStatus.OPEN else OccurrenceStatus.DONE
        actions.onSetStatus(instance, status) { previous ->
            val verb = if (status == OccurrenceStatus.DONE) "Done" else "Reopened"
            offerUndo("$verb: ${instance.todo.title}") { actions.onRestoreOccurrence(instance, previous) }
        }
    }

    fun deleteWithUndo(todo: TodoEntity) {
        actions.onDelete(todo.id)
        offerUndo("Deleted ${todo.title}") { actions.onRestore(todo.id) }
    }

    HomeScreenScaffold(
        title = "Calendar",
        actions = { SyncStatusIndicator(state.syncStatus) },
        snackbarHost = { SnackbarHost(snackbar) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { adding = true },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("Add to-do") },
            )
        },
    ) {
        if (state.loading) {
            LoadingState()
        } else {
            CalendarList(
                state,
                onSelectDay = { day -> actions.onSelectDay(if (day == state.selectedDay) null else day) },
                onShowUpcoming = { actions.onSelectDay(null) },
                onOpen = { editingId = it.todo.id },
                onToggleDone = ::toggleDone,
            )
        }
    }

    if (adding) {
        TodoSheet(
            onDismiss = { adding = false },
            onSave = actions.onAdd,
            today = state.today,
            // Adding while a day is picked dates it that day; a past day isn't offered.
            initialDueDate = state.selectedDay?.takeIf { it >= state.today },
        )
    }
    val editing = editingId?.let { id -> state.todos.firstOrNull { it.id == id } }
    if (editing != null) {
        TodoSheet(
            initial = editing.toDraft(),
            jiraIssueId = editing.jiraIssueId,
            onDismiss = { editingId = null },
            onSave = { actions.onUpdate(editing.id, it) },
            today = state.today,
            onDelete = { deleteWithUndo(editing) },
        )
    }
}

@Composable
private fun CalendarList(
    state: CalendarUiState,
    onSelectDay: (LocalDate) -> Unit,
    onShowUpcoming: () -> Unit,
    onOpen: (TodoInstance) -> Unit,
    onToggleDone: (TodoInstance) -> Unit,
) {
    LazyColumn(Modifier.fillMaxSize()) {
        item(key = "months") { Months(state, onSelectDay) }

        val day = state.selectedDay
        if (day == null) {
            item(key = "header-upcoming") { ListHeader("Upcoming", action = null) }
            if (state.upcoming.isEmpty()) {
                item(key = "empty") { EmptyLine("Nothing in the next $UPCOMING_DAYS days") }
            }
            state.upcoming.forEach { upcoming ->
                item(key = "day-${upcoming.date}") { DayHeader(dayTitle(upcoming.date, state.today)) }
                items(upcoming.items, key = { "${upcoming.date}-${it.instance.id}" }) { item ->
                    ItemRow(item, upcoming.date, state, onOpen, onToggleDone, Modifier.animateItem())
                    HorizontalDivider()
                }
            }
        } else {
            item(key = "header-day") {
                ListHeader(selectedDayTitle(day, state.today)) {
                    TextButton(onClick = onShowUpcoming) { Text("Show upcoming") }
                }
            }
            if (state.selectedItems.isEmpty()) {
                item(key = "empty") { EmptyLine("Nothing on this day") }
            }
            items(state.selectedItems, key = { "$day-${it.instance.id}" }) { item ->
                ItemRow(item, day, state, onOpen, onToggleDone, Modifier.animateItem())
                HorizontalDivider()
            }
        }
        item(key = "fab-clearance") { Spacer(Modifier.height(FAB_CLEARANCE)) }
    }
}

/**
 * Both months side by side when there's room (the tablet); on the phone one at a time, swiped or
 * stepped with the arrows, so the list below stays in view.
 */
@Composable
private fun Months(state: CalendarUiState, onSelectDay: (LocalDate) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = HomeTheme.spacing.medium)) {
        if (maxWidth >= SIDE_BY_SIDE_WIDTH) {
            Row(horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.large)) {
                state.months.forEach { month -> MonthCalendar(month, state, onSelectDay, Modifier.weight(1f)) }
            }
        } else {
            val selectedMonth = state.selectedDay?.let(YearMonth::from)
            val pager = rememberPagerState(initialPage = state.months.indexOf(selectedMonth).coerceAtLeast(0)) { state.months.size }
            val scope = rememberCoroutineScope()
            HorizontalPager(pager, verticalAlignment = Alignment.Top) { page ->
                MonthCalendar(
                    state.months[page],
                    state,
                    onSelectDay,
                    onPrevious = if (page > 0) ({ scope.launch { pager.animateScrollToPage(page - 1) } }) else null,
                    onNext = if (page < state.months.lastIndex) ({ scope.launch { pager.animateScrollToPage(page + 1) } }) else null,
                )
            }
        }
    }
}

@Composable
private fun MonthCalendar(
    month: YearMonth,
    state: CalendarUiState,
    onSelectDay: (LocalDate) -> Unit,
    modifier: Modifier = Modifier,
    onPrevious: (() -> Unit)? = null,
    onNext: (() -> Unit)? = null,
) {
    Column(modifier.padding(bottom = HomeTheme.spacing.small)) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(
                month.format(MONTH),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            if (onPrevious != null || onNext != null) {
                IconButton(onClick = { onPrevious?.invoke() }, enabled = onPrevious != null) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, contentDescription = "Previous month")
                }
                IconButton(onClick = { onNext?.invoke() }, enabled = onNext != null) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = "Next month")
                }
            }
        }
        Row(Modifier.fillMaxWidth().clearAndSetSemantics {}) {
            WEEKDAYS.forEach { label ->
                Text(
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        monthGrid(month).chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { date ->
                    if (date == null) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        DayCell(
                            date = date,
                            items = state.itemsByDay[date].orEmpty(),
                            today = state.today,
                            selected = date == state.selectedDay,
                            onClick = { onSelectDay(date) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

/** A day: its number (outlined today, filled when picked) and a dot per item, by type. */
@Composable
private fun DayCell(
    date: LocalDate,
    items: List<PlanItem>,
    today: LocalDate,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val past = date < today
    Column(
        modifier
            .heightIn(min = 52.dp)
            .clip(MaterialTheme.shapes.small)
            .semantics {
                contentDescription = dayDescription(date, today, items.size)
                this.selected = selected
            }
            .clickable(onClick = onClick)
            .padding(vertical = HomeTheme.spacing.extraSmall),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(32.dp)
                .clip(CircleShape)
                .then(if (selected) Modifier.background(colors.primary) else Modifier)
                .then(if (date == today && !selected) Modifier.border(BorderStroke(1.5.dp, colors.primary), CircleShape) else Modifier)
                .clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "${date.dayOfMonth}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (date == today) FontWeight.Bold else null,
                color = when {
                    selected -> colors.onPrimary
                    past -> colors.onSurfaceVariant
                    else -> colors.onSurface
                },
            )
        }
        Spacer(Modifier.height(3.dp))
        Row(
            Modifier.height(8.dp).clearAndSetSemantics {},
            horizontalArrangement = Arrangement.spacedBy(3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            items.take(MAX_DOTS).forEach { item ->
                Box(
                    Modifier
                        .size(6.dp)
                        .alpha(if (item.done) 0.38f else 1f)
                        .clip(CircleShape)
                        .background(typeColor(item.type)),
                )
            }
            if (items.size > MAX_DOTS) {
                Text("+", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ListHeader(title: String, action: (@Composable () -> Unit)?) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.heightIn(min = 48.dp).padding(horizontal = HomeTheme.spacing.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.weight(1f).semantics { heading() },
            )
            action?.invoke()
        }
    }
}

@Composable
private fun DayHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = HomeTheme.spacing.medium, end = HomeTheme.spacing.medium, top = HomeTheme.spacing.medium, bottom = HomeTheme.spacing.extraSmall)
            .semantics { heading() },
    )
}

@Composable
private fun EmptyLine(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(HomeTheme.spacing.medium),
    )
}

/** One item: done checkbox, title, when and how long; tapping it opens the to-do to edit. */
@Composable
private fun ItemRow(
    item: PlanItem,
    date: LocalDate,
    state: CalendarUiState,
    onOpen: (TodoInstance) -> Unit,
    onToggleDone: (TodoInstance) -> Unit,
    modifier: Modifier = Modifier,
) {
    val instance = item.instance
    val overdue = instance.isOverdue(state.today)
    ListItem(
        modifier = modifier
            .heightIn(min = 64.dp)
            .clickable(onClickLabel = "Edit ${instance.todo.title}") { onOpen(instance) },
        leadingContent = {
            Checkbox(
                checked = instance.isDone,
                onCheckedChange = { onToggleDone(instance) },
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
        supportingContent = {
            Text(
                calendarDetails(item, date, state.today, state.blocks),
                color = if (overdue) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        trailingContent = {
            Box(Modifier.size(10.dp).clip(CircleShape).background(typeColor(item.type)).clearAndSetSemantics {})
        },
    )
}

/** Monday first, as single letters. */
private val WEEKDAYS: List<String> =
    (0L until 7L).map { WEEK_START.plus(it).getDisplayName(TextStyle.NARROW, Locale.US) }

/** Dots shown per day before a "+". */
private const val MAX_DOTS = 3

/** Wide enough for both months side by side (tablet, landscape phone). */
private val SIDE_BY_SIDE_WIDTH = 600.dp

/** Room below the last row so the FAB never covers it. */
private val FAB_CLEARANCE = 88.dp

@Preview(showBackground = true, widthDp = 400, heightDp = 800)
@Composable
private fun CalendarPreview() {
    val today = LocalDate.of(2026, 11, 26)
    HomeTheme {
        CalendarContent(
            CalendarUiState(
                loading = false,
                today = today,
                months = listOf(YearMonth.of(2026, 11), YearMonth.of(2026, 12)),
                syncStatus = SyncStatus.Live,
            ),
            CalendarActions(),
        )
    }
}
