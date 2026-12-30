package com.nblaisdell.home.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nblaisdell.home.data.jira.JiraProblem
import com.nblaisdell.home.data.local.JiraProjectSummary
import com.nblaisdell.home.data.local.JiraStatusEntity
import com.nblaisdell.home.data.repository.JiraRepository
import com.nblaisdell.home.ui.components.SectionCard
import com.nblaisdell.home.ui.theme.HomeTheme
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import javax.inject.Inject

data class JiraUiState(
    val status: JiraStatusEntity? = null,
    val projects: List<JiraProjectSummary> = emptyList(),
    val refreshing: Boolean = false,
    /** The last "Refresh now" couldn't reach the Home server. */
    val serverUnreachable: Boolean = false,
)

@HiltViewModel
class JiraViewModel @Inject constructor(private val repository: JiraRepository) : ViewModel() {
    private val transient = MutableStateFlow(JiraUiState())

    val uiState: StateFlow<JiraUiState> =
        combine(repository.status, repository.projects, transient) { status, projects, t ->
            t.copy(status = status, projects = projects)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JiraUiState())

    fun setActive(projectId: String, active: Boolean) {
        viewModelScope.launch { repository.setProjectActive(projectId, active) }
    }

    fun refresh() {
        if (transient.value.refreshing) return
        viewModelScope.launch {
            transient.value = JiraUiState(refreshing = true)
            transient.value = JiraUiState(serverUnreachable = !repository.refresh())
        }
    }
}

/**
 * Whether the server can read Jira, how current the copy is, and why it stopped (HOME-90), and a
 * switch for each project I'm working on (HOME-91).
 */
@Composable
fun JiraCard() {
    if (LocalInspectionMode.current) return
    val viewModel: JiraViewModel = hiltViewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    JiraCardContent(state, onRefresh = viewModel::refresh, onSetActive = viewModel::setActive)
}

@Composable
private fun JiraCardContent(state: JiraUiState, onRefresh: () -> Unit, onSetActive: (String, Boolean) -> Unit) {
    val text = jiraStatusText(state.status, state.projects.size, ZoneId.systemDefault())
    SectionCard(title = "Jira", icon = Icons.Outlined.Checklist) {
        Text(
            text.summary,
            style = MaterialTheme.typography.bodyMedium,
            color = if (text.isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        text.updated?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (state.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (state.serverUnreachable) {
            Text(
                "Couldn't reach the Home server. Try again when you're online.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        if (state.status?.connected == true) {
            OutlinedButton(onClick = onRefresh, enabled = !state.refreshing) { Text("Refresh now") }
            if (state.projects.isNotEmpty()) JiraProjects(state.projects, state.status, onSetActive)
        }
    }
}

@Composable
private fun JiraProjects(
    projects: List<JiraProjectSummary>,
    status: JiraStatusEntity,
    onSetActive: (String, Boolean) -> Unit,
) {
    HorizontalDivider()
    Text(
        "Turn on the projects you're working on.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Column {
        projects.forEach { project ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.medium),
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(project.active, role = Role.Switch) { onSetActive(project.id, it) }
                    .heightIn(min = 56.dp)
                    .padding(vertical = HomeTheme.spacing.extraSmall),
            ) {
                Column(Modifier.weight(1f)) {
                    Text(project.name, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        jiraProjectText(project, status),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                // The whole row toggles, so the switch itself takes no clicks.
                Switch(checked = project.active, onCheckedChange = null)
            }
        }
    }
    // Below the list, so the rows don't move while switching.
    activeProjectsHint(projects.count { it.active })?.let {
        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal data class JiraStatusText(val summary: String, val updated: String? = null, val isError: Boolean = false)

private val WHEN = DateTimeFormatter.ofPattern("EEE, MMM d, h:mm a", Locale.US)

internal fun jiraStatusText(status: JiraStatusEntity?, projectCount: Int, zone: ZoneId): JiraStatusText {
    if (status == null) return JiraStatusText("Shows here once this device has synced with the server.")
    if (!status.connected) {
        return JiraStatusText("Not connected. Add the Jira site, email and API token to the server's settings.")
    }
    val updated = status.lastSuccessAt?.let { "Last updated ${Instant.ofEpochMilli(it).atZone(zone).format(WHEN)}" }
    val problem = when (status.problem) {
        null -> null
        JiraProblem.AUTH -> "Jira rejected the server's API token. It may have expired: create a new one and update the server's settings."
        JiraProblem.UNREACHABLE -> "The server can't reach Jira. It will keep trying."
        JiraProblem.RATE_LIMITED -> "Jira is limiting requests. The server will try again in about 15 minutes."
        JiraProblem.UNEXPECTED -> "Something went wrong reading Jira. The server's log has details."
    }
    return when {
        problem != null -> JiraStatusText(problem, updated, isError = true)
        updated == null -> JiraStatusText("Connected. Waiting for the first update.")
        else -> JiraStatusText("Connected. $projectCount ${if (projectCount == 1) "project" else "projects"} available.", updated)
    }
}

/** The line under a project's name: its key and, when it's on, its open issues or why there are none yet. */
internal fun jiraProjectText(project: JiraProjectSummary, status: JiraStatusEntity): String =
    if (project.active) "${project.key} · ${jiraIssuesText(project, status)}" else project.key

/** An active project's open issues, or why there are none yet. The picker shows it too (HOME-92). */
internal fun jiraIssuesText(project: JiraProjectSummary, status: JiraStatusEntity?): String {
    val readSinceChosen = (status?.lastSuccessAt ?: 0) >= (project.chosenAt ?: 0)
    return when {
        project.pendingSync -> "Waiting to sync"
        project.issueCount == 0 && !readSinceChosen ->
            if (status?.problem != null) "Issues not loaded yet" else "Loading issues…"
        project.openCount == 0 -> "No open issues"
        project.openCount == 1 -> "1 open issue"
        else -> "${project.openCount} open issues"
    }
}

private const val SUGGESTED_ACTIVE_PROJECTS = 3

/** A nudge, not a limit. */
internal fun activeProjectsHint(active: Int): String? =
    if (active <= SUGGESTED_ACTIVE_PROJECTS) null
    else "$active projects are active. Keeping it to two or three makes it easier to focus."

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun JiraCardPreview() {
    HomeTheme {
        JiraCardContent(
            JiraUiState(
                JiraStatusEntity(connected = true, lastSuccessAt = 1_798_490_400_000, problem = JiraProblem.AUTH),
                projects = listOf(
                    JiraProjectSummary("1", "SPOT", "Encore"),
                    JiraProjectSummary("2", "EV", "Evercent", active = true, issueCount = 111, openCount = 42),
                    JiraProjectSummary("3", "HOME", "Home", active = true, issueCount = 84, openCount = 31),
                    JiraProjectSummary("4", "PULSE", "Pulse", active = true, chosenAt = 1_798_490_500_000),
                    JiraProjectSummary("5", "STASH", "Stash", active = true, pendingSync = true),
                ),
            ),
            onRefresh = {},
            onSetActive = { _, _ -> },
        )
    }
}
