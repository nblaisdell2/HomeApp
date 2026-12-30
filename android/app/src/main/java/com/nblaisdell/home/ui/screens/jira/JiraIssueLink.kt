package com.nblaisdell.home.ui.screens.jira

import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.OpenInNew
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.data.repository.JiraRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/** An issue's key, which opens it in Jira (HOME-92). Plain text once the issue is gone from Jira. */
@Composable
fun JiraKeyButton(issue: JiraIssueEntity, modifier: Modifier = Modifier, showIcon: Boolean = false) {
    val uriHandler = LocalUriHandler.current
    TextButton(
        // openUri throws when the device has no browser to open it with.
        onClick = { runCatching { uriHandler.openUri(issue.url) } },
        enabled = !issue.deleted,
        modifier = modifier.semantics { contentDescription = "Open ${issue.key} in Jira" },
    ) {
        Text(issue.key)
        if (showIcon) Icon(Icons.AutoMirrored.Outlined.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
    }
}

@HiltViewModel
class JiraIssueLinkViewModel @Inject constructor(private val repository: JiraRepository) : ViewModel() {
    fun issue(id: String) = repository.issue(id)
}

/** [JiraKeyButton] for an issue known only by its id. Empty until the issue has synced. */
@Composable
fun JiraIssueLink(issueId: String) {
    if (LocalInspectionMode.current) return
    val viewModel: JiraIssueLinkViewModel = hiltViewModel()
    val issue by remember(issueId) { viewModel.issue(issueId) }.collectAsStateWithLifecycle(null)
    issue?.let { JiraKeyButton(it, showIcon = true) }
}
