import fp from 'fastify-plugin'
import type { FastifyInstance } from 'fastify'
import { JIRA_VARIABLES } from '../config.js'
import { JiraClient, JiraError } from '../lib/jira-client.js'
import {
  getRefreshStatus,
  loadRefreshInputs,
  storeRefresh,
  storeRefreshProblem,
} from '../repositories/jira.repository.js'
import { completeClosedTodos } from '../repositories/jira-todos.repository.js'
import type { JiraStatus } from '../schemas/jira.js'

const REFRESH_INTERVAL_MS = 15 * 60_000

/**
 * Keeps jira_projects and jira_issues in step with Jira (HOME-90): every 15 minutes once the
 * server is listening, and whenever [refresh] is called. A refresh also completes the to-dos
 * whose issue was closed (HOME-92). Without Jira settings it does nothing.
 */
export class JiraSync {
  private readonly client: JiraClient | null
  private readonly closing = new AbortController()
  private running: Promise<void> | null = null
  private again = false
  private timer: NodeJS.Timeout | undefined
  private scheduled = false

  constructor(
    private readonly app: FastifyInstance,
    fetchFn?: typeof fetch,
  ) {
    this.client = app.config.jira ? new JiraClient(app.config.jira, fetchFn, this.closing.signal) : null
  }

  async status(): Promise<JiraStatus> {
    const { problem, ...times } = await getRefreshStatus(this.app.pg.pool)
    const connected = this.client !== null
    // A problem from before Jira was disconnected no longer means anything.
    return { connected, ...times, ...(connected && problem ? { problem } : {}) }
  }

  /**
   * Refreshes from Jira; never rejects. One refresh runs at a time. Asking during one runs
   * another right after, because the first may have missed what prompted the call.
   */
  refresh(): Promise<void> {
    if (!this.client || this.closing.signal.aborted) return Promise.resolve()
    if (this.running) {
      this.again = true
      return this.running
    }
    this.running = this.run(this.client).finally(() => {
      this.running = null
      this.scheduleNext()
    })
    return this.running
  }

  /** Refreshes now, then keeps going on a timer. */
  start() {
    this.scheduled = true
    void this.refresh()
  }

  async stop() {
    this.closing.abort()
    clearTimeout(this.timer)
    await this.running
  }

  private scheduleNext() {
    clearTimeout(this.timer)
    if (!this.scheduled || this.closing.signal.aborted) return
    this.timer = setTimeout(() => void this.refresh(), REFRESH_INTERVAL_MS)
    this.timer.unref()
  }

  private async run(client: JiraClient) {
    do {
      this.again = false
      await this.refreshOnce(client)
    } while (this.again && !this.closing.signal.aborted)
  }

  private async refreshOnce(client: JiraClient) {
    const { pg, changes, log } = this.app
    const attemptedAt = new Date()
    try {
      // Read everything first: a failure part-way must leave the stored data alone.
      const { projects, issues } = await this.readJira(client)
      const changed = await pg.transact(async (tx) => ({
        ...(await storeRefresh(tx, projects, issues, attemptedAt)),
        completed: await completeClosedTodos(tx, new Date()),
      }))
      if (changed.project) changes.publish({ entity: 'jira_project', ...changed.project })
      if (changed.issue) changes.publish({ entity: 'jira_issue', ...changed.issue })
      if (changed.completed) changes.publish({ entity: 'todo_occurrence', ...changed.completed })
    } catch (err) {
      if (this.closing.signal.aborted) return // shutting down, not a Jira problem
      if (err instanceof JiraError) log.warn({ problem: err.problem }, `Jira refresh failed: ${err.message}`)
      else log.error({ err }, 'Jira refresh failed')
      try {
        await storeRefreshProblem(pg.pool, err instanceof JiraError ? err.problem : 'unexpected', attemptedAt)
      } catch (dbErr) {
        log.error({ err: dbErr }, 'could not record the Jira problem')
        return
      }
    }
    // The status isn't a versioned row; the event just tells open apps to fetch it again.
    changes.publish({ entity: 'jira_status', id: 'status', version: 0 })
  }

  /** Every project, and the issues to keep: those in active projects or linked to a to-do. */
  private async readJira(client: JiraClient) {
    const { activeProjectIds, linkedIssueIds, knownIssues } = await loadRefreshInputs(this.app.pg.pool)
    const projects = await client.listProjects()
    // Jira rejects a search that names a project it doesn't have.
    const active = new Set(projects.map((p) => p.id).filter((id) => activeProjectIds.has(id)))

    const found = await client.listIssues([...active])
    const foundIds = new Set(found.map((i) => i.id))
    // Search can lag behind Jira, so ask for a missing issue by id before treating it as gone.
    const missing = new Set([
      ...linkedIssueIds,
      ...knownIssues.filter((i) => active.has(i.projectId)).map((i) => i.id),
    ])
    const checked = await client.getIssues([...missing].filter((id) => !foundIds.has(id)))
    const kept = checked.filter((i) => active.has(i.projectId) || linkedIssueIds.has(i.id))
    return { projects, issues: [...found, ...kept] }
  }
}

export default fp<{ fetch?: typeof fetch | undefined }>(
  async (app, opts) => {
    const jira = new JiraSync(app, opts.fetch)
    app.decorate('jira', jira)

    // onListen, not onReady: tests and openapi:export build the app without serving it.
    app.addHook('onListen', async () => {
      if (!app.config.jira) {
        const missing = JIRA_VARIABLES.filter((name) => !process.env[name]?.trim())
        app.log.info({ missing }, 'Jira is not connected')
      }
      jira.start()
    })
    app.addHook('onClose', () => jira.stop())
  },
  { name: 'jira', dependencies: ['db', 'events'] },
)

declare module 'fastify' {
  interface FastifyInstance {
    jira: JiraSync
  }
}
