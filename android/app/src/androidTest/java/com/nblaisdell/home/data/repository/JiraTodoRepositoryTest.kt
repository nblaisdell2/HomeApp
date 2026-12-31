package com.nblaisdell.home.data.repository

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nblaisdell.home.data.jira.JiraChoiceKind
import com.nblaisdell.home.data.jira.JiraStatusCategory
import com.nblaisdell.home.data.local.HomeDatabase
import com.nblaisdell.home.data.local.JiraChoiceEntity
import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.RoomTransactionRunner
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.sync.SyncScheduler
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.Today
import com.nblaisdell.home.data.todo.TodoType
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.LocalDate

/** Adding Jira issues as to-dos (HOME-92), against a real database. */
@RunWith(AndroidJUnit4::class)
class JiraTodoRepositoryTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, HomeDatabase::class.java).build()
    private val repository = JiraTodoRepository(
        db.todoDao(), db.todoOccurrenceDao(), db.plannedBlockDao(), db.jiraDao(), db.jiraChoiceDao(),
        RoomTransactionRunner(db), SyncScheduler(context), Today(Clock.systemDefaultZone()),
    )
    private val todoId = TodoIds.forJiraIssue("10")

    @Before
    fun issues() = runBlocking {
        issue("1", level = 1)
        issue("10", parent = "1")
        issue("100", level = -1, parent = "10")
        issue("20", project = "2")
    }

    @After
    fun close() = db.close()

    private suspend fun issue(id: String, level: Int = 0, parent: String? = null, project: String = "1", deleted: Boolean = false) =
        db.jiraDao().upsertIssue(
            JiraIssueEntity(
                id = id, projectId = project, key = "K-$id", title = "t", type = "Story", hierarchyLevel = level,
                status = "s", statusCategory = JiraStatusCategory.TODO, parentId = parent, url = "u", deleted = deleted,
            ),
        )

    private suspend fun workingEpics() = db.jiraDao().observeEpicChoices().first().map { it.jiraId }

    @Test
    fun addingSavesALinkedTodoAndMarksItsEpic() = runBlocking {
        assertTrue(repository.add("10", TodoDraft("Sync", TodoType.HAVE, estimateMinutes = 60)))
        val todo = db.todoDao().getById(todoId)!!
        assertEquals("10", todo.jiraIssueId)
        assertEquals(TodoType.HAVE, todo.type)
        assertEquals(60, todo.estimateMinutes)
        assertTrue(todo.pendingSync)
        assertEquals(listOf("1"), workingEpics())
        assertEquals(listOf("10"), db.jiraDao().observeLinkedIssues().first().map { it.id })
    }

    @Test
    fun aSubtaskMarksItsStorysEpic_andAnIssueWithoutOneMarksNothing() = runBlocking {
        repository.add("20", TodoDraft("No epic", TodoType.NEED))
        assertEquals(emptyList<String>(), workingEpics())
        repository.add("100", TodoDraft("Subtask", TodoType.NEED))
        assertEquals(listOf("1"), workingEpics())
    }

    @Test
    fun addingRecordsWhenOnTheEpic_andEndsItsSnooze() = runBlocking {
        val id = JiraChoiceEntity.idFor(JiraChoiceKind.EPIC, "1")
        db.jiraChoiceDao().upsert(
            JiraChoiceEntity(id, JiraChoiceKind.EPIC, "1", modifiedAt = 1, lastAddedAt = 1, snoozedUntil = LocalDate.of(2026, 12, 31)),
        )
        repository.add("100", TodoDraft("Subtask", TodoType.NEED))
        val epic = db.jiraDao().observeEpicChoices().first().single()
        assertTrue(epic.lastAddedAt!! > 1 && epic.modifiedAt > 1 && epic.pendingSync)
        assertNull(epic.snoozedUntil)

        // Turned down because it already has a to-do: nothing was added, so nothing is recorded.
        repository.add("100", TodoDraft("Again", TodoType.NEED))
        assertEquals(epic, db.jiraDao().observeEpicChoices().first().single())
    }

    @Test
    fun cannotBeAddedTwice() = runBlocking {
        assertTrue(repository.add("10", TodoDraft("First", TodoType.NEED)))
        assertFalse(repository.add("10", TodoDraft("Second", TodoType.NEED)))
        assertEquals(listOf("First"), db.todoDao().observeActive().first().map { it.title })
    }

    @Test
    fun addingOneWhoseTodoLostItsLinkRestoresTheLinkAndNothingElse() = runBlocking {
        repository.add("10", TodoDraft("Mine", TodoType.WANT, notes = "keep"))
        val unlinked = db.todoDao().getById(todoId)!!.copy(jiraIssueId = null, serverVersion = 7, pendingSync = false)
        db.todoDao().upsert(unlinked)

        assertFalse(repository.add("10", TodoDraft("Other", TodoType.NEED)))
        val todo = db.todoDao().getById(todoId)!!
        assertEquals(unlinked.copy(jiraIssueId = "10", modifiedAt = todo.modifiedAt, pendingSync = true), todo)
        assertTrue(todo.modifiedAt > unlinked.modifiedAt)
        assertEquals(listOf("10"), db.jiraDao().observeLinkedIssues().first().map { it.id })
    }

    @Test
    fun addingAgainAfterDeletingStartsAfresh() = runBlocking {
        repository.add("10", TodoDraft("Old", TodoType.NEED, notes = "old"))
        val old = db.todoDao().getById(todoId)!!
        val occurrenceId = TodoIds.occurrence(todoId, null)
        db.todoOccurrenceDao().upsert(TodoOccurrenceEntity(occurrenceId, todoId, status = OccurrenceStatus.DONE, modifiedAt = 5))
        db.plannedBlockDao().upsert(
            PlannedBlockEntity("block", todoId, date = LocalDate.of(2026, 12, 30), startMinute = 540, minutes = 60, modifiedAt = 5),
        )
        // In the saved typical week too: it would come back when filling a week from it.
        db.plannedBlockDao().upsert(
            PlannedBlockEntity("typical", todoId, template = true, weekday = 2, startMinute = 540, minutes = 60, modifiedAt = 5),
        )
        db.plannedBlockDao().upsert(
            PlannedBlockEntity("other", "another-todo", template = true, weekday = 2, startMinute = 600, minutes = 60, modifiedAt = 5),
        )
        db.todoDao().upsert(old.copy(deleted = true, serverVersion = 7, pendingSync = false))

        assertTrue(repository.add("10", TodoDraft("New", TodoType.WANT)))
        val todo = db.todoDao().getById(todoId)!!
        assertEquals("New", todo.title)
        assertNull(todo.notes)
        assertFalse(todo.deleted)
        assertTrue(todo.pendingSync)
        assertEquals(7L, todo.serverVersion)
        assertTrue(todo.modifiedAt > old.modifiedAt)
        val occurrence = db.todoOccurrenceDao().getById(occurrenceId)!!
        assertTrue(occurrence.deleted && occurrence.pendingSync && occurrence.modifiedAt > 5)
        for (id in listOf("block", "typical")) {
            val block = db.plannedBlockDao().getById(id)!!
            assertTrue(id, block.deleted && block.pendingSync && block.modifiedAt > 5)
        }
        assertEquals(listOf("other"), db.plannedBlockDao().getTemplate().map { it.id })
    }

    @Test
    fun typeDefaultsToTheLastOneUsedInThatProject() = runBlocking {
        assertEquals(TodoType.NEED, repository.defaultType("1"))
        repository.add("10", TodoDraft("a", TodoType.WANT))
        repository.add("100", TodoDraft("b", TodoType.HAVE))
        assertEquals(TodoType.HAVE, repository.defaultType("1"))
        assertEquals(TodoType.NEED, repository.defaultType("2"))
    }

    @Test
    fun activeIssuesFollowTheProjectSwitch_linkedOnesFollowTheTodo() = runBlocking {
        val choice = JiraChoiceEntity(
            JiraChoiceEntity.idFor(JiraChoiceKind.PROJECT, "1"), JiraChoiceKind.PROJECT, "1", modifiedAt = 1,
        )
        val dao = db.jiraDao()
        assertEquals(emptyList<String>(), dao.observeActiveIssues().first().map { it.id })
        db.jiraChoiceDao().upsert(choice)
        issue("11", deleted = true)
        assertEquals(setOf("1", "10", "100"), dao.observeActiveIssues().first().map { it.id }.toSet())
        db.jiraChoiceDao().upsert(choice.copy(deleted = true))
        assertEquals(emptyList<String>(), dao.observeActiveIssues().first().map { it.id })

        repository.add("20", TodoDraft("Linked", TodoType.NEED))
        issue("20", project = "2", deleted = true) // gone from Jira: the to-do still shows its key
        assertEquals(listOf("20"), dao.observeLinkedIssues().first().map { it.id })
        db.todoDao().upsert(db.todoDao().getById(TodoIds.forJiraIssue("20"))!!.copy(deleted = true))
        assertEquals(emptyList<String>(), dao.observeLinkedIssues().first().map { it.id })
    }
}
