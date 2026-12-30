package com.nblaisdell.home.ui.screens.jira

import com.nblaisdell.home.data.jira.JiraStatusCategory
import com.nblaisdell.home.data.jira.PickState
import com.nblaisdell.home.data.jira.PickerIssue
import com.nblaisdell.home.data.local.JiraIssueEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class PickerDetailsTest {
    private fun row(state: PickState, category: JiraStatusCategory = JiraStatusCategory.TODO, subtasks: Int = 0): PickerIssue {
        val issue = JiraIssueEntity(
            id = "1", projectId = "1", key = "HOME-92", title = "t", type = "Story", hierarchyLevel = 0,
            status = "In Review", statusCategory = category, url = "",
        )
        return PickerIssue(issue, state, List(subtasks) { PickerIssue(issue) })
    }

    @Test
    fun `says what it is and whether it's already a to-do`() {
        assertEquals("HOME-92 · In Review", pickerDetails(row(PickState.AVAILABLE)))
        assertEquals("HOME-92 · In Review · 1 subtask · On your list", pickerDetails(row(PickState.ON_LIST, subtasks = 1)))
        assertEquals("HOME-92 · In Review · Done here, still open in Jira", pickerDetails(row(PickState.DONE_HERE)))
        assertEquals("HOME-92 · In Review · 2 subtasks", pickerDetails(row(PickState.DONE_HERE, JiraStatusCategory.DONE, subtasks = 2)))
    }
}
