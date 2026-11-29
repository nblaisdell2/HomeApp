import type { FastifyPluginAsyncTypebox } from '@fastify/type-provider-typebox'
import { Type } from 'typebox'
import { authErrorResponses, bearerSecurity, ErrorResponse, ref } from '../../../schemas/common.js'
import {
  EnforcementPauseChanges,
  EnforcementPauseUpsert,
  EnforcementPauseUpsertResult,
} from '../../../schemas/todos.js'
import { listPauseChangesSince, upsertPause } from '../../../repositories/enforcement-pauses.repository.js'
import { stripNulls } from '../../../lib/strip-nulls.js'

/** Sick-day / vacation mode (HOME-88): periods when enforcement is paused on both devices. */
const enforcementPauses: FastifyPluginAsyncTypebox = async (app) => {
  app.get(
    '',
    {
      schema: {
        operationId: 'listEnforcementPauseChanges',
        tags: ['todos'],
        summary: 'Enforcement pauses changed since a cursor (use since=0 for everything)',
        description:
          'Returns pauses, including cancelled tombstones, whose version is greater than `since`. ' +
          'Keep calling with the returned cursor while hasMore is true.',
        security: bearerSecurity,
        querystring: Type.Object({
          since: Type.Integer({ format: 'int64', minimum: 0, default: 0 }),
          limit: Type.Integer({ minimum: 1, maximum: 1000, default: 500 }),
        }),
        response: { 200: ref(EnforcementPauseChanges), ...authErrorResponses },
      },
    },
    async (request) => listPauseChangesSince(app.pg.pool, request.query.since, request.query.limit),
  )

  app.put(
    '/:id',
    {
      schema: {
        operationId: 'upsertEnforcementPause',
        tags: ['todos'],
        summary: 'Start, change, end or cancel (deleted=true) an enforcement pause; last write wins',
        description: 'The device whose key first writes a pause is recorded as where it was set.',
        security: bearerSecurity,
        params: Type.Object({ id: Type.String({ format: 'uuid' }) }),
        body: ref(EnforcementPauseUpsert),
        response: { 200: ref(EnforcementPauseUpsertResult), 400: ref(ErrorResponse), ...authErrorResponses },
      },
      preValidation: stripNulls,
    },
    async (request) => {
      const body = request.body
      if (Date.parse(body.endsAt) <= Date.parse(body.startsAt)) {
        throw app.httpErrors.badRequest('endsAt must be after startsAt')
      }
      const deviceId = request.device?.id ?? null
      const result = await app.pg.transact((client) => upsertPause(client, request.params.id, body, deviceId))
      if (result.applied) {
        app.changes.publish({ entity: 'enforcement_pause', id: result.pause.id, version: result.pause.version })
      }
      return result
    },
  )
}

export default enforcementPauses
