package com.nblaisdell.home.ui.screens.home

import com.nblaisdell.home.data.repository.TimeBudgetRepository
import com.nblaisdell.home.data.repository.TodoRepository
import com.nblaisdell.home.data.todo.Today
import com.nblaisdell.home.data.todo.UPCOMING_DAYS
import com.nblaisdell.home.data.todo.calendarItems
import com.nblaisdell.home.data.todo.calendarRange
import com.nblaisdell.home.data.todo.upcomingCount
import com.nblaisdell.home.data.todo.upcomingDays
import com.nblaisdell.home.data.todo.TodoType
import com.nblaisdell.home.data.todo.formatMinutes
import com.nblaisdell.home.data.todo.planFor
import com.nblaisdell.home.ui.screens.todo.listSections
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.nblaisdell.home.data.repository.ShoppingRepository
import com.nblaisdell.home.data.sync.SyncStatus
import com.nblaisdell.home.data.sync.SyncStatusTracker
import com.nblaisdell.home.ui.navigation.TopLevelDestination
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.LocalTime
import javax.inject.Inject

data class DashboardTile(val destination: TopLevelDestination, val summary: String)

data class HomeUiState(
    val greeting: String = "Home",
    val syncStatus: SyncStatus = SyncStatus.Syncing,
    val tiles: List<DashboardTile> = dashboardTiles(shoppingCount = 0),
) {
    val needsSetup: Boolean get() = syncStatus == SyncStatus.NotSetUp
}

fun greetingFor(time: LocalTime): String = when (time.hour) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    else -> "Good evening"
}

/** "3 left today · 2h free" for the To-Do tile, from what's on now and today's plan. */
internal fun todoSummary(leftToday: Int, freeMinutes: Int?): String {
    val left = when (leftToday) {
        0 -> "Nothing left today"
        1 -> "1 left today"
        else -> "$leftToday left today"
    }
    return when {
        freeMinutes == null -> left
        freeMinutes < 0 -> "$left · overbooked by ${formatMinutes(freeMinutes)}"
        else -> "$left · ${formatMinutes(freeMinutes)} free"
    }
}

/** "2 in the next 7 days" for the Calendar tile: open items in the calendar's Upcoming list. */
internal fun calendarSummary(upcoming: Int): String = when (upcoming) {
    0 -> "Nothing in the next $UPCOMING_DAYS days"
    else -> "$upcoming in the next $UPCOMING_DAYS days"
}

fun dashboardTiles(
    shoppingCount: Int,
    todoSummary: String = "Today's to-dos and the weekly plan",
    calendarSummary: String = "Upcoming dated to-dos",
) = listOf(
    DashboardTile(TopLevelDestination.Todo, todoSummary),
    DashboardTile(TopLevelDestination.Calendar, calendarSummary),
    DashboardTile(
        TopLevelDestination.Shopping,
        when (shoppingCount) {
            0 -> "Nothing on the list"
            1 -> "1 item on the list"
            else -> "$shoppingCount items on the list"
        },
    ),
    DashboardTile(TopLevelDestination.Evercent, "Next automation run"),
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    shoppingRepository: ShoppingRepository,
    todoRepository: TodoRepository,
    budgetRepository: TimeBudgetRepository,
    today: Today,
    tracker: SyncStatusTracker,
) : ViewModel() {

    /** The To-Do tile: open to-dos due today or earlier, and today's free time if hours are set. */
    private val todoTile = combine(todoRepository.todos, todoRepository.occurrences, budgetRepository.budgets, today.date) {
            todos, occurrences, budgets, date ->
        val leftToday = listSections(todos, occurrences, date, today.zone)
            .filter { it.key in TodoType.entries.map(TodoType::name) }
            .sumOf { it.items.size }
        val day = planFor(listOf(date), date, todos, occurrences, budgets, today.zone).days.single()
        todoSummary(leftToday, day.availableMinutes?.let { day.leftMinutes })
    }

    /** The Calendar tile: what's still to do in the calendar's Upcoming week (HOME-6). */
    private val calendarTile = combine(todoRepository.todos, todoRepository.occurrences, today.date) { todos, occurrences, date ->
        val items = calendarItems(todos, occurrences, calendarRange(date), date, today.zone)
        calendarSummary(upcomingCount(upcomingDays(items, date)))
    }

    val uiState: StateFlow<HomeUiState> =
        combine(tracker.status, shoppingRepository.activeCount, todoTile, calendarTile) { status, count, todo, calendar ->
            HomeUiState(
                greeting = greetingFor(LocalTime.now()),
                syncStatus = status,
                tiles = dashboardTiles(count, todo, calendar),
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), HomeUiState())
}
