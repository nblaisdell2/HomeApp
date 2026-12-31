package com.nblaisdell.home.data.jira

import com.nblaisdell.home.data.jira.JiraStatusCategory.DONE
import com.nblaisdell.home.data.jira.JiraStatusCategory.IN_PROGRESS
import com.nblaisdell.home.data.jira.JiraStatusCategory.TODO
import com.nblaisdell.home.data.local.JiraChoiceEntity
import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.data.local.JiraProjectSummary
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.repository.TODO_TITLE_MAX
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.TodoType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JiraPickerTest {
    private val home = JiraProjectSummary("1", "HOME", "Home", active = true)
    private val pulse = JiraProjectSummary("2", "PULSE", "Pulse", active = true)

    private fun issue(
        id: String, level: Int = 0, parent: String? = null, rank: String? = id, status: JiraStatusCategory = TODO,
        project: String = "1", title: String = "Issue $id", deleted: Boolean = false,
    ) = JiraIssueEntity(
        id = id, projectId = project, key = (if (project == "1") "HOME-" else "PULSE-") + id, title = title, type = "Story",
        hierarchyLevel = level, status = "s", statusCategory = status, parentId = parent, rank = rank, url = "", deleted = deleted,
    )

    private fun picker(
        vararg issues: JiraIssueEntity, query: String = "", working: Set<String> = emptySet(),
        states: Map<String, PickState> = emptyMap(), projects: List<JiraProjectSummary> = listOf(home, pulse), onlyEpic: String? = null,
    ): List<PickerProject> {
        val choices = working.map { JiraChoiceEntity(it, JiraChoiceKind.EPIC, it, modifiedAt = 1) }
        val epics = epicProgress(issues.toList(), choices, emptyList(), emptyList())
        return jiraPicker(projects, issues.toList(), epics, states, query, onlyEpic)
    }

    /** "epic: story, story(subtask subtask)" per epic of the first project. */
    private fun List<PickerProject>.outline() = first().epics.map { epic ->
        "${epic.epic?.id}: " + epic.issues.joinToString { row ->
            row.issue.id + if (row.subtasks.isEmpty()) "" else row.subtasks.joinToString(" ", "(", ")") { it.issue.id }
        }
    }

    @Test
    fun `groups by epic in backlog order, working epics first and no epic last`() {
        val result = picker(
            issue("30"), issue("22", parent = "b"), issue("21", parent = "b"), issue("11", parent = "a"), issue("41", parent = "c"),
            issue("a", level = 1, rank = "1"), issue("b", level = 1, rank = "2"), issue("c", level = 1, rank = "3"),
            working = setOf("c"),
        )
        assertEquals(listOf("c: 41", "a: 11", "b: 21, 22", "null: 30"), result.outline())
        assertEquals(listOf(true, false, false, false), result.first().epics.map { it.working })
        assertEquals(listOf(false, true, true, false), result.first().epics.map { it.canStart })
    }

    @Test
    fun `one epic can be shown alone, and searched`() {
        val issues = arrayOf(
            issue("a", level = 1), issue("b", level = 1), issue("1", parent = "a"), issue("2", parent = "b"),
            issue("21", level = -1, parent = "2"), issue("3", project = "2"),
        )
        val alone = picker(*issues, onlyEpic = "b")
        assertEquals(listOf("Home"), alone.map { it.project.name })
        assertEquals(listOf("b: 2(21)"), alone.outline())
        assertEquals(emptyList<PickerProject>(), picker(*issues, onlyEpic = "b", query = "HOME-1"))
        assertEquals(emptyList<PickerProject>(), picker(*issues, onlyEpic = "gone"))
    }

    @Test
    fun `only active projects show, and one with nothing to add still has its header`() {
        val result = picker(
            issue("1"), issue("2", project = "3"),
            projects = listOf(home, pulse, JiraProjectSummary("3", "OFF", "Off")),
        )
        assertEquals(listOf("Home", "Pulse"), result.map { it.project.name })
        assertTrue(result.last().epics.isEmpty())
    }

    @Test
    fun `closed and deleted issues are left out, along with epics that have nothing open`() {
        val result = picker(
            issue("a", level = 1), issue("b", level = 1),
            issue("1", parent = "a", status = IN_PROGRESS), issue("2", parent = "a", status = DONE),
            issue("3", parent = "a", deleted = true), issue("4", parent = "b", status = DONE),
            issue("11", level = -1, parent = "1"), issue("12", level = -1, parent = "1", status = DONE),
        )
        assertEquals(listOf("a: 1(11)"), result.outline())
        assertFalse(result.first().epics.single().issues.single().expanded)
    }

    @Test
    fun `a closed story with open subtasks shows them, already expanded`() {
        val row = picker(issue("1", status = DONE), issue("11", level = -1, parent = "1")).first().epics.single().issues.single()
        assertTrue(row.closed)
        assertTrue(row.expanded)
        assertEquals(listOf("11"), row.subtasks.map { it.issue.id })
    }

    @Test
    fun `an issue whose parent isn't here still shows`() {
        assertEquals(listOf("null: 1, 9"), picker(issue("1", parent = "gone"), issue("9", level = -1, parent = "gone")).outline())
    }

    @Test
    fun `search needs every word, in the key or title, in any case`() {
        val issues = arrayOf(issue("91", title = "Choose active projects"), issue("92", title = "Add Jira stories"))
        assertEquals(listOf("null: 92"), picker(*issues, query = " JIRA add ").outline())
        assertEquals(listOf("null: 92"), picker(*issues, query = "home-92").outline())
        assertEquals(listOf("null: 91"), picker(*issues, query = "91 choose").outline())
        assertEquals(emptyList<PickerProject>(), picker(*issues, query = "choose stories"))
    }

    @Test
    fun `a matching story keeps its subtasks, a matching subtask brings its story`() {
        val issues = arrayOf(
            issue("1", title = "Sign in"), issue("11", level = -1, parent = "1", title = "Google"),
            issue("12", level = -1, parent = "1", title = "Discord"),
        )
        val byStory = picker(*issues, query = "sign")
        assertEquals(listOf("null: 1(11 12)"), byStory.outline())
        assertFalse(byStory.first().epics.single().issues.single().expanded)
        val bySubtask = picker(*issues, query = "discord")
        assertEquals(listOf("null: 1(12)"), bySubtask.outline())
        assertTrue(bySubtask.first().epics.single().issues.single().expanded)
    }

    @Test
    fun `stories and subtasks are marked separately`() {
        val row = picker(
            issue("1"), issue("11", level = -1, parent = "1"), issue("12", level = -1, parent = "1"),
            states = mapOf("11" to PickState.ON_LIST, "12" to PickState.DONE_HERE),
        ).first().epics.single().issues.single()
        assertEquals(PickState.AVAILABLE, row.state)
        assertEquals(listOf(PickState.ON_LIST, PickState.DONE_HERE), row.subtasks.map { it.state })
    }

    @Test
    fun `an issue's state follows its to-do`() {
        fun todo(id: String, issueId: String?, deleted: Boolean = false) =
            TodoEntity(id = id, title = "t", type = TodoType.NEED, jiraIssueId = issueId, modifiedAt = 1, deleted = deleted)
        fun row(todoId: String, status: OccurrenceStatus, deleted: Boolean = false) =
            TodoOccurrenceEntity(TodoIds.occurrence(todoId, null), todoId, status = status, modifiedAt = 1, deleted = deleted)
        val states = pickStates(
            listOf(todo("a", "1"), todo("b", "2"), todo("c", "3"), todo("d", "4"), todo("e", "5", deleted = true), todo("f", null)),
            listOf(
                row("b", OccurrenceStatus.OPEN), row("c", OccurrenceStatus.DONE),
                row("d", OccurrenceStatus.DONE, deleted = true), row("e", OccurrenceStatus.DONE),
            ),
        )
        assertEquals(
            mapOf("1" to PickState.ON_LIST, "2" to PickState.ON_LIST, "3" to PickState.DONE_HERE, "4" to PickState.ON_LIST),
            states,
        )
    }

    @Test
    fun `titles that fit are kept, longer ones are cut at a word`() {
        assertEquals("Sync", shortenTitle(" Sync "))
        assertEquals("x".repeat(TODO_TITLE_MAX), shortenTitle("x".repeat(TODO_TITLE_MAX)))
        assertEquals("one two three…", shortenTitle("one two three four", max = 16))
        assertEquals("one two three…", shortenTitle("one two three four", max = 14))
        // One long word has nowhere better to cut.
        assertEquals("a bbbbbbb…", shortenTitle("a bbbbbbbbbbbbbbb", max = 10))
        assertTrue(shortenTitle("word ".repeat(51)).length <= TODO_TITLE_MAX)
    }

    @Test
    fun `cutting never splits an emoji`() {
        assertEquals("aaaa…", shortenTitle("aaaa😀bbbb", max = 6))
    }
}
