package com.nblaisdell.home.ui.screens.todo

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nblaisdell.home.data.jira.NextStory
import com.nblaisdell.home.data.jira.epicProgress
import com.nblaisdell.home.data.jira.nextStory
import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TimeBudgetEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.repository.JiraRepository
import com.nblaisdell.home.data.repository.JiraTodoRepository
import com.nblaisdell.home.data.repository.PlaceResult
import com.nblaisdell.home.data.repository.PlanRepository
import com.nblaisdell.home.data.repository.TimeBudgetRepository
import com.nblaisdell.home.data.todo.Plan
import com.nblaisdell.home.data.todo.planFor
import com.nblaisdell.home.data.todo.weekOf
import com.nblaisdell.home.data.repository.TodoDraft
import com.nblaisdell.home.data.repository.TodoRepository
import com.nblaisdell.home.data.sync.SyncStatus
import com.nblaisdell.home.data.sync.SyncStatusTracker
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.Today
import com.nblaisdell.home.data.todo.TodoInstance
import com.nblaisdell.home.data.todo.WeekGrid
import com.nblaisdell.home.data.todo.startOfWeek
import com.nblaisdell.home.data.todo.weekGrid
import com.nblaisdell.home.ui.screens.jira.AddingIssue
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import com.nblaisdell.home.ui.navigation.AppLink
import com.nblaisdell.home.ui.navigation.AppLinks
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

data class TodoUiState(
    val loading: Boolean = true,
    val today: LocalDate = LocalDate.EPOCH,
    val sections: List<TodoSection> = emptyList(),
    val syncStatus: SyncStatus = SyncStatus.Syncing,
    val zone: ZoneId = ZoneId.systemDefault(),
    val tab: TodoTab = TodoTab.LIST,
    /** The plan's day, or null for the week view (HOME-78). */
    val planDay: LocalDate? = null,
    val plan: Plan? = null,
    val budgets: List<TimeBudgetEntity> = emptyList(),
    /** The Week tab's Monday (HOME-5). */
    val weekStart: LocalDate = LocalDate.EPOCH,
    /** The Week tab's grid, only built while that tab shows. */
    val week: WeekGrid? = null,
    /** Whether a typical week has been saved (HOME-79). */
    val hasTemplate: Boolean = false,
    /** The Jira issues to-dos were made from, by id (HOME-92). */
    val jiraIssues: Map<String, JiraIssueEntity> = emptyMap(),
    /** Whether any Jira project is active, so there is something to add from. */
    val canAddFromJira: Boolean = false,
    /** The next story of an epic I'm working on, when one is due (HOME-93). */
    val nextStory: NextStory? = null,
    /** The suggested issue being added, while its Add to-do sheet is open. */
    val addingNext: AddingIssue? = null,
) {
    val isEmpty: Boolean get() = sections.isEmpty()
}

enum class TodoTab { LIST, PLAN, WEEK }

/** The To-Do screen (HOME-3). */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class TodoViewModel @Inject constructor(
    private val repository: TodoRepository,
    private val budgetRepository: TimeBudgetRepository,
    private val planRepository: PlanRepository,
    private val today: Today,
    private val savedState: SavedStateHandle,
    private val jiraRepository: JiraRepository,
    private val jiraTodos: JiraTodoRepository,
    tracker: SyncStatusTracker,
    appLinks: AppLinks,
) : ViewModel() {

    init {
        // A notification opened the To-Do list or a week (HOME-36, HOME-80).
        viewModelScope.launch {
            appLinks.todo.filterNotNull().collect { link ->
                when (link) {
                    AppLink.TodoList -> selectTab(TodoTab.LIST)
                    is AppLink.Week -> {
                        selectWeek(link.date)
                        selectTab(TodoTab.WEEK)
                    }
                    is AppLink.Review -> Unit // the nav host opens the review screen
                }
                appLinks.todo.value = null
            }
        }
    }

    private val tab = savedState.getStateFlow(KEY_TAB, TodoTab.LIST.name)

    /** The plan's selected day as text ("" = this week, unset = today), so it survives process death. */
    private val planDay = savedState.getStateFlow<String?>(KEY_DAY, null)

    /** The Week tab's Monday as text (unset = this week). */
    private val weekText = savedState.getStateFlow<String?>(KEY_WEEK, null)

    private val data = combine(repository.todos, repository.occurrences, budgetRepository.budgets, today.date, tracker.status) {
            todos, occurrences, budgets, date, status ->
        Snapshot(todos, occurrences, budgets, date, status)
    }

    private val weekStart = combine(weekText, today.date) { text, date -> text?.let(LocalDate::parse) ?: date.startOfWeek() }

    private val weekBlocks = weekStart.flatMapLatest { monday -> planRepository.week(monday).map { monday to it } }

    private val jira = combine(jiraRepository.linkedIssues, jiraRepository.projects) { issues, projects ->
        issues.associateBy { it.id } to projects.any { it.active }
    }

    private val next = combine(
        jiraRepository.activeIssues, jiraRepository.epicChoices, repository.todos, repository.occurrences, today.date,
    ) { issues, choices, todos, occurrences, date ->
        nextStory(epicProgress(issues, choices, todos, occurrences), issues, date)
    }

    private val addingNext = MutableStateFlow<AddingIssue?>(null)

    private val withoutJira: Flow<TodoUiState> =
        combine(data, tab, planDay, weekBlocks, planRepository.template) { d, tabName, dayText, (monday, blocks), template ->
            val day = when (dayText) {
                null -> d.date
                "" -> null
                else -> LocalDate.parse(dayText)
            }
            val selectedTab = TodoTab.valueOf(tabName)
            TodoUiState(
                loading = false,
                today = d.date,
                sections = listSections(d.todos, d.occurrences, d.date, today.zone),
                syncStatus = d.status,
                zone = today.zone,
                tab = selectedTab,
                planDay = day,
                plan = if (selectedTab == TodoTab.PLAN) {
                    planFor(day?.let(::listOf) ?: weekOf(d.date), d.date, d.todos, d.occurrences, d.budgets, today.zone)
                } else null,
                budgets = d.budgets,
                weekStart = monday,
                week = if (selectedTab == TodoTab.WEEK) {
                    weekGrid(weekOf(monday), d.date, d.todos, d.occurrences, blocks, d.budgets, today.zone)
                } else null,
                hasTemplate = template.isNotEmpty(),
            )
        }

    val uiState: StateFlow<TodoUiState> =
        combine(withoutJira, jira, next, addingNext) { state, (issues, canAdd), next, adding ->
            state.copy(jiraIssues = issues, canAddFromJira = canAdd, nextStory = next, addingNext = adding)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TodoUiState())

    fun selectTab(tab: TodoTab) {
        savedState[KEY_TAB] = tab.name
    }

    /** Shows one day of the plan, or the week when null. */
    fun selectPlanDay(day: LocalDate?) {
        savedState[KEY_DAY] = day?.toString() ?: ""
    }

    /** Shows the week containing [date] on the Week tab. */
    fun selectWeek(date: LocalDate) {
        savedState[KEY_WEEK] = date.startOfWeek().toString()
    }

    /** Places an occurrence on the week grid (HOME-33). */
    fun placeBlock(instance: TodoInstance, date: LocalDate, startMinute: Int, minutes: Int) {
        viewModelScope.launch { planRepository.place(instance, date, startMinute, minutes) }
    }

    /** Fills the shown week from last week's plan (HOME-79); [onDone] gets what changed, for Undo. */
    fun copyLastWeek(onDone: (PlaceResult) -> Unit = {}) {
        val monday = uiState.value.weekStart
        viewModelScope.launch { onDone(planRepository.copyLastWeek(monday)) }
    }

    /** Fills the shown week from the saved typical week; [onDone] gets what changed, for Undo. */
    fun applyTemplate(onDone: (PlaceResult) -> Unit = {}) {
        val monday = uiState.value.weekStart
        viewModelScope.launch { onDone(planRepository.applyTemplate(monday)) }
    }

    /** Saves the shown week as the typical week; [onDone] gets how many blocks it holds. */
    fun saveTemplate(onDone: (Int) -> Unit = {}) {
        val monday = uiState.value.weekStart
        viewModelScope.launch { onDone(planRepository.saveTemplate(monday)) }
    }

    /** Undo for a copy: removes the blocks it made and moves back the ones it moved. */
    fun undoPlace(result: PlaceResult) {
        viewModelScope.launch { planRepository.undoPlace(result) }
    }

    /** Moves or resizes a block (HOME-34). */
    fun updateBlock(id: String, date: LocalDate, startMinute: Int, minutes: Int) {
        viewModelScope.launch { planRepository.update(id, date, startMinute, minutes) }
    }

    /** Takes a block off the plan (HOME-35); [onRemoved] gets it, so the screen can offer Undo. */
    fun removeBlock(id: String, onRemoved: (PlannedBlockEntity?) -> Unit = {}) {
        viewModelScope.launch { onRemoved(planRepository.remove(id)) }
    }

    fun restoreBlock(id: String) {
        viewModelScope.launch { planRepository.restore(id) }
    }

    /** Plans an occurrence for [day] (HOME-78), or back on its own day when null. */
    fun planOn(instance: TodoInstance, day: LocalDate?) {
        viewModelScope.launch { repository.planOn(instance, day) }
    }

    /** Overrides the hours available on one date, or removes the override when null. */
    fun setDayMinutes(date: LocalDate, minutes: Int?) {
        viewModelScope.launch { budgetRepository.setDate(date, minutes) }
    }

    fun add(draft: TodoDraft) {
        if (draft.title.isBlank()) return
        viewModelScope.launch { repository.add(draft) }
    }

    /** Opens the Add to-do sheet for a suggested [issue] (HOME-93). */
    fun startAddingNext(issue: JiraIssueEntity) {
        viewModelScope.launch { addingNext.value = AddingIssue(issue, jiraTodos.draftFor(issue)) }
    }

    fun stopAddingNext() {
        addingNext.value = null
    }

    /** Saves a suggested issue as a to-do; [onResult] gets false if it already had one and nothing was added. */
    fun addNext(issue: JiraIssueEntity, draft: TodoDraft, onResult: (Boolean) -> Unit) {
        if (draft.title.isBlank()) return
        viewModelScope.launch { onResult(jiraTodos.add(issue.id, draft)) }
    }

    /** "Not now": no suggestion from this epic until tomorrow. False takes it back. */
    fun snoozeEpic(epicId: String, snooze: Boolean) {
        viewModelScope.launch { jiraRepository.snoozeEpic(epicId, if (snooze) today.now().plusDays(1) else null) }
    }

    fun setWorkingOnEpic(epicId: String, working: Boolean) {
        viewModelScope.launch { jiraRepository.setWorkingOnEpic(epicId, working) }
    }

    fun update(id: String, draft: TodoDraft) {
        if (draft.title.isBlank()) return
        viewModelScope.launch { repository.update(id, draft) }
    }

    /** Deletes a to-do (a tombstone, so [restore] can undo it). Its history stays. */
    fun delete(id: String) {
        viewModelScope.launch { repository.delete(id) }
    }

    fun restore(id: String) {
        viewModelScope.launch { repository.restore(id) }
    }

    /**
     * Marks an occurrence done, open again or skipped, then hands [onChanged] the row it
     * replaced so the screen can offer Undo.
     */
    fun setStatus(instance: TodoInstance, status: OccurrenceStatus, onChanged: (TodoOccurrenceEntity?) -> Unit = {}) {
        viewModelScope.launch { onChanged(repository.setStatus(instance, status)) }
    }

    /** Checks or unchecks a checklist step (HOME-73); [onChanged] gets the replaced row, for Undo. */
    fun toggleStep(instance: TodoInstance, stepId: String, onChanged: (TodoOccurrenceEntity?) -> Unit = {}) {
        viewModelScope.launch { onChanged(repository.toggleStep(instance, stepId)) }
    }

    fun history(todoId: String): Flow<List<TodoOccurrenceEntity>> = repository.history(todoId)

    /** Undo for any change to an occurrence. */
    fun restoreOccurrence(instance: TodoInstance, previous: TodoOccurrenceEntity?) {
        viewModelScope.launch { repository.restoreOccurrence(instance, previous) }
    }

    private data class Snapshot(
        val todos: List<TodoEntity>,
        val occurrences: List<TodoOccurrenceEntity>,
        val budgets: List<TimeBudgetEntity>,
        val date: LocalDate,
        val status: SyncStatus,
    )

    private companion object {
        const val KEY_TAB = "tab"
        const val KEY_DAY = "planDay"
        const val KEY_WEEK = "weekStart"
    }
}
