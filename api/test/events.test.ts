import { randomUUID } from 'node:crypto'
import { afterAll, beforeAll, describe, expect, it } from 'vitest'
import type { App } from '../src/app.js'
import { buildTestApp, issueTestKey, resetData } from './helpers.js'

// SSE needs a real socket (inject() waits for the response to end), so listen on a free port.
let app: App
let baseUrl: string
let headers: Record<string, string>

beforeAll(async () => {
  app = await buildTestApp()
  await resetData(app)
  headers = (await issueTestKey(app, 'tablet')).headers
  baseUrl = await app.listen({ port: 0, host: '127.0.0.1' })
})
afterAll(() => app.close())

/** Reads SSE frames from a fetch response until `predicate` matches one. */
async function readUntil(res: Response, predicate: (frame: string) => boolean, timeoutMs = 3000) {
  const reader = res.body!.pipeThrough(new TextDecoderStream()).getReader()
  const frames: string[] = []
  let buffer = ''
  const deadline = Date.now() + timeoutMs
  try {
    while (Date.now() < deadline) {
      const { value, done } = await reader.read()
      if (done) break
      buffer += value
      let idx
      while ((idx = buffer.indexOf('\n\n')) >= 0) {
        const frame = buffer.slice(0, idx)
        buffer = buffer.slice(idx + 2)
        frames.push(frame)
        if (predicate(frame)) return frames
      }
    }
    throw new Error(`no matching frame; got: ${JSON.stringify(frames)}`)
  } finally {
    await reader.cancel()
  }
}

describe('GET /v1/events', () => {
  it('requires a key', async () => {
    const res = await fetch(`${baseUrl}/v1/events`)
    expect(res.status).toBe(401)
  })

  it('sends ready, then a change event when another device writes', async () => {
    const res = await fetch(`${baseUrl}/v1/events`, { headers })
    expect(res.status).toBe(200)
    expect(res.headers.get('content-type')).toContain('text/event-stream')

    const id = randomUUID()
    setTimeout(() => {
      void fetch(`${baseUrl}/v1/shopping-items/${id}`, {
        method: 'PUT',
        headers: { ...headers, 'content-type': 'application/json' },
        body: JSON.stringify({ name: 'Milk', modifiedAt: new Date().toISOString() }),
      })
    }, 100)

    const frames = await readUntil(res, (f) => f.startsWith('event: change'))
    expect(frames.some((f) => f.includes('event: ready'))).toBe(true)
    const change = frames.find((f) => f.startsWith('event: change'))!
    const data = JSON.parse(change.split('\n').find((l) => l.startsWith('data: '))!.slice(6))
    expect(data).toMatchObject({ entity: 'shopping_item', id })
  })

  it.each([
    ['todo', 'todos', { title: 'Read', type: 'want', enforcement: 'none', steps: [] }],
    ['todo_occurrence', 'todo-occurrences', { todoId: randomUUID(), status: 'skipped', checkedStepIds: [] }],
    ['time_budget', 'time-budgets', { scope: 'weekday', key: '1', minutes: 300 }],
    [
      'enforcement_override',
      'enforcement-overrides',
      { todoId: randomUUID(), occurrenceId: randomUUID(), kind: 'alarm', reason: 'Sick day', overriddenAt: new Date().toISOString() },
    ],
    [
      'enforcement_pause',
      'enforcement-pauses',
      {
        startsAt: new Date().toISOString(),
        endsAt: new Date(Date.now() + 86_400_000).toISOString(),
        includeReminders: false,
        reason: 'Vacation',
      },
    ],
    ['planned_block', 'planned-blocks', { todoId: randomUUID(), template: false, date: '2026-12-01', startMinute: 1140, minutes: 60 }],
  ])('publishes a %s change', async (entity, path, body) => {
    const res = await fetch(`${baseUrl}/v1/events`, { headers })
    const id = randomUUID()
    setTimeout(() => {
      void fetch(`${baseUrl}/v1/${path}/${id}`, {
        method: 'PUT',
        headers: { ...headers, 'content-type': 'application/json' },
        body: JSON.stringify({ ...body, modifiedAt: new Date().toISOString() }),
      })
    }, 100)
    const frames = await readUntil(res, (f) => f.startsWith('event: change'))
    const change = frames.find((f) => f.startsWith('event: change'))!
    const data = JSON.parse(change.split('\n').find((l) => l.startsWith('data: '))!.slice(6))
    expect(data).toMatchObject({ entity, id })
  })

  it('sends heartbeat comments', async () => {
    const res = await fetch(`${baseUrl}/v1/events`, { headers })
    const frames = await readUntil(res, (f) => f.startsWith(': ping'))
    expect(frames.at(-1)).toBe(': ping')
  })
})
