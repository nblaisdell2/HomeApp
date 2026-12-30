import { createHash } from 'node:crypto'

/**
 * The id of a one-off to-do's single occurrence. Must match TodoIds.occurrence(id, null) on
 * Android, so the server and the devices write the same row; both are pinned to the same value in
 * tests. Name-based (v3, MD5), like Java's UUID.nameUUIDFromBytes.
 */
export function oneOffOccurrenceId(todoId: string): string {
  const hash = createHash('md5').update(`home-todo-occurrence:${todoId.toLowerCase()}:once`).digest()
  hash[6] = (hash[6]! & 0x0f) | 0x30
  hash[8] = (hash[8]! & 0x3f) | 0x80
  const hex = hash.toString('hex')
  return [hex.slice(0, 8), hex.slice(8, 12), hex.slice(12, 16), hex.slice(16, 20), hex.slice(20)].join('-')
}
