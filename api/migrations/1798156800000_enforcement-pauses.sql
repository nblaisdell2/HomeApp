-- Up Migration

-- Sick-day / vacation mode (HOME-88): pauses all enforcement (alarms and blocking, and
-- optionally reminders) from starts_at until ends_at. Can start now or be scheduled ahead.
-- "Resume now" moves ends_at to the present; cancelling an upcoming pause tombstones it.
-- Synced like every other table; device_id is stamped by the server from the key that first
-- wrote the row, so the log says which device it was set on.
CREATE TABLE enforcement_pauses (
  id                 uuid PRIMARY KEY,
  starts_at          timestamptz NOT NULL,
  ends_at            timestamptz NOT NULL,
  include_reminders  boolean NOT NULL DEFAULT false,
  reason             text NOT NULL,
  device_id          uuid,
  modified_at        timestamptz NOT NULL,
  deleted            boolean NOT NULL DEFAULT false,
  version            bigint NOT NULL DEFAULT nextval('change_seq'),
  created_at         timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX enforcement_pauses_version_idx ON enforcement_pauses (version);

-- Down Migration

DROP TABLE enforcement_pauses;
