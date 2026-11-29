-- Up Migration

-- Emergency overrides (HOME-75): each time an alarm or block was got past with a long-press and
-- a reason. Logged so overrides stay a conscious exception (shown in Settings for now, the
-- weekly review later). Synced like every other table: device-generated ids, last-write-wins on
-- modified_at, tombstones, no foreign keys. device_id is stamped by the server from the key that
-- first wrote the row, so it says which device the override happened on.
CREATE TABLE enforcement_overrides (
  id             uuid PRIMARY KEY,
  todo_id        uuid NOT NULL,
  occurrence_id  uuid NOT NULL,                 -- the todo_occurrences row it released
  kind           text NOT NULL,                 -- alarm | blocking
  reason         text NOT NULL,
  overridden_at  timestamptz NOT NULL,          -- when it happened, on the device
  device_id      uuid,
  modified_at    timestamptz NOT NULL,
  deleted        boolean NOT NULL DEFAULT false,
  version        bigint NOT NULL DEFAULT nextval('change_seq'),
  created_at     timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX enforcement_overrides_version_idx ON enforcement_overrides (version);

-- Down Migration

DROP TABLE enforcement_overrides;
