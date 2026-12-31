package com.nblaisdell.home.data.jira

import com.nblaisdell.home.data.jira.JiraStatusCategory.DONE
import com.nblaisdell.home.data.jira.JiraStatusCategory.TODO
import com.nblaisdell.home.data.local.JiraChoiceEntity
import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.TodoType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class NextStoryTest {
    private val today = LocalDate.of(2026, 12, 30)

    private fun issue(id: String, parent: String? = null, level: Int = 0, status: JiraStatusCategory = TODO, rank: String = id) =
        JiraIssueEntity(
            id = id, projectId = "1", key = "HOME-$id", title = "Issue $id", type = "Story", hierarchyLevel = level,
            status = "s", statusCategory = status, parentId = parent, rank = rank, url = "",
        )

    private fun epic(id: String, status: JiraStatusCategory = TODO) = issue(id, level = 1, status = status)
    private fun subtask(id: String, parent: String, status: JiraStatusCategory = TODO) = issue(id, parent, level = -1, status = status)

    private fun working(epicId: String, addedAt: Long? = null, snoozedUntil: LocalDate? = null, modifiedAt: Long = 1) =
        JiraChoiceEntity(epicId, JiraChoiceKind.EPIC, epicId, modifiedAt, lastAddedAt = addedAt, snoozedUntil = snoozedUntil)

    /** To-dos by issue id: the time it was completed, or null while it's open. */
    private fun progress(issues: List<JiraIssueEntity>, choices: List<JiraChoiceEntity>, todos: Map<String, Long?>) = epicProgress(
        issues, choices,
        todos.keys.map { TodoEntity(TodoIds.forJiraIssue(it), "t", TodoType.NEED, jiraIssueId = it, modifiedAt = 1) },
        todos.mapNotNull { (id, doneAt) ->
            val todoId = TodoIds.forJiraIssue(id)
            doneAt?.let {
                TodoOccurrenceEntity(TodoIds.occurrence(todoId, null), todoId, status = OccurrenceStatus.DONE, completedAt = it, modifiedAt = it)
            }
        },
    )

    private fun next(
        vararg issues: JiraIssueEntity, choices: List<JiraChoiceEntity> = listOf(working("a", addedAt = 1)),
        todos: Map<String, Long?> = emptyMap(), day: LocalDate = today,
    ) = nextStory(progress(issues.toList(), choices, todos), issues.toList(), day)?.issue?.id

    private val three = arrayOf(epic("a"), issue("3", "a"), issue("1", "a"), issue("2", "a"))

    @Test
    fun `finishing a story suggests the epic's first free one in backlog order`() {
        assertEquals("2", next(*three, todos = mapOf("1" to 5)))
        assertEquals("1", next(*three, todos = mapOf("3" to 5)))
    }

    @Test
    fun `it suggests after every finish, even with others still on the list`() {
        assertNull(next(*three, todos = mapOf("1" to null)))
        assertEquals("3", next(*three, todos = mapOf("1" to 5, "2" to null)))
    }

    @Test
    fun `adding one answers the suggestion until something else is finished`() {
        val added = listOf(working("a", addedAt = 6))
        assertNull(next(*three, choices = added, todos = mapOf("1" to 5, "2" to null)))
        assertEquals("3", next(*three, choices = added, todos = mapOf("1" to 5, "2" to 9)))
    }

    @Test
    fun `an epic with nothing on the list suggests its first story`() {
        assertEquals("1", next(*three, choices = listOf(working("a"))))
        // Added, then deleted again.
        assertEquals("1", next(*three, choices = listOf(working("a", addedAt = 9))))
    }

    @Test
    fun `issues on the list, done here or closed are never suggested`() {
        val issues = arrayOf(epic("a"), issue("1", "a"), issue("2", "a", status = DONE), issue("3", "a"), issue("4", "a"))
        assertEquals("4", next(*issues, todos = mapOf("1" to 5, "3" to null)))
        assertNull(next(*issues, todos = mapOf("1" to 5, "3" to 6, "4" to 7)))
    }

    @Test
    fun `finishing a subtask suggests the story's next one before earlier stories`() {
        val issues = arrayOf(epic("a"), issue("1", "a"), issue("2", "a"), subtask("21", "2"), subtask("22", "2", DONE), subtask("23", "2"))
        assertEquals("23", next(*issues, todos = mapOf("21" to 5)))
        val suggestion = nextStory(progress(issues.toList(), listOf(working("a")), mapOf("21" to 5)), issues.toList(), today)!!
        assertEquals("2", suggestion.story?.id)
        // With no subtasks left, on to the next story, not the one just worked through.
        assertEquals("1", next(*issues, todos = mapOf("21" to 5, "23" to 6)))
        assertNull(next(*issues, todos = mapOf("1" to 4, "21" to 5, "23" to 6)))
    }

    @Test
    fun `a story started through its subtasks offers the next one, not the whole story`() {
        val issues = arrayOf(epic("a"), issue("1", "a"), subtask("11", "1"), subtask("12", "1"), issue("2", "a"))
        assertEquals("1", next(*issues))
        assertEquals("12", next(*issues, todos = mapOf("11" to 5, "2" to 9)))
        // The whole story has a to-do, which covers its subtasks.
        assertEquals("2", next(*issues, todos = mapOf("1" to 5)))
    }

    @Test
    fun `a closed story still offers its open subtasks, as the picker does`() {
        assertEquals("11", next(epic("a"), issue("1", "a", status = DONE), subtask("11", "1"), issue("2", "a")))
    }

    @Test
    fun `not now holds an epic back until its day, even after another finish`() {
        val later = listOf(working("a", addedAt = 1, snoozedUntil = today.plusDays(1)))
        assertNull(next(*three, choices = later, todos = mapOf("1" to 5)))
        assertEquals("2", next(*three, choices = later, todos = mapOf("1" to 5), day = today.plusDays(1)))
    }

    @Test
    fun `the epic finished in most recently goes first, and not now lets the next one through`() {
        val issues = arrayOf(epic("a"), issue("1", "a"), issue("2", "a"), epic("b"), issue("3", "b"), issue("4", "b"), epic("c"), issue("5", "c"))
        val todos = mapOf<String, Long?>("1" to 5L, "3" to 8L)
        assertEquals("4", next(*issues, choices = listOf(working("a"), working("b"), working("c")), todos = todos))
        val later = working("b", snoozedUntil = today.plusDays(1))
        assertEquals("2", next(*issues, choices = listOf(working("a"), later, working("c")), todos = todos))
        assertEquals("5", next(*issues, choices = listOf(later, working("c")), todos = todos))
    }

    @Test
    fun `an epic I'm not working on suggests nothing`() {
        assertNull(next(*three, choices = emptyList(), todos = mapOf("1" to 5)))
        assertNull(next(*three, choices = listOf(working("a").copy(deleted = true)), todos = mapOf("1" to 5)))
    }

    @Test
    fun `an epic drops off when nothing is left, and returns with a new story`() {
        val choice = listOf(working("a", addedAt = 1))
        val issues = listOf(epic("a"), issue("1", "a"))
        fun state(all: List<JiraIssueEntity>, todos: Map<String, Long?>) = progress(all, choice, todos).single()

        assertTrue(state(issues, mapOf("1" to null)).working) // still to finish
        assertFalse(state(issues, mapOf("1" to 5)).working) // done here, though open in Jira
        assertTrue(state(issues + issue("2", "a"), mapOf("1" to 5)).working)
        assertEquals("2", next(*(issues + issue("2", "a")).toTypedArray(), todos = mapOf("1" to 5)))
    }

    @Test
    fun `an epic closed in Jira suggests nothing, but counts until its to-dos are done`() {
        val issues = listOf(epic("a", DONE), issue("1", "a"), issue("2", "a"))
        assertNull(next(*issues.toTypedArray(), todos = mapOf("1" to 5)))
        assertTrue(progress(issues, listOf(working("a")), mapOf("1" to null)).single().working)
        assertFalse(progress(issues, listOf(working("a")), mapOf("1" to 5)).single().working)
    }
}
