import { existsSync } from 'node:fs'
import { randomUUID } from 'node:crypto'
import { buildApp, type App, type BuildAppOptions } from '../src/app.js'
import { generateDeviceKey } from '../src/lib/device-keys.js'
import { insertDevice } from '../src/repositories/devices.repository.js'

if (existsSync('.env')) process.loadEnvFile('.env')

export function testDatabaseUrl() {
  return process.env.TEST_DATABASE_URL ?? 'postgres://home:home@localhost:5433/home_test'
}

export async function buildTestApp(opts: Pick<BuildAppOptions, 'config' | 'jiraFetch'> = {}): Promise<App> {
  const app = await buildApp({
    // jira: null, so tests never use a real token from .env.
    config: { databaseUrl: testDatabaseUrl(), logLevel: 'silent', sseHeartbeatMs: 200, jira: null, ...opts.config },
    jiraFetch: opts.jiraFetch,
  })
  await app.ready()
  return app
}

export async function resetData(app: App) {
  await app.pg.query('TRUNCATE shopping_items, stores, todos, todo_occurrences, time_budgets, enforcement_overrides, enforcement_pauses, planned_blocks, jira_projects, jira_issues, jira_choices, devices')
  await app.pg.query('UPDATE jira_status SET last_attempt_at = NULL, last_success_at = NULL, problem = NULL')
}

/** Creates a device and returns its Authorization header. */
export async function issueTestKey(app: App, name = `device-${randomUUID().slice(0, 8)}`) {
  const key = generateDeviceKey()
  await insertDevice(app.pg.pool, name, key)
  return { name, key, headers: { authorization: `Bearer ${key}` } }
}
