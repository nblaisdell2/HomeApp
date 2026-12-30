import type { ClientBase, Pool, PoolClient } from 'pg'
import type { Todo, TodoUpsert } from '../schemas/todos.js'
import { CHANGE_LOCK_KEY } from './shopping-items.repository.js'

type Db = Pool | ClientBase
type Recurrence = NonNullable<Todo['recurrence']>

interface Row {
  id: string
  title: string
  type: Todo['type']
  notes: string | null
  due_date: string | null
  due_time: string | null
  estimate_minutes: number | null
  enforcement: Todo['enforcement']
  enforce_start: string | null
  enforce_end: string | null
  dismiss_delay_seconds: number | null
  rec_freq: Recurrence['freq'] | null
  rec_interval: number | null
  rec_weekdays: number | null
  rec_month_day: number | null
  rec_starts_on: string | null
  rec_ends_on: string | null
  rec_carry_over: boolean
  weekly_target_minutes: number | null
  steps: Todo['steps']
  jira_issue_id: string | null
  modified_at: Date
  deleted: boolean
  version: number
}

const COLUMNS =
  'id, title, type, notes, due_date, due_time, estimate_minutes, enforcement, enforce_start, enforce_end, ' +
  'dismiss_delay_seconds, ' +
  'rec_freq, rec_interval, rec_weekdays, rec_month_day, rec_starts_on, rec_ends_on, rec_carry_over, ' +
  'weekly_target_minutes, steps, jira_issue_id, modified_at, deleted, version'

/** Copies a nullable column into an optional field, leaving the field out when null. */
function opt<K extends string, V>(key: K, value: V | null): { [P in K]?: V } {
  return (value != null ? { [key]: value } : {}) as { [P in K]?: V }
}

function toRecurrence(r: Row): Recurrence | undefined {
  if (r.rec_freq == null) return undefined
  return {
    freq: r.rec_freq,
    interval: r.rec_interval ?? 1,
    ...opt('weekdays', r.rec_weekdays),
    ...opt('monthDay', r.rec_month_day),
    startsOn: r.rec_starts_on!,
    ...opt('endsOn', r.rec_ends_on),
    carryOver: r.rec_carry_over,
  }
}

function toTodo(r: Row): Todo {
  const recurrence = toRecurrence(r)
  return {
    id: r.id,
    title: r.title,
    type: r.type,
    ...opt('notes', r.notes),
    ...opt('dueDate', r.due_date),
    ...opt('dueTime', r.due_time),
    ...opt('estimateMinutes', r.estimate_minutes),
    enforcement: r.enforcement,
    ...opt('enforceStart', r.enforce_start),
    ...opt('enforceEnd', r.enforce_end),
    ...opt('dismissDelaySeconds', r.dismiss_delay_seconds),
    ...(recurrence ? { recurrence } : {}),
    ...opt('weeklyTargetMinutes', r.weekly_target_minutes),
    steps: r.steps,
    ...opt('jiraIssueId', r.jira_issue_id),
    modifiedAt: r.modified_at.toISOString(),
    deleted: r.deleted,
    version: r.version,
  }
}

/** To-dos changed after `since` (including tombstones), oldest change first. */
export async function listTodoChangesSince(db: Db, since: number, limit: number) {
  const { rows } = await db.query<Row>(
    `SELECT ${COLUMNS} FROM todos WHERE version > $1 ORDER BY version LIMIT $2`,
    [since, limit + 1],
  )
  const hasMore = rows.length > limit
  const todos = rows.slice(0, limit).map(toTodo)
  const cursor = todos.length ? todos[todos.length - 1]!.version : since
  return { todos, cursor, hasMore }
}

/**
 * Inserts or updates a to-do with last-write-wins on `modifiedAt`, under the same rules as
 * upsertItem. The write is a full replacement: omitted optional fields are cleared. Must run
 * inside a transaction.
 */
export async function upsertTodo(
  client: PoolClient,
  id: string,
  input: TodoUpsert,
): Promise<{ applied: boolean; todo: Todo }> {
  await client.query('SELECT pg_advisory_xact_lock($1)', [CHANGE_LOCK_KEY])

  const rec = input.recurrence
  const written = await client.query<Row>(
    `INSERT INTO todos (id, title, type, notes, due_date, due_time, estimate_minutes, enforcement,
                        enforce_start, enforce_end, rec_freq, rec_interval, rec_weekdays, rec_month_day,
                        rec_starts_on, rec_ends_on, rec_carry_over, weekly_target_minutes, steps,
                        modified_at, deleted, dismiss_delay_seconds, jira_issue_id)
     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10, $11, $12, $13, $14, $15, $16, $17, $18, $19, $20, $21, $22, $23)
     ON CONFLICT (id) DO UPDATE
        SET title = EXCLUDED.title,
            type = EXCLUDED.type,
            notes = EXCLUDED.notes,
            due_date = EXCLUDED.due_date,
            due_time = EXCLUDED.due_time,
            estimate_minutes = EXCLUDED.estimate_minutes,
            enforcement = EXCLUDED.enforcement,
            enforce_start = EXCLUDED.enforce_start,
            enforce_end = EXCLUDED.enforce_end,
            dismiss_delay_seconds = EXCLUDED.dismiss_delay_seconds,
            rec_freq = EXCLUDED.rec_freq,
            rec_interval = EXCLUDED.rec_interval,
            rec_weekdays = EXCLUDED.rec_weekdays,
            rec_month_day = EXCLUDED.rec_month_day,
            rec_starts_on = EXCLUDED.rec_starts_on,
            rec_ends_on = EXCLUDED.rec_ends_on,
            rec_carry_over = EXCLUDED.rec_carry_over,
            weekly_target_minutes = EXCLUDED.weekly_target_minutes,
            steps = EXCLUDED.steps,
            jira_issue_id = EXCLUDED.jira_issue_id,
            modified_at = EXCLUDED.modified_at,
            deleted = EXCLUDED.deleted,
            version = nextval('change_seq')
      WHERE todos.modified_at < EXCLUDED.modified_at
     RETURNING ${COLUMNS}`,
    [
      id,
      input.title,
      input.type,
      input.notes ?? null,
      input.dueDate ?? null,
      input.dueTime ?? null,
      input.estimateMinutes ?? null,
      input.enforcement,
      input.enforceStart ?? null,
      input.enforceEnd ?? null,
      rec?.freq ?? null,
      rec?.interval ?? null,
      rec?.weekdays ?? null,
      rec?.monthDay ?? null,
      rec?.startsOn ?? null,
      rec?.endsOn ?? null,
      rec?.carryOver ?? false,
      input.weeklyTargetMinutes ?? null,
      JSON.stringify(input.steps),
      input.modifiedAt,
      input.deleted ?? false,
      input.dismissDelaySeconds ?? null,
      input.jiraIssueId ?? null,
    ],
  )
  if (written.rows[0]) return { applied: true, todo: toTodo(written.rows[0]) }

  const current = await client.query<Row>(`SELECT ${COLUMNS} FROM todos WHERE id = $1`, [id])
  return { applied: false, todo: toTodo(current.rows[0]!) }
}
