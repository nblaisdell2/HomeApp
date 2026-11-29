package com.nblaisdell.home.ui.screens.todo

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.outlined.CalendarToday
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.InputChipDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Date and time chips for the to-do sheet. Material3's DatePicker works in UTC-midnight millis,
 * so converting with the device zone would shift the day in New York (UTC-5); the helpers below
 * always use UTC and are pinned by DateTimeFieldsTest.
 */

internal fun utcMillisToDate(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneOffset.UTC).toLocalDate()

internal fun dateToUtcMillis(date: LocalDate): Long = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()

private val DATE_LABEL = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US)

/** A chip showing [value] (or [placeholder]); tapping opens a date picker, the x clears it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DateChip(
    placeholder: String,
    value: LocalDate?,
    onChange: (LocalDate?) -> Unit,
    modifier: Modifier = Modifier,
    clearable: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    ValueChip(
        text = value?.format(DATE_LABEL) ?: placeholder,
        icon = Icons.Outlined.CalendarToday,
        selected = value != null,
        onClick = { open = true },
        onClear = if (clearable && value != null) ({ onChange(null) }) else null,
        modifier = modifier,
    )
    if (open) DatePickerModal(value ?: LocalDate.now(), onPick = onChange, onDismiss = { open = false })
}

/** A date picker dialog starting on [initial]; [onPick] gets the chosen local date. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DatePickerModal(initial: LocalDate, onPick: (LocalDate) -> Unit, onDismiss: () -> Unit, confirmLabel: String = "OK") {
    val state = rememberDatePickerState(initialSelectedDateMillis = dateToUtcMillis(initial))
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onPick(utcMillisToDate(it)) }
                onDismiss()
            }) { Text(confirmLabel) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    ) {
        DatePicker(state = state)
    }
}

/** A chip showing a time of day; tapping opens a time picker, the x clears it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TimeChip(
    placeholder: String,
    value: LocalTime?,
    onChange: (LocalTime?) -> Unit,
    modifier: Modifier = Modifier,
    clearable: Boolean = true,
) {
    var open by remember { mutableStateOf(false) }
    ValueChip(
        text = value?.format(TIME) ?: placeholder,
        icon = Icons.Outlined.Schedule,
        selected = value != null,
        onClick = { open = true },
        onClear = if (clearable && value != null) ({ onChange(null) }) else null,
        modifier = modifier,
    )
    if (open) {
        val initial = value ?: LocalTime.of(9, 0)
        val state = rememberTimePickerState(initialHour = initial.hour, initialMinute = initial.minute)
        AlertDialog(
            onDismissRequest = { open = false },
            confirmButton = {
                TextButton(onClick = {
                    onChange(LocalTime.of(state.hour, state.minute))
                    open = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { open = false }) { Text("Cancel") } },
            text = { TimePicker(state = state) },
        )
    }
}

@Composable
private fun ValueChip(
    text: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    onClear: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    InputChip(
        selected = selected,
        onClick = onClick,
        label = { Text(text) },
        modifier = modifier,
        leadingIcon = { Icon(icon, contentDescription = null, Modifier.size(InputChipDefaults.IconSize)) },
        trailingIcon = onClear?.let { clear ->
            {
                Icon(
                    Icons.Filled.Close,
                    contentDescription = "Clear $text",
                    modifier = Modifier.size(InputChipDefaults.IconSize).clickable(onClick = clear),
                )
            }
        },
    )
}
