-- Up Migration

-- When to suggest an epic's next story (HOME-93). Set on epic choices only, by devices.
ALTER TABLE jira_choices
  ADD COLUMN last_added_at timestamptz,        -- when one of its issues was last added as a to-do
  ADD COLUMN snoozed_until date;               -- "Not now": no suggestion before this day

-- Down Migration

ALTER TABLE jira_choices DROP COLUMN snoozed_until, DROP COLUMN last_added_at;
