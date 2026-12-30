-- Up Migration

-- Whether the server has already dealt with this to-do's Jira issue being closed (HOME-92).
-- Closing the issue completes the to-do once; the flag is what lets a to-do that was reopened
-- afterwards stay open. It clears when the issue is open again. Server-only: devices never see
-- it, and a to-do upsert leaves it alone.
ALTER TABLE todos ADD COLUMN jira_close_handled boolean NOT NULL DEFAULT false;

-- Down Migration

ALTER TABLE todos DROP COLUMN jira_close_handled;
