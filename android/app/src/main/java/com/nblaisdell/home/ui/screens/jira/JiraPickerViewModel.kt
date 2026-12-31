package com.nblaisdell.home.ui.screens.jira

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nblaisdell.home.data.jira.EpicProgress
import com.nblaisdell.home.data.jira.PickState
import com.nblaisdell.home.data.jira.PickerProject
import com.nblaisdell.home.data.jira.epicProgress
import com.nblaisdell.home.data.jira.jiraPicker
import com.nblaisdell.home.data.jira.pickStates
import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.data.local.JiraProjectSummary
import com.nblaisdell.home.data.local.JiraStatusEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.repository.JiraRepository
import com.nblaisdell.home.data.repository.JiraTodoRepository
import com.nblaisdell.home.data.repository.TodoDraft
import com.nblaisdell.home.data.repository.TodoRepository
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.Today
import com.nblaisdell.home.data.todo.TodoInstance
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

data class JiraPickerUiState(
    val loading: Boolean = true,
    val today: LocalDate = LocalDate.EPOCH,
    val hasActiveProjects: Boolean = false,
    val projects: List<PickerProject> = emptyList(),
    val status: JiraStatusEntity? = null,
    /** The issue being added, while its Add to-do sheet is open. */
    val adding: AddingIssue? = null,
    /** Showing just one epic (HOME-93). */
    val onlyEpic: Boolean = false,
)

/** An issue picked from the list, and what the Add to-do sheet starts with. */
data class AddingIssue(val issue: JiraIssueEntity, val draft: TodoDraft)

/** The "Add from Jira" picker (HOME-92). Reads the synced copy, so it works offline. */
@HiltViewModel
class JiraPickerViewModel @Inject constructor(
    private val jira: JiraRepository,
    private val todos: TodoRepository,
    private val jiraTodos: JiraTodoRepository,
    private val today: Today,
    private val savedState: SavedStateHandle,
) : ViewModel() {
    private val query = savedState.getStateFlow(KEY_QUERY, "")
    private val adding = MutableStateFlow<AddingIssue?>(null)

    /** The one epic to show, from the route until "Show all". */
    private val onlyEpic = savedState.getStateFlow<String?>(KEY_EPIC, null)

    private val todoRows = combine(todos.todos, todos.occurrences, ::Pair)
    private val source = combine(jira.projects, jira.activeIssues, jira.epicChoices, jira.status, todoRows) {
            projects, issues, choices, status, (todos, occurrences) ->
        Source(projects, issues, epicProgress(issues, choices, todos, occurrences), pickStates(todos, occurrences), status)
    }

    val uiState: StateFlow<JiraPickerUiState> =
        combine(source, query, onlyEpic, adding, today.date) { s, text, epicId, picked, date ->
            JiraPickerUiState(
                loading = false,
                today = date,
                hasActiveProjects = s.projects.any { it.active },
                projects = jiraPicker(s.projects, s.issues, s.epics, s.states, text, epicId),
                status = s.status,
                adding = picked,
                onlyEpic = epicId != null,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JiraPickerUiState())

    fun search(text: String) {
        savedState[KEY_QUERY] = text
    }

    fun showAll() {
        savedState[KEY_EPIC] = null
    }

    /** Starts or stops working on an epic without adding anything (HOME-93). */
    fun setWorkingOnEpic(epicId: String, working: Boolean) {
        viewModelScope.launch { jira.setWorkingOnEpic(epicId, working) }
    }

    /** Opens the Add to-do sheet for [issue], unless it already has a to-do. */
    fun pick(issue: JiraIssueEntity) {
        viewModelScope.launch {
            if (source.first().states[issue.id] ?: PickState.AVAILABLE != PickState.AVAILABLE) return@launch
            adding.value = AddingIssue(issue, jiraTodos.draftFor(issue))
        }
    }

    fun stopAdding() {
        adding.value = null
    }

    /**
     * Saves the picked issue as a to-do, then calls [onResult]: true once it's on the list, false
     * if it turned out to have a to-do already and [draft] wasn't saved.
     */
    fun add(issue: JiraIssueEntity, draft: TodoDraft, onResult: (Boolean) -> Unit) {
        if (draft.title.isBlank()) return
        viewModelScope.launch { onResult(jiraTodos.add(issue.id, draft)) }
    }

    /** Reopens the finished to-do made from [issue]; [onReopened] runs once it's open. */
    fun reopen(issue: JiraIssueEntity, onReopened: () -> Unit) {
        viewModelScope.launch {
            val todo = todos.todos.first().firstOrNull { it.jiraIssueId == issue.id } ?: return@launch
            val row = todos.occurrences.first().firstOrNull { it.id == TodoIds.occurrence(todo.id, null) }
            todos.setStatus(TodoInstance(todo, todo.dueDate, row), OccurrenceStatus.OPEN)
            onReopened()
        }
    }

    private data class Source(
        val projects: List<JiraProjectSummary>,
        val issues: List<JiraIssueEntity>,
        val epics: List<EpicProgress>,
        val states: Map<String, PickState>,
        val status: JiraStatusEntity?,
    )

    private companion object {
        const val KEY_QUERY = "query"

        /** The argument of JiraPickerRoute. */
        const val KEY_EPIC = "epicId"
    }
}
