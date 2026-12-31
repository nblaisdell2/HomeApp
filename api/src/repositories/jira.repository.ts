import type { ClientBase, Pool, PoolClient } from 'pg'
import type { JiraIssueData, JiraProblem, JiraProjectData } from '../lib/jira-client.js'
import type { JiraChoice, JiraChoiceUpsert, JiraIssue, JiraProject } from '../schemas/jira.js'
import { CHANGE_LOCK_KEY } from './shopping-items.repository.js'

type Db = Pool | ClientBase

interface ProjectRow {
  id: string
  key: string
  name: string
  url: string
  deleted: boolean
  version: number
}

interface IssueRow {
  id: string
  project_id: string
  key: string
  title: string
  type: string
  hierarchy_level: number
  status: string
  status_category: JiraIssue['statusCategory']
  parent_id: string | null
  rank: string | null
  url: string
  deleted: boolean
  version: number
}

interface ChoiceRow {
  id: string
  kind: JiraChoice['kind']
  jira_id: string
  last_added_at: Date | null
  snoozed_until: string | null
  modified_at: Date
  deleted: boolean
  version: number
}

const PROJECT_COLUMNS = 'id, key, name, url, deleted, version'
const ISSUE_COLUMNS =
  'id, project_id, key, title, type, hierarchy_level, status, status_category, parent_id, rank, url, deleted, version'
const CHOICE_COLUMNS = 'id, kind, jira_id, last_added_at, snoozed_until, modified_at, deleted, version'

const toIssue = (r: IssueRow): JiraIssue => ({
  id: r.id,
  projectId: r.project_id,
  key: r.key,
  title: r.title,
  type: r.type,
  hierarchyLevel: r.hierarchy_level,
  status: r.status,
  statusCategory: r.status_category,
  ...(r.parent_id != null ? { parentId: r.parent_id } : {}),
  ...(r.rank != null ? { rank: r.rank } : {}),
  url: r.url,
  deleted: r.deleted,
  version: r.version,
})

const toChoice = (r: ChoiceRow): JiraChoice => ({
  id: r.id,
  kind: r.kind,
  jiraId: r.jira_id,
  ...(r.last_added_at != null ? { lastAddedAt: r.last_added_at.toISOString() } : {}),
  ...(r.snoozed_until != null ? { snoozedUntil: r.snoozed_until } : {}),
  modifiedAt: r.modified_at.toISOString(),
  deleted: r.deleted,
  version: r.version,
})

/** One page of a table's rows changed after `since` (including tombstones), oldest change first. */
async function changesSince<R extends { version: number }>(
  db: Db,
  table: string,
  columns: string,
  since: number,
  limit: number,
) {
  const { rows } = await db.query<R>(
    `SELECT ${columns} FROM ${table} WHERE version > $1 ORDER BY version LIMIT $2`,
    [since, limit + 1],
  )
  const page = rows.slice(0, limit)
  return { page, cursor: page.length ? page[page.length - 1]!.version : since, hasMore: rows.length > limit }
}

export async function listProjectChangesSince(db: Db, since: number, limit: number) {
  const { page, ...rest } = await changesSince<ProjectRow>(db, 'jira_projects', PROJECT_COLUMNS, since, limit)
  return { projects: page satisfies JiraProject[], ...rest }
}

export async function listIssueChangesSince(db: Db, since: number, limit: number) {
  const { page, ...rest } = await changesSince<IssueRow>(db, 'jira_issues', ISSUE_COLUMNS, since, limit)
  return { issues: page.map(toIssue), ...rest }
}

export async function listChoiceChangesSince(db: Db, since: number, limit: number) {
  const { page, ...rest } = await changesSince<ChoiceRow>(db, 'jira_choices', CHOICE_COLUMNS, since, limit)
  return { choices: page.map(toChoice), ...rest }
}

/** Last-write-wins upsert of one choice; see upsertItem. Must run inside a transaction. */
export async function upsertChoice(
  client: PoolClient,
  id: string,
  input: JiraChoiceUpsert,
): Promise<{ applied: boolean; choice: JiraChoice }> {
  await client.query('SELECT pg_advisory_xact_lock($1)', [CHANGE_LOCK_KEY])

  const written = await client.query<ChoiceRow>(
    `INSERT INTO jira_choices (id, kind, jira_id, modified_at, deleted, last_added_at, snoozed_until)
     VALUES ($1, $2, $3, $4, $5, $6, $7)
     ON CONFLICT (id) DO UPDATE
        SET kind = EXCLUDED.kind,
            jira_id = EXCLUDED.jira_id,
            last_added_at = EXCLUDED.last_added_at,
            snoozed_until = EXCLUDED.snoozed_until,
            modified_at = EXCLUDED.modified_at,
            deleted = EXCLUDED.deleted,
            version = nextval('change_seq')
      WHERE jira_choices.modified_at < EXCLUDED.modified_at
     RETURNING ${CHOICE_COLUMNS}`,
    [
      id,
      input.kind,
      input.jiraId,
      input.modifiedAt,
      input.deleted ?? false,
      input.lastAddedAt ?? null,
      input.snoozedUntil ?? null,
    ],
  )
  if (written.rows[0]) return { applied: true, choice: toChoice(written.rows[0]) }

  const current = await client.query<ChoiceRow>(`SELECT ${CHOICE_COLUMNS} FROM jira_choices WHERE id = $1`, [id])
  return { applied: false, choice: toChoice(current.rows[0]!) }
}

/** What a refresh needs to know before asking Jira. */
export async function loadRefreshInputs(db: Db) {
  const { rows } = await db.query<{
    active: string[]
    linked: string[]
    known: { id: string; projectId: string }[]
  }>(
    `SELECT
       (SELECT coalesce(array_agg(DISTINCT jira_id), '{}') FROM jira_choices
         WHERE kind = 'project' AND NOT deleted) AS active,
       (SELECT coalesce(array_agg(DISTINCT jira_issue_id), '{}') FROM todos
         WHERE jira_issue_id IS NOT NULL AND NOT deleted) AS linked,
       (SELECT coalesce(json_agg(json_build_object('id', id, 'projectId', project_id)), '[]') FROM jira_issues
         WHERE NOT deleted) AS known`,
  )
  const { active, linked, known } = rows[0]!
  return { activeProjectIds: new Set(active), linkedIssueIds: new Set(linked), knownIssues: known }
}

/** The newest change to one table, for the change event; null when nothing changed. */
type Latest = { id: string; version: number } | null

const latest = (...results: { rows: { id: string; version: number }[] }[]): Latest =>
  results.flatMap((r) => r.rows).reduce<Latest>((max, row) => (!max || row.version > max.version ? row : max), null)

/**
 * Makes the tables match a complete read of Jira: `projects` and `issues` are everything that
 * should be there, and any other row becomes a tombstone. Rows that are already right keep their
 * version, so devices only pull real changes. Must run inside a transaction.
 */
export async function storeRefresh(
  client: PoolClient,
  projects: JiraProjectData[],
  issues: JiraIssueData[],
  attemptedAt: Date,
): Promise<{ project: Latest; issue: Latest }> {
  await client.query('SELECT pg_advisory_xact_lock($1)', [CHANGE_LOCK_KEY])

  type Changed = { id: string; version: number }
  const projectsWritten = await client.query<Changed>(
    `INSERT INTO jira_projects (id, key, name, url)
     SELECT id, key, name, url
       FROM jsonb_to_recordset($1::jsonb) AS x(id text, key text, name text, url text)
     ON CONFLICT (id) DO UPDATE
        SET key = EXCLUDED.key, name = EXCLUDED.name, url = EXCLUDED.url, deleted = false,
            version = nextval('change_seq')
      WHERE (jira_projects.key, jira_projects.name, jira_projects.url, jira_projects.deleted)
            IS DISTINCT FROM (EXCLUDED.key, EXCLUDED.name, EXCLUDED.url, false)
     RETURNING id, version`,
    [JSON.stringify(projects)],
  )
  const projectsRemoved = await client.query<Changed>(
    `UPDATE jira_projects SET deleted = true, version = nextval('change_seq')
      WHERE NOT deleted AND id <> ALL($1) RETURNING id, version`,
    [projects.map((p) => p.id)],
  )

  const issuesWritten = await client.query<Changed>(
    `INSERT INTO jira_issues AS i (id, project_id, key, title, type, hierarchy_level, status, status_category,
                                   parent_id, rank, url)
     SELECT id, "projectId", key, title, type, "hierarchyLevel", status, "statusCategory", "parentId", rank, url
       FROM jsonb_to_recordset($1::jsonb)
            AS x(id text, "projectId" text, key text, title text, type text, "hierarchyLevel" smallint, status text,
                 "statusCategory" text, "parentId" text, rank text, url text)
     ON CONFLICT (id) DO UPDATE
        SET project_id = EXCLUDED.project_id,
            key = EXCLUDED.key,
            title = EXCLUDED.title,
            type = EXCLUDED.type,
            hierarchy_level = EXCLUDED.hierarchy_level,
            status = EXCLUDED.status,
            status_category = EXCLUDED.status_category,
            parent_id = EXCLUDED.parent_id,
            rank = EXCLUDED.rank,
            url = EXCLUDED.url,
            deleted = false,
            version = nextval('change_seq')
      WHERE (i.project_id, i.key, i.title, i.type, i.hierarchy_level, i.status, i.status_category, i.parent_id,
             i.rank, i.url, i.deleted)
            IS DISTINCT FROM
            (EXCLUDED.project_id, EXCLUDED.key, EXCLUDED.title, EXCLUDED.type, EXCLUDED.hierarchy_level,
             EXCLUDED.status, EXCLUDED.status_category, EXCLUDED.parent_id, EXCLUDED.rank, EXCLUDED.url, false)
     RETURNING id, version`,
    [JSON.stringify(issues)],
  )
  const issuesRemoved = await client.query<Changed>(
    `UPDATE jira_issues SET deleted = true, version = nextval('change_seq')
      WHERE NOT deleted AND id <> ALL($1) RETURNING id, version`,
    [issues.map((i) => i.id)],
  )

  await client.query(
    'UPDATE jira_status SET last_attempt_at = $1, last_success_at = $1, problem = NULL',
    [attemptedAt],
  )
  return { project: latest(projectsWritten, projectsRemoved), issue: latest(issuesWritten, issuesRemoved) }
}

/** Records a failed refresh. The Jira data and last_success_at stay as they were. */
export async function storeRefreshProblem(db: Db, problem: JiraProblem, attemptedAt: Date) {
  await db.query('UPDATE jira_status SET last_attempt_at = $1, problem = $2', [attemptedAt, problem])
}

export async function getRefreshStatus(db: Db) {
  const { rows } = await db.query<{
    last_attempt_at: Date | null
    last_success_at: Date | null
    problem: JiraProblem | null
  }>('SELECT last_attempt_at, last_success_at, problem FROM jira_status')
  const row = rows[0]
  return {
    ...(row?.last_attempt_at ? { lastAttemptAt: row.last_attempt_at.toISOString() } : {}),
    ...(row?.last_success_at ? { lastSuccessAt: row.last_success_at.toISOString() } : {}),
    ...(row?.problem ? { problem: row.problem } : {}),
  }
}
