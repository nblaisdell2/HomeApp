import { randomUUID } from 'node:crypto'
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import type { App } from '../src/app.js'
import { buildTestApp, issueTestKey, resetData } from './helpers.js'

let app: App
let headers: Record<string, string>

beforeAll(async () => {
  app = await buildTestApp()
})
afterAll(() => app.close())
beforeEach(async () => {
  await resetData(app)
  headers = (await issueTestKey(app)).headers
})

const at = (minute: number) => new Date(Date.UTC(2026, 10, 26, 12, minute)).toISOString()

const base = (overrides: Record<string, unknown> = {}) => ({
  title: 'Laundry',
  type: 'need',
  enforcement: 'none',
  steps: [],
  modifiedAt: at(0),
  ...overrides,
})

function put(id: string, body: Record<string, unknown>) {
  return app.inject({ method: 'PUT', url: `/v1/todos/${id}`, headers, payload: body })
}

function changes(since = 0, limit?: number) {
  const qs = new URLSearchParams({ since: String(since), ...(limit ? { limit: String(limit) } : {}) })
  return app.inject({ method: 'GET', url: `/v1/todos?${qs}`, headers })
}

describe('PUT /v1/todos/:id', () => {
  it('creates a one-off to-do and keeps local dates and times exactly', async () => {
    const id = randomUUID()
    const res = await put(
      id,
      base({
        dueDate: '2026-03-08', // a DST change day in New York: must not shift
        dueTime: '06:30',
        estimateMinutes: 45,
        enforcement: 'blocking',
        enforceStart: '06:00',
        enforceEnd: '09:00',
        notes: 'Whites first',
      }),
    )
    expect(res.statusCode).toBe(200)
    expect(res.json()).toMatchObject({
      applied: true,
      todo: {
        id,
        title: 'Laundry',
        type: 'need',
        dueDate: '2026-03-08',
        dueTime: '06:30',
        estimateMinutes: 45,
        enforcement: 'blocking',
        enforceStart: '06:00',
        enforceEnd: '09:00',
        steps: [],
        deleted: false,
      },
    })
    expect(res.json().todo).not.toHaveProperty('recurrence')
  })

  it('round-trips a recurrence and a checklist', async () => {
    const id = randomUUID()
    const steps = [
      { id: randomUUID(), title: 'Brush teeth' },
      { id: randomUUID(), title: 'Make bed' },
    ]
    const recurrence = { freq: 'weekly', interval: 1, weekdays: 0b0011111, startsOn: '2026-11-30', carryOver: false }
    const res = (await put(id, base({ title: 'Morning Routine', recurrence, steps, weeklyTargetMinutes: 150 }))).json()
    expect(res.todo.recurrence).toEqual(recurrence)
    expect(res.todo.steps).toEqual(steps)
    expect(res.todo.weeklyTargetMinutes).toBe(150)

    const pulled = (await changes()).json().todos[0]
    expect(pulled.recurrence).toEqual(recurrence)
    expect(pulled.steps).toEqual(steps)
  })

  it('accepts nulls for unset optional fields, including inside recurrence', async () => {
    const res = await put(
      randomUUID(),
      base({
        notes: null,
        dueDate: null,
        recurrence: { freq: 'daily', interval: 2, weekdays: null, monthDay: null, startsOn: '2026-11-01', endsOn: null, carryOver: true },
      }),
    )
    expect(res.statusCode).toBe(200)
    expect(res.json().todo.recurrence).toEqual({ freq: 'daily', interval: 2, startsOn: '2026-11-01', carryOver: true })
  })

  it('round-trips an alarm with its dismiss delay, and clears the delay when omitted', async () => {
    const id = randomUUID()
    const alarm = (await put(id, base({ enforcement: 'alarm', dueTime: '07:00', dismissDelaySeconds: 120 }))).json()
    expect(alarm.todo).toMatchObject({ enforcement: 'alarm', dueTime: '07:00', dismissDelaySeconds: 120 })
    const plain = (await put(id, base({ modifiedAt: at(1) }))).json()
    expect(plain.todo).not.toHaveProperty('dismissDelaySeconds')
  })

  it('clears omitted optional fields on a later write (full replacement)', async () => {
    const id = randomUUID()
    await put(id, base({ dueDate: '2026-12-01', estimateMinutes: 30 }))
    const res = (await put(id, base({ modifiedAt: at(1) }))).json()
    expect(res.todo).not.toHaveProperty('dueDate')
    expect(res.todo).not.toHaveProperty('estimateMinutes')
  })

  it('applies newer edits, ignores older ones and same-time retries', async () => {
    const id = randomUUID()
    const first = (await put(id, base({ modifiedAt: at(5) }))).json()
    const stale = (await put(id, base({ title: 'Old', modifiedAt: at(1) }))).json()
    expect(stale.applied).toBe(false)
    expect(stale.todo.title).toBe('Laundry')
    const retry = (await put(id, base({ modifiedAt: at(5) }))).json()
    expect(retry.applied).toBe(false)
    expect(retry.todo.version).toBe(first.todo.version)
    const newer = (await put(id, base({ title: 'Laundry (darks)', modifiedAt: at(9) }))).json()
    expect(newer.applied).toBe(true)
    expect(newer.todo.version).toBeGreaterThan(first.todo.version)
  })

  it('soft-deletes with deleted=true', async () => {
    const id = randomUUID()
    await put(id, base())
    const res = (await put(id, base({ modifiedAt: at(1), deleted: true }))).json()
    expect(res.todo.deleted).toBe(true)
  })

  it.each([
    ['an empty title', { title: '' }],
    ['an unknown type', { type: 'maybe' }],
    ['an unknown enforcement level', { enforcement: 'loud' }],
    ['a bad time', { dueTime: '6:30' }],
    ['a 24:00 time', { dueTime: '24:00' }],
    ['a bad date', { dueDate: '2026-13-01' }],
    ['a zero estimate', { estimateMinutes: 0 }],
    ['a weekly rule without weekdays', { recurrence: { freq: 'weekly', interval: 1, startsOn: '2026-11-30', carryOver: false } }],
    ['weekdays on a daily rule', { recurrence: { freq: 'daily', interval: 1, weekdays: 1, startsOn: '2026-11-30', carryOver: false } }],
    ['a monthly rule without monthDay', { recurrence: { freq: 'monthly', interval: 1, startsOn: '2026-11-30', carryOver: false } }],
    ['a zero interval', { recurrence: { freq: 'daily', interval: 0, startsOn: '2026-11-30', carryOver: false } }],
    ['endsOn before startsOn', { recurrence: { freq: 'daily', interval: 1, startsOn: '2026-11-30', endsOn: '2026-11-01', carryOver: false } }],
    ['a due date on a recurring to-do', { dueDate: '2026-12-01', recurrence: { freq: 'daily', interval: 1, startsOn: '2026-11-30', carryOver: false } }],
    ['a weekly target on a one-off', { weeklyTargetMinutes: 60 }],
    ['half an enforcement window', { enforceStart: '06:00' }],
    ['a negative dismiss delay', { dismissDelaySeconds: -1 }],
    ['a dismiss delay over an hour', { dismissDelaySeconds: 3601 }],
    ['duplicate step ids', { steps: [{ id: '00000000-0000-4000-8000-000000000001', title: 'a' }, { id: '00000000-0000-4000-8000-000000000001', title: 'b' }] }],
  ])('rejects %s', async (_name, overrides) => {
    expect((await put(randomUUID(), base(overrides))).statusCode).toBe(400)
  })

  it('rejects a non-uuid id and requires a device key', async () => {
    expect((await put('nope', base())).statusCode).toBe(400)
    const res = await app.inject({ method: 'PUT', url: `/v1/todos/${randomUUID()}`, payload: base() })
    expect(res.statusCode).toBe(401)
  })
})

describe('GET /v1/todos?since=', () => {
  it('pages through changes, including tombstones', async () => {
    const ids = [randomUUID(), randomUUID(), randomUUID()]
    for (const [i, id] of ids.entries()) await put(id, base({ title: `To-do ${i}`, modifiedAt: at(i) }))
    await put(ids[0]!, base({ modifiedAt: at(9), deleted: true }))

    const page1 = (await changes(0, 2)).json()
    expect(page1.todos).toHaveLength(2)
    expect(page1.hasMore).toBe(true)
    const page2 = (await changes(page1.cursor, 2)).json()
    expect(page2.hasMore).toBe(false)
    const all = [...page1.todos, ...page2.todos]
    expect(all.find((t: { id: string }) => t.id === ids[0]).deleted).toBe(true)
    expect((await changes(page2.cursor)).json()).toEqual({ todos: [], cursor: page2.cursor, hasMore: false })
  })
})

describe('jiraIssueId', () => {
  it('is kept, cleared when left out, and must be a numeric id', async () => {
    const id = randomUUID()
    expect((await put(id, base({ jiraIssueId: '12630' }))).json().todo.jiraIssueId).toBe('12630')
    expect((await changes()).json().todos[0].jiraIssueId).toBe('12630')
    expect((await put(id, base({ modifiedAt: at(1) }))).json().todo).not.toHaveProperty('jiraIssueId')
    expect((await put(id, base({ modifiedAt: at(2), jiraIssueId: 'HOME-90' }))).statusCode).toBe(400)
  })
})
