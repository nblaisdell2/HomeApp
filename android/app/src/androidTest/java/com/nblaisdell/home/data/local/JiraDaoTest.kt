package com.nblaisdell.home.data.local

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.nblaisdell.home.data.jira.JiraChoiceKind
import com.nblaisdell.home.data.jira.JiraStatusCategory
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JiraDaoTest {
    private val db = Room.inMemoryDatabaseBuilder(
        InstrumentationRegistry.getInstrumentation().targetContext,
        HomeDatabase::class.java,
    ).build()
    private val dao = db.jiraDao()

    @After
    fun close() = db.close()

    private suspend fun project(id: String, name: String, deleted: Boolean = false) =
        dao.upsertProject(JiraProjectEntity(id, key = "K$id", name = name, url = "u", deleted = deleted))

    private suspend fun choose(kind: JiraChoiceKind, jiraId: String, on: Boolean = true, pending: Boolean = false) =
        db.jiraChoiceDao().upsert(
            JiraChoiceEntity(
                JiraChoiceEntity.idFor(kind, jiraId), kind, jiraId, modifiedAt = 1_000, deleted = !on, pendingSync = pending,
            ),
        )

    private suspend fun issue(
        id: String,
        level: Int = 0,
        category: JiraStatusCategory = JiraStatusCategory.TODO,
        deleted: Boolean = false,
    ) = dao.upsertIssue(
        JiraIssueEntity(
            id = id, projectId = "1", key = "K1-$id", title = "t", type = "Story", hierarchyLevel = level,
            status = "s", statusCategory = category, url = "u", deleted = deleted,
        ),
    )

    @Test
    fun projectsAreListedAToZ_offUntilChosen() = runBlocking {
        project("1", "pulse")
        project("2", "Encore")
        project("3", "Stash")
        project("4", "Gone", deleted = true)
        choose(JiraChoiceKind.PROJECT, "1", pending = true)
        choose(JiraChoiceKind.PROJECT, "3", on = false)
        choose(JiraChoiceKind.EPIC, "2") // an epic that happens to share a project's id

        assertEquals(
            listOf(
                JiraProjectSummary("2", "K2", "Encore"),
                JiraProjectSummary("1", "K1", "pulse", active = true, chosenAt = 1_000, pendingSync = true),
                JiraProjectSummary("3", "K3", "Stash", active = false, chosenAt = 1_000),
            ),
            dao.observeProjects().first(),
        )
    }

    @Test
    fun openCountSkipsDoneEpicsAndSubtasks() = runBlocking {
        project("1", "Home")
        project("2", "Pulse")
        choose(JiraChoiceKind.PROJECT, "1")
        issue("10")
        issue("11", category = JiraStatusCategory.IN_PROGRESS)
        issue("12", category = JiraStatusCategory.DONE)
        issue("13", level = 1)
        issue("14", level = -1)
        issue("15", deleted = true)

        val (home, pulse) = dao.observeProjects().first()
        assertEquals(5, home.issueCount)
        assertEquals(2, home.openCount)
        assertEquals(0, pulse.issueCount)
        assertEquals(0, pulse.openCount)
    }
}
