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
import java.time.LocalDate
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

    /** The epics I chose to work on, including any with nothing left to do (HOME-93). */
    val epicChoices: Flow<List<JiraChoiceEntity>> = dao.observeEpicChoices()

    /** The issues that live to-dos were made from. */
    val linkedIssues: Flow<List<JiraIssueEntity>> = dao.observeLinkedIssues()

    fun issue(id: String): Flow<JiraIssueEntity?> = dao.observeIssue(id)

    /**
     * Switches a project on or off (HOME-91). Once that uploads, the server reads Jira right away
     * and its change event brings the issues here. Off removes them again, except those a to-do
     * links to. The project's epic choices are left alone, so they pick up again when it's back on.
     */
    suspend fun setProjectActive(projectId: String, active: Boolean) =
        change(JiraChoiceKind.PROJECT, projectId) { nextChoice(it, JiraChoiceKind.PROJECT, projectId, active) }

    /** Starts or stops working on an epic (HOME-93). Its to-dos stay either way. */
    suspend fun setWorkingOnEpic(epicId: String, working: Boolean) =
        change(JiraChoiceKind.EPIC, epicId) { nextChoice(it, JiraChoiceKind.EPIC, epicId, working) }

    /** Suggests nothing from this epic before [until], on either device; null suggests again right away. */
    suspend fun snoozeEpic(epicId: String, until: LocalDate?) =
        change(JiraChoiceKind.EPIC, epicId) { snoozed(it, until) }

    /** Saves what [next] makes of the current choice, unless that's null. */
    private suspend fun change(kind: JiraChoiceKind, jiraId: String, next: (JiraChoiceEntity?) -> JiraChoiceEntity?) {
        val changed = transaction {
            next(choiceDao.getById(JiraChoiceEntity.idFor(kind, jiraId)))?.also { choiceDao.upsert(it) } != null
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
    val row = current ?: newChoice(kind, jiraId)
    return row.copy(modifiedAt = nextModifiedAt(row.modifiedAt), deleted = !chosen, snoozedUntil = null, pendingSync = true)
}

/**
 * The row that records adding one of an epic's issues at [at] (HOME-93): I'm working on the epic,
 * and the next story can wait until I finish something again.
 */
internal fun epicAddedTo(current: JiraChoiceEntity?, epicId: String, at: Long): JiraChoiceEntity {
    val row = current ?: newChoice(JiraChoiceKind.EPIC, epicId)
    return row.copy(
        modifiedAt = nextModifiedAt(row.modifiedAt), deleted = false, lastAddedAt = at, snoozedUntil = null, pendingSync = true,
    )
}

/** The row that puts off an epic's suggestions, or null when I'm not working on it or nothing changes. */
internal fun snoozed(current: JiraChoiceEntity?, until: LocalDate?): JiraChoiceEntity? =
    current?.takeIf { !it.deleted && it.snoozedUntil != until }
        ?.copy(modifiedAt = nextModifiedAt(current.modifiedAt), snoozedUntil = until, pendingSync = true)

private fun newChoice(kind: JiraChoiceKind, jiraId: String) =
    JiraChoiceEntity(JiraChoiceEntity.idFor(kind, jiraId), kind, jiraId, modifiedAt = 0)
