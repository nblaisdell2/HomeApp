-- Up Migration

-- Jira work items (HOME-90). Projects and issues are owned by the server: it reads them from
-- Jira and devices only pull them. Ids are Jira's own numeric ids (as text), which survive an
-- issue being moved to another project, unlike its key. `version` only advances when a row
-- really changed, so a refresh that finds nothing new sends the devices nothing.
CREATE TABLE jira_projects (
  id          text PRIMARY KEY,
  key         text NOT NULL,
  name        text NOT NULL,
  url         text NOT NULL,
  deleted     boolean NOT NULL DEFAULT false,
  version     bigint NOT NULL DEFAULT nextval('change_seq'),
  created_at  timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX jira_projects_version_idx ON jira_projects (version);

-- Issues of active projects, plus any issue a to-do links to.
CREATE TABLE jira_issues (
  id               text PRIMARY KEY,
  project_id       text NOT NULL,
  key              text NOT NULL,
  title            text NOT NULL,
  type             text NOT NULL,              -- Jira's name for it, e.g. Story
  hierarchy_level  smallint NOT NULL,          -- 1 = epic, 0 = story/task/bug, -1 = subtask
  status           text NOT NULL,              -- Jira's name for it, e.g. In Review
  status_category  text NOT NULL,              -- todo | in_progress | done
  parent_id        text,
  rank             text,                       -- Jira's rank string; sorts bytewise into backlog order
  url              text NOT NULL,
  deleted          boolean NOT NULL DEFAULT false,
  version          bigint NOT NULL DEFAULT nextval('change_seq'),
  created_at       timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX jira_issues_version_idx ON jira_issues (version);

-- My choices: active projects, and epics I'm working on. Written by devices with the usual
-- last-write-wins rules, and kept apart from the tables above so a refresh never touches them.
-- A live row means chosen; a tombstone means switched off.
CREATE TABLE jira_choices (
  id           uuid PRIMARY KEY,               -- derived on the device from (kind, jira_id)
  kind         text NOT NULL,                  -- project | epic
  jira_id      text NOT NULL,
  modified_at  timestamptz NOT NULL,
  deleted      boolean NOT NULL DEFAULT false,
  version      bigint NOT NULL DEFAULT nextval('change_seq'),
  created_at   timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX jira_choices_version_idx ON jira_choices (version);

-- How the last refresh went. Always exactly one row.
CREATE TABLE jira_status (
  id               boolean PRIMARY KEY DEFAULT true CHECK (id),
  last_attempt_at  timestamptz,
  last_success_at  timestamptz,
  problem          text                        -- null when the last refresh worked
);
INSERT INTO jira_status DEFAULT VALUES;

-- The Jira issue a to-do was made from (HOME-92 sets it).
ALTER TABLE todos ADD COLUMN jira_issue_id text;

-- Down Migration

ALTER TABLE todos DROP COLUMN jira_issue_id;
DROP TABLE jira_status;
DROP TABLE jira_choices;
DROP TABLE jira_issues;
DROP TABLE jira_projects;
