package com.nblaisdell.home.ui.screens.todo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.outlined.Checklist
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.nblaisdell.home.data.jira.JiraStatusCategory
import com.nblaisdell.home.data.jira.NextStory
import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.ui.components.SectionCard
import com.nblaisdell.home.ui.theme.HomeTheme

/** Suggests the next story of an epic I'm working on (HOME-93). Nothing is added until Add's sheet is saved. */
@Composable
internal fun NextStoryCard(
    next: NextStory,
    onAdd: () -> Unit,
    onPickAnother: () -> Unit,
    onNotNow: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuOpen by remember { mutableStateOf(false) }
    SectionCard(
        title = "Next in ${next.epic.title}",
        icon = Icons.Outlined.Checklist,
        modifier = modifier,
        trailing = {
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(Icons.Filled.MoreVert, contentDescription = "More options for ${next.epic.title}")
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text("Stop working on this epic") },
                        onClick = {
                            menuOpen = false
                            onStop()
                        },
                    )
                }
            }
        },
    ) {
        Column {
            Text(next.issue.title, style = MaterialTheme.typography.bodyLarge)
            Text(
                nextStoryDetails(next),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(HomeTheme.spacing.small)) {
            Button(onClick = onAdd) { Text("Add") }
            TextButton(onClick = onPickAnother) { Text("Pick another") }
            TextButton(onClick = onNotNow) { Text("Not now") }
        }
    }
}

/** "HOME-93 · To Do", or "HOME-94 · To Do · Part of HOME-93 Suggest the next story" for a subtask. */
internal fun nextStoryDetails(next: NextStory): String = listOfNotNull(
    next.issue.key,
    next.issue.status,
    next.story?.let { "Part of ${it.key} ${it.title}" },
).joinToString(" · ")

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun NextStoryCardPreview() {
    fun issue(id: String, title: String, level: Int) = JiraIssueEntity(
        id = id, projectId = "1", key = "HOME-$id", title = title, type = "Story", hierarchyLevel = level,
        status = "To Do", statusCategory = JiraStatusCategory.TODO, url = "",
    )
    HomeTheme {
        NextStoryCard(
            NextStory(issue("89", "E11 Jira Work Items", 1), issue("93", "Suggest the next story in an epic", 0)),
            onAdd = {}, onPickAnother = {}, onNotNow = {}, onStop = {},
        )
    }
}
