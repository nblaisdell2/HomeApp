import type { JiraConfig } from '../config.js'

/** Why Jira couldn't be read. Shown to the user, so it never carries Jira's own response text. */
export type JiraProblem = 'auth' | 'unreachable' | 'rate_limited' | 'unexpected'

export class JiraError extends Error {
  constructor(
    readonly problem: JiraProblem,
    message: string,
  ) {
    super(message)
    this.name = 'JiraError'
  }
}

export interface JiraProjectData {
  id: string
  key: string
  name: string
  url: string
}

export interface JiraIssueData {
  id: string
  projectId: string
  key: string
  title: string
  type: string
  hierarchyLevel: number
  status: string
  statusCategory: 'todo' | 'in_progress' | 'done'
  parentId: string | null
  rank: string | null
  url: string
}

const REQUEST_TIMEOUT_MS = 10_000
const BULK_FETCH_MAX = 100
const MAX_PAGES = 200
/** The backlog rank is a custom field whose number differs per site, so it's found by type. */
const RANK_FIELD_TYPE = 'com.pyxis.greenhopper.jira:gh-lexo-rank'

interface RawIssue {
  id: string
  key: string
  fields: {
    summary?: string | null
    project: { id: string }
    issuetype: { name: string; hierarchyLevel?: number; subtask?: boolean }
    status: { name: string; statusCategory?: { key?: string } }
    parent?: { id: string } | null
    [field: string]: unknown
  }
}

/**
 * Read-only client for the few Jira Cloud endpoints the app needs (HOME-90). Uses an API token
 * with scopes (read:jira-work), which only works through api.atlassian.com and the site's cloud
 * id, not through the site's own address.
 */
export class JiraClient {
  private apiBase: string | undefined
  private rankField: string | null | undefined
  private readonly authorization: string

  constructor(
    private readonly config: JiraConfig,
    private readonly fetchFn: typeof fetch = fetch,
    /** Cancels requests when the server shuts down. */
    private readonly signal: AbortSignal = new AbortController().signal,
  ) {
    this.authorization = `Basic ${Buffer.from(`${config.email}:${config.apiToken}`).toString('base64')}`
  }

  /**
   * Every project the token can see. Never empty: Jira answers a request it couldn't sign in with
   * an empty 200 rather than a 401, so no projects at all is reported as a sign-in problem.
   */
  async listProjects(): Promise<JiraProjectData[]> {
    const projects: JiraProjectData[] = []
    for (let page = 0; page < MAX_PAGES; page++) {
      const body = await this.api<{ values: { id: string; key: string; name: string }[]; isLast?: boolean }>(
        `/project/search?maxResults=50&startAt=${projects.length}`,
      )
      projects.push(
        ...body.values.map((p) => ({ id: p.id, key: p.key, name: p.name, url: this.browseUrl(p.key) })),
      )
      if (body.isLast !== false || body.values.length === 0) {
        if (projects.length === 0) throw new JiraError('auth', 'Jira returned no projects')
        return projects
      }
    }
    throw new JiraError('unexpected', 'Jira returned too many pages of projects')
  }

  /** Every issue in these projects, whatever its status or assignee. */
  async listIssues(projectIds: string[]): Promise<JiraIssueData[]> {
    if (projectIds.length === 0) return []
    const fields = await this.issueFields()
    const issues = new Map<string, JiraIssueData>()
    const seenTokens = new Set<string>()
    let nextPageToken: string | undefined
    for (let page = 0; page < MAX_PAGES; page++) {
      const body = await this.api<{ issues: RawIssue[]; nextPageToken?: string | null }>('/search/jql', {
        jql: `project in (${projectIds.join(', ')}) ORDER BY key ASC`,
        fields,
        maxResults: 100,
        ...(nextPageToken ? { nextPageToken } : {}),
      })
      for (const issue of body.issues) issues.set(issue.id, this.toIssue(issue))
      if (!body.nextPageToken) return [...issues.values()]
      // Never treat a paging loop as a complete list: missing issues would look deleted.
      if (seenTokens.has(body.nextPageToken)) throw new JiraError('unexpected', 'Jira repeated a page of issues')
      seenTokens.add(body.nextPageToken)
      nextPageToken = body.nextPageToken
    }
    throw new JiraError('unexpected', 'Jira returned too many pages of issues')
  }

  /** These issues, leaving out any that were deleted or that the token can't see. */
  async getIssues(ids: string[]): Promise<JiraIssueData[]> {
    if (ids.length === 0) return []
    const fields = await this.issueFields()
    const issues: JiraIssueData[] = []
    for (let i = 0; i < ids.length; i += BULK_FETCH_MAX) {
      const body = await this.api<{ issues: RawIssue[] }>('/issue/bulkfetch', {
        issueIdsOrKeys: ids.slice(i, i + BULK_FETCH_MAX),
        fields,
      })
      issues.push(...body.issues.map((issue) => this.toIssue(issue)))
    }
    return issues
  }

  private async issueFields(): Promise<string[]> {
    if (this.rankField === undefined) {
      const all = await this.api<{ id: string; schema?: { custom?: string } }[]>('/field')
      this.rankField = all.find((f) => f.schema?.custom === RANK_FIELD_TYPE)?.id ?? null
    }
    return ['summary', 'project', 'issuetype', 'status', 'parent', ...(this.rankField ? [this.rankField] : [])]
  }

  private toIssue({ id, key, fields }: RawIssue): JiraIssueData {
    const category = fields.status.statusCategory?.key
    const rank = this.rankField ? fields[this.rankField] : null
    return {
      id,
      key,
      projectId: fields.project.id,
      title: fields.summary || key,
      type: fields.issuetype.name,
      hierarchyLevel: fields.issuetype.hierarchyLevel ?? (fields.issuetype.subtask ? -1 : 0),
      status: fields.status.name,
      statusCategory: category === 'done' ? 'done' : category === 'indeterminate' ? 'in_progress' : 'todo',
      parentId: fields.parent?.id ?? null,
      rank: typeof rank === 'string' ? rank : null,
      url: this.browseUrl(key),
    }
  }

  private browseUrl(key: string) {
    return `https://${this.config.site}/browse/${key}`
  }

  /** Calls the v3 API: a POST when there's a body. */
  private async api<T>(path: string, body?: unknown): Promise<T> {
    if (!this.apiBase) {
      const tenant = await this.request<{ cloudId?: string }>(`https://${this.config.site}/_edge/tenant_info`)
      if (!tenant.cloudId) throw new JiraError('unexpected', 'Jira site has no cloud id')
      this.apiBase = `https://api.atlassian.com/ex/jira/${tenant.cloudId}/rest/api/3`
    }
    return this.request<T>(`${this.apiBase}${path}`, {
      method: body === undefined ? 'GET' : 'POST',
      headers: {
        authorization: this.authorization,
        accept: 'application/json',
        ...(body === undefined ? {} : { 'content-type': 'application/json' }),
      },
      ...(body === undefined ? {} : { body: JSON.stringify(body) }),
    })
  }

  private async request<T>(url: string, init: RequestInit = {}): Promise<T> {
    let res: Response
    let text: string
    try {
      res = await this.fetchFn(url, {
        ...init,
        signal: AbortSignal.any([this.signal, AbortSignal.timeout(REQUEST_TIMEOUT_MS)]),
      })
      text = await res.text()
    } catch {
      throw new JiraError('unreachable', 'Could not reach Jira')
    }
    if (!res.ok) throw new JiraError(problemFor(res.status), `Jira answered HTTP ${res.status}`)
    try {
      return JSON.parse(text) as T
    } catch {
      throw new JiraError('unexpected', 'Jira sent something that is not JSON')
    }
  }
}

function problemFor(status: number): JiraProblem {
  if (status === 401 || status === 403) return 'auth'
  if (status === 429) return 'rate_limited'
  return status >= 500 ? 'unreachable' : 'unexpected'
}
