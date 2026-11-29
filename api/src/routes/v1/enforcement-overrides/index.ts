import type { FastifyPluginAsyncTypebox } from '@fastify/type-provider-typebox'
import { Type } from 'typebox'
import { authErrorResponses, bearerSecurity, ErrorResponse, ref } from '../../../schemas/common.js'
import {
  EnforcementOverrideChanges,
  EnforcementOverrideUpsert,
  EnforcementOverrideUpsertResult,
} from '../../../schemas/todos.js'
import { listOverrideChangesSince, upsertOverride } from '../../../repositories/enforcement-overrides.repository.js'
import { stripNulls } from '../../../lib/strip-nulls.js'

/** Emergency overrides (HOME-75): the log of alarms and blocks got past, with the reason. */
const enforcementOverrides: FastifyPluginAsyncTypebox = async (app) => {
  app.get(
    '',
    {
      schema: {
        operationId: 'listEnforcementOverrideChanges',
        tags: ['todos'],
        summary: 'Emergency overrides changed since a cursor (use since=0 for everything)',
        description:
          'Returns overrides, including deleted tombstones, whose version is greater than `since`. ' +
          'Keep calling with the returned cursor while hasMore is true.',
        security: bearerSecurity,
        querystring: Type.Object({
          since: Type.Integer({ format: 'int64', minimum: 0, default: 0 }),
          limit: Type.Integer({ minimum: 1, maximum: 1000, default: 500 }),
        }),
        response: { 200: ref(EnforcementOverrideChanges), ...authErrorResponses },
      },
    },
    async (request) => listOverrideChangesSince(app.pg.pool, request.query.since, request.query.limit),
  )

  app.put(
    '/:id',
    {
      schema: {
        operationId: 'upsertEnforcementOverride',
        tags: ['todos'],
        summary: 'Record (or delete, deleted=true) an emergency override; last write wins',
        description: 'The device whose key first writes an override is recorded as where it happened.',
        security: bearerSecurity,
        params: Type.Object({ id: Type.String({ format: 'uuid' }) }),
        body: ref(EnforcementOverrideUpsert),
        response: { 200: ref(EnforcementOverrideUpsertResult), 400: ref(ErrorResponse), ...authErrorResponses },
      },
      preValidation: stripNulls,
    },
    async (request) => {
      const deviceId = request.device?.id ?? null
      const result = await app.pg.transact((client) => upsertOverride(client, request.params.id, request.body, deviceId))
      if (result.applied) {
        app.changes.publish({ entity: 'enforcement_override', id: result.override.id, version: result.override.version })
      }
      return result
    },
  )
}

export default enforcementOverrides
