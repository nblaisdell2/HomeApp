package com.nblaisdell.home.ui.screens.todo

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.repository.TodoDraft
import com.nblaisdell.home.data.repository.TodoRepository
import com.nblaisdell.home.data.sync.SyncStatus
import com.nblaisdell.home.data.sync.SyncStatusTracker
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.Today
import com.nblaisdell.home.data.todo.TodoInstance
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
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
) {
    val isEmpty: Boolean get() = sections.isEmpty()
}

/** The To-Do screen (HOME-3). */
@HiltViewModel
class TodoViewModel @Inject constructor(
    private val repository: TodoRepository,
    private val today: Today,
    private val savedState: SavedStateHandle,
    tracker: SyncStatusTracker,
) : ViewModel() {

    val uiState: StateFlow<TodoUiState> =
        combine(repository.todos, repository.occurrences, today.date, tracker.status) { todos, occurrences, date, status ->
            TodoUiState(
                loading = false,
                today = date,
                sections = listSections(todos, occurrences, date, today.zone),
                syncStatus = status,
                zone = today.zone,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TodoUiState())

    fun add(draft: TodoDraft) {
        if (draft.title.isBlank()) return
        viewModelScope.launch { repository.add(draft) }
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
}
