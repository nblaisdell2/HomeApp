package com.nblaisdell.home.ui.screens.todo

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.nblaisdell.home.data.local.TimeBudgetEntity
import com.nblaisdell.home.data.todo.BudgetScope
import com.nblaisdell.home.data.todo.DayPlan
import com.nblaisdell.home.data.todo.Plan
import com.nblaisdell.home.data.todo.PlanItem
import com.nblaisdell.home.data.todo.TodoInstance
import com.nblaisdell.home.data.todo.formatMinutes
import com.nblaisdell.home.ui.theme.HomeTheme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** What the Plan tab can ask for. */
data class PlanActions(
    /** Show one day, or the week when null. */
    val onSelectDay: (LocalDate?) -> Unit = {},
    /** Plan an occurrence for a day, or put it back on its own day (or unplanned) when null. */
    val onPlanOn: (TodoInstance, LocalDate?) -> Unit = { _, _ -> },
    /** Override the hours available on one date, or clear the override when null. */
    val onSetDayMinutes: (LocalDate, Int?) -> Unit = { _, _ -> },
    val onOpenHours: () -> Unit = {},
)

private val DAY_TITLE = DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.US)
private val DAY_SHORT = DateTimeFormatter.ofPattern("EEE d", Locale.US)
private val RANGE = DateTimeFormatter.ofPattern("MMM d", Locale.US)

/**
 * The Plan tab (HOME-78): Evercent for time. The bar shows how the hours available are used up
 * by type and how much is still left to plan; the week view shows each day's bar; the day view
 * lists what's planned and lets each item move to another day. Unplanned to-dos wait in a tray.
 */
@Composable
internal fun PlanTab(
    today: LocalDate,
    day: LocalDate?,
    plan: Plan,
    budgets: List<TimeBudgetEntity>,
    actions: PlanActions,
) {
    var editingHours by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf<PlanItem?>(null) }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(HomeTheme.spacing.medium),
        verticalArrangement = Arrangement.spacedBy(HomeTheme.spacing.medium),
    ) {
        item(key = "range") { RangePicker(today, day, actions.onSelectDay) }
        item(key = "budget") {
            BudgetCard(
                title = when (day) {
                    null -> "This week · ${plan.days.first().date.format(RANGE)} – ${plan.days.last().date.format(RANGE)}"
                    today -> "Today"
                    else -> day.format(DAY_TITLE)
                },
                plan = plan,
                onOpenHours = actions.onOpenHours,
                onEditDayHours = if (day != null) ({ editingHours = true }) else null,
            )
        }
        val targets = plan.typeTargets + plan.todoTargets
        if (targets.isNotEmpty()) {
            item(key = "targets") { TargetsCard(plan) }
        }
        if (day == null) {
            item(key = "days") {
                Card(Modifier.fillMaxWidth()) {
                    plan.days.forEachIndexed { index, dayPlan ->
                        if (index > 0) HorizontalDivider()
                        WeekDayRow(dayPlan, isToday = dayPlan.date == today, onClick = { actions.onSelectDay(dayPlan.date) })
                    }
                }
            }
        } else {
            val items = plan.days.single().items
            item(key = "planned-header") { SectionTitle("Planned", items.size) }
            if (items.isEmpty()) {
                item(key = "planned-empty") {
                    Text(
                        if (day < today) "Nothing was done this day." else "Nothing planned yet. Plan something from the tray below.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            items(items, key = { "planned-${it.instance.id}" }) { item ->
                PlannedRow(item, canMove = !item.done && day >= today, onMove = { moving = item }, onPutBack = { actions.onPlanOn(item.instance, null) })
            }
        }
        if (plan.unplanned.isNotEmpty()) {
            item(key = "tray-header") { SectionTitle("Unplanned", plan.unplanned.size) }
            items(plan.unplanned, key = { "tray-${it.instance.id}" }) { item ->
                UnplannedRow(item, onPlan = { moving = item })
            }
        }
    }

    if (editingHours && day != null) {
        val override = budgets.firstOrNull { it.scope == BudgetScope.DATE && it.key == day.toString() }
        val weekday = budgets.firstOrNull { it.scope == BudgetScope.WEEKDAY && it.key == day.dayOfWeek.value.toString() }?.minutes
        HoursDialog(
            title = "Hours available ${if (day == today) "today" else day.format(DAY_SHORT)}",
            initial = override?.minutes ?: weekday ?: 0,
            resetLabel = if (override != null) "Use ${day.dayOfWeek.name.lowercase().replaceFirstChar(Char::uppercase)} default (${formatMinutes(weekday ?: 0)})" else null,
            onSave = { actions.onSetDayMinutes(day, it) },
            onReset = { actions.onSetDayMinutes(day, null) },
            onDismiss = { editingHours = false },
        )
    }
    moving?.let { item ->
        DatePickerModal(
            initial = maxOf(day ?: today, today),
            onPick = { actions.onPlanOn(item.instance, it) },
            onDismiss = { moving = null },
            confirmLabel = "Plan",
        )
    }
}

@Composable
private fun RangePicker(today: LocalDate, day: LocalDate?, onSelectDay: (LocalDate?) -> Unit) {
    Column {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            SegmentedButton(
                selected = day == today,
                onClick = { onSelectDay(today) },
                shape = SegmentedButtonDefaults.itemShape(0, 2),
            ) { Text("Today") }
            SegmentedButton(
                selected = day == null,
                onClick = { onSelectDay(null) },
                shape = SegmentedButtonDefaults.itemShape(1, 2),
            ) { Text("This week") }
        }
        if (day != null && day != today) {
            TextButton(onClick = { onSelectDay(null) }) { Text("Back to the week") }
        }
    }
}

/** The Evercent-style summary: what's left of the hours available, and the bar. */
@Composable
internal fun BudgetCard(title: String, plan: Plan, onOpenHours: () -> Unit, onEditDayHours: (() -> Unit)?) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(HomeTheme.spacing.medium), verticalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            when {
                !plan.hoursSet -> {
                    Text("How many hours do you have?", style = MaterialTheme.typography.headlineSmall)
                    Text(
                        "Set the hours you have free each day, then plan to-dos into them until nothing's left.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                plan.overbooked -> Text(
                    "Overbooked by ${formatMinutes(plan.leftMinutes)}",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.tertiary,
                    fontWeight = FontWeight.SemiBold,
                )
                plan.leftMinutes == 0 -> Text("Fully planned", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                else -> Text(
                    "${formatMinutes(plan.leftMinutes)} left",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            if (plan.hoursSet || plan.plannedMinutes > 0) {
                Text(
                    if (plan.hoursSet) "${formatMinutes(plan.plannedMinutes)} planned of ${formatMinutes(plan.availableMinutes)}"
                    else "${formatMinutes(plan.plannedMinutes)} planned",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TimeBudgetBar(plan.minutesByType, plan.availableMinutes)
                BarLegend(plan.minutesByType, plan.leftMinutes.takeIf { plan.hoursSet })
            }
            if (plan.unestimated > 0) {
                Text(
                    "${plan.unestimated} without a time estimate, not counted",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small)) {
                if (plan.hoursSet) {
                    if (onEditDayHours != null) TextButton(onClick = onEditDayHours) { Text("Hours this day") }
                    TextButton(onClick = onOpenHours) { Text("Weekly hours") }
                } else {
                    FilledTonalButton(onClick = onOpenHours) { Text("Set your hours") }
                }
            }
        }
    }
}

/**
 * Weekly targets (HOME-78): per type (Need 5h) and per recurring to-do (Exercise 5h). Done time
 * is solid; time still planned this week is lighter and doesn't count until it's done.
 */
@Composable
internal fun TargetsCard(plan: Plan) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(HomeTheme.spacing.medium), verticalArrangement = Arrangement.spacedBy(HomeTheme.spacing.medium)) {
            Text("Weekly targets", style = MaterialTheme.typography.titleMedium)
            (plan.typeTargets + plan.todoTargets).forEach { target ->
                Column(verticalArrangement = Arrangement.spacedBy(HomeTheme.spacing.extraSmall)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(target.label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Text(
                            "${formatMinutes(target.doneMinutes)} / ${formatMinutes(target.targetMinutes)}",
                            style = MaterialTheme.typography.labelLarge,
                        )
                    }
                    TargetBar(typeColor(target.type), target.targetMinutes, target.doneMinutes, target.plannedMinutes)
                    Text(
                        when {
                            target.remainingMinutes == 0 -> "Target met"
                            target.onTrack -> "On track: ${formatMinutes(target.plannedMinutes)} more planned"
                            else -> "${formatMinutes(target.remainingMinutes - target.plannedMinutes)} short; plan more"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (target.onTrack) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
        }
    }
}

@Composable
private fun WeekDayRow(day: DayPlan, isToday: Boolean, onClick: () -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .clickable(onClickLabel = "Open ${day.date.format(DAY_TITLE)}", onClick = onClick)
            .padding(horizontal = HomeTheme.spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            day.date.format(DAY_SHORT),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (isToday) FontWeight.Bold else null,
            color = if (isToday) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.width(64.dp),
        )
        TimeBudgetBar(day.minutesByType, day.availableMinutes ?: 0, Modifier.weight(1f), height = 12.dp)
        Spacer(Modifier.width(HomeTheme.spacing.medium))
        Text(
            when {
                day.availableMinutes == null && day.plannedMinutes == 0 -> "–"
                day.availableMinutes == null -> formatMinutes(day.plannedMinutes)
                day.overbooked -> "+${formatMinutes(day.leftMinutes)}"
                else -> "${formatMinutes(day.leftMinutes)} left"
            },
            style = MaterialTheme.typography.labelLarge,
            color = if (day.overbooked) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(72.dp),
        )
    }
}

@Composable
private fun SectionTitle(text: String, count: Int) {
    Text("$text · $count", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun TypeDot(item: PlanItem) {
    // Same 24dp footprint as the done icon, so titles line up.
    Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(12.dp).clip(CircleShape).background(typeColor(item.type)))
    }
}

@Composable
private fun PlannedRow(item: PlanItem, canMove: Boolean, onMove: () -> Unit, onPutBack: () -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val moved = item.instance.row?.plannedDate != null
    ListItem(
        leadingContent = {
            if (item.done) Icon(Icons.Outlined.CheckCircle, contentDescription = "Done", tint = typeColor(item.type))
            else TypeDot(item)
        },
        headlineContent = { Text(item.todo.title) },
        supportingContent = {
            Text(listOfNotNull(item.minutes?.let(::formatMinutes) ?: "No estimate", item.todo.dueTime?.format(TIME), if (!moved) null else if (item.instance.date == null) "planned" else "moved here").joinToString(" · "))
        },
        trailingContent = if (!canMove) null else {
            {
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Options for ${item.todo.title}") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("Move to another day") }, onClick = {
                            menu = false
                            onMove()
                        })
                        if (moved) {
                            DropdownMenuItem(
                                text = { Text(if (item.instance.date == null) "Unplan" else "Back to its own day") },
                                onClick = {
                                    menu = false
                                    onPutBack()
                                },
                            )
                        }
                    }
                }
            }
        },
    )
}

@Composable
private fun UnplannedRow(item: PlanItem, onPlan: () -> Unit) {
    ListItem(
        leadingContent = { TypeDot(item) },
        headlineContent = { Text(item.todo.title) },
        supportingContent = { Text(item.minutes?.let(::formatMinutes) ?: "No estimate") },
        trailingContent = { TextButton(onClick = onPlan) { Text("Plan") } },
    )
}

/** Picks a number of hours in half-hour steps, 0 to 24. */
@Composable
internal fun HoursDialog(
    title: String,
    initial: Int,
    onSave: (Int) -> Unit,
    onDismiss: () -> Unit,
    resetLabel: String? = null,
    onReset: () -> Unit = {},
    max: Int = 1440,
) {
    var minutes by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                MinutesStepper(minutes, onChange = { minutes = it }, max = max)
                if (resetLabel != null) {
                    Spacer(Modifier.height(HomeTheme.spacing.small))
                    TextButton(onClick = {
                        onReset()
                        onDismiss()
                    }) { Text(resetLabel) }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onSave(minutes)
                onDismiss()
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** − 5h 30m + in half-hour steps. */
@Composable
internal fun MinutesStepper(minutes: Int, onChange: (Int) -> Unit, max: Int = 1440, step: Int = 30) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { onChange((minutes - step).coerceAtLeast(0)) }, enabled = minutes > 0) {
            Icon(Icons.Filled.Remove, contentDescription = "Less")
        }
        Text(
            if (minutes == 0) "None" else formatMinutes(minutes),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.width(96.dp),
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        IconButton(onClick = { onChange((minutes + step).coerceAtMost(max)) }, enabled = minutes < max) {
            Icon(Icons.Filled.Add, contentDescription = "More")
        }
    }
}
