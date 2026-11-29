-- Up Migration

-- Weekly planning (HOME-5): a to-do occurrence placed into a time block on the hourly week grid.
-- One occurrence can have several blocks (e.g. a one-off split over two evenings). Plan rows
-- have a date; template rows (the saved "typical week", HOME-79) have an ISO weekday instead.
-- todo_id + occurrence_date name the occurrence the same way todo_occurrences does (null date
-- for a one-off); there's no foreign key, like the other synced tables, because rows can arrive
-- from a device before the to-do they belong to. Blocks don't cross midnight.
CREATE TABLE planned_blocks (
  id               uuid PRIMARY KEY,
  todo_id          uuid NOT NULL,
  occurrence_date  date,
  template         boolean NOT NULL DEFAULT false,
  date             date,
  weekday          smallint CHECK (weekday BETWEEN 1 AND 7),
  start_minute     smallint NOT NULL CHECK (start_minute BETWEEN 0 AND 1439),
  minutes          smallint NOT NULL CHECK (minutes BETWEEN 5 AND 1440),
  modified_at      timestamptz NOT NULL,
  deleted          boolean NOT NULL DEFAULT false,
  version          bigint NOT NULL DEFAULT nextval('change_seq'),
  created_at       timestamptz NOT NULL DEFAULT now(),
  CHECK (start_minute + minutes <= 1440),
  CHECK (
    (template AND weekday IS NOT NULL AND date IS NULL) OR
    (NOT template AND date IS NOT NULL AND weekday IS NULL)
  )
);
CREATE INDEX planned_blocks_version_idx ON planned_blocks (version);
CREATE INDEX planned_blocks_date_idx ON planned_blocks (date);

-- Down Migration

DROP TABLE planned_blocks;
