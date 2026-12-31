package com.nblaisdell.home.data.repository

import com.nblaisdell.home.data.jira.JiraChoiceKind
import com.nblaisdell.home.data.jira.shortenTitle
import com.nblaisdell.home.data.local.JiraChoiceDao
import com.nblaisdell.home.data.local.JiraChoiceEntity
import com.nblaisdell.home.data.local.JiraDao
import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.data.local.PlannedBlockDao
import com.nblaisdell.home.data.local.TodoDao
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceDao
import com.nblaisdell.home.data.local.TransactionRunner
import com.nblaisdell.home.data.sync.SyncScheduler
import com.nblaisdell.home.data.todo.Today
import com.nblaisdell.home.data.todo.TodoType
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Adds Jira issues to the to-do list (HOME-92). An issue has at most one to-do, whose id comes
 * from the issue ([TodoIds.forJiraIssue]), so adding it on both devices while offline still makes
 * one row. Once added it's an ordinary to-do; the server completes it when its issue is closed.
 */
@Singleton
class JiraTodoRepository @Inject constructor(
    private val todoDao: TodoDao,
    private val occurrenceDao: TodoOccurrenceDao,
    private val blockDao: PlannedBlockDao,
    private val jiraDao: JiraDao,
    private val choiceDao: JiraChoiceDao,
    private val transaction: TransactionRunner,
    private val syncScheduler: SyncScheduler,
    private val today: Today,
) {
    /** The type of the Jira to-do last added or edited in this project, on either device. */
    suspend fun defaultType(projectId: String): TodoType = jiraDao.lastTodoType(projectId) ?: TodoType.NEED

    /** What the Add to-do sheet starts with for [issue]. */
    suspend fun draftFor(issue: JiraIssueEntity) = TodoDraft(shortenTitle(issue.title), defaultType(issue.projectId))

    /**
     * Adds [issueId] as a to-do and marks its epic as one I'm working on. False if it already has
     * a to-do, which is left as it is, except that a lost link to the issue is restored (an app
     * from before HOME-90 drops it when it edits the to-do). Adding it again after deleting its
     * to-do starts afresh: what happened to the old one, and its blocks on the plan and in the
     * typical week, are removed.
     */
    suspend fun add(issueId: String, draft: TodoDraft): Boolean {
        var changed = true
        val added = transaction {
            val id = TodoIds.forJiraIssue(issueId)
            val existing = todoDao.getById(id)
            fun after(previous: Long) = maxOf(nextModifiedAt(previous), today.millis())
            if (existing != null && !existing.deleted) {
                changed = existing.jiraIssueId != issueId
                if (changed) {
                    todoDao.upsert(existing.copy(jiraIssueId = issueId, modifiedAt = after(existing.modifiedAt), pendingSync = true))
                }
                return@transaction false
            }
            todoDao.upsert(
                TodoEntity(
                    id = id,
                    title = draft.title,
                    type = draft.type,
                    jiraIssueId = issueId,
                    modifiedAt = after(existing?.modifiedAt ?: 0),
                    serverVersion = existing?.serverVersion,
                ).withDraft(draft.copy(recurrence = null)),
            )
            if (existing != null) {
                occurrenceDao.getForTodo(id).forEach {
                    occurrenceDao.upsert(it.copy(deleted = true, modifiedAt = after(it.modifiedAt), pendingSync = true))
                }
                blockDao.getAllForTodo(id).forEach {
                    blockDao.upsert(it.copy(deleted = true, modifiedAt = after(it.modifiedAt), pendingSync = true))
                }
            }
            epicOf(issueId)?.let { epicId ->
                val current = choiceDao.getById(JiraChoiceEntity.idFor(JiraChoiceKind.EPIC, epicId))
                choiceDao.upsert(epicAddedTo(current, epicId, today.millis()))
            }
            true
        }
        if (changed) syncScheduler.requestSync()
        return added
    }

    /** A story's epic, or the epic of a subtask's story. */
    private suspend fun epicOf(issueId: String): String? {
        var issue = jiraDao.getIssue(issueId)
        repeat(MAX_PARENTS) {
            issue = issue?.parentId?.let { jiraDao.getIssue(it) } ?: return null
            if (issue.hierarchyLevel > 0) return issue.id
        }
        return null
    }

    private companion object {
        /** Subtask, story, epic. */
        const val MAX_PARENTS = 2
    }
}
