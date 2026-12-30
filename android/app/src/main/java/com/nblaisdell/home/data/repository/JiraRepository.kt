package com.nblaisdell.home.data.repository

import com.nblaisdell.home.data.jira.JiraChoiceKind
import com.nblaisdell.home.data.local.JiraChoiceDao
import com.nblaisdell.home.data.local.JiraChoiceEntity
import com.nblaisdell.home.data.local.JiraDao
import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.data.local.JiraProjectSummary
import com.nblaisdell.home.data.local.JiraStatusEntity
import com.nblaisdell.home.data.local.TransactionRunner
import com.nblaisdell.home.data.remote.ApiException
import com.nblaisdell.home.data.remote.bodyOrThrow
import com.nblaisdell.home.data.remote.generated.api.JiraApi
import com.nblaisdell.home.data.sync.SyncCoordinator
import com.nblaisdell.home.data.sync.SyncScheduler
import com.nblaisdell.home.data.sync.toEntity
import kotlinx.coroutines.flow.Flow
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Jira projects and issues (HOME-90). The server reads them from Jira about every 15 minutes and
 * this device syncs its copy, so everything here works offline and the Jira token stays on the
 * server.
 */
@Singleton
class JiraRepository @Inject constructor(
    private val api: JiraApi,
    private val dao: JiraDao,
    private val choiceDao: JiraChoiceDao,
    private val transaction: TransactionRunner,
    private val sync: SyncCoordinator,
    private val syncScheduler: SyncScheduler,
) {
    /** Null until the first sync. */
    val status: Flow<JiraStatusEntity?> = dao.observeStatus()

    /** Every project, A to Z, active or not. */
    val projects: Flow<List<JiraProjectSummary>> = dao.observeProjects()

    /** Every issue in an active project (HOME-92). */
    val activeIssues: Flow<List<JiraIssueEntity>> = dao.observeActiveIssues()

    /** Ids of the epics I'm working on. */
    val workingEpics: Flow<List<String>> = dao.observeWorkingEpics()

    /** The issues that live to-dos were made from. */
    val linkedIssues: Flow<List<JiraIssueEntity>> = dao.observeLinkedIssues()

    fun issue(id: String): Flow<JiraIssueEntity?> = dao.observeIssue(id)

    /**
     * Switches a project on or off (HOME-91). Once that uploads, the server reads Jira right away
     * and its change event brings the issues here. Off removes them again, except those a to-do
     * links to. The project's epic choices are left alone, so they pick up again when it's back on.
     */
    suspend fun setProjectActive(projectId: String, active: Boolean) {
        val changed = transaction {
            val current = choiceDao.getById(JiraChoiceEntity.idFor(JiraChoiceKind.PROJECT, projectId))
            nextChoice(current, JiraChoiceKind.PROJECT, projectId, active)?.also { choiceDao.upsert(it) } != null
        }
        if (changed) syncScheduler.requestSync()
    }

    /**
     * Asks the server to read Jira now, then syncs the result. False if the server couldn't be
     * reached; a problem between the server and Jira shows in [status] instead.
     */
    suspend fun refresh(): Boolean = try {
        dao.putStatus(api.refreshJira().bodyOrThrow().toEntity())
        sync.syncNow()
        true
    } catch (e: IOException) {
        false
    } catch (e: ApiException) {
        false
    }
}

/** The row that records [chosen], or null when [current] already says so. */
internal fun nextChoice(
    current: JiraChoiceEntity?,
    kind: JiraChoiceKind,
    jiraId: String,
    chosen: Boolean,
): JiraChoiceEntity? {
    val isChosen = current != null && !current.deleted
    if (isChosen == chosen) return null
    val row = current ?: JiraChoiceEntity(JiraChoiceEntity.idFor(kind, jiraId), kind, jiraId, modifiedAt = 0)
    return row.copy(modifiedAt = nextModifiedAt(row.modifiedAt), deleted = !chosen, pendingSync = true)
}
