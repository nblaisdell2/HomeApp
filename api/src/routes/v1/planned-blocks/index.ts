import type { FastifyPluginAsyncTypebox } from '@fastify/type-provider-typebox'
import { Type } from 'typebox'
import { authErrorResponses, bearerSecurity, ErrorResponse, ref } from '../../../schemas/common.js'
import {
  PlannedBlockChanges,
  PlannedBlockUpsert,
  PlannedBlockUpsertResult,
  type PlannedBlockUpsert as PlannedBlockUpsertBody,
} from '../../../schemas/todos.js'
import { listBlockChangesSince, upsertBlock } from '../../../repositories/planned-blocks.repository.js'
import { stripNulls } from '../../../lib/strip-nulls.js'

/**
 * A plan row has a date and no weekday; a template row a weekday and no date. A block ends by
 * midnight. Returns a message, or null when valid.
 */
export function blockProblem(body: PlannedBlockUpsertBody): string | null {
  if (body.template) {
    if (body.weekday == null || body.date != null) return 'A template block has a weekday and no date'
  } else if (body.date == null || body.weekday != null) {
    return 'A planned block has a date and no weekday'
  }
  if (body.startMinute + body.minutes > 1440) return 'A block must end by midnight'
  return null
}

/** Weekly planning (HOME-5): to-do occurrences placed into time blocks on the week grid. */
const plannedBlocks: FastifyPluginAsyncTypebox = async (app) => {
  app.get(
    '',
    {
      schema: {
        operationId: 'listPlannedBlockChanges',
        tags: ['todos'],
        summary: 'Planned blocks changed since a cursor (use since=0 for everything)',
        description:
          'Returns blocks on the week plan and the saved typical week, including removed tombstones, ' +
          'whose version is greater than `since`. Keep calling with the returned cursor while hasMore is true.',
        security: bearerSecurity,
        querystring: Type.Object({
          since: Type.Integer({ format: 'int64', minimum: 0, default: 0 }),
          limit: Type.Integer({ minimum: 1, maximum: 1000, default: 500 }),
        }),
        response: { 200: ref(PlannedBlockChanges), ...authErrorResponses },
      },
    },
    async (request) => listBlockChangesSince(app.pg.pool, request.query.since, request.query.limit),
  )

  app.put(
    '/:id',
    {
      schema: {
        operationId: 'upsertPlannedBlock',
        tags: ['todos'],
        summary: 'Place, move, resize or remove (deleted=true) a planned block; last write wins',
        security: bearerSecurity,
        params: Type.Object({ id: Type.String({ format: 'uuid' }) }),
        body: ref(PlannedBlockUpsert),
        response: { 200: ref(PlannedBlockUpsertResult), 400: ref(ErrorResponse), ...authErrorResponses },
      },
      preValidation: stripNulls,
    },
    async (request) => {
      const problem = blockProblem(request.body)
      if (problem) throw app.httpErrors.badRequest(problem)
      const result = await app.pg.transact((client) => upsertBlock(client, request.params.id, request.body))
      if (result.applied) {
        app.changes.publish({ entity: 'planned_block', id: result.block.id, version: result.block.version })
      }
      return result
    },
  )
}

export default plannedBlocks
