package com.nblaisdell.home.data.sync

import com.nblaisdell.home.data.jira.JiraChoiceKind
import com.nblaisdell.home.data.jira.JiraProblem
import com.nblaisdell.home.data.jira.JiraStatusCategory
import com.nblaisdell.home.data.local.JiraChoiceDao
import com.nblaisdell.home.data.local.JiraChoiceEntity
import com.nblaisdell.home.data.local.JiraDao
import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.data.local.JiraProjectEntity
import com.nblaisdell.home.data.local.JiraProjectSummary
import com.nblaisdell.home.data.local.JiraStatusEntity
import com.nblaisdell.home.data.local.SyncStateDao
import com.nblaisdell.home.data.local.SyncStateEntity
import com.nblaisdell.home.data.local.TransactionRunner
import com.nblaisdell.home.data.remote.generated.api.JiraApi
import com.nblaisdell.home.data.remote.generated.infrastructure.Serializer
import com.nblaisdell.home.data.remote.generated.model.JiraChoice
import com.nblaisdell.home.data.remote.generated.model.JiraChoiceChanges
import com.nblaisdell.home.data.remote.generated.model.JiraChoiceUpsert
import com.nblaisdell.home.data.remote.generated.model.JiraChoiceUpsertResult
import com.nblaisdell.home.data.remote.generated.model.JiraIssue
import com.nblaisdell.home.data.remote.generated.model.JiraIssueChanges
import com.nblaisdell.home.data.remote.generated.model.JiraProject
import com.nblaisdell.home.data.remote.generated.model.JiraProjectChanges
import com.nblaisdell.home.data.remote.generated.model.JiraStatus
import com.nblaisdell.home.data.todo.TodoType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import java.time.LocalDate
import java.util.UUID
import com.nblaisdell.home.data.remote.generated.model.JiraProblem as RemoteProblem
import com.nblaisdell.home.data.remote.generated.model.JiraStatusCategory as RemoteCategory

class JiraSyncTest {
    private val server = FakeJiraServer()
    private val dao = FakeJiraDao()
    private val choices = FakeChoiceDao()
    private val state = FakeSyncStateDao()
    private val engine = SyncEngine(
        listOf(
            JiraChoiceSync(server, choices, state, NoTransaction),
            JiraProjectSync(server, dao, state, NoTransaction),
            JiraIssueSync(server, dao, state, NoTransaction),
            JiraStatusSync(server, dao),
        ),
    )

    private fun issue(id: String, version: Long, deleted: Boolean = false) = JiraIssue(
        id = id, projectId = "10137", key = "HOME-$id", title = "Issue $id", type = "Story", hierarchyLevel = 0,
        status = "In Review", statusCategory = RemoteCategory.entries.first { it.value == "in_progress" },
        url = "https://example.atlassian.net/browse/HOME-$id", deleted = deleted, version = version,
        parentId = "12629", rank = "0|i005pp:",
    )

    @Test
    fun `pulls every page of projects and issues`() = runTest {
        server.projects += JiraProject("10137", "HOME", "Home", "https://example.atlassian.net/browse/HOME", false, 1)
        server.issues += (1..5).map { issue("$it", version = 10L + it) }

        assertEquals(SyncResult.Success, engine.sync())

        assertEquals("Home", dao.projects.getValue("10137").name)
        assertEquals(5, dao.issues.size)
        assertEquals(
            JiraIssueEntity(
                id = "1", projectId = "10137", key = "HOME-1", title = "Issue 1", type = "Story", hierarchyLevel = 0,
                status = "In Review", statusCategory = JiraStatusCategory.IN_PROGRESS, parentId = "12629",
                rank = "0|i005pp:", url = "https://example.atlassian.net/browse/HOME-1",
            ),
            dao.issues["1"],
        )
    }

    @Test
    fun `later syncs ask only for what changed, and take removals`() = runTest {
        server.issues += issue("1", version = 5)
        engine.sync()
        server.issues[0] = issue("1", version = 9, deleted = true)
        server.issueCursors.clear()

        engine.sync()

        assertEquals(listOf(5L), server.issueCursors)
        assertTrue(dao.issues.getValue("1").deleted)
    }

    @Test
    fun `uploads a choice and never overwrites a newer local one`() = runTest {
        val id = JiraChoiceEntity.idFor(JiraChoiceKind.PROJECT, "10137")
        choices.upsert(JiraChoiceEntity(id, JiraChoiceKind.PROJECT, "10137", modifiedAt = 2_000, pendingSync = true))
        engine.sync()
        assertEquals("project", server.choices.getValue(id).kind.value)
        assertFalse(choices.getById(id)!!.pendingSync)

        // Switched off on the other device.
        server.choices[id] = server.choices.getValue(id).copy(deleted = true, modifiedAt = formatInstant(3_000), version = 50)
        engine.sync()
        assertTrue(choices.getById(id)!!.deleted)

        // Switched on again here, before an older change from the server arrives.
        val newer = choices.getById(id)!!.copy(deleted = false, modifiedAt = 9_000, pendingSync = true)
        choices.upsert(newer)
        server.choices[id] = server.choices.getValue(id).copy(modifiedAt = formatInstant(4_000), version = 60)
        JiraChoiceSync(server, choices, state, NoTransaction).pull()
        assertEquals(newer, choices.getById(id))
    }

    @Test
    fun `an epic's suggestion timing survives the trip to the server and back`() = runTest {
        val id = JiraChoiceEntity.idFor(JiraChoiceKind.EPIC, "12629")
        val epic = JiraChoiceEntity(
            id, JiraChoiceKind.EPIC, "12629", modifiedAt = 2_000, pendingSync = true,
            lastAddedAt = 1_500, snoozedUntil = LocalDate.of(2026, 12, 31),
        )
        choices.upsert(epic)
        engine.sync()
        val sent = server.choices.getValue(id)
        assertEquals("2026-12-31", sent.snoozedUntil)
        assertEquals(epic.copy(serverVersion = sent.version, pendingSync = false), sent.toEntity())
    }

    @Test
    fun `keeps the server's Jira status`() = runTest {
        server.status = JiraStatus(
            connected = true, lastAttemptAt = formatInstant(9_000), lastSuccessAt = formatInstant(5_000),
            problem = RemoteProblem.entries.first { it.value == "rate_limited" },
        )
        engine.sync()
        assertEquals(JiraStatusEntity(connected = true, lastSuccessAt = 5_000, problem = JiraProblem.RATE_LIMITED), dao.status)

        server.status = JiraStatus(connected = false)
        engine.sync()
        assertEquals(JiraStatusEntity(connected = false), dao.status)
        assertNull(dao.status!!.problem)
    }

    @Test
    fun `reads the API's json`() {
        val json = Serializer.kotlinxSerializationJson
        val status = json.decodeFromString(JiraStatus.serializer(), """{"connected":true,"problem":"rate_limited"}""")
        assertEquals(JiraProblem.RATE_LIMITED, status.toEntity().problem)
        val issue = json.decodeFromString(
            JiraIssue.serializer(),
            """{"id":"1","projectId":"2","key":"HOME-1","title":"t","type":"Subtask","hierarchyLevel":-1,"status":"Doing",
               "statusCategory":"in_progress","url":"u","deleted":false,"version":7}""",
        )
        assertEquals(JiraStatusCategory.IN_PROGRESS, issue.toEntity().statusCategory)
    }

    /** Computed independently: uuid.UUID(bytes=md5(name).digest(), version=3) in Python. */
    @Test
    fun `choice ids are pinned, so both devices write the same row`() {
        assertEquals("6e6be29a-29e6-3487-ace8-cc6aeeeadcec", JiraChoiceEntity.idFor(JiraChoiceKind.PROJECT, "10137"))
        assertEquals("5ec801c9-5ecd-3321-9f05-36272958c982", JiraChoiceEntity.idFor(JiraChoiceKind.EPIC, "12629"))
    }

    private object NoTransaction : TransactionRunner {
        override suspend fun <T> invoke(block: suspend () -> T): T = block()
    }

    private class FakeJiraServer : JiraApi {
        val projects = mutableListOf<JiraProject>()
        val issues = mutableListOf<JiraIssue>()
        val choices = linkedMapOf<String, JiraChoice>()
        var status = JiraStatus(connected = true)
        val issueCursors = mutableListOf<Long>()
        private var version = 20L

        private fun <T> page(rows: List<T>, since: Long, version: (T) -> Long): Triple<List<T>, Long, Boolean> {
            val newer = rows.filter { version(it) > since }.sortedBy(version)
            val page = newer.take(2)
            return Triple(page, page.lastOrNull()?.let(version) ?: since, newer.size > page.size)
        }

        override suspend fun listJiraProjectChanges(since: Long, limit: Int): Response<JiraProjectChanges> {
            val (rows, cursor, more) = page(projects, since) { it.version }
            return Response.success(JiraProjectChanges(rows, cursor, more))
        }

        override suspend fun listJiraIssueChanges(since: Long, limit: Int): Response<JiraIssueChanges> {
            issueCursors += since
            val (rows, cursor, more) = page(issues, since) { it.version }
            return Response.success(JiraIssueChanges(rows, cursor, more))
        }

        override suspend fun listJiraChoiceChanges(since: Long, limit: Int): Response<JiraChoiceChanges> {
            val (rows, cursor, more) = page(choices.values.toList(), since) { it.version }
            return Response.success(JiraChoiceChanges(rows, cursor, more))
        }

        override suspend fun upsertJiraChoice(id: UUID, jiraChoiceUpsert: JiraChoiceUpsert): Response<JiraChoiceUpsertResult> {
            val u = jiraChoiceUpsert
            val row = JiraChoice(id, u.kind, u.jiraId, u.modifiedAt, u.deleted ?: false, ++version, u.lastAddedAt, u.snoozedUntil)
            choices[id.toString()] = row
            return Response.success(JiraChoiceUpsertResult(true, row))
        }

        override suspend fun getJiraStatus(): Response<JiraStatus> = Response.success(status)
        override suspend fun refreshJira(): Response<JiraStatus> = Response.success(status)
    }

    private class FakeJiraDao : JiraDao {
        val projects = mutableMapOf<String, JiraProjectEntity>()
        val issues = mutableMapOf<String, JiraIssueEntity>()
        var status: JiraStatusEntity? = null
        override suspend fun upsertProject(project: JiraProjectEntity) { projects[project.id] = project }
        override suspend fun upsertIssue(issue: JiraIssueEntity) { issues[issue.id] = issue }
        override suspend fun putStatus(status: JiraStatusEntity) { this.status = status }
        override fun observeProjects(): Flow<List<JiraProjectSummary>> = flowOf(emptyList())
        override fun observeActiveIssues(): Flow<List<JiraIssueEntity>> = flowOf(emptyList())
        override fun observeLinkedIssues(): Flow<List<JiraIssueEntity>> = flowOf(emptyList())
        override fun observeIssue(id: String): Flow<JiraIssueEntity?> = flowOf(issues[id])
        override suspend fun getIssue(id: String) = issues[id]
        override fun observeEpicChoices(): Flow<List<JiraChoiceEntity>> = flowOf(emptyList())
        override suspend fun lastTodoType(projectId: String): TodoType? = null
        override fun observeStatus(): Flow<JiraStatusEntity?> = flowOf(status)
    }

    private class FakeChoiceDao : JiraChoiceDao {
        private val rows = mutableMapOf<String, JiraChoiceEntity>()
        override suspend fun getById(id: String) = rows[id]
        override suspend fun getPending() = rows.values.filter { it.pendingSync }
        override suspend fun upsert(choice: JiraChoiceEntity) { rows[choice.id] = choice }
        override suspend fun markSynced(id: String, uploadedModifiedAt: Long, serverVersion: Long) {
            rows[id]?.takeIf { it.modifiedAt == uploadedModifiedAt }
                ?.let { rows[id] = it.copy(pendingSync = false, serverVersion = serverVersion) }
        }
    }

    private class FakeSyncStateDao : SyncStateDao {
        private val values = mutableMapOf<String, String>()
        override suspend fun get(key: String) = values[key]
        override suspend fun put(entity: SyncStateEntity) { values[entity.key] = entity.value }
        override suspend fun clear() = values.clear()
    }
}
