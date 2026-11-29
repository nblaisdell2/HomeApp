package com.nblaisdell.home.ui.screens.todo

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.nblaisdell.home.data.todo.TodoType
import com.nblaisdell.home.data.todo.formatMinutes
import com.nblaisdell.home.ui.theme.HomeTheme

/** One piece of the bar: a type's planned time, or (type null) the time still left. */
data class BarSegment(val type: TodoType?, val minutes: Int, val fraction: Float)

/**
 * Splits the bar like Evercent's budget bar: each type's planned minutes, then what's left of
 * the available time. When overbooked the planned time fills the whole bar (there is nothing
 * left) and the caller shows the overage; with no hours set the bar is scaled to what's planned.
 */
internal fun barSegments(minutesByType: Map<TodoType, Int>, availableMinutes: Int): List<BarSegment> {
    val planned = minutesByType.values.sum()
    val total = maxOf(availableMinutes, planned)
    if (total <= 0) return emptyList()
    val left = availableMinutes - planned
    return TodoType.entries.mapNotNull { type ->
        minutesByType[type]?.takeIf { it > 0 }?.let { BarSegment(type, it, it.toFloat() / total) }
    } + listOfNotNull(left.takeIf { it > 0 }?.let { BarSegment(null, it, it.toFloat() / total) })
}

/** The empty part of a bar: still-free time. Lighter than the card it sits on, with an outline. */
@Composable
internal fun trackColor(): Color = MaterialTheme.colorScheme.surface

/** A colour per to-do type. Amber (tertiary) stays reserved for overbooked and overdue. */
@Composable
internal fun typeColor(type: TodoType): Color = when (type) {
    TodoType.NEED -> MaterialTheme.colorScheme.primary
    TodoType.HAVE -> MaterialTheme.colorScheme.secondary
    TodoType.WANT -> if (isSystemInDarkTheme()) Color(0xFFAFC6FF) else Color(0xFF4F6A9A)
}

/**
 * The time budget bar (HOME-78): planned time by type, and what's left of the hours available.
 * Drawn as weighted boxes rather than on a Canvas, with a spoken summary for TalkBack.
 */
@Composable
internal fun TimeBudgetBar(
    minutesByType: Map<TodoType, Int>,
    availableMinutes: Int,
    modifier: Modifier = Modifier,
    height: Dp = 20.dp,
) {
    val segments = barSegments(minutesByType, availableMinutes)
    val planned = minutesByType.values.sum()
    val summary = buildString {
        append(TodoType.entries.filter { (minutesByType[it] ?: 0) > 0 }
            .joinToString(", ") { "${it.label} ${formatMinutes(minutesByType.getValue(it))}" }
            .ifEmpty { "Nothing planned" })
        val left = availableMinutes - planned
        append(if (left >= 0) ", ${formatMinutes(left)} left of ${formatMinutes(availableMinutes)}" else ", overbooked by ${formatMinutes(left)}")
    }
    val overbooked = planned > availableMinutes && availableMinutes > 0
    Row(
        modifier
            .fillMaxWidth()
            .height(height)
            .clip(RoundedCornerShape(height / 2))
            .background(trackColor())
            .border(
                if (overbooked) 2.dp else 1.dp,
                if (overbooked) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.outlineVariant,
                RoundedCornerShape(height / 2),
            )
            .semantics { contentDescription = summary },
    ) {
        segments.forEach { segment ->
            Box(
                Modifier
                    .weight(segment.fraction.coerceAtLeast(0.001f))
                    .fillMaxHeight()
                    .background(segment.type?.let { typeColor(it) } ?: trackColor()),
            )
        }
    }
}

/** "Need 2h · Have 1h · Want 30m · Left 3h", with colour dots matching the bar. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun BarLegend(minutesByType: Map<TodoType, Int>, leftMinutes: Int?) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.medium)) {
        TodoType.entries.filter { (minutesByType[it] ?: 0) > 0 }.forEach { type ->
            LegendItem(typeColor(type), "${type.name.lowercase().replaceFirstChar(Char::uppercase)} ${formatMinutes(minutesByType.getValue(type))}")
        }
        if (leftMinutes != null && leftMinutes > 0) {
            LegendItem(trackColor(), "Left ${formatMinutes(leftMinutes)}", outlined = true)
        }
    }
}

@Composable
private fun LegendItem(color: Color, text: String, outlined: Boolean = false) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(color)
                .then(if (outlined) Modifier.border(1.dp, MaterialTheme.colorScheme.outline, CircleShape) else Modifier),
        )
        Spacer(Modifier.width(HomeTheme.spacing.extraSmall))
        Text(text, style = MaterialTheme.typography.labelMedium)
    }
}

/**
 * Progress toward a weekly target: done time solid, still-planned time lighter, the rest empty.
 * Planned time never counts as progress; it only shows whether the week is on track.
 */
@Composable
internal fun TargetBar(color: Color, targetMinutes: Int, doneMinutes: Int, plannedMinutes: Int, modifier: Modifier = Modifier) {
    val total = maxOf(targetMinutes, doneMinutes + plannedMinutes).toFloat().coerceAtLeast(1f)
    val done = doneMinutes / total
    val planned = plannedMinutes / total
    val rest = (1f - done - planned).coerceAtLeast(0f)
    Column(modifier) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(10.dp)
                .clip(RoundedCornerShape(5.dp))
                .background(trackColor())
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(5.dp)),
        ) {
            if (done > 0f) Box(Modifier.weight(done).fillMaxHeight().background(color))
            if (planned > 0f) Box(Modifier.weight(planned).fillMaxHeight().background(color.copy(alpha = 0.35f)))
            if (rest > 0f) Spacer(Modifier.weight(rest))
        }
    }
}
