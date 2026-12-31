import { Type, type Static } from 'typebox'
import { applied, cursor, hasMore, modifiedAt, NamedEnum, ref, version } from './common.js'

export const JiraStatusCategory = NamedEnum(
  'JiraStatusCategory',
  ['todo', 'in_progress', 'done'],
  'Which of Jira\'s three groups a status belongs to; done means the issue is closed',
)
export const JiraChoiceKind = NamedEnum('JiraChoiceKind', ['project', 'epic'], 'What was chosen')
export const JiraProblem = NamedEnum(
  'JiraProblem',
  ['auth', 'unreachable', 'rate_limited', 'unexpected'],
  'Why the last refresh failed. auth: the token is wrong, expired or lacks access; unreachable: Jira is down or ' +
    'timed out; rate_limited: too many requests; unexpected: anything else (see the server log)',
)

const jiraId = (description: string) => Type.String({ pattern: '^[0-9]{1,20}$', description })

export const JiraProject = Type.Object(
  {
    id: jiraId("Jira's numeric project id"),
    key: Type.String({ description: 'e.g. HOME' }),
    name: Type.String(),
    url: Type.String({ description: 'Opens the project in Jira' }),
    deleted: Type.Boolean({ description: 'Tombstone: true once the project is gone from Jira' }),
    version: version(),
  },
  { $id: 'JiraProject' },
)
export type JiraProject = Static<typeof JiraProject>

export const JiraIssue = Type.Object(
  {
    id: jiraId("Jira's numeric issue id; stays the same when the issue moves to another project"),
    projectId: jiraId('The project it is in'),
    key: Type.String({ description: 'e.g. HOME-90' }),
    title: Type.String({ description: 'Up to 255 characters' }),
    type: Type.String({ description: "Jira's name for the issue type, e.g. Story" }),
    hierarchyLevel: Type.Integer({ description: '1 = epic, 0 = story, task or bug, -1 = subtask' }),
    status: Type.String({ description: "Jira's name for the status, e.g. In Review" }),
    statusCategory: ref(JiraStatusCategory),
    parentId: Type.Optional(jiraId("Its epic's id, or a subtask's parent story")),
    rank: Type.Optional(Type.String({ description: 'Backlog position: sort by this text, byte by byte' })),
    url: Type.String({ description: 'Opens the issue in Jira' }),
    deleted: Type.Boolean({
      description: 'Tombstone: true once it was deleted, or its project is no longer active and no to-do links to it',
    }),
    version: version(),
  },
  { $id: 'JiraIssue' },
)
export type JiraIssue = Static<typeof JiraIssue>

export const JiraProjectChanges = Type.Object(
  { projects: Type.Array(ref(JiraProject)), cursor: cursor(), hasMore: hasMore() },
  { $id: 'JiraProjectChanges' },
)
export const JiraIssueChanges = Type.Object(
  { issues: Type.Array(ref(JiraIssue)), cursor: cursor(), hasMore: hasMore() },
  { $id: 'JiraIssueChanges' },
)

const choiceFields = {
  kind: ref(JiraChoiceKind),
  jiraId: jiraId('The chosen project or epic'),
  lastAddedAt: Type.Optional(
    Type.String({
      format: 'date-time',
      description: 'Epics only: when one of its issues was last added as a to-do; finishing one after that suggests the next',
    }),
  ),
  snoozedUntil: Type.Optional(
    Type.String({ format: 'date', description: 'Epics only: suggest nothing from it before this day ("Not now")' }),
  ),
}

export const JiraChoice = Type.Object(
  {
    id: Type.String({ format: 'uuid', description: 'Derived on the device from kind and jiraId' }),
    ...choiceFields,
    modifiedAt: modifiedAt('When the choice was last changed on a device; used for last-write-wins'),
    deleted: Type.Boolean({ description: 'True once it is switched off' }),
    version: version(),
  },
  { $id: 'JiraChoice' },
)
export type JiraChoice = Static<typeof JiraChoice>

export const JiraChoiceUpsert = Type.Object(
  { ...choiceFields, modifiedAt: modifiedAt(), deleted: Type.Optional(Type.Boolean({ default: false })) },
  { $id: 'JiraChoiceUpsert' },
)
export type JiraChoiceUpsert = Static<typeof JiraChoiceUpsert>

export const JiraChoiceUpsertResult = Type.Object(
  { applied: applied(), choice: ref(JiraChoice) },
  { $id: 'JiraChoiceUpsertResult' },
)
export const JiraChoiceChanges = Type.Object(
  { choices: Type.Array(ref(JiraChoice)), cursor: cursor(), hasMore: hasMore() },
  { $id: 'JiraChoiceChanges' },
)

export const JiraStatus = Type.Object(
  {
    connected: Type.Boolean({ description: 'False when the server has no Jira site, email and token set' }),
    lastAttemptAt: Type.Optional(Type.String({ format: 'date-time', description: 'When Jira was last asked' })),
    lastSuccessAt: Type.Optional(Type.String({ format: 'date-time', description: 'How current the Jira data is' })),
    problem: Type.Optional(ref(JiraProblem)),
  },
  { $id: 'JiraStatus' },
)
export type JiraStatus = Static<typeof JiraStatus>

/** Every schema in this file, in an order where each one's $refs are registered before it. */
export const jiraSchemas = [
  JiraStatusCategory,
  JiraChoiceKind,
  JiraProblem,
  JiraProject,
  JiraProjectChanges,
  JiraIssue,
  JiraIssueChanges,
  JiraChoice,
  JiraChoiceUpsert,
  JiraChoiceUpsertResult,
  JiraChoiceChanges,
  JiraStatus,
]
