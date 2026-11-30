package com.nblaisdell.home.ui.screens.review

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.toRoute
import com.nblaisdell.home.data.repository.OverrideRepository
import com.nblaisdell.home.data.repository.PlanRepository
import com.nblaisdell.home.data.repository.TimeBudgetRepository
import com.nblaisdell.home.data.repository.TodoRepository
import com.nblaisdell.home.data.todo.Today
import com.nblaisdell.home.data.todo.WeeklyReview
import com.nblaisdell.home.data.todo.formatMinutes
import com.nblaisdell.home.data.todo.label
import com.nblaisdell.home.data.todo.weekOf
import com.nblaisdell.home.data.todo.weeklyReview
import com.nblaisdell.home.ui.components.HomeScreenScaffold
import com.nblaisdell.home.ui.components.LoadingState
import com.nblaisdell.home.ui.navigation.WeeklyReviewRoute
import com.nblaisdell.home.ui.screens.todo.TargetBar
import com.nblaisdell.home.ui.screens.todo.typeColor
import com.nblaisdell.home.ui.theme.HomeTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

/** How one week went (HOME-81), for the review shown before planning the next. */
@HiltViewModel
class WeeklyReviewViewModel @Inject constructor(
    savedState: SavedStateHandle,
    todos: TodoRepository,
    plans: PlanRepository,
    overrides: OverrideRepository,
    budgets: TimeBudgetRepository,
    private val today: Today,
) : ViewModel() {
    val week: List<LocalDate> = weekOf(LocalDate.parse(savedState.toRoute<WeeklyReviewRoute>().weekStart))

    private val startMillis = week.first().atStartOfDay(today.zone).toInstant().toEpochMilli()
    private val endMillis = week.last().plusDays(1).atStartOfDay(today.zone).toInstant().toEpochMilli()

    val review: StateFlow<WeeklyReview?> =
        combine(
            combine(todos.todos, todos.occurrences, ::Pair),
            plans.week(week.first()),
            overrides.between(startMillis, endMillis),
            budgets.budgets,
            today.date,
        ) { (t, o), blocks, logged, b, _ ->
            weeklyReview(week, today.millis(), t, o, blocks, logged, b, today.zone)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

private val RANGE = DateTimeFormatter.ofPattern("MMM d", Locale.US)
private val DAY = DateTimeFormatter.ofPattern("EEE", Locale.US)

private fun range(week: List<LocalDate>): String {
    val (start, end) = week.first() to week.last()
    return start.format(RANGE) + " – " + if (end.month == start.month) end.dayOfMonth.toString() else end.format(RANGE)
}

/**
 * The weekly review (HOME-81): one screen, right before planning the next week. Planned vs done
 * by type, weekly targets, blocks that were missed, overrides used and routine streaks, then a
 * button to plan the next week.
 */
@Composable
fun WeeklyReviewScreen(
    onBack: () -> Unit,
    onPlanWeek: (LocalDate) -> Unit,
    viewModel: WeeklyReviewViewModel = hiltViewModel(),
) {
    val review by viewModel.review.collectAsStateWithLifecycle()
    HomeScreenScaffold(
        title = "Week of ${range(viewModel.week)}",
        navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") } },
    ) {
        val current = review
        if (current == null) LoadingState() else WeeklyReviewContent(current, onPlanWeek)
    }
}

@Composable
internal fun WeeklyReviewContent(review: WeeklyReview, onPlanWeek: (LocalDate) -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(HomeTheme.spacing.medium),
        verticalArrangement = Arrangement.spacedBy(HomeTheme.spacing.medium),
    ) {
        item(key = "time") { TimeCard(review) }
        if (review.targets.isNotEmpty()) item(key = "targets") { TargetsCard(review) }
        item(key = "missed") { MissedCard(review) }
        item(key = "overrides") { OverridesCard(review) }
        if (review.routines.isNotEmpty()) item(key = "routines") { RoutinesCard(review) }
        item(key = "plan") {
            Button(onClick = { onPlanWeek(review.nextWeek) }, modifier = Modifier.fillMaxWidth()) {
                Text("Plan ${range(weekOf(review.nextWeek))}")
            }
        }
    }
}

@Composable
private fun ReviewCard(title: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(HomeTheme.spacing.medium), verticalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun Quiet(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** Done against planned, overall and by type. */
@Composable
private fun TimeCard(review: WeeklyReview) {
    ReviewCard("Planned vs done") {
        if (review.plannedMinutes == 0 && review.doneMinutes == 0) {
            Quiet("Nothing was planned or done this week.")
            return@ReviewCard
        }
        Text(
            if (review.plannedMinutes > 0) {
                val percent = review.doneMinutes * 100 / review.plannedMinutes
                "${formatMinutes(review.doneMinutes)} done of ${formatMinutes(review.plannedMinutes)} planned ($percent%)"
            } else {
                "${formatMinutes(review.doneMinutes)} done, nothing planned"
            },
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
        )
        review.types.filter { it.plannedMinutes > 0 || it.doneMinutes > 0 }.forEach { type ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(type.type.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text("${formatMinutes(type.doneMinutes)} / ${formatMinutes(type.plannedMinutes)}", style = MaterialTheme.typography.labelLarge)
            }
            TargetBar(typeColor(type.type), maxOf(type.plannedMinutes, type.doneMinutes), type.doneMinutes, 0)
        }
    }
}

@Composable
private fun TargetsCard(review: WeeklyReview) {
    ReviewCard("Weekly targets") {
        review.targets.forEach { target ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(target.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(
                    if (target.remainingMinutes == 0) "Met" else "${formatMinutes(target.doneMinutes)} / ${formatMinutes(target.targetMinutes)}",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (target.remainingMinutes == 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
            TargetBar(typeColor(target.type), target.targetMinutes, target.doneMinutes, 0)
        }
    }
}

@Composable
private fun MissedCard(review: WeeklyReview) {
    ReviewCard(if (review.missed.isEmpty()) "Missed blocks" else "Missed blocks · ${review.missed.size}") {
        if (review.missed.isEmpty()) {
            Quiet("None. Every block that ended got done.")
            return@ReviewCard
        }
        review.missed.forEach { missed ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(missed.todo.type)
                Text(missed.todo.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(
                    "${missed.label()} · ${formatMinutes(missed.block.minutes)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun OverridesCard(review: WeeklyReview) {
    ReviewCard(if (review.overrides.isEmpty()) "Overrides used" else "Overrides used · ${review.overrides.size}") {
        if (review.overrides.isEmpty()) {
            Quiet("None this week.")
            return@ReviewCard
        }
        review.overrides.forEachIndexed { index, entry ->
            if (index > 0) HorizontalDivider()
            val day = Instant.ofEpochMilli(entry.override.overriddenAt).atZone(java.time.ZoneId.systemDefault()).format(DAY)
            Column {
                Text(
                    "$day · ${entry.todo?.title ?: "Deleted to-do"} (${entry.override.kind.name.lowercase()})",
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text("\"${entry.override.reason}\"", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun RoutinesCard(review: WeeklyReview) {
    ReviewCard("Routines") {
        review.routines.forEach { routine ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Dot(routine.todo.type)
                Text(routine.todo.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        if (routine.streak == 0) "No streak" else "${routine.streak} in a row",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (routine.streak > 0) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        "${routine.done} of ${routine.scheduled} this week",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun Dot(type: com.nblaisdell.home.data.todo.TodoType) {
    Box(Modifier.size(10.dp).clip(CircleShape).background(typeColor(type)))
    Spacer(Modifier.width(8.dp))
}
