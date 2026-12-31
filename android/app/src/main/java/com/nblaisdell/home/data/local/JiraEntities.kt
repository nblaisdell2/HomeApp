package com.nblaisdell.home.data.local

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert
import com.nblaisdell.home.data.jira.JiraChoiceKind
import com.nblaisdell.home.data.jira.JiraProblem
import com.nblaisdell.home.data.jira.JiraStatusCategory
import com.nblaisdell.home.data.todo.TodoType
import kotlinx.coroutines.flow.Flow
import java.time.LocalDate
import java.util.UUID

/*
 * Jira work items (HOME-90). The server reads projects and issues from Jira; devices only pull
 * them, so those tables have no modified_at or pending_sync. Ids are Jira's own numeric ids.
 */

/** A project the server can see in Jira, active or not. */
@Entity(tableName = "jira_projects")
data class JiraProjectEntity(
    @PrimaryKey val id: String,
    val key: String,
    val name: String,
    val url: String,
    val deleted: Boolean = false,
)

/** An issue in an active project, or one a to-do links to ([TodoEntity.jiraIssueId]). */
@Entity(tableName = "jira_issues", indices = [Index("project_id"), Index("parent_id")])
data class JiraIssueEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "project_id") val projectId: String,
    val key: String,
    val title: String,
    /** Jira's name for the issue type, e.g. "Story". */
    val type: String,
    /** 1 = epic, 0 = story, task or bug, -1 = subtask. */
    @ColumnInfo(name = "hierarchy_level") val hierarchyLevel: Int,
    /** Jira's name for the status, e.g. "In Review". */
    val status: String,
    @ColumnInfo(name = "status_category") val statusCategory: JiraStatusCategory,
    /** A story's epic, or a subtask's story. */
    @ColumnInfo(name = "parent_id") val parentId: String? = null,
    /** Backlog position: `ORDER BY rank` gives Jira's order. */
    val rank: String? = null,
    val url: String,
    val deleted: Boolean = false,
)

/**
 * My choices: active projects and epics I'm working on. Synced like [StoreEntity], and kept apart
 * from the tables above so a refresh from Jira never changes them. Off = [deleted].
 */
@Entity(tableName = "jira_choices", indices = [Index("pending_sync")])
data class JiraChoiceEntity(
    /** From [idFor], so both devices write the same row. */
    @PrimaryKey val id: String,
    val kind: JiraChoiceKind,
    @ColumnInfo(name = "jira_id") val jiraId: String,
    @ColumnInfo(name = "modified_at") val modifiedAt: Long,
    val deleted: Boolean = false,
    @ColumnInfo(name = "server_version") val serverVersion: Long? = null,
    @ColumnInfo(name = "pending_sync") val pendingSync: Boolean = false,
    /** Epics only: when one of its issues was last added as a to-do (HOME-93). */
    @ColumnInfo(name = "last_added_at") val lastAddedAt: Long? = null,
    /** Epics only: nothing is suggested from it before this day ("Not now"). */
    @ColumnInfo(name = "snoozed_until") val snoozedUntil: LocalDate? = null,
) {
    companion object {
        /** Name-based like [TodoIds]; pinned by JiraSyncTest. Changing it orphans existing rows. */
        fun idFor(kind: JiraChoiceKind, jiraId: String): String =
            UUID.nameUUIDFromBytes("home-jira-choice:${kind.name.lowercase()}:$jiraId".toByteArray(Charsets.UTF_8)).toString()
    }
}

/** How the server's connection to Jira is doing. A single row, replaced on every sync. */
@Entity(tableName = "jira_status")
data class JiraStatusEntity(
    @PrimaryKey val id: Int = 0,
    /** False when the server has no Jira settings. */
    val connected: Boolean,
    @ColumnInfo(name = "last_success_at") val lastSuccessAt: Long? = null,
    /** Why the last refresh failed; null when it worked. */
    val problem: JiraProblem? = null,
)

/** A project with my choice for it and what this device has of its issues; see [JiraDao.observeProjects]. */
data class JiraProjectSummary(
    val id: String,
    val key: String,
    val name: String,
    val active: Boolean = false,
    /** When it was last switched on or off; null if never. */
    @ColumnInfo(name = "chosen_at") val chosenAt: Long? = null,
    /** The choice hasn't reached the server yet. */
    @ColumnInfo(name = "pending_sync") val pendingSync: Boolean = false,
    /** Every issue on this device, in any status. 0 = not loaded yet, or the project is empty. */
    @ColumnInfo(name = "issue_count") val issueCount: Int = 0,
    /** Stories, tasks and bugs that aren't done. */
    @ColumnInfo(name = "open_count") val openCount: Int = 0,
)

@Dao
interface JiraDao {
    @Upsert
    suspend fun upsertProject(project: JiraProjectEntity)

    @Upsert
    suspend fun upsertIssue(issue: JiraIssueEntity)

    @Upsert
    suspend fun putStatus(status: JiraStatusEntity)

    /**
     * Every project, A to Z. There is at most one choice per project ([JiraChoiceEntity.idFor]), so
     * the joins don't multiply the issue counts.
     */
    @Query(
        """SELECT p.id, p.`key`, p.name,
                  COALESCE(c.deleted = 0, 0) AS active,
                  c.modified_at AS chosen_at,
                  COALESCE(c.pending_sync, 0) AS pending_sync,
                  COUNT(i.id) AS issue_count,
                  COALESCE(SUM(i.hierarchy_level = 0 AND i.status_category != 'DONE'), 0) AS open_count
             FROM jira_projects p
             LEFT JOIN jira_choices c ON c.kind = 'PROJECT' AND c.jira_id = p.id
             LEFT JOIN jira_issues i ON i.project_id = p.id AND i.deleted = 0
            WHERE p.deleted = 0
            GROUP BY p.id
            ORDER BY p.name COLLATE NOCASE, p.`key`""",
    )
    fun observeProjects(): Flow<List<JiraProjectSummary>>

    /** Every issue in an active project, for the picker (HOME-92). */
    @Query(
        """SELECT i.* FROM jira_issues i
             JOIN jira_choices c ON c.kind = 'PROJECT' AND c.jira_id = i.project_id AND c.deleted = 0
            WHERE i.deleted = 0""",
    )
    fun observeActiveIssues(): Flow<List<JiraIssueEntity>>

    /** The issues that live to-dos were made from, even ones since deleted in Jira. */
    @Query(
        """SELECT * FROM jira_issues
            WHERE id IN (SELECT jira_issue_id FROM todos WHERE deleted = 0 AND jira_issue_id IS NOT NULL)""",
    )
    fun observeLinkedIssues(): Flow<List<JiraIssueEntity>>

    @Query("SELECT * FROM jira_issues WHERE id = :id")
    fun observeIssue(id: String): Flow<JiraIssueEntity?>

    @Query("SELECT * FROM jira_issues WHERE id = :id")
    suspend fun getIssue(id: String): JiraIssueEntity?

    /** The epics I chose to work on, including any with nothing left to do (HOME-93). */
    @Query("SELECT * FROM jira_choices WHERE kind = 'EPIC' AND deleted = 0")
    fun observeEpicChoices(): Flow<List<JiraChoiceEntity>>

    /** The type of the project's Jira to-do that was added or edited last, deleted ones included. */
    @Query(
        """SELECT t.type FROM todos t JOIN jira_issues i ON i.id = t.jira_issue_id
            WHERE i.project_id = :projectId ORDER BY t.modified_at DESC LIMIT 1""",
    )
    suspend fun lastTodoType(projectId: String): TodoType?

    /** Null until the first sync. */
    @Query("SELECT * FROM jira_status WHERE id = 0")
    fun observeStatus(): Flow<JiraStatusEntity?>
}

@Dao
interface JiraChoiceDao {
    @Query("SELECT * FROM jira_choices WHERE id = :id")
    suspend fun getById(id: String): JiraChoiceEntity?

    @Query("SELECT * FROM jira_choices WHERE pending_sync = 1")
    suspend fun getPending(): List<JiraChoiceEntity>

    @Upsert
    suspend fun upsert(choice: JiraChoiceEntity)

    /** Marks an uploaded choice as accepted, unless it was changed again meanwhile. */
    @Query(
        """UPDATE jira_choices SET pending_sync = 0, server_version = :serverVersion
           WHERE id = :id AND modified_at = :uploadedModifiedAt""",
    )
    suspend fun markSynced(id: String, uploadedModifiedAt: Long, serverVersion: Long)
}
