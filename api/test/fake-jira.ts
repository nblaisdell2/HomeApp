/** An in-memory Jira Cloud site: just enough of the REST API for JiraClient, passed in as `fetch`. */
export const TEST_JIRA = { site: 'example.atlassian.net', email: 'me@example.com', apiToken: 'test-token' }
const API = 'https://api.atlassian.com/ex/jira/cloud-1/rest/api/3'
const RANK = 'customfield_10042'

export interface FakeIssue {
  id: string
  projectId: string
  key: string
  title: string
  type?: string
  level?: number
  status?: string
  category?: 'new' | 'indeterminate' | 'done'
  parentId?: string
  rank?: string
}

export class FakeJira {
  projects = new Map<string, { id: string; key: string; name: string }>()
  issues = new Map<string, FakeIssue>()
  /** Ids search doesn't return yet, as when its index lags. */
  hiddenFromSearch = new Set<string>()
  pageSize = 2
  /** Answers every API call with this status. */
  failWith: number | undefined
  offline = false
  /** Answers like Jira does when it can't sign the caller in: 200, with nothing in it. */
  anonymous = false
  /** Returns the same page token for ever. */
  loopPages = false
  /** Runs before each search, e.g. to change something mid-refresh. */
  onSearch: (() => Promise<void> | void) | undefined
  calls: { url: string; body: any; authorization: string | null }[] = []

  addProject(id: string, key: string, name = key) {
    this.projects.set(id, { id, key, name })
  }

  addIssue(issue: FakeIssue) {
    this.issues.set(issue.id, issue)
  }

  callsTo(path: string) {
    return this.calls.filter((c) => c.url.startsWith(`${API}${path}`))
  }

  readonly fetch: typeof fetch = async (input, init) => {
    const url = String(input)
    const body = init?.body ? JSON.parse(String(init.body)) : undefined
    this.calls.push({ url, body, authorization: new Headers(init?.headers).get('authorization') })
    if (this.offline) throw new TypeError('fetch failed')
    if (url === `https://${TEST_JIRA.site}/_edge/tenant_info`) return Response.json({ cloudId: 'cloud-1' })
    if (this.failWith) return new Response('SECRET upstream details', { status: this.failWith })
    if (!url.startsWith(API)) return new Response('', { status: 404 })

    const { pathname, searchParams } = new URL(url)
    switch (pathname.split('/rest/api/3')[1]) {
      case '/project/search': {
        const all = this.anonymous ? [] : [...this.projects.values()]
        const start = Number(searchParams.get('startAt'))
        return Response.json({
          values: all.slice(start, start + this.pageSize),
          isLast: start + this.pageSize >= all.length,
        })
      }
      case '/field':
        return Response.json([
          { id: 'summary' },
          { id: RANK, schema: { custom: 'com.pyxis.greenhopper.jira:gh-lexo-rank' } },
        ])
      case '/search/jql': {
        await this.onSearch?.()
        const ids = /project in \(([^)]*)\)/.exec(body.jql)![1]!.split(', ')
        if (ids.some((id) => !this.projects.has(id))) return new Response('', { status: 400 })
        const all = [...this.issues.values()].filter((i) => ids.includes(i.projectId) && !this.hiddenFromSearch.has(i.id))
        const start = Number(body.nextPageToken ?? 0)
        const next = this.loopPages ? 0 : start + this.pageSize
        return Response.json({
          issues: all.slice(start, start + this.pageSize).map((i) => this.raw(i, body.fields)),
          ...(this.loopPages || next < all.length ? { nextPageToken: String(next) } : { isLast: true }),
        })
      }
      case '/issue/bulkfetch':
        return Response.json({
          issues: (body.issueIdsOrKeys as string[]).flatMap((id) => {
            const issue = this.issues.get(id)
            return issue ? [this.raw(issue, body.fields)] : []
          }),
        })
      default:
        return new Response('', { status: 404 })
    }
  }

  private raw(i: FakeIssue, fields: string[]) {
    const all: Record<string, unknown> = {
      summary: i.title,
      project: { id: i.projectId },
      issuetype: { name: i.type ?? 'Story', hierarchyLevel: i.level ?? 0 },
      status: { name: i.status ?? 'To Do', statusCategory: { key: i.category ?? 'new' } },
      ...(i.parentId ? { parent: { id: i.parentId } } : {}),
      [RANK]: i.rank ?? '0|a:',
    }
    return { id: i.id, key: i.key, fields: Object.fromEntries(Object.entries(all).filter(([k]) => fields.includes(k))) }
  }
}
