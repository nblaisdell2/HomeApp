package com.nblaisdell.home.data.jira

import com.nblaisdell.home.data.local.JiraIssueEntity
import com.nblaisdell.home.data.local.JiraProjectSummary
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.repository.TODO_TITLE_MAX
import com.nblaisdell.home.data.todo.OccurrenceStatus

/*
 * What the "Add from Jira" picker shows (HOME-92). Pure, so the rules are tested in JiraPickerTest.
 *
 * - Open issues of active projects, by project, then epic, then backlog order. Epics I'm working
 *   on come first, and stories without an epic last.
 * - A closed story still shows while it has open subtasks, but only its subtasks can be added.
 */

/** Whether an issue already has a to-do. */
enum class PickState { AVAILABLE, ON_LIST, DONE_HERE }

/** One subtask, or a story, task or bug with its open [subtasks]. */
data class PickerIssue(
    val issue: JiraIssueEntity,
    val state: PickState = PickState.AVAILABLE,
    val subtasks: List<PickerIssue> = emptyList(),
    /** Its subtasks show without being asked for: they are what matched, or all it has to offer. */
    val expanded: Boolean = false,
) {
    val closed: Boolean get() = issue.statusCategory == JiraStatusCategory.DONE
}

/** An epic and its issues; [epic] is null for the issues without one. */
data class PickerEpic(
    val epic: JiraIssueEntity?,
    val working: Boolean,
    val issues: List<PickerIssue>,
    /** I'm not working on it, and it has something left to work on (HOME-93). */
    val canStart: Boolean = false,
)

data class PickerProject(val project: JiraProjectSummary, val epics: List<PickerEpic>)

internal val BACKLOG_ORDER = compareBy<JiraIssueEntity, String?>(nullsLast()) { it.rank }.thenBy { it.id }

/**
 * Groups [issues] for the picker. A blank [query] shows everything, including projects with
 * nothing to add. Otherwise every word must be in an issue's key or title: a matching story keeps
 * all its subtasks, and a matching subtask brings its story along. With [onlyEpic], just that
 * epic's issues are here (HOME-93).
 */
fun jiraPicker(
    projects: List<JiraProjectSummary>,
    issues: Collection<JiraIssueEntity>,
    epics: Collection<EpicProgress>,
    states: Map<String, PickState>,
    query: String = "",
    onlyEpic: String? = null,
): List<PickerProject> {
    val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    fun matches(issue: JiraIssueEntity) =
        words.all { issue.key.contains(it, ignoreCase = true) || issue.title.contains(it, ignoreCase = true) }

    fun pick(issue: JiraIssueEntity) = PickerIssue(issue, states[issue.id] ?: PickState.AVAILABLE)

    val progress = epics.associateBy { it.epic.id }
    val live = issues.filter { !it.deleted }
    val byId = live.associateBy { it.id }
    val (subtasks, stories) = live.filter { it.hierarchyLevel <= 0 }.partition { it.hierarchyLevel < 0 && it.parentId in byId }
    val openSubtasks = subtasks.filter { it.statusCategory != JiraStatusCategory.DONE }
        .sortedWith(BACKLOG_ORDER)
        .groupBy { it.parentId }

    fun row(story: JiraIssueEntity): PickerIssue? {
        val open = openSubtasks[story.id].orEmpty()
        val closed = story.statusCategory == JiraStatusCategory.DONE
        if (closed && open.isEmpty()) return null
        val storyMatches = matches(story)
        val shown = if (storyMatches) open else open.filter(::matches)
        if (!storyMatches && shown.isEmpty()) return null
        return pick(story).copy(subtasks = shown.map(::pick), expanded = closed || !storyMatches)
    }

    val rowsByProject = stories.filter { onlyEpic == null || it.parentId == onlyEpic }.sortedWith(BACKLOG_ORDER).mapNotNull(::row).groupBy { it.issue.projectId }
    return projects.filter { it.active }.mapNotNull { project ->
        val rows = rowsByProject[project.id].orEmpty()
        if (rows.isEmpty() && (words.isNotEmpty() || onlyEpic != null)) return@mapNotNull null
        val inProject = rows.groupBy { row -> row.issue.parentId?.let(byId::get)?.takeIf { it.hierarchyLevel > 0 } }
            .map { (epic, inEpic) ->
                val state = epic?.let { progress[it.id] }
                PickerEpic(epic, state?.working == true, inEpic, canStart = state != null && state.choice == null && state.hasMore)
            }
            .sortedWith(
                compareBy<PickerEpic> { it.epic == null }
                    .thenByDescending { it.working }
                    .thenBy(nullsLast(BACKLOG_ORDER)) { it.epic },
            )
        PickerProject(project, inProject)
    }
}

/** Which issues have a live to-do, and whether that to-do is done. */
fun pickStates(todos: Collection<TodoEntity>, occurrences: Collection<TodoOccurrenceEntity>): Map<String, PickState> {
    val rows = occurrences.associateBy { it.id }
    return todos.filter { !it.deleted && it.jiraIssueId != null }.associate { todo ->
        val done = rows[TodoIds.occurrence(todo.id, null)]?.takeUnless { it.deleted }?.status == OccurrenceStatus.DONE
        todo.jiraIssueId!! to if (done) PickState.DONE_HERE else PickState.ON_LIST
    }
}

/** [title] cut to fit a to-do, at a word where possible: Jira allows 255 characters. */
fun shortenTitle(title: String, max: Int = TODO_TITLE_MAX): String {
    val text = title.trim()
    if (text.length <= max) return text
    var cut = text.take(max - 1)
    if (cut.last().isHighSurrogate()) cut = cut.dropLast(1)
    // Only back up to a space that is near the end; one very long word is simply cut.
    val space = if (text[cut.length].isWhitespace()) cut.length else cut.lastIndexOf(' ')
    if (space > cut.length * 3 / 4) cut = cut.take(space)
    return cut.trimEnd() + "…"
}
