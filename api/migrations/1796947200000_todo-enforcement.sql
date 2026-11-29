-- Up Migration

-- Alarms & Enforcement (HOME-4).
-- dismiss_delay_seconds: how long an alarm's Dismiss stays locked after it fires (HOME-28).
-- silenced_at / released_at: per-occurrence alarm state, synced so silencing or dismissing on
-- one device stops the other (HOME-74). released_at means enforcement for that occurrence is
-- over (dismissed or overridden), so it never rings or blocks again.
ALTER TABLE todos ADD COLUMN dismiss_delay_seconds integer;
ALTER TABLE todo_occurrences ADD COLUMN silenced_at timestamptz;
ALTER TABLE todo_occurrences ADD COLUMN released_at timestamptz;

-- Down Migration

ALTER TABLE todo_occurrences DROP COLUMN released_at;
ALTER TABLE todo_occurrences DROP COLUMN silenced_at;
ALTER TABLE todos DROP COLUMN dismiss_delay_seconds;
