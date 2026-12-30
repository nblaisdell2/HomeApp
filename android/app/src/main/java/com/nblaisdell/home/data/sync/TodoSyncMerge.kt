package com.nblaisdell.home.data.sync

import com.nblaisdell.home.data.local.Converters
import com.nblaisdell.home.data.local.EnforcementOverrideEntity
import com.nblaisdell.home.data.local.EnforcementPauseEntity
import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.local.TimeBudgetEntity
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.remote.generated.model.EnforcementLevel
import com.nblaisdell.home.data.remote.generated.model.EnforcementOverride
import com.nblaisdell.home.data.remote.generated.model.EnforcementOverrideUpsert
import com.nblaisdell.home.data.remote.generated.model.EnforcementPause
import com.nblaisdell.home.data.remote.generated.model.EnforcementPauseUpsert
import com.nblaisdell.home.data.remote.generated.model.PlannedBlock
import com.nblaisdell.home.data.remote.generated.model.PlannedBlockUpsert
import com.nblaisdell.home.data.remote.generated.model.RecurrenceFrequency
import com.nblaisdell.home.data.remote.generated.model.TimeBudget
import com.nblaisdell.home.data.remote.generated.model.TimeBudgetScope
import com.nblaisdell.home.data.remote.generated.model.TimeBudgetUpsert
import com.nblaisdell.home.data.remote.generated.model.Todo
import com.nblaisdell.home.data.remote.generated.model.TodoOccurrence
import com.nblaisdell.home.data.remote.generated.model.TodoOccurrenceUpsert
import com.nblaisdell.home.data.remote.generated.model.TodoRecurrence
import com.nblaisdell.home.data.remote.generated.model.TodoUpsert
import com.nblaisdell.home.data.todo.BudgetScope
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.Frequency
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.OverrideKind
import com.nblaisdell.home.data.todo.TodoStep
import com.nblaisdell.home.data.todo.TodoType
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import com.nblaisdell.home.data.remote.generated.model.OccurrenceStatus as RemoteOccurrenceStatus
import com.nblaisdell.home.data.remote.generated.model.OverrideKind as RemoteOverrideKind
import com.nblaisdell.home.data.remote.generated.model.TodoStep as RemoteTodoStep
import com.nblaisdell.home.data.remote.generated.model.TodoType as RemoteTodoType

/*
 * Mapping between the to-do tables and the API models, and the same last-write-wins merge as
 * shopping (see SyncMerge.kt). The generated enums use the API's lowercase names; the app's
 * enums are the same words in uppercase.
 */

internal fun mergeServerTodo(local: TodoEntity?, server: Todo): TodoEntity? =
    if (local != null && keepLocal(local.pendingSync, local.modifiedAt, server.modifiedAt)) null
    else server.toEntity()

internal fun mergeServerOccurrence(local: TodoOccurrenceEntity?, server: TodoOccurrence): TodoOccurrenceEntity? =
    if (local != null && keepLocal(local.pendingSync, local.modifiedAt, server.modifiedAt)) null
    else server.toEntity()

internal fun mergeServerBudget(local: TimeBudgetEntity?, server: TimeBudget): TimeBudgetEntity? =
    if (local != null && keepLocal(local.pendingSync, local.modifiedAt, server.modifiedAt)) null
    else server.toEntity()

private fun LocalTime.hhmm() = format(Converters.HH_MM)

internal fun TodoEntity.toUpsert() = TodoUpsert(
    title = title,
    type = RemoteTodoType.valueOf(type.name.lowercase()),
    enforcement = EnforcementLevel.valueOf(enforcement.name.lowercase()),
    steps = steps.map { RemoteTodoStep(UUID.fromString(it.id), it.title) },
    modifiedAt = formatInstant(modifiedAt),
    notes = notes,
    dueDate = dueDate?.toString(),
    dueTime = dueTime?.hhmm(),
    estimateMinutes = estimateMinutes,
    enforceStart = enforceStart?.hhmm(),
    enforceEnd = enforceEnd?.hhmm(),
    dismissDelaySeconds = dismissDelaySeconds,
    recurrence = recurrence?.let {
        TodoRecurrence(
            freq = RecurrenceFrequency.valueOf(it.freq.name.lowercase()),
            interval = it.interval,
            startsOn = it.startsOn.toString(),
            carryOver = it.carryOver,
            weekdays = recWeekdays,
            monthDay = recMonthDay,
            endsOn = it.endsOn?.toString(),
        )
    },
    weeklyTargetMinutes = weeklyTargetMinutes,
    jiraIssueId = jiraIssueId,
    deleted = deleted,
)

internal fun Todo.toEntity() = TodoEntity(
    id = id.toString(),
    title = title,
    type = TodoType.valueOf(type.name.uppercase()),
    notes = notes,
    dueDate = dueDate?.let(LocalDate::parse),
    dueTime = dueTime?.let(LocalTime::parse),
    estimateMinutes = estimateMinutes,
    enforcement = Enforcement.valueOf(enforcement.name.uppercase()),
    enforceStart = enforceStart?.let(LocalTime::parse),
    enforceEnd = enforceEnd?.let(LocalTime::parse),
    dismissDelaySeconds = dismissDelaySeconds,
    recFreq = recurrence?.freq?.let { Frequency.valueOf(it.name.uppercase()) },
    recInterval = recurrence?.interval,
    recWeekdays = recurrence?.weekdays,
    recMonthDay = recurrence?.monthDay,
    recStartsOn = recurrence?.startsOn?.let(LocalDate::parse),
    recEndsOn = recurrence?.endsOn?.let(LocalDate::parse),
    recCarryOver = recurrence?.carryOver ?: false,
    weeklyTargetMinutes = weeklyTargetMinutes,
    steps = steps.map { TodoStep(it.id.toString(), it.title) },
    jiraIssueId = jiraIssueId,
    modifiedAt = parseInstant(modifiedAt),
    deleted = deleted,
    serverVersion = version,
    pendingSync = false,
)

internal fun TodoOccurrenceEntity.toUpsert() = TodoOccurrenceUpsert(
    todoId = UUID.fromString(todoId),
    status = RemoteOccurrenceStatus.valueOf(status.name.lowercase()),
    checkedStepIds = checkedStepIds.map(UUID::fromString),
    modifiedAt = formatInstant(modifiedAt),
    occurrenceDate = occurrenceDate?.toString(),
    completedAt = completedAt?.let(::formatInstant),
    plannedDate = plannedDate?.toString(),
    spentMinutes = spentMinutes,
    silencedAt = silencedAt?.let(::formatInstant),
    releasedAt = releasedAt?.let(::formatInstant),
    deleted = deleted,
    // Which version I was looking at: how the server tells reopening a to-do from an older edit (HOME-92).
    baseVersion = serverVersion ?: 0,
)

internal fun TodoOccurrence.toEntity() = TodoOccurrenceEntity(
    id = id.toString(),
    todoId = todoId.toString(),
    occurrenceDate = occurrenceDate?.let(LocalDate::parse),
    status = OccurrenceStatus.valueOf(status.name.uppercase()),
    completedAt = completedAt?.let(::parseInstant),
    plannedDate = plannedDate?.let(LocalDate::parse),
    spentMinutes = spentMinutes,
    checkedStepIds = checkedStepIds.map { it.toString() },
    silencedAt = silencedAt?.let(::parseInstant),
    releasedAt = releasedAt?.let(::parseInstant),
    modifiedAt = parseInstant(modifiedAt),
    deleted = deleted,
    serverVersion = version,
    pendingSync = false,
)

internal fun mergeServerOverride(local: EnforcementOverrideEntity?, server: EnforcementOverride): EnforcementOverrideEntity? =
    if (local != null && keepLocal(local.pendingSync, local.modifiedAt, server.modifiedAt)) null
    else server.toEntity()

internal fun EnforcementOverrideEntity.toUpsert() = EnforcementOverrideUpsert(
    todoId = UUID.fromString(todoId),
    occurrenceId = UUID.fromString(occurrenceId),
    kind = RemoteOverrideKind.valueOf(kind.name.lowercase()),
    reason = reason,
    overriddenAt = formatInstant(overriddenAt),
    modifiedAt = formatInstant(modifiedAt),
    deleted = deleted,
)

internal fun EnforcementOverride.toEntity() = EnforcementOverrideEntity(
    id = id.toString(),
    todoId = todoId.toString(),
    occurrenceId = occurrenceId.toString(),
    kind = OverrideKind.valueOf(kind.name.uppercase()),
    reason = reason,
    overriddenAt = parseInstant(overriddenAt),
    deviceName = deviceName,
    modifiedAt = parseInstant(modifiedAt),
    deleted = deleted,
    serverVersion = version,
    pendingSync = false,
)

internal fun mergeServerPause(local: EnforcementPauseEntity?, server: EnforcementPause): EnforcementPauseEntity? =
    if (local != null && keepLocal(local.pendingSync, local.modifiedAt, server.modifiedAt)) null
    else server.toEntity()

internal fun EnforcementPauseEntity.toUpsert() = EnforcementPauseUpsert(
    startsAt = formatInstant(startsAt),
    endsAt = formatInstant(endsAt),
    includeReminders = includeReminders,
    reason = reason,
    modifiedAt = formatInstant(modifiedAt),
    deleted = deleted,
)

internal fun EnforcementPause.toEntity() = EnforcementPauseEntity(
    id = id.toString(),
    startsAt = parseInstant(startsAt),
    endsAt = parseInstant(endsAt),
    includeReminders = includeReminders,
    reason = reason,
    deviceName = deviceName,
    modifiedAt = parseInstant(modifiedAt),
    deleted = deleted,
    serverVersion = version,
    pendingSync = false,
)

internal fun TimeBudgetEntity.toUpsert() = TimeBudgetUpsert(
    scope = TimeBudgetScope.entries.first { it.value == scope.name.lowercase() },
    key = key,
    minutes = minutes,
    modifiedAt = formatInstant(modifiedAt),
    deleted = deleted,
)

internal fun TimeBudget.toEntity() = TimeBudgetEntity(
    id = id.toString(),
    scope = BudgetScope.valueOf(scope.value.uppercase()),
    key = key,
    minutes = minutes,
    modifiedAt = parseInstant(modifiedAt),
    deleted = deleted,
    serverVersion = version,
    pendingSync = false,
)

internal fun mergeServerBlock(local: PlannedBlockEntity?, server: PlannedBlock): PlannedBlockEntity? =
    if (local != null && keepLocal(local.pendingSync, local.modifiedAt, server.modifiedAt)) null
    else server.toEntity()

internal fun PlannedBlockEntity.toUpsert() = PlannedBlockUpsert(
    todoId = UUID.fromString(todoId),
    template = template,
    startMinute = startMinute,
    minutes = minutes,
    modifiedAt = formatInstant(modifiedAt),
    occurrenceDate = occurrenceDate?.toString(),
    date = date?.toString(),
    weekday = weekday,
    deleted = deleted,
)

internal fun PlannedBlock.toEntity() = PlannedBlockEntity(
    id = id.toString(),
    todoId = todoId.toString(),
    occurrenceDate = occurrenceDate?.let(LocalDate::parse),
    template = template,
    date = date?.let(LocalDate::parse),
    weekday = weekday,
    startMinute = startMinute,
    minutes = minutes,
    modifiedAt = parseInstant(modifiedAt),
    deleted = deleted,
    serverVersion = version,
    pendingSync = false,
)
