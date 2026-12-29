import type { FastifyPluginAsync } from 'fastify'
import health from './health.js'
import shoppingItems from './shopping-items/index.js'
import stores from './stores/index.js'
import events from './events/index.js'
import todos from './todos/index.js'
import todoOccurrences from './todo-occurrences/index.js'
import timeBudgets from './time-budgets/index.js'
import enforcementOverrides from './enforcement-overrides/index.js'
import enforcementPauses from './enforcement-pauses/index.js'
import plannedBlocks from './planned-blocks/index.js'
import jira from './jira/index.js'

/**
 * Everything under /v1 requires a device API key. The hook is added inside this
 * (encapsulated) plugin, so it applies to these routes only, not to the public /health.
 */
const v1: FastifyPluginAsync = async (app) => {
  app.addHook('onRequest', app.authenticate)

  await app.register(health)
  await app.register(shoppingItems, { prefix: '/shopping-items' })
  await app.register(stores, { prefix: '/stores' })
  await app.register(todos, { prefix: '/todos' })
  await app.register(todoOccurrences, { prefix: '/todo-occurrences' })
  await app.register(timeBudgets, { prefix: '/time-budgets' })
  await app.register(enforcementOverrides, { prefix: '/enforcement-overrides' })
  await app.register(enforcementPauses, { prefix: '/enforcement-pauses' })
  await app.register(plannedBlocks, { prefix: '/planned-blocks' })
  await app.register(jira, { prefix: '/jira' })
  await app.register(events, { prefix: '/events' })
}

export default v1
