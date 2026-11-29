import type { ClientBase, Pool, PoolClient } from 'pg'
import type { EnforcementOverride, EnforcementOverrideUpsert } from '../schemas/todos.js'
import { CHANGE_LOCK_KEY } from './shopping-items.repository.js'

type Db = Pool | ClientBase

interface Row {
  id: string
  todo_id: string
  occurrence_id: string
  kind: EnforcementOverride['kind']
  reason: string
  overridden_at: Date
  device_name: string | null
  modified_at: Date
  deleted: boolean
  version: number
}

/** Selects an override with the name of the device it happened on. `o` is the table alias. */
const SELECT = `
  SELECT o.id, o.todo_id, o.occurrence_id, o.kind, o.reason, o.overridden_at, d.name AS device_name,
         o.modified_at, o.deleted, o.version
    FROM enforcement_overrides o
    LEFT JOIN devices d ON d.id = o.device_id`

const toOverride = (r: Row): EnforcementOverride => ({
  id: r.id,
  todoId: r.todo_id,
  occurrenceId: r.occurrence_id,
  kind: r.kind,
  reason: r.reason,
  overriddenAt: r.overridden_at.toISOString(),
  ...(r.device_name != null ? { deviceName: r.device_name } : {}),
  modifiedAt: r.modified_at.toISOString(),
  deleted: r.deleted,
  version: r.version,
})

/** Overrides changed after `since` (including tombstones), oldest change first. */
export async function listOverrideChangesSince(db: Db, since: number, limit: number) {
  const { rows } = await db.query<Row>(`${SELECT} WHERE o.version > $1 ORDER BY o.version LIMIT $2`, [since, limit + 1])
  const hasMore = rows.length > limit
  const overrides = rows.slice(0, limit).map(toOverride)
  const cursor = overrides.length ? overrides[overrides.length - 1]!.version : since
  return { overrides, cursor, hasMore }
}

/**
 * Last-write-wins upsert of one override; see upsertItem. The device that first writes the row
 * is recorded and never changed by later writes. Must run inside a transaction.
 */
export async function upsertOverride(
  client: PoolClient,
  id: string,
  input: EnforcementOverrideUpsert,
  deviceId: string | null,
): Promise<{ applied: boolean; override: EnforcementOverride }> {
  await client.query('SELECT pg_advisory_xact_lock($1)', [CHANGE_LOCK_KEY])

  const written = await client.query<{ id: string }>(
    `INSERT INTO enforcement_overrides (id, todo_id, occurrence_id, kind, reason, overridden_at, device_id,
                                        modified_at, deleted)
     VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9)
     ON CONFLICT (id) DO UPDATE
        SET todo_id = EXCLUDED.todo_id,
            occurrence_id = EXCLUDED.occurrence_id,
            kind = EXCLUDED.kind,
            reason = EXCLUDED.reason,
            overridden_at = EXCLUDED.overridden_at,
            modified_at = EXCLUDED.modified_at,
            deleted = EXCLUDED.deleted,
            version = nextval('change_seq')
      WHERE enforcement_overrides.modified_at < EXCLUDED.modified_at
     RETURNING id`,
    [
      id,
      input.todoId,
      input.occurrenceId,
      input.kind,
      input.reason,
      input.overriddenAt,
      deviceId,
      input.modifiedAt,
      input.deleted ?? false,
    ],
  )
  const current = await client.query<Row>(`${SELECT} WHERE o.id = $1`, [id])
  return { applied: written.rows.length > 0, override: toOverride(current.rows[0]!) }
}
