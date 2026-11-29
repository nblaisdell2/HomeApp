import type { ClientBase, Pool, PoolClient } from 'pg'
import type { EnforcementPause, EnforcementPauseUpsert } from '../schemas/todos.js'
import { CHANGE_LOCK_KEY } from './shopping-items.repository.js'

type Db = Pool | ClientBase

interface Row {
  id: string
  starts_at: Date
  ends_at: Date
  include_reminders: boolean
  reason: string
  device_name: string | null
  modified_at: Date
  deleted: boolean
  version: number
}

/** Selects a pause with the name of the device it was set on. `p` is the table alias. */
const SELECT = `
  SELECT p.id, p.starts_at, p.ends_at, p.include_reminders, p.reason, d.name AS device_name,
         p.modified_at, p.deleted, p.version
    FROM enforcement_pauses p
    LEFT JOIN devices d ON d.id = p.device_id`

const toPause = (r: Row): EnforcementPause => ({
  id: r.id,
  startsAt: r.starts_at.toISOString(),
  endsAt: r.ends_at.toISOString(),
  includeReminders: r.include_reminders,
  reason: r.reason,
  ...(r.device_name != null ? { deviceName: r.device_name } : {}),
  modifiedAt: r.modified_at.toISOString(),
  deleted: r.deleted,
  version: r.version,
})

/** Pauses changed after `since` (including tombstones), oldest change first. */
export async function listPauseChangesSince(db: Db, since: number, limit: number) {
  const { rows } = await db.query<Row>(`${SELECT} WHERE p.version > $1 ORDER BY p.version LIMIT $2`, [since, limit + 1])
  const hasMore = rows.length > limit
  const pauses = rows.slice(0, limit).map(toPause)
  const cursor = pauses.length ? pauses[pauses.length - 1]!.version : since
  return { pauses, cursor, hasMore }
}

/**
 * Last-write-wins upsert of one pause; see upsertItem. The device that first writes the row is
 * recorded and never changed by later writes. Must run inside a transaction.
 */
export async function upsertPause(
  client: PoolClient,
  id: string,
  input: EnforcementPauseUpsert,
  deviceId: string | null,
): Promise<{ applied: boolean; pause: EnforcementPause }> {
  await client.query('SELECT pg_advisory_xact_lock($1)', [CHANGE_LOCK_KEY])

  const written = await client.query<{ id: string }>(
    `INSERT INTO enforcement_pauses (id, starts_at, ends_at, include_reminders, reason, device_id, modified_at, deleted)
     VALUES ($1, $2, $3, $4, $5, $6, $7, $8)
     ON CONFLICT (id) DO UPDATE
        SET starts_at = EXCLUDED.starts_at,
            ends_at = EXCLUDED.ends_at,
            include_reminders = EXCLUDED.include_reminders,
            reason = EXCLUDED.reason,
            modified_at = EXCLUDED.modified_at,
            deleted = EXCLUDED.deleted,
            version = nextval('change_seq')
      WHERE enforcement_pauses.modified_at < EXCLUDED.modified_at
     RETURNING id`,
    [
      id,
      input.startsAt,
      input.endsAt,
      input.includeReminders,
      input.reason,
      deviceId,
      input.modifiedAt,
      input.deleted ?? false,
    ],
  )
  const current = await client.query<Row>(`${SELECT} WHERE p.id = $1`, [id])
  return { applied: written.rows.length > 0, pause: toPause(current.rows[0]!) }
}
