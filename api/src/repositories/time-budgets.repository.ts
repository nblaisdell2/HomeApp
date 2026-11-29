import type { ClientBase, Pool, PoolClient } from 'pg'
import type { TimeBudget, TimeBudgetUpsert } from '../schemas/todos.js'
import { CHANGE_LOCK_KEY } from './shopping-items.repository.js'

type Db = Pool | ClientBase

interface Row {
  id: string
  scope: TimeBudget['scope']
  key: string
  minutes: number
  modified_at: Date
  deleted: boolean
  version: number
}

const COLUMNS = 'id, scope, key, minutes, modified_at, deleted, version'

const toBudget = (r: Row): TimeBudget => ({
  id: r.id,
  scope: r.scope,
  key: r.key,
  minutes: r.minutes,
  modifiedAt: r.modified_at.toISOString(),
  deleted: r.deleted,
  version: r.version,
})

/** Time budgets changed after `since` (including tombstones), oldest change first. */
export async function listTimeBudgetChangesSince(db: Db, since: number, limit: number) {
  const { rows } = await db.query<Row>(
    `SELECT ${COLUMNS} FROM time_budgets WHERE version > $1 ORDER BY version LIMIT $2`,
    [since, limit + 1],
  )
  const hasMore = rows.length > limit
  const budgets = rows.slice(0, limit).map(toBudget)
  const cursor = budgets.length ? budgets[budgets.length - 1]!.version : since
  return { budgets, cursor, hasMore }
}

/** Last-write-wins upsert of one time budget; see upsertItem. Must run inside a transaction. */
export async function upsertTimeBudget(
  client: PoolClient,
  id: string,
  input: TimeBudgetUpsert,
): Promise<{ applied: boolean; budget: TimeBudget }> {
  await client.query('SELECT pg_advisory_xact_lock($1)', [CHANGE_LOCK_KEY])

  const written = await client.query<Row>(
    `INSERT INTO time_budgets (id, scope, key, minutes, modified_at, deleted)
     VALUES ($1, $2, $3, $4, $5, $6)
     ON CONFLICT (id) DO UPDATE
        SET scope = EXCLUDED.scope,
            key = EXCLUDED.key,
            minutes = EXCLUDED.minutes,
            modified_at = EXCLUDED.modified_at,
            deleted = EXCLUDED.deleted,
            version = nextval('change_seq')
      WHERE time_budgets.modified_at < EXCLUDED.modified_at
     RETURNING ${COLUMNS}`,
    [id, input.scope, input.key, input.minutes, input.modifiedAt, input.deleted ?? false],
  )
  if (written.rows[0]) return { applied: true, budget: toBudget(written.rows[0]) }

  const current = await client.query<Row>(`SELECT ${COLUMNS} FROM time_budgets WHERE id = $1`, [id])
  return { applied: false, budget: toBudget(current.rows[0]!) }
}
