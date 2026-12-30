import { setTimeout as delay } from 'node:timers/promises'
import type { FastifyPluginAsyncTypebox } from '@fastify/type-provider-typebox'
import { Type } from 'typebox'
import { authErrorResponses, bearerSecurity, ErrorResponse, ref } from '../../../schemas/common.js'
import {
  JiraChoiceChanges,
  JiraChoiceUpsert,
  JiraChoiceUpsertResult,
  JiraIssueChanges,
  JiraProjectChanges,
  JiraStatus,
} from '../../../schemas/jira.js'
import {
  listChoiceChangesSince,
  listIssueChangesSince,
  listProjectChangesSince,
  upsertChoice,
} from '../../../repositories/jira.repository.js'
import { stripNulls } from '../../../lib/strip-nulls.js'

/** How long "refresh now" waits. Below the app's 30s read timeout; the refresh itself carries on. */
const REFRESH_WAIT_MS = 20_000

const changesQuery = Type.Object({
  since: Type.Integer({ format: 'int64', minimum: 0, default: 0 }),
  limit: Type.Integer({ minimum: 1, maximum: 1000, default: 500 }),
})

/**
 * Jira work items (HOME-90). Projects and issues are read-only here: the server gets them from
 * Jira (plugins/jira.ts) and devices pull them. Choices are written by devices.
 */
const jira: FastifyPluginAsyncTypebox = async (app) => {
  app.get(
    '/projects',
    {
      schema: {
        operationId: 'listJiraProjectChanges',
        tags: ['jira'],
        summary: 'Jira projects changed since a cursor (use since=0 for everything)',
        description: 'Every project the server can see in Jira, active or not, including tombstones.',
        security: bearerSecurity,
        querystring: changesQuery,
        response: { 200: ref(JiraProjectChanges), ...authErrorResponses },
      },
    },
    async (request) => listProjectChangesSince(app.pg.pool, request.query.since, request.query.limit),
  )

  app.get(
    '/issues',
    {
      schema: {
        operationId: 'listJiraIssueChanges',
        tags: ['jira'],
        summary: 'Jira issues changed since a cursor (use since=0 for everything)',
        description:
          'Issues of active projects in any status, plus issues a to-do links to, including tombstones. ' +
          'Keep calling with the returned cursor while hasMore is true.',
        security: bearerSecurity,
        querystring: changesQuery,
        response: { 200: ref(JiraIssueChanges), ...authErrorResponses },
      },
    },
    async (request) => listIssueChangesSince(app.pg.pool, request.query.since, request.query.limit),
  )

  app.get(
    '/choices',
    {
      schema: {
        operationId: 'listJiraChoiceChanges',
        tags: ['jira'],
        summary: 'Active projects and working epics changed since a cursor (use since=0 for everything)',
        security: bearerSecurity,
        querystring: changesQuery,
        response: { 200: ref(JiraChoiceChanges), ...authErrorResponses },
      },
    },
    async (request) => listChoiceChangesSince(app.pg.pool, request.query.since, request.query.limit),
  )

  app.put(
    '/choices/:id',
    {
      schema: {
        operationId: 'upsertJiraChoice',
        tags: ['jira'],
        summary: 'Choose a project or epic, or switch it off (deleted=true); last write wins',
        description: 'Changing a project also refreshes from Jira, without waiting for it to finish.',
        security: bearerSecurity,
        params: Type.Object({ id: Type.String({ format: 'uuid' }) }),
        body: ref(JiraChoiceUpsert),
        response: { 200: ref(JiraChoiceUpsertResult), 400: ref(ErrorResponse), ...authErrorResponses },
      },
      preValidation: stripNulls,
    },
    async (request) => {
      const result = await app.pg.transact((client) => upsertChoice(client, request.params.id, request.body))
      if (result.applied) {
        app.changes.publish({ entity: 'jira_choice', id: result.choice.id, version: result.choice.version })
        if (result.choice.kind === 'project') void app.jira.refresh()
      }
      return result
    },
  )

  app.get(
    '/status',
    {
      schema: {
        operationId: 'getJiraStatus',
        tags: ['jira'],
        summary: 'Whether Jira is connected, how current its data is, and why it stopped updating',
        security: bearerSecurity,
        response: { 200: ref(JiraStatus), ...authErrorResponses },
      },
    },
    async () => app.jira.status(),
  )

  app.post(
    '/refresh',
    {
      schema: {
        operationId: 'refreshJira',
        tags: ['jira'],
        summary: 'Refresh from Jira now and return the resulting status',
        description: 'Waits up to 20 seconds. A slower refresh carries on, and a change event follows when it ends.',
        security: bearerSecurity,
        response: { 200: ref(JiraStatus), ...authErrorResponses },
      },
    },
    async () => {
      const waited = new AbortController()
      await Promise.race([
        app.jira.refresh(),
        delay(REFRESH_WAIT_MS, undefined, { signal: waited.signal }).catch(() => {}),
      ])
      waited.abort()
      return app.jira.status()
    },
  )
}

export default jira
