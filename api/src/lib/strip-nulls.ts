import type { FastifyRequest } from 'fastify'

/**
 * preValidation hook for upsert bodies: treats `"field": null` as "field not set".
 *
 * Fastify's Ajv coerces null to "" for string fields, so a client that spells an unset
 * optional field as null (kotlinx.serialization does by default) would otherwise fail
 * format checks like uuid/date-time, or store an empty string. Nested objects (a to-do's
 * recurrence) are cleaned the same way; arrays are left alone.
 */
export async function stripNulls(request: FastifyRequest) {
  removeNulls(request.body)
}

function removeNulls(value: unknown) {
  if (!value || typeof value !== 'object' || Array.isArray(value)) return
  for (const [key, field] of Object.entries(value)) {
    if (field === null) delete (value as Record<string, unknown>)[key]
    else removeNulls(field)
  }
}
