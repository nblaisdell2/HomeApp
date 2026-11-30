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

function put(id: string, body: Record<string, unknown>) {
  return app.inject({ method: 'PUT', url: `/v1/time-budgets/${id}`, headers, payload: body })
}

describe('PUT /v1/time-budgets/:id', () => {
  it.each([
    ['weekday', '1', 300],
    ['weekday', '7', 720],
    ['date', '2026-12-24', 0],
    ['type', 'want', 600],
    ['day_start', '1', 360],
    ['day_end', '7', 1380],
    ['plan_reminder', 'weekly', 9720],
  ])('stores a %s budget (key %s)', async (scope, key, minutes) => {
    const id = randomUUID()
    const res = await put(id, { scope, key, minutes, modifiedAt: at(0) })
    expect(res.statusCode).toBe(200)
    expect(res.json()).toMatchObject({ applied: true, budget: { id, scope, key, minutes, deleted: false } })
  })

  it.each([
    ['weekday', '0'],
    ['weekday', '8'],
    ['weekday', 'mon'],
    ['date', '2026-12-32'],
    ['date', '12/24/2026'],
    ['type', 'event'],
    ['day_start', '0'],
    ['day_end', 'sun'],
    ['plan_reminder', '1'],
    ['plan_reminder', 'daily'],
    ['month', '1'],
  ])('rejects scope %s with key %s', async (scope, key) => {
    expect((await put(randomUUID(), { scope, key, minutes: 60, modifiedAt: at(0) })).statusCode).toBe(400)
  })

  it('caps a day at 24 hours and a weekly type target at a week', async () => {
    expect((await put(randomUUID(), { scope: 'weekday', key: '1', minutes: -1, modifiedAt: at(0) })).statusCode).toBe(400)
    expect((await put(randomUUID(), { scope: 'weekday', key: '1', minutes: 1441, modifiedAt: at(0) })).statusCode).toBe(400)
    expect((await put(randomUUID(), { scope: 'date', key: '2026-12-24', minutes: 1441, modifiedAt: at(0) })).statusCode).toBe(400)
    expect((await put(randomUUID(), { scope: 'type', key: 'want', minutes: 1800, modifiedAt: at(0) })).statusCode).toBe(200)
    expect((await put(randomUUID(), { scope: 'type', key: 'want', minutes: 10081, modifiedAt: at(0) })).statusCode).toBe(400)
    expect((await put(randomUUID(), { scope: 'day_end', key: '1', minutes: 1440, modifiedAt: at(0) })).statusCode).toBe(200)
    expect((await put(randomUUID(), { scope: 'day_end', key: '1', minutes: 1441, modifiedAt: at(0) })).statusCode).toBe(400)
    expect((await put(randomUUID(), { scope: 'plan_reminder', key: 'weekly', minutes: 10079, modifiedAt: at(0) })).statusCode).toBe(200)
    expect((await put(randomUUID(), { scope: 'plan_reminder', key: 'weekly', minutes: 10080, modifiedAt: at(0) })).statusCode).toBe(400)
  })

  it('removes an override with a tombstone and revives it with a newer write', async () => {
    const id = randomUUID()
    await put(id, { scope: 'date', key: '2026-12-24', minutes: 120, modifiedAt: at(0) })
    const removed = (await put(id, { scope: 'date', key: '2026-12-24', minutes: 120, modifiedAt: at(1), deleted: true })).json()
    expect(removed.budget.deleted).toBe(true)
    const revived = (await put(id, { scope: 'date', key: '2026-12-24', minutes: 60, modifiedAt: at(2) })).json()
    expect(revived.budget).toMatchObject({ deleted: false, minutes: 60 })
    const stale = (await put(id, { scope: 'date', key: '2026-12-24', minutes: 999, modifiedAt: at(1) })).json()
    expect(stale.applied).toBe(false)
  })
})

describe('GET /v1/time-budgets?since=', () => {
  it('pages through changes', async () => {
    for (let day = 1; day <= 3; day++) {
      await put(randomUUID(), { scope: 'weekday', key: String(day), minutes: 240, modifiedAt: at(day) })
    }
    const page1 = (await app.inject({ method: 'GET', url: '/v1/time-budgets?since=0&limit=2', headers })).json()
    expect(page1.budgets).toHaveLength(2)
    expect(page1.hasMore).toBe(true)
    const page2 = (await app.inject({ method: 'GET', url: `/v1/time-budgets?since=${page1.cursor}`, headers })).json()
    expect(page2.budgets).toHaveLength(1)
    expect(page2.hasMore).toBe(false)
  })
})
