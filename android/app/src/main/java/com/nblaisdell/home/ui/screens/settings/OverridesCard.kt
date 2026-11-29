package com.nblaisdell.home.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.History
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nblaisdell.home.data.local.EnforcementPauseEntity
import com.nblaisdell.home.data.repository.OverrideLogEntry
import com.nblaisdell.home.data.repository.OverrideRepository
import com.nblaisdell.home.data.repository.PauseRepository
import com.nblaisdell.home.data.todo.OverrideKind
import com.nblaisdell.home.ui.components.SectionCard
import com.nblaisdell.home.ui.theme.HomeTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

/** One line in the log: an override (HOME-75) or a pause (HOME-88), ordered by [at]. */
sealed interface LogEntry {
    val at: Long

    data class Override(val entry: OverrideLogEntry) : LogEntry {
        override val at: Long get() = entry.override.overriddenAt
    }

    data class Pause(val pause: EnforcementPauseEntity) : LogEntry {
        override val at: Long get() = pause.startsAt
    }
}

@HiltViewModel
class OverridesViewModel @Inject constructor(overrides: OverrideRepository, pauses: PauseRepository) : ViewModel() {
    val recent: StateFlow<List<LogEntry>> =
        combine(overrides.recent(), pauses.pauses) { o, p ->
            (o.map(LogEntry::Override) + p.map(LogEntry::Pause)).sortedByDescending { it.at }.take(OverrideRepository.RECENT_LIMIT)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())
}

/**
 * The log of emergency overrides (HOME-75) and pauses (HOME-88), newest first, so both stay a
 * conscious exception. Lives here until there's a weekly review to show it in.
 */
@Composable
fun OverridesCard() {
    if (LocalInspectionMode.current) return
    val viewModel: OverridesViewModel = hiltViewModel()
    val recent by viewModel.recent.collectAsStateWithLifecycle()
    SectionCard(title = "Overrides & pauses", icon = Icons.Outlined.History) {
        if (recent.isEmpty()) {
            Text(
                "Nothing yet. Overriding an alarm or block, or pausing enforcement, is logged here with your reason.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        recent.forEach { entry ->
            when (entry) {
                is LogEntry.Override -> OverrideRow(entry.entry)
                is LogEntry.Pause -> PauseRow(entry.pause)
            }
        }
    }
}

@Composable
private fun PauseRow(pause: EnforcementPauseEntity) {
    Column {
        Text("Enforcement paused", style = MaterialTheme.typography.bodyLarge)
        Text(
            pauseDetails(pause.startsAt, pause.endsAt, pause.includeReminders, pause.deviceName, ZoneId.systemDefault()),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text("\u201C${pause.reason}\u201D", style = MaterialTheme.typography.bodyMedium)
    }
    Spacer(Modifier.height(HomeTheme.spacing.extraSmall))
}

@Composable
private fun OverrideRow(entry: OverrideLogEntry) {
    val o = entry.override
    Column {
        Text(entry.todoTitle ?: "A deleted to-do", style = MaterialTheme.typography.bodyLarge)
        Text(
            overrideDetails(o.overriddenAt, o.kind, o.deviceName, ZoneId.systemDefault()),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text("“${o.reason}”", style = MaterialTheme.typography.bodyMedium)
    }
    Spacer(Modifier.height(HomeTheme.spacing.extraSmall))
}

private val WHEN = DateTimeFormatter.ofPattern("EEE, MMM d, h:mm a", Locale.US)

/** "Mon, Nov 30, 6:00 PM to Wed, Dec 2, 6:00 AM · reminders too · phone". */
internal fun pauseDetails(startMillis: Long, endMillis: Long, includeReminders: Boolean, deviceName: String?, zone: ZoneId): String =
    listOfNotNull(
        "${Instant.ofEpochMilli(startMillis).atZone(zone).format(WHEN)} to ${Instant.ofEpochMilli(endMillis).atZone(zone).format(WHEN)}",
        if (includeReminders) "reminders too" else null,
        deviceName,
    ).joinToString(" · ")

/** "Sun, Nov 29, 2:40 PM · Alarm · phone". The device is unknown until the override has synced. */
internal fun overrideDetails(atMillis: Long, kind: OverrideKind, deviceName: String?, zone: ZoneId): String =
    listOfNotNull(
        Instant.ofEpochMilli(atMillis).atZone(zone).format(WHEN),
        if (kind == OverrideKind.ALARM) "Alarm" else "Blocking",
        deviceName,
    ).joinToString(" · ")
