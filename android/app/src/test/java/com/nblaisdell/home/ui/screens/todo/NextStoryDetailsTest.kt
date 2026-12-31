package com.nblaisdell.home.ui.screens.todo

import com.nblaisdell.home.data.jira.JiraStatusCategory
import com.nblaisdell.home.data.jira.NextStory
import com.nblaisdell.home.data.local.JiraIssueEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class NextStoryDetailsTest {
    private fun issue(id: String, title: String) = JiraIssueEntity(
        id = id, projectId = "1", key = "HOME-$id", title = title, type = "Story", hierarchyLevel = 0,
        status = "To Do", statusCategory = JiraStatusCategory.TODO, url = "",
    )

    @Test
    fun `a subtask says which story it belongs to`() {
        val story = NextStory(issue("89", "Jira"), issue("93", "Suggest the next story"))
        assertEquals("HOME-93 · To Do", nextStoryDetails(story))
        val subtask = NextStory(issue("89", "Jira"), issue("94", "The card"), story = issue("93", "Suggest the next story"))
        assertEquals("HOME-94 · To Do · Part of HOME-93 Suggest the next story", nextStoryDetails(subtask))
    }
}
