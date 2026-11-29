package com.nblaisdell.home.ui.screens.alarms

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nblaisdell.home.data.repository.TodoDraft
import com.nblaisdell.home.data.repository.TodoRepository
import com.nblaisdell.home.data.repository.toDraft
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.Today
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

data class AlarmsUiState(
    val loading: Boolean = true,
    val sections: List<AlarmSection> = emptyList(),
    val today: LocalDate = LocalDate.now(),
)

/** The Alarms screen (HOME-30): view, edit and remove alarms, blocking and reminders. */
@HiltViewModel
class AlarmsViewModel @Inject constructor(
    private val repository: TodoRepository,
    private val today: Today,
) : ViewModel() {

    /** Re-evaluates "next" once a minute, so an alarm that just fired moves on to its next time. */
    private val minutes = flow {
        while (true) {
            emit(Unit)
            delay(60_000)
        }
    }

    val uiState: StateFlow<AlarmsUiState> =
        combine(repository.todos, repository.occurrences, minutes) { todos, occurrences, _ ->
            val zone = ZoneId.systemDefault()
            AlarmsUiState(
                loading = false,
                sections = alarmSections(todos, occurrences, today.millis(), zone),
                today = today.now(),
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AlarmsUiState())

    fun update(id: String, draft: TodoDraft) {
        viewModelScope.launch { repository.update(id, draft) }
    }

    /** Turns enforcement off but keeps the to-do; [onDone] gets what it was, for Undo. */
    fun removeAlarm(id: String, onDone: (TodoDraft) -> Unit) {
        viewModelScope.launch {
            val previous = repository.get(id)?.toDraft() ?: return@launch
            repository.update(id, previous.copy(enforcement = Enforcement.NONE))
            onDone(previous)
        }
    }

    fun delete(id: String) {
        viewModelScope.launch { repository.delete(id) }
    }

    fun restore(id: String) {
        viewModelScope.launch { repository.restore(id) }
    }
}
