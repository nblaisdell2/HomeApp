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
  return app.inject({ method: 'PUT', url: `/v1/todo-occurrences/${id}`, headers, payload: body })
}

describe('PUT /v1/todo-occurrences/:id', () => {
  it('records a completed occurrence with its checked steps', async () => {
    const id = randomUUID()
    const todoId = randomUUID()
    const steps = [randomUUID(), randomUUID()]
    const res = await put(id, {
      todoId,
      occurrenceDate: '2026-11-30',
      status: 'done',
      completedAt: at(3),
      spentMinutes: 30,
      checkedStepIds: steps,
      modifiedAt: at(3),
    })
    expect(res.statusCode).toBe(200)
    expect(res.json()).toMatchObject({
      applied: true,
      occurrence: { id, todoId, occurrenceDate: '2026-11-30', status: 'done', completedAt: at(3), spentMinutes: 30, checkedStepIds: steps },
    })
  })

  it('lets two devices write the same derived id: the later write wins, a retry is a no-op', async () => {
    const id = randomUUID()
    const todoId = randomUUID()
    const tablet = { todoId, occurrenceDate: '2026-11-30', status: 'done', completedAt: at(2), checkedStepIds: [], modifiedAt: at(2) }
    const phone = { ...tablet, completedAt: at(1), modifiedAt: at(1) }
    expect((await put(id, tablet)).json().applied).toBe(true)
    const late = (await put(id, phone)).json()
    expect(late.applied).toBe(false)
    expect(late.occurrence.completedAt).toBe(at(2))

    const undo = (await put(id, { todoId, occurrenceDate: '2026-11-30', status: 'open', checkedStepIds: [], modifiedAt: at(4) })).json()
    expect(undo.applied).toBe(true)
    expect(undo.occurrence).not.toHaveProperty('completedAt')
  })

  it('round-trips alarm state: silenced, then released, and clears it on a later write', async () => {
    const id = randomUUID()
    const todoId = randomUUID()
    const open = { todoId, occurrenceDate: '2026-11-30', status: 'open', checkedStepIds: [] }
    const silenced = (await put(id, { ...open, silencedAt: at(1), modifiedAt: at(1) })).json()
    expect(silenced.occurrence).toMatchObject({ silencedAt: at(1) })
    expect(silenced.occurrence).not.toHaveProperty('releasedAt')
    const released = (await put(id, { ...open, silencedAt: at(1), releasedAt: at(3), modifiedAt: at(3) })).json()
    expect(released.occurrence).toMatchObject({ silencedAt: at(1), releasedAt: at(3) })
    const cleared = (await put(id, { ...open, modifiedAt: at(5) })).json()
    expect(cleared.occurrence).not.toHaveProperty('silencedAt')
    expect(cleared.occurrence).not.toHaveProperty('releasedAt')
  })

  it('stores a plan move for a one-off (no occurrence date)', async () => {
    const res = (
      await put(randomUUID(), { todoId: randomUUID(), status: 'open', plannedDate: '2026-12-02', checkedStepIds: [], modifiedAt: at(0) })
    ).json()
    expect(res.occurrence.plannedDate).toBe('2026-12-02')
    expect(res.occurrence).not.toHaveProperty('occurrenceDate')
  })

  it('validates the body', async () => {
    const ok = { todoId: randomUUID(), status: 'open', checkedStepIds: [], modifiedAt: at(0) }
    expect((await put(randomUUID(), { ...ok, status: 'later' })).statusCode).toBe(400)
    expect((await put(randomUUID(), { ...ok, status: 'done' })).statusCode).toBe(400) // no completedAt
    expect((await put(randomUUID(), { ...ok, checkedStepIds: ['x'] })).statusCode).toBe(400)
    expect((await put(randomUUID(), { ...ok, todoId: 'x' })).statusCode).toBe(400)
    expect((await put(randomUUID(), { ...ok, releasedAt: 'yesterday' })).statusCode).toBe(400)
  })
})

describe('GET /v1/todo-occurrences?since=', () => {
  it('returns changes after the cursor in one global version order with to-dos', async () => {
    const todo = (
      await app.inject({
        method: 'PUT',
        url: `/v1/todos/${randomUUID()}`,
        headers,
        payload: { title: 'Read', type: 'want', enforcement: 'none', steps: [], modifiedAt: at(0) },
      })
    ).json()
    const occ = (await put(randomUUID(), { todoId: todo.todo.id, status: 'skipped', checkedStepIds: [], modifiedAt: at(0) })).json()
    expect(occ.occurrence.version).toBeGreaterThan(todo.todo.version)

    const body = (await app.inject({ method: 'GET', url: '/v1/todo-occurrences?since=0', headers })).json()
    expect(body.occurrences).toHaveLength(1)
    const after = (await app.inject({ method: 'GET', url: `/v1/todo-occurrences?since=${body.cursor}`, headers })).json()
    expect(after).toEqual({ occurrences: [], cursor: body.cursor, hasMore: false })
  })
})
