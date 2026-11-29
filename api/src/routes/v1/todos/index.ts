import type { FastifyPluginAsyncTypebox } from '@fastify/type-provider-typebox'
import { Type } from 'typebox'
import { authErrorResponses, bearerSecurity, ErrorResponse, ref } from '../../../schemas/common.js'
import { TodoChanges, TodoUpsert, TodoUpsertResult, type TodoUpsert as TodoUpsertBody } from '../../../schemas/todos.js'
import { listTodoChangesSince, upsertTodo } from '../../../repositories/todos.repository.js'
import { stripNulls } from '../../../lib/strip-nulls.js'

/** Rules that span fields, which the JSON schema can't express. Returns a message, or null when valid. */
export function todoProblem(body: TodoUpsertBody): string | null {
  const rec = body.recurrence
  if (rec) {
    if (rec.freq === 'weekly' && !rec.weekdays) return 'A weekly recurrence needs at least one weekday'
    if (rec.freq !== 'weekly' && rec.weekdays != null) return 'weekdays only applies to a weekly recurrence'
    if (rec.freq === 'monthly' && rec.monthDay == null) return 'A monthly recurrence needs monthDay'
    if (rec.freq !== 'monthly' && rec.monthDay != null) return 'monthDay only applies to a monthly recurrence'
    if (rec.endsOn != null && rec.endsOn < rec.startsOn) return 'recurrence.endsOn is before startsOn'
    if (body.dueDate != null) return 'A recurring to-do has no dueDate; its schedule sets the days'
  } else if (body.weeklyTargetMinutes != null) {
    return 'weeklyTargetMinutes needs a recurring to-do'
  }
  if ((body.enforceStart == null) !== (body.enforceEnd == null)) {
    return 'enforceStart and enforceEnd must be set together'
  }
  if (new Set(body.steps.map((s) => s.id)).size !== body.steps.length) return 'Step ids must be unique'
  return null
}

const todos: FastifyPluginAsyncTypebox = async (app) => {
  app.get(
    '',
    {
      schema: {
        operationId: 'listTodoChanges',
        tags: ['todos'],
        summary: 'To-dos changed since a cursor (use since=0 for everything)',
        description:
          'Returns to-dos, including deleted tombstones, whose version is greater than `since`. ' +
          'Keep calling with the returned cursor while hasMore is true.',
        security: bearerSecurity,
        querystring: Type.Object({
          since: Type.Integer({ format: 'int64', minimum: 0, default: 0 }),
          limit: Type.Integer({ minimum: 1, maximum: 1000, default: 500 }),
        }),
        response: { 200: ref(TodoChanges), ...authErrorResponses },
      },
    },
    async (request) => listTodoChangesSince(app.pg.pool, request.query.since, request.query.limit),
  )

  app.put(
    '/:id',
    {
      schema: {
        operationId: 'upsertTodo',
        tags: ['todos'],
        summary: 'Create, update or delete (deleted=true) a to-do; last write wins',
        security: bearerSecurity,
        params: Type.Object({ id: Type.String({ format: 'uuid' }) }),
        body: ref(TodoUpsert),
        response: { 200: ref(TodoUpsertResult), 400: ref(ErrorResponse), ...authErrorResponses },
      },
      preValidation: stripNulls,
    },
    async (request) => {
      const problem = todoProblem(request.body)
      if (problem) throw app.httpErrors.badRequest(problem)
      const result = await app.pg.transact((client) => upsertTodo(client, request.params.id, request.body))
      if (result.applied) app.changes.publish({ entity: 'todo', id: result.todo.id, version: result.todo.version })
      return result
    },
  )
}

export default todos
