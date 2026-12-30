import { Type, type Static } from 'typebox'
import { applied, cursor, hasMore, modifiedAt, NamedEnum, ref, version } from './common.js'

export const TodoType = NamedEnum('TodoType', ['need', 'have', 'want'], 'Need to do, have to do, or want to do')
export const EnforcementLevel = NamedEnum(
  'EnforcementLevel',
  ['none', 'reminder', 'alarm', 'blocking'],
  'How hard the app pushes for this to-do (enforced by the Alarms epic, HOME-4)',
)
export const RecurrenceFrequency = NamedEnum('RecurrenceFrequency', ['daily', 'weekly', 'monthly'], 'Repeat unit')
export const OccurrenceStatus = NamedEnum('OccurrenceStatus', ['open', 'done', 'skipped'], 'State of one occurrence')
export const TimeBudgetScope = NamedEnum(
  'TimeBudgetScope',
  ['weekday', 'date', 'type', 'day_start', 'day_end', 'plan_reminder'],
  'weekday: hours available on an ISO weekday (key 1-7); date: override for one day (key YYYY-MM-DD); ' +
    'type: weekly target for a to-do type (key need|have|want); ' +
    'day_start / day_end: where the week grid shows that ISO weekday starting and ending, in minutes from midnight (key 1-7); ' +
    'plan_reminder: when the weekly planning reminder fires, in minutes from Monday 00:00 (key weekly; deleted = off)',
)

/** Local wall-clock time, e.g. 06:30. */
const localTime = (description: string) =>
  Type.String({ pattern: '^([01]\\d|2[0-3]):[0-5]\\d$', description: `${description} (local HH:mm)` })

const localDate = (description: string) => Type.String({ format: 'date', description })

const minutes = (description: string, minimum = 1) =>
  Type.Integer({ minimum, maximum: 1440, description: `${description}, in minutes` })

export const TodoRecurrence = Type.Object(
  {
    freq: ref(RecurrenceFrequency),
    interval: Type.Integer({ minimum: 1, maximum: 365, description: 'Every N days, weeks or months' }),
    weekdays: Type.Optional(
      Type.Integer({ minimum: 1, maximum: 127, description: 'Weekly only: bitmask, Mon = 1, Tue = 2 ... Sun = 64' }),
    ),
    monthDay: Type.Optional(
      Type.Integer({ minimum: 1, maximum: 31, description: 'Monthly only: day of month, clamped to short months' }),
    ),
    startsOn: localDate('First possible occurrence; intervals count from here'),
    endsOn: Type.Optional(localDate('Last possible occurrence')),
    carryOver: Type.Boolean({
      description: 'True: a missed occurrence stays open until done or skipped. False: only the latest shows.',
    }),
  },
  { $id: 'TodoRecurrence' },
)
export type TodoRecurrence = Static<typeof TodoRecurrence>

export const TodoStep = Type.Object(
  {
    id: Type.String({ format: 'uuid' }),
    title: Type.String({ minLength: 1, maxLength: 200 }),
  },
  { $id: 'TodoStep' },
)

/** Writable to-do fields, shared by the to-do and its upsert body. Every write is a full replacement. */
const todoFields = {
  title: Type.String({ minLength: 1, maxLength: 200 }),
  type: ref(TodoType),
  notes: Type.Optional(Type.String({ maxLength: 2000 })),
  dueDate: Type.Optional(localDate('One-off to-dos: the day it is due')),
  dueTime: Type.Optional(localTime('Time of day it is due; for recurring to-dos, every occurrence')),
  estimateMinutes: Type.Optional(minutes('How long it takes')),
  enforcement: ref(EnforcementLevel),
  enforceStart: Type.Optional(localTime('Start of the enforcement window')),
  enforceEnd: Type.Optional(localTime('End of the enforcement window; before start means it crosses midnight')),
  dismissDelaySeconds: Type.Optional(
    Type.Integer({ minimum: 0, maximum: 3600, description: 'Alarms only: how long Dismiss stays locked after firing' }),
  ),
  recurrence: Type.Optional(ref(TodoRecurrence)),
  weeklyTargetMinutes: Type.Optional(
    Type.Integer({ minimum: 1, maximum: 10080, description: 'Recurring only: weekly time target, in minutes' }),
  ),
  steps: Type.Array(ref(TodoStep), { maxItems: 50, description: 'Checklist; checked state is per occurrence' }),
  jiraIssueId: Type.Optional(
    Type.String({ pattern: '^[0-9]{1,20}$', description: 'Id of the Jira issue it was made from (see JiraIssue)' }),
  ),
}

export const Todo = Type.Object(
  {
    id: Type.String({ format: 'uuid', description: 'Client-generated UUID' }),
    ...todoFields,
    modifiedAt: modifiedAt('When the to-do was last edited on a device; used for last-write-wins'),
    deleted: Type.Boolean({ description: 'Tombstone: true once the to-do has been removed' }),
    version: version(),
  },
  { $id: 'Todo' },
)
export type Todo = Static<typeof Todo>

export const TodoUpsert = Type.Object(
  { ...todoFields, modifiedAt: modifiedAt(), deleted: Type.Optional(Type.Boolean({ default: false })) },
  { $id: 'TodoUpsert' },
)
export type TodoUpsert = Static<typeof TodoUpsert>

export const TodoUpsertResult = Type.Object({ applied: applied(), todo: ref(Todo) }, { $id: 'TodoUpsertResult' })

export const TodoChanges = Type.Object(
  { todos: Type.Array(ref(Todo)), cursor: cursor(), hasMore: hasMore() },
  { $id: 'TodoChanges' },
)

const occurrenceFields = {
  todoId: Type.String({ format: 'uuid' }),
  occurrenceDate: Type.Optional(localDate('Scheduled day of this occurrence; omitted for a one-off to-do')),
  status: ref(OccurrenceStatus),
  completedAt: Type.Optional(Type.String({ format: 'date-time' })),
  plannedDate: Type.Optional(localDate('Day it was planned for, when moved off its scheduled day')),
  spentMinutes: Type.Optional(minutes('Time counted toward targets, set when completed', 0)),
  checkedStepIds: Type.Array(Type.String({ format: 'uuid' }), { maxItems: 50 }),
  silencedAt: Type.Optional(Type.String({ format: 'date-time', description: 'When its alarm was silenced' })),
  releasedAt: Type.Optional(
    Type.String({ format: 'date-time', description: 'When its alarm or block ended (dismissed or overridden)' }),
  ),
}

export const TodoOccurrence = Type.Object(
  {
    id: Type.String({ format: 'uuid', description: 'Derived on the device from the to-do id and date' }),
    ...occurrenceFields,
    modifiedAt: modifiedAt('When the occurrence was last changed on a device; used for last-write-wins'),
    deleted: Type.Boolean(),
    version: version(),
  },
  { $id: 'TodoOccurrence' },
)
export type TodoOccurrence = Static<typeof TodoOccurrence>

export const TodoOccurrenceUpsert = Type.Object(
  {
    ...occurrenceFields,
    modifiedAt: modifiedAt(),
    deleted: Type.Optional(Type.Boolean({ default: false })),
    baseVersion: Type.Optional(
      Type.Integer({
        format: 'int64',
        minimum: 0,
        description:
          'Version of the occurrence the device had when it made this edit; 0 if it had none. An edit made ' +
          'without having seen that a closed Jira issue completed the to-do does not reopen it.',
      }),
    ),
  },
  { $id: 'TodoOccurrenceUpsert' },
)
export type TodoOccurrenceUpsert = Static<typeof TodoOccurrenceUpsert>

export const TodoOccurrenceUpsertResult = Type.Object(
  { applied: applied(), occurrence: ref(TodoOccurrence) },
  { $id: 'TodoOccurrenceUpsertResult' },
)

export const TodoOccurrenceChanges = Type.Object(
  { occurrences: Type.Array(ref(TodoOccurrence)), cursor: cursor(), hasMore: hasMore() },
  { $id: 'TodoOccurrenceChanges' },
)

const budgetFields = {
  scope: ref(TimeBudgetScope),
  key: Type.String({ minLength: 1, maxLength: 10 }),
  minutes: Type.Integer({
    minimum: 0,
    maximum: 10080,
    description: 'Minutes available on a day (weekday/date, at most 1440) or a weekly target (type, at most 10080)',
  }),
}

export const TimeBudget = Type.Object(
  {
    id: Type.String({ format: 'uuid', description: 'Derived on the device from scope and key' }),
    ...budgetFields,
    modifiedAt: modifiedAt('When the budget was last changed on a device; used for last-write-wins'),
    deleted: Type.Boolean(),
    version: version(),
  },
  { $id: 'TimeBudget' },
)
export type TimeBudget = Static<typeof TimeBudget>

export const TimeBudgetUpsert = Type.Object(
  { ...budgetFields, modifiedAt: modifiedAt(), deleted: Type.Optional(Type.Boolean({ default: false })) },
  { $id: 'TimeBudgetUpsert' },
)
export type TimeBudgetUpsert = Static<typeof TimeBudgetUpsert>

export const TimeBudgetUpsertResult = Type.Object(
  { applied: applied(), budget: ref(TimeBudget) },
  { $id: 'TimeBudgetUpsertResult' },
)

export const TimeBudgetChanges = Type.Object(
  { budgets: Type.Array(ref(TimeBudget)), cursor: cursor(), hasMore: hasMore() },
  { $id: 'TimeBudgetChanges' },
)

export const OverrideKind = NamedEnum('OverrideKind', ['alarm', 'blocking'], 'What an emergency override got past')

const overrideFields = {
  todoId: Type.String({ format: 'uuid' }),
  occurrenceId: Type.String({ format: 'uuid', description: 'The occurrence whose alarm or block it released' }),
  kind: ref(OverrideKind),
  reason: Type.String({ minLength: 1, maxLength: 500, description: 'Why, typed at the time' }),
  overriddenAt: Type.String({ format: 'date-time', description: 'When it happened, on the device' }),
}

export const EnforcementOverride = Type.Object(
  {
    id: Type.String({ format: 'uuid', description: 'Client-generated UUID' }),
    ...overrideFields,
    deviceName: Type.Optional(Type.String({ description: 'The device it happened on (from the key that first wrote it)' })),
    modifiedAt: modifiedAt('When the override was last changed on a device; used for last-write-wins'),
    deleted: Type.Boolean(),
    version: version(),
  },
  { $id: 'EnforcementOverride' },
)
export type EnforcementOverride = Static<typeof EnforcementOverride>

export const EnforcementOverrideUpsert = Type.Object(
  { ...overrideFields, modifiedAt: modifiedAt(), deleted: Type.Optional(Type.Boolean({ default: false })) },
  { $id: 'EnforcementOverrideUpsert' },
)
export type EnforcementOverrideUpsert = Static<typeof EnforcementOverrideUpsert>

export const EnforcementOverrideUpsertResult = Type.Object(
  { applied: applied(), override: ref(EnforcementOverride) },
  { $id: 'EnforcementOverrideUpsertResult' },
)

export const EnforcementOverrideChanges = Type.Object(
  { overrides: Type.Array(ref(EnforcementOverride)), cursor: cursor(), hasMore: hasMore() },
  { $id: 'EnforcementOverrideChanges' },
)

const pauseFields = {
  startsAt: Type.String({ format: 'date-time', description: 'When enforcement stops (now, or later for a scheduled pause)' }),
  endsAt: Type.String({ format: 'date-time', description: 'When enforcement resumes; "Resume now" moves it to the present' }),
  includeReminders: Type.Boolean({ description: 'True: reminders are paused too. False: only alarms and blocking' }),
  reason: Type.String({ minLength: 1, maxLength: 500, description: 'Why, e.g. sick day or vacation' }),
}

export const EnforcementPause = Type.Object(
  {
    id: Type.String({ format: 'uuid', description: 'Client-generated UUID' }),
    ...pauseFields,
    deviceName: Type.Optional(Type.String({ description: 'The device it was set on (from the key that first wrote it)' })),
    modifiedAt: modifiedAt('When the pause was last changed on a device; used for last-write-wins'),
    deleted: Type.Boolean({ description: 'Tombstone: true once a scheduled pause is cancelled' }),
    version: version(),
  },
  { $id: 'EnforcementPause' },
)
export type EnforcementPause = Static<typeof EnforcementPause>

export const EnforcementPauseUpsert = Type.Object(
  { ...pauseFields, modifiedAt: modifiedAt(), deleted: Type.Optional(Type.Boolean({ default: false })) },
  { $id: 'EnforcementPauseUpsert' },
)
export type EnforcementPauseUpsert = Static<typeof EnforcementPauseUpsert>

export const EnforcementPauseUpsertResult = Type.Object(
  { applied: applied(), pause: ref(EnforcementPause) },
  { $id: 'EnforcementPauseUpsertResult' },
)

export const EnforcementPauseChanges = Type.Object(
  { pauses: Type.Array(ref(EnforcementPause)), cursor: cursor(), hasMore: hasMore() },
  { $id: 'EnforcementPauseChanges' },
)

const blockFields = {
  todoId: Type.String({ format: 'uuid' }),
  occurrenceDate: Type.Optional(
    Type.String({ format: 'date', description: 'The occurrence it plans (absent for a one-off, whose occurrence has no date)' }),
  ),
  template: Type.Boolean({ description: 'True: part of the saved typical week (has weekday). False: a plan for a date' }),
  date: Type.Optional(Type.String({ format: 'date', description: 'The day it is planned on (plan rows only)' })),
  weekday: Type.Optional(Type.Integer({ minimum: 1, maximum: 7, description: 'ISO weekday (template rows only)' })),
  startMinute: Type.Integer({ minimum: 0, maximum: 1439, description: 'Start, in minutes from local midnight' }),
  minutes: Type.Integer({ minimum: 5, maximum: 1440, description: 'Length; a block ends by midnight' }),
}

export const PlannedBlock = Type.Object(
  {
    id: Type.String({ format: 'uuid', description: 'Client-generated UUID' }),
    ...blockFields,
    modifiedAt: modifiedAt('When the block was last changed on a device; used for last-write-wins'),
    deleted: Type.Boolean({ description: 'Tombstone: true once the block is removed from the plan' }),
    version: version(),
  },
  { $id: 'PlannedBlock' },
)
export type PlannedBlock = Static<typeof PlannedBlock>

export const PlannedBlockUpsert = Type.Object(
  { ...blockFields, modifiedAt: modifiedAt(), deleted: Type.Optional(Type.Boolean({ default: false })) },
  { $id: 'PlannedBlockUpsert' },
)
export type PlannedBlockUpsert = Static<typeof PlannedBlockUpsert>

export const PlannedBlockUpsertResult = Type.Object(
  { applied: applied(), block: ref(PlannedBlock) },
  { $id: 'PlannedBlockUpsertResult' },
)

export const PlannedBlockChanges = Type.Object(
  { blocks: Type.Array(ref(PlannedBlock)), cursor: cursor(), hasMore: hasMore() },
  { $id: 'PlannedBlockChanges' },
)

/** Every schema in this file, in an order where each one's $refs are registered before it. */
export const todoSchemas = [
  TodoType,
  EnforcementLevel,
  RecurrenceFrequency,
  OccurrenceStatus,
  TimeBudgetScope,
  TodoRecurrence,
  TodoStep,
  Todo,
  TodoUpsert,
  TodoUpsertResult,
  TodoChanges,
  TodoOccurrence,
  TodoOccurrenceUpsert,
  TodoOccurrenceUpsertResult,
  TodoOccurrenceChanges,
  TimeBudget,
  TimeBudgetUpsert,
  TimeBudgetUpsertResult,
  TimeBudgetChanges,
  OverrideKind,
  EnforcementOverride,
  EnforcementOverrideUpsert,
  EnforcementOverrideUpsertResult,
  EnforcementOverrideChanges,
  EnforcementPause,
  EnforcementPauseUpsert,
  EnforcementPauseUpsertResult,
  EnforcementPauseChanges,
  PlannedBlock,
  PlannedBlockUpsert,
  PlannedBlockUpsertResult,
  PlannedBlockChanges,
]
