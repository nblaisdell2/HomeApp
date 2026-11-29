-- Up Migration

-- To-dos (HOME-3). A to-do row is the definition: what it is, its schedule and its checklist.
-- Per-instance state (done/skipped, planned day, checked steps) lives in todo_occurrences, so
-- completing on one device and editing on the other never overwrite each other.
-- Like every synced table: device-generated ids, last-write-wins on modified_at, tombstones,
-- and no foreign keys (a row may arrive before the row it points at).
CREATE TABLE todos (
  id                    uuid PRIMARY KEY,
  title                 text NOT NULL,
  type                  text NOT NULL,                  -- need | have | want
  notes                 text,
  due_date              date,                           -- one-off to-dos only
  due_time              text,                           -- local 'HH:mm'; for recurring, every occurrence
  estimate_minutes      integer,                        -- feeds the time budget (HOME-78)
  enforcement           text NOT NULL DEFAULT 'none',   -- none | reminder | alarm | blocking (HOME-24)
  enforce_start         text,                           -- local 'HH:mm' window for enforcement
  enforce_end           text,
  rec_freq              text,                           -- daily | weekly | monthly; null = one-off
  rec_interval          integer,
  rec_weekdays          smallint,                       -- bitmask, Mon = 1 ... Sun = 64
  rec_month_day         smallint,                       -- 1..31, clamped to short months
  rec_starts_on         date,                           -- schedule anchor
  rec_ends_on           date,
  rec_carry_over        boolean NOT NULL DEFAULT false, -- missed occurrence stays open until done
  weekly_target_minutes integer,                        -- per to-do weekly target (HOME-78)
  steps                 jsonb NOT NULL DEFAULT '[]',    -- checklist template: [{id, title}]
  modified_at           timestamptz NOT NULL,
  deleted               boolean NOT NULL DEFAULT false,
  version               bigint NOT NULL DEFAULT nextval('change_seq'),
  created_at            timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX todos_version_idx ON todos (version);

-- One row per occurrence that has been acted on. The id is derived from (todo id, date) on
-- the device, so two devices completing the same occurrence write the same row.
CREATE TABLE todo_occurrences (
  id               uuid PRIMARY KEY,
  todo_id          uuid NOT NULL,
  occurrence_date  date,                           -- null for a one-off to-do
  status           text NOT NULL DEFAULT 'open',   -- open | done | skipped
  completed_at     timestamptz,
  planned_date     date,                           -- day it was planned for, if moved
  spent_minutes    integer,                        -- estimate at completion, for targets
  checked_step_ids jsonb NOT NULL DEFAULT '[]',
  modified_at      timestamptz NOT NULL,
  deleted          boolean NOT NULL DEFAULT false,
  version          bigint NOT NULL DEFAULT nextval('change_seq'),
  created_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX todo_occurrences_version_idx ON todo_occurrences (version);
CREATE INDEX todo_occurrences_todo_id_idx ON todo_occurrences (todo_id);

-- Available hours per weekday, per-date overrides, and weekly targets per to-do type.
-- Ids are derived from (scope, key) on the device so both devices edit the same row.
CREATE TABLE time_budgets (
  id          uuid PRIMARY KEY,
  scope       text NOT NULL,      -- weekday | date | type
  key         text NOT NULL,      -- '1'..'7' (ISO weekday), 'YYYY-MM-DD', or need | have | want
  minutes     integer NOT NULL,
  modified_at timestamptz NOT NULL,
  deleted     boolean NOT NULL DEFAULT false,
  version     bigint NOT NULL DEFAULT nextval('change_seq'),
  created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX time_budgets_version_idx ON time_budgets (version);

-- Down Migration

DROP TABLE time_budgets;
DROP TABLE todo_occurrences;
DROP TABLE todos;
