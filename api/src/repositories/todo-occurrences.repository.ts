import type { ClientBase, Pool, PoolClient } from 'pg'
import type { TodoOccurrence, TodoOccurrenceUpsert } from '../schemas/todos.js'
import { CHANGE_LOCK_KEY } from './shopping-items.repository.js'

type Db = Pool | ClientBase

interface Row {
  id: string
  todo_id: string
  occurrence_date: string | null
  status: TodoOccurrence['status']
  completed_at: Date | null
  planned_date: string | null
  spent_minutes: number | null
  checked_step_ids: string[]
  silenced_at: Date | null
  released_at: Date | null
  modified_at: Date
  deleted: boolean
  version: number
}

const COLUMNS =
  'id, todo_id, occurrence_date, status, completed_at, planned_date, spent_minutes, checked_step_ids, ' +
  'silenced_at, released_at, modified_at, deleted, version'

const toOccurrence = (r: Row): TodoOccurrence => ({
  id: r.id,
  todoId: r.todo_id,
  ...(r.occurrence_date != null ? { occurrenceDate: r.occurrence_date } : {}),
  status: r.status,
  ...(r.completed_at != null ? { completedAt: r.completed_at.toISOString() } : {}),
  ...(r.planned_date != null ? { plannedDate: r.planned_date } : {}),
  ...(r.spent_minutes != null ? { spentMinutes: r.spent_minutes } : {}),
  checkedStepIds: r.checked_step_ids,
  ...(r.silenced_at != null ? { silencedAt: r.silenced_at.toISOString() } : {}),
  ...(r.released_at != null ? { releasedAt: r.released_at.toISOString() } : {}),
  modifiedAt: r.modified_at.toISOString(),
  deleted: r.deleted,
  version: r.version,
})

/** Occurrences changed after `since` (including tombstones), oldest change first. */
export async function listOccurrenceChangesSince(db: Db, since: number, limit: number) {
  const { rows } = await db.query<Row>(
    `SELECT ${COLUMNS} FROM todo_occurrences WHERE version > $1 ORDER BY version LIMIT $2`,
    [since, limit + 1],
  )
  const hasMore = rows.length > limit
  const occurrences = rows.slice(0, limit).map(toOccurrence)
  const cursor = occurrences.length ? occurrences[occurrences.length - 1]!.version : since
  return { occurrences, cursor, hasMore }
}

/** One occurrence, deleted or not; null if nothing has happened to it yet. */
export async function getOccurrence(db: Db, id: string): Promise<TodoOccurrence | null> {
  const { rows } = await db.query<Row>(`SELECT ${COLUMNS} FROM todo_occurrences WHERE id = $1`, [id])
  return rows[0] ? toOccurrence(rows[0]) : null
}

/**
 * Last-write-wins upsert of one occurrence; see upsertItem. The exception: an "open" from a device
 * that hadn't seen a closed Jira issue complete the to-do is refused, however new it is (HOME-92).
 * Must run inside a transaction.
 */
export async function upsertOccurrence(
  client: PoolClient,
  id: string,
  input: TodoOccurrenceUpsert,
): Promise<{ applied: boolean; occurrence: TodoOccurrence }> {
  await client.query('SELECT pg_advisory_xact_lock($1)', [CHANGE_LOCK_KEY])

  if (input.status !== 'done' && !input.deleted && input.baseVersion !== undefined) {
    const completed = await client.query<Row>(
      `SELECT ${COLUMNS} FROM todo_occurrences
        WHERE id = $1 AND status = 'done' AND NOT deleted
          AND EXISTS (SELECT 1 FROM todos t WHERE t.id = todo_occurrences.todo_id AND t.jira_close_version > $2)`,
      [id, input.baseVersion],
    )
    if (completed.rows[0]) return { applied: false, occurrence: toOccurrence(completed.rows[0]) }
  }

  const written = await client.query<Row>(
    `INSERT INTO todo_occurrences (id, todo_id, occurrence_date, status, completed_at, planned_date,
                                   spent_minutes, checked_step_ids, modified_at, deleted, silenced_at, released_at)
     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12)
     ON CONFLICT (id) DO UPDATE
        SET todo_id = EXCLUDED.todo_id,
            occurrence_date = EXCLUDED.occurrence_date,
            status = EXCLUDED.status,
            completed_at = EXCLUDED.completed_at,
            planned_date = EXCLUDED.planned_date,
            spent_minutes = EXCLUDED.spent_minutes,
            checked_step_ids = EXCLUDED.checked_step_ids,
            silenced_at = EXCLUDED.silenced_at,
            released_at = EXCLUDED.released_at,
            modified_at = EXCLUDED.modified_at,
            deleted = EXCLUDED.deleted,
            version = nextval('change_seq')
      WHERE todo_occurrences.modified_at < EXCLUDED.modified_at
     RETURNING ${COLUMNS}`,
    [
      id,
      input.todoId,
      input.occurrenceDate ?? null,
      input.status,
      input.completedAt ?? null,
      input.plannedDate ?? null,
      input.spentMinutes ?? null,
      JSON.stringify(input.checkedStepIds),
      input.modifiedAt,
      input.deleted ?? false,
      input.silencedAt ?? null,
      input.releasedAt ?? null,
    ],
  )
  if (written.rows[0]) return { applied: true, occurrence: toOccurrence(written.rows[0]) }

  const current = await client.query<Row>(`SELECT ${COLUMNS} FROM todo_occurrences WHERE id = $1`, [id])
  return { applied: false, occurrence: toOccurrence(current.rows[0]!) }
}
