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

const at = (minute: number) => new Date(Date.UTC(2026, 10, 29, 12, minute)).toISOString()
const todoId = randomUUID()

const plan = (overrides: Record<string, unknown> = {}) => ({
  todoId,
  occurrenceDate: '2026-12-01',
  template: false,
  date: '2026-12-01',
  startMinute: 19 * 60,
  minutes: 60,
  modifiedAt: at(0),
  ...overrides,
})

const template = (overrides: Record<string, unknown> = {}) => ({
  todoId,
  template: true,
  weekday: 2,
  startMinute: 19 * 60,
  minutes: 60,
  modifiedAt: at(0),
  ...overrides,
})

function put(id: string, body: Record<string, unknown>) {
  return app.inject({ method: 'PUT', url: `/v1/planned-blocks/${id}`, headers, payload: body })
}

function changes(since = 0, limit?: number) {
  const qs = new URLSearchParams({ since: String(since), ...(limit ? { limit: String(limit) } : {}) })
  return app.inject({ method: 'GET', url: `/v1/planned-blocks?${qs}`, headers })
}

describe('PUT /v1/planned-blocks/:id', () => {
  it('places a block on a date', async () => {
    const id = randomUUID()
    const res = await put(id, plan())
    expect(res.statusCode).toBe(200)
    expect(res.json()).toMatchObject({ applied: true, block: { id, ...plan(), deleted: false } })
  })

  it('places a block for a one-off, which has no occurrence date', async () => {
    const id = randomUUID()
    const block = (await put(id, plan({ occurrenceDate: undefined }))).json().block
    expect(block).not.toHaveProperty('occurrenceDate')
    expect(block.date).toBe('2026-12-01')
  })

  it('stores a template block by weekday', async () => {
    const id = randomUUID()
    const block = (await put(id, template())).json().block
    expect(block).toMatchObject({ template: true, weekday: 2 })
    expect(block).not.toHaveProperty('date')
  })

  it('moves and resizes with newer edits, ignores older ones and same-time retries', async () => {
    const id = randomUUID()
    await put(id, plan())
    const moved = (await put(id, plan({ date: '2026-12-02', startMinute: 600, minutes: 90, modifiedAt: at(5) }))).json()
    expect(moved.applied).toBe(true)
    expect(moved.block).toMatchObject({ date: '2026-12-02', startMinute: 600, minutes: 90 })
    const stale = (await put(id, plan({ startMinute: 0, modifiedAt: at(1) }))).json()
    expect(stale.applied).toBe(false)
    expect(stale.block.startMinute).toBe(600)
    const retry = (await put(id, plan({ date: '2026-12-02', startMinute: 600, minutes: 90, modifiedAt: at(5) }))).json()
    expect(retry.applied).toBe(false)
    expect(retry.block.version).toBe(moved.block.version)
  })

  it('removes with deleted=true', async () => {
    const id = randomUUID()
    await put(id, plan())
    expect((await put(id, plan({ modifiedAt: at(1), deleted: true }))).json().block.deleted).toBe(true)
  })

  it('allows a block that ends exactly at midnight', async () => {
    expect((await put(randomUUID(), plan({ startMinute: 1380, minutes: 60 }))).statusCode).toBe(200)
  })

  it.each([
    ['a block past midnight', plan({ startMinute: 1400, minutes: 60 })],
    ['a plan block without a date', plan({ date: undefined })],
    ['a plan block with a weekday', plan({ weekday: 1 })],
    ['a template block without a weekday', template({ weekday: undefined })],
    ['a template block with a date', template({ date: '2026-12-01' })],
    ['weekday 8', template({ weekday: 8 })],
    ['a start of 1440', plan({ startMinute: 1440, minutes: 5 })],
    ['a block shorter than 5 minutes', plan({ minutes: 4 })],
    ['a bad date', plan({ date: '2026-13-01' })],
  ])('rejects %s', async (_name, body) => {
    expect((await put(randomUUID(), body)).statusCode).toBe(400)
  })

  it('requires a device key', async () => {
    const res = await app.inject({ method: 'PUT', url: `/v1/planned-blocks/${randomUUID()}`, payload: plan() })
    expect(res.statusCode).toBe(401)
  })
})

describe('GET /v1/planned-blocks?since=', () => {
  it('pages through changes, including tombstones', async () => {
    const ids = [randomUUID(), randomUUID(), randomUUID()]
    for (const id of ids) await put(id, plan())
    await put(ids[0]!, plan({ modifiedAt: at(9), deleted: true }))

    // Removing ids[0] gave it the newest version, so it comes last.
    const first = (await changes(0, 2)).json()
    expect(first.blocks.map((b: { id: string }) => b.id)).toEqual([ids[1], ids[2]])
    expect(first.hasMore).toBe(true)
    const rest = (await changes(first.cursor)).json()
    expect(rest.blocks.map((b: { id: string }) => b.id)).toEqual([ids[0]])
    expect(rest.blocks[0].deleted).toBe(true)
  })
})
