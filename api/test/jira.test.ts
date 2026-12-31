import { randomUUID } from 'node:crypto'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import type { App } from '../src/app.js'
import type { ChangeEvent } from '../src/plugins/events.js'
import { FakeJira, TEST_JIRA } from './fake-jira.js'
import { buildTestApp, issueTestKey, resetData } from './helpers.js'

const HOME = '10'
const PULSE = '20'

let app: App
let jira: FakeJira
let headers: Record<string, string>

beforeEach(async () => {
  jira = new FakeJira()
  jira.addProject(HOME, 'HOME', 'Home')
  jira.addProject(PULSE, 'PULSE', 'Pulse')
  jira.addProject('30', 'EV', 'Evercent')
  jira.addIssue({ id: '100', projectId: HOME, key: 'HOME-1', title: 'Foundation', type: 'Epic', level: 1, rank: '0|a:' })
  jira.addIssue({ id: '101', projectId: HOME, key: 'HOME-2', title: 'Sync', parentId: '100', rank: '0|b:' })
  jira.addIssue({ id: '102', projectId: HOME, key: 'HOME-3', title: 'Old', status: 'Shipped', category: 'done', rank: '0|c:' })
  jira.addIssue({ id: '200', projectId: PULSE, key: 'PULSE-1', title: 'Queries', status: 'Doing', category: 'indeterminate' })
  app = await buildTestApp({ config: { jira: TEST_JIRA }, jiraFetch: jira.fetch })
  await resetData(app)
  headers = (await issueTestKey(app)).headers
})
afterEach(() => app.close())

const at = (minute: number) => new Date(Date.UTC(2026, 11, 29, 12, minute)).toISOString()

async function get(path: string) {
  const res = await app.inject({ method: 'GET', url: `/v1/jira/${path}`, headers })
  expect(res.statusCode).toBe(200)
  return res.json()
}

async function refresh() {
  const res = await app.inject({ method: 'POST', url: '/v1/jira/refresh', headers })
  expect(res.statusCode).toBe(200)
  return res.json()
}

const choiceIds = new Map<string, string>()
/** Turns a project on or off without the route, so nothing refreshes in the background. */
async function choose(projectId: string, on = true) {
  if (!choiceIds.has(projectId)) choiceIds.set(projectId, randomUUID())
  await app.pg.query(
    `INSERT INTO jira_choices (id, kind, jira_id, modified_at, deleted) VALUES ($1, 'project', $2, now(), $3)
     ON CONFLICT (id) DO UPDATE SET deleted = EXCLUDED.deleted`,
    [choiceIds.get(projectId), projectId, !on],
  )
}

async function link(issueId: string, id = randomUUID(), extra: Record<string, unknown> = {}) {
  const res = await app.inject({
    method: 'PUT',
    url: `/v1/todos/${id}`,
    headers,
    payload: { title: 'Linked', type: 'need', enforcement: 'none', steps: [], jiraIssueId: issueId, modifiedAt: at(0), ...extra },
  })
  expect(res.statusCode).toBe(200)
  return res.json().todo
}

/** Keys of the issues devices would show. */
const liveKeys = async () =>
  (await get('issues')).issues.filter((i: { deleted: boolean }) => !i.deleted).map((i: { key: string }) => i.key).sort()

const issue = async (id: string) => (await get('issues')).issues.find((i: { id: string }) => i.id === id)

describe('refreshing from Jira', () => {
  it('lists every project but reads issues only for active ones', async () => {
    expect(await refresh()).toMatchObject({ connected: true })
    expect((await get('projects')).projects.map((p: { key: string }) => p.key).sort()).toEqual(['EV', 'HOME', 'PULSE'])
    expect(await liveKeys()).toEqual([])
    expect(jira.callsTo('/search/jql')).toHaveLength(0)

    await choose(HOME)
    await refresh()
    expect(await liveKeys()).toEqual(['HOME-1', 'HOME-2', 'HOME-3']) // two pages
  })

  it('stores what the picker needs', async () => {
    await choose(HOME)
    await choose(PULSE)
    await refresh()
    expect(await issue('100')).toMatchObject({ type: 'Epic', hierarchyLevel: 1, statusCategory: 'todo' })
    expect(await issue('100')).not.toHaveProperty('parentId')
    expect(await issue('101')).toMatchObject({
      projectId: HOME,
      key: 'HOME-2',
      title: 'Sync',
      type: 'Story',
      hierarchyLevel: 0,
      status: 'To Do',
      parentId: '100',
      rank: '0|b:',
      url: 'https://example.atlassian.net/browse/HOME-2',
      deleted: false,
    })
    expect(await issue('102')).toMatchObject({ status: 'Shipped', statusCategory: 'done' })
    expect(await issue('200')).toMatchObject({ statusCategory: 'in_progress' })
  })

  it('signs in through the scoped-token address, and sends no token to the site itself', async () => {
    await refresh()
    const [tenant, ...api] = jira.calls
    expect(tenant).toMatchObject({ url: 'https://example.atlassian.net/_edge/tenant_info', authorization: null })
    const expected = `Basic ${Buffer.from('me@example.com:test-token').toString('base64')}`
    expect(api.length).toBeGreaterThan(0)
    for (const call of api) {
      expect(call.url).toMatch(/^https:\/\/api\.atlassian\.com\/ex\/jira\/cloud-1\//)
      expect(call.authorization).toBe(expected)
    }
  })

  it('sends devices nothing when nothing changed, and only the row that did', async () => {
    await choose(HOME)
    await refresh()
    const issues = (await get('issues')).cursor
    const projects = (await get('projects')).cursor
    const events: ChangeEvent[] = []
    app.changes.on('change', (e) => events.push(e))

    await refresh()
    expect((await get(`issues?since=${issues}`)).issues).toEqual([])
    expect((await get(`projects?since=${projects}`)).projects).toEqual([])
    expect(events.map((e) => e.entity)).toEqual(['jira_status'])

    jira.issues.get('102')!.rank = '0|aa:' // moved up the backlog
    await refresh()
    expect((await get(`issues?since=${issues}`)).issues).toMatchObject([{ id: '102', rank: '0|aa:' }])
    expect(events.map((e) => e.entity)).toEqual(['jira_status', 'jira_issue', 'jira_status'])
  })

  it('pages through issues', async () => {
    await choose(HOME)
    await refresh()
    const first = await get('issues?limit=2')
    expect(first).toMatchObject({ hasMore: true, issues: [{}, {}] })
    expect(await get(`issues?limit=2&since=${first.cursor}`)).toMatchObject({ hasMore: false, issues: [{}] })
  })
})

describe('issues that go away', () => {
  beforeEach(async () => {
    await choose(HOME)
    await refresh()
  })

  it('removes a deleted issue, and brings it back if it returns', async () => {
    const saved = jira.issues.get('101')!
    jira.issues.delete('101')
    await refresh()
    expect(await issue('101')).toMatchObject({ deleted: true })
    jira.addIssue(saved)
    await refresh()
    expect(await issue('101')).toMatchObject({ deleted: false })
  })

  it('removes an issue moved to an inactive project, but follows one moved to an active project', async () => {
    Object.assign(jira.issues.get('101')!, { projectId: PULSE, key: 'PULSE-9' })
    await refresh()
    expect(await issue('101')).toMatchObject({ deleted: true })
    await choose(PULSE)
    await refresh()
    expect(await issue('101')).toMatchObject({ deleted: false, key: 'PULSE-9', projectId: PULSE })
  })

  it('keeps an issue that only search is missing', async () => {
    const { cursor } = await get('issues')
    jira.hiddenFromSearch.add('101')
    await refresh()
    expect((await get(`issues?since=${cursor}`)).issues).toEqual([])
  })

  it("removes a project's issues when it is switched off", async () => {
    await choose(HOME, false)
    await refresh()
    expect(await liveKeys()).toEqual([])
  })

  it('survives an active project being deleted in Jira', async () => {
    jira.projects.delete(HOME)
    expect(await refresh()).not.toHaveProperty('problem')
    expect((await get('projects')).projects.find((p: { id: string }) => p.id === HOME).deleted).toBe(true)
    expect(await liveKeys()).toEqual([])
  })
})

describe('issues linked to a to-do', () => {
  it('are read even when their project is not active, until the to-do is deleted', async () => {
    const todo = await link('200')
    await refresh()
    expect(await liveKeys()).toEqual(['PULSE-1'])
    await link('200', todo.id, { deleted: true, modifiedAt: at(5) })
    await refresh()
    expect(await liveKeys()).toEqual([])
  })

  it('stay when their project is switched off, without the rest of it', async () => {
    await choose(HOME)
    await link('101')
    await refresh()
    await choose(HOME, false)
    await refresh()
    expect(await liveKeys()).toEqual(['HOME-2'])
  })

  it('are tombstoned when deleted in Jira; the to-do keeps its link', async () => {
    await link('200')
    await refresh()
    jira.issues.delete('200')
    expect(await refresh()).not.toHaveProperty('problem')
    expect(await issue('200')).toMatchObject({ deleted: true })
    const todos = await app.inject({ method: 'GET', url: '/v1/todos?since=0', headers })
    expect(todos.json().todos).toMatchObject([{ jiraIssueId: '200' }])
  })

  it('are checked 100 at a time', async () => {
    for (let i = 0; i < 101; i++) await link(String(5000 + i))
    await refresh()
    expect(jira.callsTo('/issue/bulkfetch').map((c) => c.body.issueIdsOrKeys.length)).toEqual([100, 1])
  })
})

describe('when Jira cannot be read', () => {
  beforeEach(async () => {
    await choose(HOME)
    await refresh()
  })

  it.each([
    ['the token is rejected', 'auth', () => (jira.failWith = 401)],
    ['the token lacks access', 'auth', () => (jira.failWith = 403)],
    ['Jira answers as if signed out', 'auth', () => (jira.anonymous = true)],
    ['Jira is down', 'unreachable', () => (jira.failWith = 503)],
    ['there is no connection', 'unreachable', () => (jira.offline = true)],
    ['it is rate limited', 'rate_limited', () => (jira.failWith = 429)],
    ['the request is refused', 'unexpected', () => (jira.failWith = 400)],
    ['search repeats a page for ever', 'unexpected', () => (jira.loopPages = true)],
  ])('keeps the last data when %s', async (_name, problem, breakIt) => {
    const before = await get('status')
    const { cursor } = await get('issues')
    breakIt()
    const status = await refresh()
    expect(status).toMatchObject({ connected: true, problem, lastSuccessAt: before.lastSuccessAt })
    expect(status.lastAttemptAt > before.lastAttemptAt).toBe(true)
    expect(JSON.stringify(status)).not.toContain('SECRET')
    expect((await get(`issues?since=${cursor}`)).issues).toEqual([])
    expect(await liveKeys()).toHaveLength(3)
    expect((await get('projects')).projects.every((p: { deleted: boolean }) => !p.deleted)).toBe(true)
  })

  it('clears the problem once it works again', async () => {
    jira.failWith = 401
    await refresh()
    jira.failWith = undefined
    const status = await refresh()
    expect(status).not.toHaveProperty('problem')
    expect(status.lastSuccessAt).toBe(status.lastAttemptAt)
  })
})

describe('without Jira settings', () => {
  it('runs, reports not connected and calls nothing', async () => {
    const plain = await buildTestApp({ jiraFetch: jira.fetch })
    try {
      jira.calls = []
      expect((await plain.inject({ method: 'POST', url: '/v1/jira/refresh', headers })).json()).toEqual({ connected: false })
      expect((await plain.inject({ method: 'GET', url: '/v1/jira/status', headers })).json()).toEqual({ connected: false })
      expect((await plain.inject({ method: 'GET', url: '/v1/jira/projects', headers })).json().projects).toEqual([])
      expect(jira.calls).toEqual([])
    } finally {
      await plain.close()
    }
  })
})

describe('starting up', () => {
  it('refreshes once the server is listening, not before', async () => {
    expect(jira.calls).toEqual([])
    const done = new Promise((resolve) => app.changes.on('change', (e) => e.entity === 'jira_status' && resolve(e)))
    await app.listen({ port: 0, host: '127.0.0.1' })
    await done
    expect((await get('projects')).projects).toHaveLength(3)
  })
})

describe('PUT /v1/jira/choices/:id', () => {
  const put = (id: string, body: Record<string, unknown>) =>
    app.inject({ method: 'PUT', url: `/v1/jira/choices/${id}`, headers, payload: body })
  const project = (overrides: Record<string, unknown> = {}) => ({ kind: 'project', jiraId: HOME, modifiedAt: at(0), ...overrides })

  it('loads a project as soon as it is switched on', async () => {
    const id = randomUUID()
    const res = await put(id, project())
    expect(res.json()).toMatchObject({ applied: true, choice: { id, ...project(), deleted: false } })
    await app.jira.refresh()
    expect(await liveKeys()).toHaveLength(3)
  })

  it('is picked up when it changes during a refresh', async () => {
    await choose(HOME)
    let once = true
    jira.onSearch = async () => {
      if (!once) return
      once = false
      await put(randomUUID(), project({ jiraId: PULSE }))
    }
    await refresh()
    expect(await liveKeys()).toContain('PULSE-1')
  })

  it('does not refresh for an epic', async () => {
    await put(randomUUID(), project({ kind: 'epic', jiraId: '100' }))
    expect(jira.calls).toEqual([])
    expect((await get('choices')).choices).toMatchObject([{ kind: 'epic', jiraId: '100' }])
  })

  it("keeps when an epic's next story may be suggested, until a later edit clears it", async () => {
    const id = randomUUID()
    const epic = project({ kind: 'epic', jiraId: '100' })
    const timing = { lastAddedAt: at(1), snoozedUntil: '2026-12-31' }
    expect((await put(id, { ...epic, ...timing })).json()).toMatchObject({ applied: true, choice: timing })
    expect((await get('choices')).choices).toMatchObject([timing])

    // An app that sends null, or leaves them out, clears them.
    const cleared = (await put(id, { ...epic, lastAddedAt: null, modifiedAt: at(2) })).json()
    expect(cleared.applied).toBe(true)
    expect(cleared.choice).not.toHaveProperty('lastAddedAt')
    expect(cleared.choice).not.toHaveProperty('snoozedUntil')
  })

  it('ignores an older edit, and a refresh never changes a choice', async () => {
    const id = randomUUID()
    await put(id, project({ modifiedAt: at(5), deleted: true }))
    const stale = (await put(id, project({ modifiedAt: at(1) }))).json()
    expect(stale).toMatchObject({ applied: false, choice: { deleted: true } })
    const before = await get('choices')
    await refresh()
    expect(await get('choices')).toEqual(before)
  })

  it.each([
    ['an unknown kind', project({ kind: 'sprint' })],
    ['a key instead of an id', project({ jiraId: 'HOME' })],
    ['no id', project({ jiraId: undefined })],
    ['a snooze that is not a day', project({ kind: 'epic', snoozedUntil: 'tomorrow' })],
  ])('rejects %s', async (_name, body) => {
    expect((await put(randomUUID(), body)).statusCode).toBe(400)
  })
})

describe('access', () => {
  it.each([
    ['GET', 'projects'],
    ['GET', 'issues'],
    ['GET', 'choices'],
    ['GET', 'status'],
    ['POST', 'refresh'],
  ] as const)('%s /v1/jira/%s requires a device key', async (method, path) => {
    expect((await app.inject({ method, url: `/v1/jira/${path}` })).statusCode).toBe(401)
  })
})
