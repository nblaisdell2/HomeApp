package com.nblaisdell.home.ui.screens.todo

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nblaisdell.home.data.repository.TodoDraft
import com.nblaisdell.home.data.repository.TodoRepository
import com.nblaisdell.home.data.sync.SyncStatus
import com.nblaisdell.home.data.sync.SyncStatusTracker
import com.nblaisdell.home.data.todo.Today
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

data class TodoUiState(
    val loading: Boolean = true,
    val today: LocalDate = LocalDate.EPOCH,
    val sections: List<TodoSection> = emptyList(),
    val syncStatus: SyncStatus = SyncStatus.Syncing,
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
}
