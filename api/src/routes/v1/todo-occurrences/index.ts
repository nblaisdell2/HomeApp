import type { FastifyPluginAsyncTypebox } from '@fastify/type-provider-typebox'
import { Type } from 'typebox'
import { authErrorResponses, bearerSecurity, ErrorResponse, ref } from '../../../schemas/common.js'
import { TodoOccurrenceChanges, TodoOccurrenceUpsert, TodoOccurrenceUpsertResult } from '../../../schemas/todos.js'
import { listOccurrenceChangesSince, upsertOccurrence } from '../../../repositories/todo-occurrences.repository.js'
import { stripNulls } from '../../../lib/strip-nulls.js'

const todoOccurrences: FastifyPluginAsyncTypebox = async (app) => {
  app.get(
    '',
    {
      schema: {
        operationId: 'listTodoOccurrenceChanges',
        tags: ['todos'],
        summary: 'To-do occurrences changed since a cursor (use since=0 for everything)',
        description:
          'Returns occurrences (done, skipped, planned or partly checked instances of a to-do), ' +
          'including tombstones, whose version is greater than `since`.',
        security: bearerSecurity,
        querystring: Type.Object({
          since: Type.Integer({ format: 'int64', minimum: 0, default: 0 }),
          limit: Type.Integer({ minimum: 1, maximum: 1000, default: 500 }),
        }),
        response: { 200: ref(TodoOccurrenceChanges), ...authErrorResponses },
      },
    },
    async (request) => listOccurrenceChangesSince(app.pg.pool, request.query.since, request.query.limit),
  )

  app.put(
    '/:id',
    {
      schema: {
        operationId: 'upsertTodoOccurrence',
        tags: ['todos'],
        summary: 'Record the state of one occurrence of a to-do; last write wins',
        security: bearerSecurity,
        params: Type.Object({ id: Type.String({ format: 'uuid' }) }),
        body: ref(TodoOccurrenceUpsert),
        response: { 200: ref(TodoOccurrenceUpsertResult), 400: ref(ErrorResponse), ...authErrorResponses },
      },
      preValidation: stripNulls,
    },
    async (request) => {
      if (request.body.status === 'done' && request.body.completedAt == null) {
        throw app.httpErrors.badRequest('A done occurrence needs completedAt')
      }
      const result = await app.pg.transact((client) => upsertOccurrence(client, request.params.id, request.body))
      if (result.applied) {
        app.changes.publish({ entity: 'todo_occurrence', id: result.occurrence.id, version: result.occurrence.version })
      }
      return result
    },
  )
}

export default todoOccurrences
