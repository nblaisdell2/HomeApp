import { existsSync } from 'node:fs'

// Load api/.env in local development. On Railway the variables come from the service settings.
if (existsSync('.env')) process.loadEnvFile('.env')

/** Read-only access to one Jira Cloud site (HOME-90). */
export interface JiraConfig {
  /** Host name, e.g. example.atlassian.net */
  site: string
  email: string
  /** An API token with scopes (read:jira-work) */
  apiToken: string
}

export interface Config {
  port: number
  host: string
  databaseUrl: string
  logLevel: string
  isProduction: boolean
  /**
   * Interval for SSE keep-alive comments. Keeps proxies from dropping an idle stream, and lets the
   * app spot a dead connection: it reconnects after 45s without any data (see LiveUpdates.kt).
   */
  sseHeartbeatMs: number
  /** Null when Jira isn't set up; the API then runs without it. */
  jira: JiraConfig | null
}

export const JIRA_VARIABLES = ['JIRA_SITE', 'JIRA_EMAIL', 'JIRA_API_TOKEN'] as const

function loadJiraConfig(env: NodeJS.ProcessEnv): JiraConfig | null {
  const [site, email, apiToken] = JIRA_VARIABLES.map((name) => env[name]?.trim())
  if (!site || !email || !apiToken) return null
  // Accept a pasted address as well as a bare host name.
  return { site: site.replace(/^https?:\/\//, '').replace(/\/.*$/, ''), email, apiToken }
}

export function loadConfig(overrides: Partial<Config> = {}): Config {
  const env = process.env
  return {
    port: Number(env.PORT ?? 3000),
    host: env.HOST ?? '::',
    databaseUrl: env.DATABASE_URL ?? 'postgres://home:home@localhost:5433/home',
    logLevel: env.LOG_LEVEL ?? 'info',
    isProduction: env.NODE_ENV === 'production',
    sseHeartbeatMs: Number(env.SSE_HEARTBEAT_MS ?? 15_000),
    jira: loadJiraConfig(env),
    ...overrides,
  }
}
