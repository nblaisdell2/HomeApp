import type { PoolClient } from 'pg'
import { oneOffOccurrenceId } from '../lib/todo-ids.js'
import type { Todo } from '../schemas/todos.js'
import { CHANGE_LOCK_KEY } from './shopping-items.repository.js'
import { getOccurrence, upsertOccurrence } from './todo-occurrences.repository.js'

/**
 * Completes the open to-dos whose Jira issue is closed (HOME-92), the way a device would: the
 * estimate counts as time spent, and every step is checked. Each closing is handled once, so a
 * to-do that is reopened afterwards stays open until its issue is reopened and closed again.
 * jira_close_version records the completed row, so upsertOccurrence can tell such a reopening from
 * an edit made on a device that hadn't seen the completion yet.
 * Returns the newest occurrence written, for the change event. Run it after storeRefresh, in the
 * same transaction.
 */
export async function completeClosedTodos(
  client: PoolClient,
  now: Date,
): Promise<{ id: string; version: number } | null> {
  await client.query('SELECT pg_advisory_xact_lock($1)', [CHANGE_LOCK_KEY])

  await client.query(
    `UPDATE todos t SET jira_close_handled = false, jira_close_version = null
       FROM jira_issues i
      WHERE i.id = t.jira_issue_id AND t.jira_close_handled AND NOT i.deleted AND i.status_category <> 'done'`,
  )
  // Jira to-dos never repeat, so each has a single occurrence.
  const { rows } = await client.query<{ id: string; estimate_minutes: number | null; steps: Todo['steps'] }>(
    `UPDATE todos t SET jira_close_handled = true
       FROM jira_issues i
      WHERE i.id = t.jira_issue_id AND NOT t.jira_close_handled AND NOT i.deleted AND i.status_category = 'done'
        AND NOT t.deleted AND t.rec_freq IS NULL
     RETURNING t.id, t.estimate_minutes, t.steps`,
  )

  const setCloseVersion = (todoId: string, version: number) =>
    client.query('UPDATE todos SET jira_close_version = $2 WHERE id = $1', [todoId, version])

  let latest: { id: string; version: number } | null = null
  for (const todo of rows) {
    const id = oneOffOccurrenceId(todo.id)
    const existing = await getOccurrence(client, id)
    const live = existing && !existing.deleted ? existing : null
    if (live && live.status !== 'open') {
      await setCloseVersion(todo.id, live.version)
      continue
    }
    // Later than the row it replaces, even if that came from a device whose clock is ahead.
    const modifiedAt = new Date(Math.max(now.getTime(), existing ? Date.parse(existing.modifiedAt) + 1 : 0))
    const { occurrence } = await upsertOccurrence(client, id, {
      ...(live?.plannedDate ? { plannedDate: live.plannedDate } : {}),
      ...(live?.silencedAt ? { silencedAt: live.silencedAt } : {}),
      ...(live?.releasedAt ? { releasedAt: live.releasedAt } : {}),
      todoId: todo.id,
      status: 'done',
      completedAt: now.toISOString(),
      ...(todo.estimate_minutes != null ? { spentMinutes: todo.estimate_minutes } : {}),
      checkedStepIds: todo.steps.map((s) => s.id),
      modifiedAt: modifiedAt.toISOString(),
    })
    await setCloseVersion(todo.id, occurrence.version)
    if (!latest || occurrence.version > latest.version) latest = { id, version: occurrence.version }
  }
  return latest
}
