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
const day = (n: number) => new Date(Date.UTC(2026, 11, n, 9, 0)).toISOString()

const base = (overrides: Record<string, unknown> = {}) => ({
  startsAt: day(1),
  endsAt: day(8),
  includeReminders: true,
  reason: 'Vacation',
  modifiedAt: at(0),
  ...overrides,
})

function put(id: string, body: Record<string, unknown>, headers = phone) {
  return app.inject({ method: 'PUT', url: `/v1/enforcement-pauses/${id}`, headers, payload: body })
}

function changes(since = 0, limit?: number) {
  const qs = new URLSearchParams({ since: String(since), ...(limit ? { limit: String(limit) } : {}) })
  return app.inject({ method: 'GET', url: `/v1/enforcement-pauses?${qs}`, headers: phone })
}

describe('PUT /v1/enforcement-pauses/:id', () => {
  it('records a scheduled pause with the device it was set on', async () => {
    const id = randomUUID()
    const res = await put(id, base())
    expect(res.statusCode).toBe(200)
    expect(res.json()).toMatchObject({ applied: true, pause: { id, ...base(), deviceName: 'phone', deleted: false } })
  })

  it('resumes early from the other device: the new end applies, the first device is kept', async () => {
    const id = randomUUID()
    await put(id, base())
    const resumed = (await put(id, base({ endsAt: day(3), modifiedAt: at(5) }), tablet)).json()
    expect(resumed.applied).toBe(true)
    expect(resumed.pause).toMatchObject({ endsAt: day(3), deviceName: 'phone' })
  })

  it('applies newer edits, ignores older ones and same-time retries', async () => {
    const id = randomUUID()
    const first = (await put(id, base({ modifiedAt: at(5) }))).json()
    expect((await put(id, base({ reason: 'Old', modifiedAt: at(1) }))).json().applied).toBe(false)
    const retry = (await put(id, base({ modifiedAt: at(5) }))).json()
    expect(retry.applied).toBe(false)
    expect(retry.pause.version).toBe(first.pause.version)
  })

  it('cancels with deleted=true', async () => {
    const id = randomUUID()
    await put(id, base())
    expect((await put(id, base({ modifiedAt: at(1), deleted: true }))).json().pause.deleted).toBe(true)
  })

  it.each([
    ['an end before the start', { endsAt: day(1), startsAt: day(8) }],
    ['an end equal to the start', { endsAt: day(1) }],
    ['an empty reason', { reason: '' }],
    ['a bad time', { startsAt: 'tomorrow' }],
    ['a missing includeReminders', { includeReminders: undefined }],
  ])('rejects %s', async (_name, overrides) => {
    expect((await put(randomUUID(), base(overrides))).statusCode).toBe(400)
  })

  it('requires a device key', async () => {
    const res = await app.inject({ method: 'PUT', url: `/v1/enforcement-pauses/${randomUUID()}`, payload: base() })
    expect(res.statusCode).toBe(401)
  })
})

describe('GET /v1/enforcement-pauses?since=', () => {
  it('pages through changes, including tombstones', async () => {
    const ids = [randomUUID(), randomUUID(), randomUUID()]
    for (const id of ids) await put(id, base())
    await put(ids[0]!, base({ modifiedAt: at(9), deleted: true }))

    // Cancelling ids[0] gave it the newest version, so it comes last.
    const first = (await changes(0, 2)).json()
    expect(first.pauses.map((p: { id: string }) => p.id)).toEqual([ids[1], ids[2]])
    expect(first.hasMore).toBe(true)
    const rest = (await changes(first.cursor)).json()
    expect(rest.pauses.map((p: { id: string }) => p.id)).toEqual([ids[0]])
    expect(rest.pauses[0].deleted).toBe(true)
  })
})
