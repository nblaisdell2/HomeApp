package com.nblaisdell.home.ui.screens.todo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import com.nblaisdell.home.data.todo.Frequency
import com.nblaisdell.home.data.todo.Recurrence
import com.nblaisdell.home.data.todo.describe
import com.nblaisdell.home.data.todo.hasDay
import com.nblaisdell.home.data.todo.shortName
import com.nblaisdell.home.ui.theme.HomeTheme
import java.time.DayOfWeek
import java.time.LocalDate

/** "Doesn't repeat" plus the three frequencies, in the order the picker shows them. */
private val OPTIONS = listOf<Frequency?>(null, Frequency.DAILY, Frequency.WEEKLY, Frequency.MONTHLY)

private fun Frequency?.label() = when (this) {
    null -> "Once"
    Frequency.DAILY -> "Daily"
    Frequency.WEEKLY -> "Weekly"
    Frequency.MONTHLY -> "Monthly"
}

/**
 * The repeat rule (HOME-72): daily, specific weekdays, every N days/weeks/months, or monthly on
 * a day. Changing the pattern of an existing rule restarts it from today, so the new schedule
 * doesn't reach back and mark old days as missed.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RecurrencePicker(rule: Recurrence?, today: LocalDate, onChange: (Recurrence?) -> Unit) {
    fun changePattern(next: Recurrence) = onChange(next.copy(startsOn = maxOf(next.startsOn, today)))

    Column(verticalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small)) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            OPTIONS.forEachIndexed { index, freq ->
                SegmentedButton(
                    selected = rule?.freq == freq,
                    onClick = {
                        when {
                            freq == null -> onChange(null)
                            rule?.freq != freq -> changePattern(
                                Recurrence(
                                    freq = freq,
                                    weekdays = if (freq == Frequency.WEEKLY) Recurrence.bit(today.dayOfWeek) else 0,
                                    monthDay = if (freq == Frequency.MONTHLY) today.dayOfMonth else null,
                                    startsOn = today,
                                    carryOver = rule?.carryOver ?: false,
                                ),
                            )
                        }
                    },
                    shape = SegmentedButtonDefaults.itemShape(index, OPTIONS.size),
                ) { Text(freq.label()) }
            }
        }
        if (rule == null) return@Column

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Every", style = MaterialTheme.typography.bodyLarge)
            OutlinedTextField(
                value = rule.interval.toString(),
                onValueChange = { text ->
                    text.filter(Char::isDigit).take(3).toIntOrNull()?.takeIf { it >= 1 }
                        ?.let { changePattern(rule.copy(interval = it)) }
                },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.width(HomeTheme.spacing.extraLarge * 2 + HomeTheme.spacing.medium),
            )
            Text(
                when (rule.freq) {
                    Frequency.DAILY -> if (rule.interval == 1) "day" else "days"
                    Frequency.WEEKLY -> if (rule.interval == 1) "week" else "weeks"
                    Frequency.MONTHLY -> if (rule.interval == 1) "month" else "months"
                },
                style = MaterialTheme.typography.bodyLarge,
            )
        }

        when (rule.freq) {
            Frequency.WEEKLY -> FlowRow(horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.extraSmall)) {
                DayOfWeek.entries.forEach { day ->
                    val on = rule.hasDay(day)
                    FilterChip(
                        selected = on,
                        onClick = {
                            val mask = rule.weekdays xor Recurrence.bit(day)
                            if (mask != 0) changePattern(rule.copy(weekdays = mask))
                        },
                        label = { Text(day.shortName()) },
                    )
                }
            }
            Frequency.MONTHLY -> Row(verticalAlignment = Alignment.CenterVertically) {
                Text("On day", style = MaterialTheme.typography.bodyLarge)
                OutlinedTextField(
                    value = (rule.monthDay ?: today.dayOfMonth).toString(),
                    onValueChange = { text ->
                        text.filter(Char::isDigit).take(2).toIntOrNull()?.takeIf { it in 1..31 }
                            ?.let { changePattern(rule.copy(monthDay = it)) }
                    },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.width(HomeTheme.spacing.extraLarge * 2 + HomeTheme.spacing.medium),
                )
                if ((rule.monthDay ?: 0) > 28) {
                    Text("(last day in shorter months)", style = MaterialTheme.typography.bodySmall)
                }
            }
            Frequency.DAILY -> Unit
        }

        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small),
            verticalArrangement = Arrangement.Center,
        ) {
            DateChip("Starts", rule.startsOn, { it?.let { d -> onChange(rule.copy(startsOn = d)) } }, clearable = false)
            DateChip("No end date", rule.endsOn, { onChange(rule.copy(endsOn = it)) })
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Carry over until done", style = MaterialTheme.typography.bodyLarge)
                Text(
                    if (rule.carryOver) "A missed one stays overdue until you finish or skip it."
                    else "A missed one is dropped when the next one comes round.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(checked = rule.carryOver, onCheckedChange = { onChange(rule.copy(carryOver = it)) })
        }
        Text(rule.describe(), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
    }
}
