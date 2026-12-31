package com.nblaisdell.home.data.sync

import com.nblaisdell.home.data.jira.JiraChoiceKind
import com.nblaisdell.home.data.jira.JiraProblem
import com.nblaisdell.home.data.jira.JiraStatusCategory
import com.nblaisdell.home.data.local.JiraChoiceDao
import com.nblaisdell.home.data.local.JiraChoiceEntity
import com.nblaisdell.home.data.local.JiraDao
import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.data.local.JiraProjectEntity
import com.nblaisdell.home.data.local.JiraStatusEntity
import com.nblaisdell.home.data.local.SyncStateDao
import com.nblaisdell.home.data.local.TransactionRunner
import com.nblaisdell.home.data.remote.bodyOrThrow
import com.nblaisdell.home.data.remote.generated.api.JiraApi
import com.nblaisdell.home.data.remote.generated.model.JiraChoice
import com.nblaisdell.home.data.remote.generated.model.JiraChoiceUpsert
import com.nblaisdell.home.data.remote.generated.model.JiraIssue
import com.nblaisdell.home.data.remote.generated.model.JiraProject
import com.nblaisdell.home.data.remote.generated.model.JiraStatus
import java.time.LocalDate
import java.util.UUID
import com.nblaisdell.home.data.remote.generated.model.JiraChoiceKind as RemoteChoiceKind

/** Jira projects (HOME-90). Pull-only: the server reads them from Jira. */
internal class JiraProjectSync(
    private val api: JiraApi,
    private val dao: JiraDao,
    syncStateDao: SyncStateDao,
    transaction: TransactionRunner,
) : CursorPull<JiraProject>(syncStateDao, transaction, CURSOR) {
    override suspend fun store(server: JiraProject) = dao.upsertProject(server.toEntity())
    override suspend fun fetch(since: Long) =
        api.listJiraProjectChanges(since = since).bodyOrThrow().let { ChangePage(it.projects, it.cursor, it.hasMore) }

    companion object {
        const val CURSOR = "jira_projects.cursor"
    }
}

/** Issues of active projects, and issues to-dos link to. Pull-only. */
internal class JiraIssueSync(
    private val api: JiraApi,
    private val dao: JiraDao,
    syncStateDao: SyncStateDao,
    transaction: TransactionRunner,
) : CursorPull<JiraIssue>(syncStateDao, transaction, CURSOR) {
    override suspend fun store(server: JiraIssue) = dao.upsertIssue(server.toEntity())
    override suspend fun fetch(since: Long) =
        api.listJiraIssueChanges(since = since).bodyOrThrow().let { ChangePage(it.issues, it.cursor, it.hasMore) }

    companion object {
        const val CURSOR = "jira_issues.cursor"
    }
}

/** Active projects and working epics, chosen on a device. */
internal class JiraChoiceSync(
    private val api: JiraApi,
    private val dao: JiraChoiceDao,
    syncStateDao: SyncStateDao,
    transaction: TransactionRunner,
) : CursorSync<JiraChoiceEntity, JiraChoice>(syncStateDao, transaction, CURSOR) {
    override suspend fun pending() = dao.getPending()
    override fun JiraChoiceEntity.key() = id
    override fun JiraChoiceEntity.modified() = modifiedAt
    override suspend fun getLocal(id: String) = dao.getById(id)

    override suspend fun upload(local: JiraChoiceEntity): Uploaded<JiraChoice> {
        val result = api.upsertJiraChoice(UUID.fromString(local.id), local.toUpsert()).bodyOrThrow()
        return Uploaded(result.applied, result.choice)
    }

    override suspend fun markSynced(local: JiraChoiceEntity, server: JiraChoice) =
        dao.markSynced(local.id, local.modifiedAt, server.version)

    override suspend fun adopt(server: JiraChoice) = dao.upsert(server.toEntity())
    override suspend fun merge(local: JiraChoiceEntity?, server: JiraChoice) {
        if (local != null && keepLocal(local.pendingSync, local.modifiedAt, server.modifiedAt)) return
        dao.upsert(server.toEntity())
    }

    override fun JiraChoice.serverKey() = id.toString()
    override suspend fun fetch(since: Long) =
        api.listJiraChoiceChanges(since = since).bodyOrThrow().let { ChangePage(it.choices, it.cursor, it.hasMore) }

    companion object {
        const val CURSOR = "jira_choices.cursor"
    }
}

/** The server's Jira connection status: one small object, fetched whole on every sync. */
internal class JiraStatusSync(private val api: JiraApi, private val dao: JiraDao) : EntitySync {
    override suspend fun push() = Unit
    override suspend fun pull() = dao.putStatus(api.getJiraStatus().bodyOrThrow().toEntity())
}

internal fun JiraProject.toEntity() = JiraProjectEntity(id = id, key = key, name = name, url = url, deleted = deleted)

internal fun JiraIssue.toEntity() = JiraIssueEntity(
    id = id,
    projectId = projectId,
    key = key,
    title = title,
    type = type,
    hierarchyLevel = hierarchyLevel,
    status = status,
    statusCategory = JiraStatusCategory.valueOf(statusCategory.value.uppercase()),
    parentId = parentId,
    rank = rank,
    url = url,
    deleted = deleted,
)

internal fun JiraChoiceEntity.toUpsert() = JiraChoiceUpsert(
    kind = RemoteChoiceKind.entries.first { it.value == kind.name.lowercase() },
    jiraId = jiraId,
    modifiedAt = formatInstant(modifiedAt),
    deleted = deleted,
    lastAddedAt = lastAddedAt?.let(::formatInstant),
    snoozedUntil = snoozedUntil?.toString(),
)

internal fun JiraChoice.toEntity() = JiraChoiceEntity(
    id = id.toString(),
    kind = JiraChoiceKind.valueOf(kind.value.uppercase()),
    jiraId = jiraId,
    modifiedAt = parseInstant(modifiedAt),
    deleted = deleted,
    serverVersion = version,
    pendingSync = false,
    lastAddedAt = lastAddedAt?.let(::parseInstant),
    snoozedUntil = snoozedUntil?.let(LocalDate::parse),
)

internal fun JiraStatus.toEntity() = JiraStatusEntity(
    connected = connected,
    lastSuccessAt = lastSuccessAt?.let(::parseInstant),
    problem = problem?.let { JiraProblem.valueOf(it.value.uppercase()) },
)
