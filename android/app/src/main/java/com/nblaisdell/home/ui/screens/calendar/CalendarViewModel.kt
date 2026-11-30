package com.nblaisdell.home.ui.screens.calendar

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.repository.PlanRepository
import com.nblaisdell.home.data.repository.TodoDraft
import com.nblaisdell.home.data.repository.TodoRepository
import com.nblaisdell.home.data.sync.SyncStatus
import com.nblaisdell.home.data.sync.SyncStatusTracker
import com.nblaisdell.home.data.todo.CalendarDay
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.PlanItem
import com.nblaisdell.home.data.todo.Today
import com.nblaisdell.home.data.todo.TodoInstance
import com.nblaisdell.home.data.todo.blocksByOccurrence
import com.nblaisdell.home.data.todo.calendarItems
import com.nblaisdell.home.data.todo.calendarMonths
import com.nblaisdell.home.data.todo.calendarRange
import com.nblaisdell.home.data.todo.upcomingDays
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject

data class CalendarUiState(
    val loading: Boolean = true,
    val today: LocalDate = LocalDate.EPOCH,
    val zone: ZoneId = ZoneId.systemDefault(),
    /** This month and next. */
    val months: List<YearMonth> = emptyList(),
    val itemsByDay: Map<LocalDate, List<PlanItem>> = emptyMap(),
    val upcoming: List<CalendarDay> = emptyList(),
    /** The tapped day (HOME-39), or null for the Upcoming list. */
    val selectedDay: LocalDate? = null,
    /** Plan blocks by occurrence id, for "Planned 9:00am–10:00am". */
    val blocks: Map<String, List<PlannedBlockEntity>> = emptyMap(),
    /** Every live to-do, for the edit sheet. */
    val todos: List<TodoEntity> = emptyList(),
    val syncStatus: SyncStatus = SyncStatus.Syncing,
) {
    val selectedItems: List<PlanItem> get() = selectedDay?.let(itemsByDay::get).orEmpty()
}

/** The Calendar screen (HOME-6): this month and next, built from dated to-dos. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class CalendarViewModel @Inject constructor(
    private val repository: TodoRepository,
    planRepository: PlanRepository,
    private val today: Today,
    private val savedState: SavedStateHandle,
    tracker: SyncStatusTracker,
) : ViewModel() {

    /** The selected day as text (unset = Upcoming), so it survives process death. */
    private val selected = savedState.getStateFlow<String?>(KEY_DAY, null)

    private val data = combine(repository.todos, repository.occurrences, today.date, tracker.status) { todos, occurrences, date, status ->
        Snapshot(todos, occurrences, date, status)
    }

    private val blocks = today.date.flatMapLatest { date ->
        val range = calendarRange(date)
        planRepository.range(range.start, range.endInclusive)
    }

    val uiState: StateFlow<CalendarUiState> = combine(data, selected, blocks) { d, dayText, planned ->
        val range = calendarRange(d.date)
        val items = calendarItems(d.todos, d.occurrences, range, d.date, today.zone)
        CalendarUiState(
            loading = false,
            today = d.date,
            zone = today.zone,
            months = calendarMonths(d.date),
            itemsByDay = items,
            upcoming = upcomingDays(items, d.date),
            // A day from a month no longer shown (the month rolled over) goes back to Upcoming.
            selectedDay = dayText?.let(LocalDate::parse)?.takeIf { it in range },
            blocks = blocksByOccurrence(planned),
            todos = d.todos,
            syncStatus = d.status,
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), CalendarUiState())

    /** Shows [day]'s items below the calendar, or Upcoming when null. */
    fun selectDay(day: LocalDate?) {
        savedState[KEY_DAY] = day?.toString()
    }

    fun add(draft: TodoDraft) {
        if (draft.title.isBlank()) return
        viewModelScope.launch { repository.add(draft) }
    }

    fun update(id: String, draft: TodoDraft) {
        if (draft.title.isBlank()) return
        viewModelScope.launch { repository.update(id, draft) }
    }

    fun delete(id: String) {
        viewModelScope.launch { repository.delete(id) }
    }

    fun restore(id: String) {
        viewModelScope.launch { repository.restore(id) }
    }

    /** Changes an occurrence's status; [onChanged] gets the row it replaced, for Undo. */
    fun setStatus(instance: TodoInstance, status: OccurrenceStatus, onChanged: (TodoOccurrenceEntity?) -> Unit = {}) {
        viewModelScope.launch { onChanged(repository.setStatus(instance, status)) }
    }

    /** Undo for any change to an occurrence. */
    fun restoreOccurrence(instance: TodoInstance, previous: TodoOccurrenceEntity?) {
        viewModelScope.launch { repository.restoreOccurrence(instance, previous) }
    }

    private data class Snapshot(
        val todos: List<TodoEntity>,
        val occurrences: List<TodoOccurrenceEntity>,
        val date: LocalDate,
        val status: SyncStatus,
    )

    private companion object {
        const val KEY_DAY = "calendarDay"
    }
}
