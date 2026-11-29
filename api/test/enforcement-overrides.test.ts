import { randomUUID } from 'node:crypto'
import { afterAll, beforeAll, beforeEach, describe, expect, it } from 'vitest'
import type { App } from '../src/app.js'
import { buildTestApp, issueTestKey, resetData } from './helpers.js'

let app: App
let phone: Record<string, string>
let tablet: Record<string, string>

beforeAll(async () => {
  app = await buildTestApp()
})
afterAll(() => app.close())
beforeEach(async () => {
  await resetData(app)
  phone = (await issueTestKey(app, 'phone')).headers
  tablet = (await issueTestKey(app, 'tablet')).headers
})

const at = (minute: number) => new Date(Date.UTC(2026, 10, 29, 12, minute)).toISOString()

const base = (overrides: Record<string, unknown> = {}) => ({
  todoId: randomUUID(),
  occurrenceId: randomUUID(),
  kind: 'alarm',
  reason: 'Sick day',
  overriddenAt: at(0),
  modifiedAt: at(0),
  ...overrides,
})

function put(id: string, body: Record<string, unknown>, headers = phone) {
  return app.inject({ method: 'PUT', url: `/v1/enforcement-overrides/${id}`, headers, payload: body })
}

function changes(since = 0, limit?: number) {
  const qs = new URLSearchParams({ since: String(since), ...(limit ? { limit: String(limit) } : {}) })
  return app.inject({ method: 'GET', url: `/v1/enforcement-overrides?${qs}`, headers: phone })
}

describe('PUT /v1/enforcement-overrides/:id', () => {
  it('records an override with the device it happened on', async () => {
    const id = randomUUID()
    const body = base({ kind: 'blocking', reason: 'Fever, staying in bed' })
    const res = await put(id, body)
    expect(res.statusCode).toBe(200)
    expect(res.json()).toMatchObject({ applied: true, override: { id, ...body, deviceName: 'phone', deleted: false } })
  })

  it('keeps the first device when the other device edits it later', async () => {
    const id = randomUUID()
    await put(id, base())
    const edit = (await put(id, base({ reason: 'Sick day (fixed typo)', modifiedAt: at(5) }), tablet)).json()
    expect(edit.applied).toBe(true)
    expect(edit.override).toMatchObject({ reason: 'Sick day (fixed typo)', deviceName: 'phone' })
  })

  it('applies newer edits, ignores older ones and same-time retries', async () => {
    const id = randomUUID()
    const first = (await put(id, base({ modifiedAt: at(5) }))).json()
    const stale = (await put(id, base({ reason: 'Old', modifiedAt: at(1) }))).json()
    expect(stale.applied).toBe(false)
    expect(stale.override.reason).toBe('Sick day')
    const retry = (await put(id, base({ modifiedAt: at(5) }))).json()
    expect(retry.applied).toBe(false)
    expect(retry.override.version).toBe(first.override.version)
  })

  it('soft-deletes with deleted=true', async () => {
    const id = randomUUID()
    await put(id, base())
    expect((await put(id, base({ modifiedAt: at(1), deleted: true }))).json().override.deleted).toBe(true)
  })

  it.each([
    ['an empty reason', { reason: '' }],
    ['an unknown kind', { kind: 'reminder' }],
    ['a bad time', { overriddenAt: 'yesterday' }],
    ['a non-uuid to-do', { todoId: 'x' }],
    ['a missing occurrence', { occurrenceId: undefined }],
  ])('rejects %s', async (_name, overrides) => {
    expect((await put(randomUUID(), base(overrides))).statusCode).toBe(400)
  })

  it('requires a device key', async () => {
    const res = await app.inject({ method: 'PUT', url: `/v1/enforcement-overrides/${randomUUID()}`, payload: base() })
    expect(res.statusCode).toBe(401)
  })
})

describe('GET /v1/enforcement-overrides?since=', () => {
  it('pages through changes, including tombstones', async () => {
    const ids = [randomUUID(), randomUUID(), randomUUID()]
    for (const id of ids) await put(id, base())
    await put(ids[0]!, base({ modifiedAt: at(9), deleted: true }))

    // Deleting ids[0] gave it the newest version, so it comes last.
    const first = (await changes(0, 2)).json()
    expect(first.overrides.map((o: { id: string }) => o.id)).toEqual([ids[1], ids[2]])
    expect(first.hasMore).toBe(true)
    const rest = (await changes(first.cursor)).json()
    expect(rest.hasMore).toBe(false)
    expect(rest.overrides.map((o: { id: string }) => o.id)).toEqual([ids[0]])
    expect(rest.overrides[0].deleted).toBe(true)
  })
})
