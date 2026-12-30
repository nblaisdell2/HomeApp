import { randomUUID } from 'node:crypto'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import type { App } from '../src/app.js'
import { oneOffOccurrenceId } from '../src/lib/todo-ids.js'
import type { ChangeEvent } from '../src/plugins/events.js'
import { FakeJira, TEST_JIRA } from './fake-jira.js'
import { buildTestApp, issueTestKey, resetData } from './helpers.js'

let app: App
let jira: FakeJira
let headers: Record<string, string>
let todoId: string

beforeEach(async () => {
  jira = new FakeJira()
  jira.addProject('10', 'HOME', 'Home')
  jira.addIssue({ id: '101', projectId: '10', key: 'HOME-2', title: 'Sync' })
  app = await buildTestApp({ config: { jira: TEST_JIRA }, jiraFetch: jira.fetch })
  await resetData(app)
  headers = (await issueTestKey(app)).headers
  todoId = randomUUID()
})
afterEach(() => app.close())

const ago = (minutes: number) => new Date(Date.now() - minutes * 60_000).toISOString()

async function put(path: string, payload: Record<string, unknown>) {
  const res = await app.inject({ method: 'PUT', url: `/v1/${path}`, headers, payload })
  expect(res.statusCode).toBe(200)
  expect(res.json().applied).toBe(true)
}

const putTodo = (extra: Record<string, unknown> = {}) =>
  put(`todos/${todoId}`, {
    title: 'Sync', type: 'need', enforcement: 'none', steps: [], jiraIssueId: '101', modifiedAt: ago(60), ...extra,
  })

const putOccurrence = (extra: Record<string, unknown>) =>
  put(`todo-occurrences/${oneOffOccurrenceId(todoId)}`, {
    todoId, status: 'open', checkedStepIds: [], modifiedAt: ago(30), ...extra,
  })

async function refresh() {
  await app.inject({ method: 'POST', url: '/v1/jira/refresh', headers })
}

function setIssue(category: 'new' | 'done') {
  jira.issues.get('101')!.category = category
}

async function occurrences() {
  const res = await app.inject({ method: 'GET', url: '/v1/todo-occurrences?since=0', headers })
  expect(res.statusCode).toBe(200)
  return res.json().occurrences
}

describe('oneOffOccurrenceId', () => {
  it('is the id the devices derive (pinned in TodoIdsTest too)', () => {
    const todo = '0b6a7f3e-2f4e-4c2a-9a39-1d5d5d0f1a11'
    expect(oneOffOccurrenceId(todo)).toBe('0670a80f-0d13-3f00-8498-a139407fe0ef')
    expect(oneOffOccurrenceId(todo.toUpperCase())).toBe(oneOffOccurrenceId(todo))
  })
})

describe('a to-do whose Jira issue is closed', () => {
  it('stays open while the issue is', async () => {
    await putTodo()
    await refresh()
    expect(await occurrences()).toEqual([])
  })

  it('is completed as a device would, and the devices are told', async () => {
    const steps = [{ id: randomUUID(), title: 'One' }, { id: randomUUID(), title: 'Two' }]
    await putTodo({ estimateMinutes: 45, steps })
    await refresh()
    const events: ChangeEvent[] = []
    app.changes.on('change', (e) => events.push(e))
    setIssue('done')
    await refresh()

    const [row, ...others] = await occurrences()
    expect(others).toEqual([])
    expect(row).toMatchObject({
      id: oneOffOccurrenceId(todoId), todoId, status: 'done', spentMinutes: 45, checkedStepIds: steps.map((s) => s.id), deleted: false,
    })
    expect(row).not.toHaveProperty('occurrenceDate')
    expect(Date.now() - Date.parse(row.completedAt)).toBeLessThan(10_000)
    expect(events).toContainEqual({ entity: 'todo_occurrence', id: row.id, version: row.version })
  })

  it('is completed even if it was added after the issue closed', async () => {
    setIssue('done')
    await putTodo()
    await refresh()
    expect(await occurrences()).toMatchObject([{ status: 'done' }])
  })

  it('keeps its planned day, and wins over a device whose clock is ahead', async () => {
    await putTodo()
    const ahead = new Date(Date.now() + 120_000).toISOString()
    await putOccurrence({ plannedDate: '2026-12-31', modifiedAt: ahead })
    setIssue('done')
    await refresh()
    const [row] = await occurrences()
    expect(row).toMatchObject({ status: 'done', plannedDate: '2026-12-31' })
    expect(row.modifiedAt > ahead).toBe(true)
  })

  it('stays open once reopened, through edits, until the issue is reopened and closed again', async () => {
    await putTodo()
    setIssue('done')
    await refresh()
    const later = (minutes: number) => new Date(Date.now() + minutes * 60_000).toISOString()
    await putOccurrence({ modifiedAt: later(1) })
    await refresh()
    await putTodo({ title: 'Renamed', modifiedAt: later(1) })
    await refresh()
    expect(await occurrences()).toMatchObject([{ status: 'open' }])

    setIssue('new')
    await refresh()
    expect(await occurrences()).toMatchObject([{ status: 'open' }])
    setIssue('done')
    await refresh()
    expect(await occurrences()).toMatchObject([{ status: 'done' }])
  })

  it('is left alone when it was already done, and may then be reopened', async () => {
    await putTodo()
    await putOccurrence({ status: 'done', completedAt: ago(30), spentMinutes: 5 })
    const before = await occurrences()
    setIssue('done')
    await refresh()
    expect(await occurrences()).toEqual(before)
    await putOccurrence({ modifiedAt: ago(1) })
    await refresh()
    expect(await occurrences()).toMatchObject([{ status: 'open' }])
  })

  it('is completed when its only row was a removed one', async () => {
    await putTodo()
    await putOccurrence({ plannedDate: '2026-12-31', deleted: true })
    setIssue('done')
    await refresh()
    const [row] = await occurrences()
    expect(row).toMatchObject({ status: 'done', deleted: false })
    expect(row).not.toHaveProperty('plannedDate')
  })

  it('is not touched once deleted, or when the issue is deleted instead', async () => {
    await putTodo()
    await refresh()
    jira.issues.delete('101')
    await refresh()
    jira.addIssue({ id: '101', projectId: '10', key: 'HOME-2', title: 'Sync', category: 'done' })
    await putTodo({ deleted: true, modifiedAt: ago(1) })
    await refresh()
    expect(await occurrences()).toEqual([])
  })

  it('waits when Jira cannot be read', async () => {
    await putTodo()
    await refresh()
    setIssue('done')
    jira.failWith = 503
    await refresh()
    expect(await occurrences()).toEqual([])
    jira.failWith = undefined
    await refresh()
    expect(await occurrences()).toMatchObject([{ status: 'done' }])
  })
})
