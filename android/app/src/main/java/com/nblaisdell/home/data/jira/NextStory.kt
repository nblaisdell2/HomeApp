package com.nblaisdell.home.data.jira

import com.nblaisdell.home.data.local.JiraChoiceEntity
import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.todo.OccurrenceStatus
import java.time.LocalDate

/*
 * Which story to suggest next (HOME-93). Pure, so the rules are tested in NextStoryTest. Nothing
 * here is stored except the choice of epic, when one of its issues was last added, and "Not now";
 * the rest follows from the to-dos, so undoing a completion also takes back its suggestion.
 */

/** Where I am with one epic. */
data class EpicProgress(
    val epic: JiraIssueEntity,
    /** My choice to work on it; null when I'm not. */
    val choice: JiraChoiceEntity?,
    /** What to add next; null when every open issue has a to-do, or none are open. */
    val next: JiraIssueEntity?,
    val hasOpenTodo: Boolean,
    /** When a to-do from it was last completed. */
    val lastFinishedAt: Long?,
) {
    /** An epic with nothing left drops off the working list by itself, and returns when it gets new stories. */
    val hasMore: Boolean get() = next != null || hasOpenTodo
    val working: Boolean get() = choice != null && hasMore
}

/** The suggestion on the To-Do list. [story] is the parent when [issue] is a subtask. */
data class NextStory(val epic: JiraIssueEntity, val issue: JiraIssueEntity, val story: JiraIssueEntity? = null)

/** Progress on every epic in [issues], which are those of active projects. */
fun epicProgress(
    issues: Collection<JiraIssueEntity>,
    choices: Collection<JiraChoiceEntity>,
    todos: Collection<TodoEntity>,
    occurrences: Collection<TodoOccurrenceEntity>,
): List<EpicProgress> {
    val live = issues.filter { !it.deleted }
    val children = live.sortedWith(BACKLOG_ORDER).groupBy { it.parentId }
    val states = pickStates(todos, occurrences)
    val finishedAt = finishTimes(todos, occurrences)
    val chosen = choices.filter { it.kind == JiraChoiceKind.EPIC && !it.deleted }.associateBy { it.jiraId }

    return live.filter { it.hierarchyLevel > 0 }.map { epic ->
        val stories = children[epic.id].orEmpty().filter { it.hierarchyLevel == 0 }
        val members = stories + stories.flatMap { children[it.id].orEmpty() }
        val lastFinished = members.filter { it.id in finishedAt }.maxByOrNull { finishedAt.getValue(it.id) }
        EpicProgress(
            epic = epic,
            choice = chosen[epic.id],
            next = if (epic.isClosed) null else nextIssue(stories, children, states, lastFinished),
            hasOpenTodo = members.any { states[it.id] == PickState.ON_LIST },
            lastFinishedAt = lastFinished?.let { finishedAt.getValue(it.id) },
        )
    }
}

/**
 * The next open subtask of the story whose subtask was finished last, otherwise the first story in
 * backlog order that is free. A story I've started through its subtasks offers only those, and so
 * does a closed story that still has open ones.
 */
private fun nextIssue(
    stories: List<JiraIssueEntity>,
    children: Map<String?, List<JiraIssueEntity>>,
    states: Map<String, PickState>,
    lastFinished: JiraIssueEntity?,
): JiraIssueEntity? {
    fun free(issue: JiraIssueEntity) = !issue.isClosed && issue.id !in states

    // A story that has its own to-do covers its subtasks.
    fun nextSubtask(story: JiraIssueEntity) =
        if (story.id in states) null else children[story.id].orEmpty().firstOrNull(::free)

    val current = lastFinished?.takeIf { it.hierarchyLevel < 0 }?.let { subtask -> stories.firstOrNull { it.id == subtask.parentId } }
    current?.let(::nextSubtask)?.let { return it }
    return stories.firstNotNullOfOrNull { story ->
        val started = children[story.id].orEmpty().any { it.id in states }
        if (started || story.isClosed) nextSubtask(story) else story.takeIf(::free)
    }
}

/**
 * The one suggestion to show, or null. An epic is due once I've finished something since I last
 * added from it, or when none of its to-dos are open; "Not now" holds it back until its day comes.
 * The epic I finished something in most recently goes first.
 */
fun nextStory(progress: Collection<EpicProgress>, issues: Collection<JiraIssueEntity>, today: LocalDate): NextStory? {
    val due = progress.filter { epic ->
        val choice = epic.choice ?: return@filter false
        val snoozed = choice.snoozedUntil?.let { today < it } ?: false
        val finishedSince = (epic.lastFinishedAt ?: 0L) > (choice.lastAddedAt ?: 0L)
        epic.next != null && !snoozed && (finishedSince || !epic.hasOpenTodo)
    }
    val first = due.minWithOrNull(
        compareByDescending<EpicProgress> { it.lastFinishedAt ?: 0L }
            .thenByDescending { it.choice?.modifiedAt ?: 0L }
            .thenBy { it.epic.id },
    ) ?: return null
    val issue = first.next!!
    return NextStory(first.epic, issue, story = if (issue.hierarchyLevel < 0) issues.firstOrNull { it.id == issue.parentId } else null)
}

private val JiraIssueEntity.isClosed: Boolean get() = statusCategory == JiraStatusCategory.DONE

/** When each issue's to-do was completed, for the ones that are done. */
private fun finishTimes(todos: Collection<TodoEntity>, occurrences: Collection<TodoOccurrenceEntity>): Map<String, Long> {
    val rows = occurrences.associateBy { it.id }
    return buildMap {
        for (todo in todos) {
            val issueId = todo.jiraIssueId?.takeUnless { todo.deleted } ?: continue
            val row = rows[TodoIds.occurrence(todo.id, null)]?.takeUnless { it.deleted } ?: continue
            if (row.status == OccurrenceStatus.DONE) put(issueId, row.completedAt ?: 0L)
        }
    }
}
