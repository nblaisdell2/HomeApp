import type { FastifyPluginAsyncTypebox } from '@fastify/type-provider-typebox'
import { Type } from 'typebox'
import { authErrorResponses, bearerSecurity, ErrorResponse, ref } from '../../../schemas/common.js'
import {
  TimeBudgetChanges,
  TimeBudgetUpsert,
  TimeBudgetUpsertResult,
  type TimeBudgetUpsert as TimeBudgetUpsertBody,
} from '../../../schemas/todos.js'
import { listTimeBudgetChangesSince, upsertTimeBudget } from '../../../repositories/time-budgets.repository.js'
import { stripNulls } from '../../../lib/strip-nulls.js'

const KEY_PATTERNS: Record<TimeBudgetUpsertBody['scope'], RegExp> = {
  weekday: /^[1-7]$/,
  date: /^\d{4}-(0[1-9]|1[0-2])-(0[1-9]|[12]\d|3[01])$/,
  type: /^(need|have|want)$/,
  day_start: /^[1-7]$/,
  day_end: /^[1-7]$/,
  plan_reminder: /^weekly$/,
}

/** The key's format depends on the scope. Returns a message, or null when valid. */
export function budgetProblem(body: TimeBudgetUpsertBody): string | null {
  if (!KEY_PATTERNS[body.scope].test(body.key)) return `Invalid key "${body.key}" for scope ${body.scope}`
  if (body.scope === 'plan_reminder') {
    return body.minutes < 10080 ? null : 'The planning reminder is a minute of the week, below 10080'
  }
  if (body.scope !== 'type' && body.minutes > 1440) return 'A day has at most 1440 minutes'
  return null
}

const timeBudgets: FastifyPluginAsyncTypebox = async (app) => {
  app.get(
    '',
    {
      schema: {
        operationId: 'listTimeBudgetChanges',
        tags: ['todos'],
        summary: 'Time budgets changed since a cursor (use since=0 for everything)',
        description:
          'Hours available per weekday, per-date overrides and weekly targets per to-do type, ' +
          'including tombstones, whose version is greater than `since`.',
        security: bearerSecurity,
        querystring: Type.Object({
          since: Type.Integer({ format: 'int64', minimum: 0, default: 0 }),
          limit: Type.Integer({ minimum: 1, maximum: 1000, default: 500 }),
        }),
        response: { 200: ref(TimeBudgetChanges), ...authErrorResponses },
      },
    },
    async (request) => listTimeBudgetChangesSince(app.pg.pool, request.query.since, request.query.limit),
  )

  app.put(
    '/:id',
    {
      schema: {
        operationId: 'upsertTimeBudget',
        tags: ['todos'],
        summary: 'Set or remove (deleted=true) a time budget; last write wins',
        security: bearerSecurity,
        params: Type.Object({ id: Type.String({ format: 'uuid' }) }),
        body: ref(TimeBudgetUpsert),
        response: { 200: ref(TimeBudgetUpsertResult), 400: ref(ErrorResponse), ...authErrorResponses },
      },
      preValidation: stripNulls,
    },
    async (request) => {
      const problem = budgetProblem(request.body)
      if (problem) throw app.httpErrors.badRequest(problem)
      const result = await app.pg.transact((client) => upsertTimeBudget(client, request.params.id, request.body))
      if (result.applied) {
        app.changes.publish({ entity: 'time_budget', id: result.budget.id, version: result.budget.version })
      }
      return result
    },
  )
}

export default timeBudgets
