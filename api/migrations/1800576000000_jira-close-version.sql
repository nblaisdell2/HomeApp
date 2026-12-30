-- Up Migration

-- The version of the to-do's completed occurrence when its Jira issue's closing was handled
-- (HOME-92). A device that hasn't seen this version can't have meant to reopen the to-do, so its
-- "open" is an older edit and doesn't replace the completion. Null while the issue is open.
-- Server-only, like jira_close_handled.
ALTER TABLE todos ADD COLUMN jira_close_version bigint;

-- Down Migration

ALTER TABLE todos DROP COLUMN jira_close_version;
