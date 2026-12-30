package com.nblaisdell.home.ui.screens.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.tooling.preview.Preview
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.nblaisdell.home.data.jira.JiraProblem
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
    val projectCount: Int = 0,
    val refreshing: Boolean = false,
    /** The last "Refresh now" couldn't reach the Home server. */
    val serverUnreachable: Boolean = false,
)

@HiltViewModel
class JiraViewModel @Inject constructor(private val repository: JiraRepository) : ViewModel() {
    private val transient = MutableStateFlow(JiraUiState())

    val uiState: StateFlow<JiraUiState> =
        combine(repository.status, repository.projectCount, transient) { status, projects, t ->
            t.copy(status = status, projectCount = projects)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), JiraUiState())

    fun refresh() {
        if (transient.value.refreshing) return
        viewModelScope.launch {
            transient.value = JiraUiState(refreshing = true)
            transient.value = JiraUiState(serverUnreachable = !repository.refresh())
        }
    }
}

/** Whether the server can read Jira, how current the copy is, and why it stopped (HOME-90). */
@Composable
fun JiraCard() {
    if (LocalInspectionMode.current) return
    val viewModel: JiraViewModel = hiltViewModel()
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    JiraCardContent(state, onRefresh = viewModel::refresh)
}

@Composable
private fun JiraCardContent(state: JiraUiState, onRefresh: () -> Unit) {
    val text = jiraStatusText(state.status, state.projectCount, ZoneId.systemDefault())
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
        }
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

@Preview(showBackground = true, widthDp = 400)
@Composable
private fun JiraCardPreview() {
    HomeTheme {
        JiraCardContent(
            JiraUiState(JiraStatusEntity(connected = true, lastSuccessAt = 1_798_490_400_000, problem = JiraProblem.AUTH)),
            onRefresh = {},
        )
    }
}
