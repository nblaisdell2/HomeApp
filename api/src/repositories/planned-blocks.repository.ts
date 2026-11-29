import type { ClientBase, Pool, PoolClient } from 'pg'
import type { PlannedBlock, PlannedBlockUpsert } from '../schemas/todos.js'
import { CHANGE_LOCK_KEY } from './shopping-items.repository.js'

type Db = Pool | ClientBase

interface Row {
  id: string
  todo_id: string
  occurrence_date: string | null
  template: boolean
  date: string | null
  weekday: number | null
  start_minute: number
  minutes: number
  modified_at: Date
  deleted: boolean
  version: number
}

const COLUMNS =
  'id, todo_id, occurrence_date, template, date, weekday, start_minute, minutes, modified_at, deleted, version'

const toBlock = (r: Row): PlannedBlock => ({
  id: r.id,
  todoId: r.todo_id,
  ...(r.occurrence_date != null ? { occurrenceDate: r.occurrence_date } : {}),
  template: r.template,
  ...(r.date != null ? { date: r.date } : {}),
  ...(r.weekday != null ? { weekday: r.weekday } : {}),
  startMinute: r.start_minute,
  minutes: r.minutes,
  modifiedAt: r.modified_at.toISOString(),
  deleted: r.deleted,
  version: r.version,
})

/** Planned blocks changed after `since` (including tombstones), oldest change first. */
export async function listBlockChangesSince(db: Db, since: number, limit: number) {
  const { rows } = await db.query<Row>(
    `SELECT ${COLUMNS} FROM planned_blocks WHERE version > $1 ORDER BY version LIMIT $2`,
    [since, limit + 1],
  )
  const hasMore = rows.length > limit
  const blocks = rows.slice(0, limit).map(toBlock)
  const cursor = blocks.length ? blocks[blocks.length - 1]!.version : since
  return { blocks, cursor, hasMore }
}

/** Last-write-wins upsert of one planned block; see upsertItem. Must run inside a transaction. */
export async function upsertBlock(
  client: PoolClient,
  id: string,
  input: PlannedBlockUpsert,
): Promise<{ applied: boolean; block: PlannedBlock }> {
  await client.query('SELECT pg_advisory_xact_lock($1)', [CHANGE_LOCK_KEY])

  const written = await client.query<Row>(
    `INSERT INTO planned_blocks (id, todo_id, occurrence_date, template, date, weekday, start_minute, minutes,
                                 modified_at, deleted)
     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9, $10)
     ON CONFLICT (id) DO UPDATE
        SET todo_id = EXCLUDED.todo_id,
            occurrence_date = EXCLUDED.occurrence_date,
            template = EXCLUDED.template,
            date = EXCLUDED.date,
            weekday = EXCLUDED.weekday,
            start_minute = EXCLUDED.start_minute,
            minutes = EXCLUDED.minutes,
            modified_at = EXCLUDED.modified_at,
            deleted = EXCLUDED.deleted,
            version = nextval('change_seq')
      WHERE planned_blocks.modified_at < EXCLUDED.modified_at
     RETURNING ${COLUMNS}`,
    [
      id,
      input.todoId,
      input.occurrenceDate ?? null,
      input.template,
      input.date ?? null,
      input.weekday ?? null,
      input.startMinute,
      input.minutes,
      input.modifiedAt,
      input.deleted ?? false,
    ],
  )
  if (written.rows[0]) return { applied: true, block: toBlock(written.rows[0]) }

  const current = await client.query<Row>(`SELECT ${COLUMNS} FROM planned_blocks WHERE id = $1`, [id])
  return { applied: false, block: toBlock(current.rows[0]!) }
}
