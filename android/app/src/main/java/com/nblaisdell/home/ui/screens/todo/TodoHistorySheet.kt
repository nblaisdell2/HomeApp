package com.nblaisdell.home.ui.screens.todo

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.SkipNext
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.formatMinutes
import com.nblaisdell.home.data.todo.localDate
import com.nblaisdell.home.ui.theme.HomeTheme
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val DAY = DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US)

/**
 * Completion history of one to-do (HOME-72): each occurrence that was done or skipped, newest
 * first. This is the record the weekly review and streaks will read later.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TodoHistorySheet(
    title: String,
    history: List<TodoOccurrenceEntity>,
    zone: ZoneId,
    onDismiss: () -> Unit,
) {
    val acted = history.filter { it.status != OccurrenceStatus.OPEN }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(bottom = HomeTheme.spacing.large)) {
            Text(
                "History: $title",
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = HomeTheme.spacing.large),
            )
            val done = acted.count { it.status == OccurrenceStatus.DONE }
            Text(
                "$done done, ${acted.size - done} skipped",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = HomeTheme.spacing.large, vertical = HomeTheme.spacing.small),
            )
            if (acted.isEmpty()) {
                Text(
                    "Nothing yet. Each time you finish or skip it, it's recorded here.",
                    modifier = Modifier.padding(HomeTheme.spacing.large),
                )
            }
            LazyColumn {
                items(acted, key = { it.id }) { row ->
                    val doneOn = row.completedAt?.let { localDate(it, zone) }
                    val day = row.occurrenceDate ?: doneOn
                    ListItem(
                        leadingContent = {
                            if (row.status == OccurrenceStatus.DONE) {
                                Icon(Icons.Outlined.CheckCircle, contentDescription = "Done", tint = MaterialTheme.colorScheme.primary)
                            } else {
                                Icon(Icons.Outlined.SkipNext, contentDescription = "Skipped")
                            }
                        },
                        headlineContent = { Text(day?.format(DAY) ?: "No date") },
                        supportingContent = {
                            Text(
                                when (row.status) {
                                    OccurrenceStatus.DONE -> listOfNotNull(
                                        doneOn?.takeIf { it != row.occurrenceDate }?.let { "Done ${it.format(DAY)}" } ?: "Done",
                                        row.spentMinutes?.let(::formatMinutes),
                                    ).joinToString(" · ")
                                    else -> "Skipped"
                                },
                            )
                        },
                    )
                }
            }
        }
    }
}
