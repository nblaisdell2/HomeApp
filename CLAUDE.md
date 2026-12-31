# Home app: notes for Claude

Monorepo: `api/` (Fastify 5 + TypeScript + Postgres), `android/` (Kotlin, Compose, Hilt, Room,
WorkManager, Retrofit), `openapi/openapi.json` (generated from the API, input to the Android
client generator). Jira project HOME; README.md covers setup and commands.

## Conventions

- API: TypeBox schemas in `api/src/schemas`; shared ones are registered with `$id` and referenced
  with `ref()` so they become named OpenAPI components. SQL lives in `api/src/repositories`, never
  in route handlers. Plugins and routes are registered explicitly in `api/src/app.ts` (no autoload,
  because autoload breaks under vitest).
- After any route/schema change: `cd api && npm test && npm run openapi:export`, then rebuild Android.
- Android never calls the network from screens. Screens read Room through repositories; writes
  mark rows `pendingSync` and call `SyncScheduler.requestSync()`. `SyncEngine` does push-then-pull
  with last-write-wins on `modifiedAt` and a server `version` cursor.
- A new synced table needs: a migration + repository using `CHANGE_LOCK_KEY`/`change_seq`, a
  `/v1/<table>` GET-changes + PUT route pair, a `ChangeEvent.entity` value, and on Android a
  `CursorSync` subclass (`data/sync/EntitySync.kt`) listed in `SyncEngine` in dependency order.
  Nothing is hard-deleted; deletes are `deleted = true` tombstones.
- Jira tables (`jira_projects`, `jira_issues`) are server-owned: only `api/src/plugins/jira.ts` writes
  them, from a complete read of Jira, and devices pull them with `CursorPull` (no push). My choices
  live in `jira_choices`, a normal synced table. Tests use `api/test/fake-jira.ts`, never a real token.
- The next-story card (`data/jira/NextStory.kt`) is worked out from the to-dos and issues each time. Only
  the epic choice, `lastAddedAt` and `snoozedUntil` are stored (in `jira_choices`). An epic with nothing left
  is never switched off in the data; it just stops counting as working, so new stories bring it back.
- To-dos made from Jira issues (`jiraIssueId`) never repeat, and there is one per issue: its id comes from
  `TodoIds.forJiraIssue`. When an issue closes, the server completes its to-do during the refresh
  (`jira-todos.repository.ts`), the only place the server writes `todo_occurrences` itself. It derives
  the row's id with `api/src/lib/todo-ids.ts`, which must match `TodoIds.occurrence` on Android.
  Devices send the version they last saw (`baseVersion`), and an "open" from one that hadn't seen that
  completion is refused even if it's newer; only a device that had seen it can reopen the to-do.
- Room schema changes need a `Migration` in `data/local/Migrations.kt` and a `MigrationTest` case
  (`./gradlew :app:connectedDebugAndroidTest` with an emulator running).
- Generated client: `com.nblaisdell.home.data.remote.generated.*` under `app/build/generated`.
  Don't edit it; skip files via `android/app/openapi-generator-ignore`.
- Debug builds use `http://localhost:3000/` plus `adb reverse tcp:3000 tcp:3000`. Emulator access
  via 10.0.2.2 was unreliable on this machine: slow connects, and long-lived connections dropped silently.

## Commands

- API tests: `cd api && npm test` (needs `docker compose up -d`)
- Android: set `JAVA_HOME=C:\Program Files\Android\Android Studio\jbr`, then in `android/`
  `./gradlew :app:assembleDebug :app:testDebugUnitTest`
- Install on devices: `scripts/install.ps1` (`-Release` for the signed build)
