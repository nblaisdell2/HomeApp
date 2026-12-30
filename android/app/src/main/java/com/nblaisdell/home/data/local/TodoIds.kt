package com.nblaisdell.home.data.local

import com.nblaisdell.home.data.todo.BudgetScope
import java.time.LocalDate
import java.util.UUID

/**
 * Deterministic ids for rows both devices may create for the same thing. Two devices completing
 * the same occurrence, or setting Monday's hours, derive the same id and so write the same row;
 * last-write-wins then settles it, with no duplicates to merge (compare [LegacyStoreIds]).
 * Name-based (v3, MD5) UUIDs, pinned by TodoIdsTest. Changing a formula orphans existing rows.
 */
object TodoIds {
    /** The occurrence of [todoId] scheduled on [date], or the single occurrence of a one-off when null. */
    fun occurrence(todoId: String, date: LocalDate?): String =
        nameUuid("home-todo-occurrence:${todoId.lowercase()}:${date ?: "once"}")

    fun timeBudget(scope: BudgetScope, key: String): String =
        nameUuid("home-time-budget:${scope.name.lowercase()}:$key")

    /** The to-do made from a Jira issue (HOME-92). */
    fun forJiraIssue(issueId: String): String = nameUuid("home-jira-todo:$issueId")

    private fun nameUuid(name: String) = UUID.nameUUIDFromBytes(name.toByteArray(Charsets.UTF_8)).toString()
}
