import { afterEach, describe, expect, it, vi } from 'vitest'
import { loadConfig } from '../src/config.js'

afterEach(() => vi.unstubAllEnvs())

function withJira(site: string, email: string, token: string) {
  vi.stubEnv('JIRA_SITE', site)
  vi.stubEnv('JIRA_EMAIL', email)
  vi.stubEnv('JIRA_API_TOKEN', token)
  return loadConfig().jira
}

describe('Jira settings', () => {
  it('need all three variables', () => {
    expect(withJira('example.atlassian.net', 'me@example.com', 'abc')).toEqual({
      site: 'example.atlassian.net',
      email: 'me@example.com',
      apiToken: 'abc',
    })
    expect(withJira('example.atlassian.net', 'me@example.com', ' ')).toBeNull()
    expect(withJira('', '', '')).toBeNull()
  })

  it('accept a pasted address', () => {
    expect(withJira('https://example.atlassian.net/jira/projects', 'me@example.com', 'abc')?.site).toBe('example.atlassian.net')
  })
})
