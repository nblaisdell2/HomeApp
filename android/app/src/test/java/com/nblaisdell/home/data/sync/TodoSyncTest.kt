package com.nblaisdell.home.data.sync

import com.nblaisdell.home.data.local.EnforcementOverrideDao
import com.nblaisdell.home.data.local.EnforcementOverrideEntity
import com.nblaisdell.home.data.local.EnforcementPauseDao
import com.nblaisdell.home.data.local.EnforcementPauseEntity
import com.nblaisdell.home.data.local.PlannedBlockDao
import com.nblaisdell.home.data.local.PlannedBlockEntity
import com.nblaisdell.home.data.remote.generated.model.OccurrenceStatus as RemoteOccurrenceStatus
import com.nblaisdell.home.data.remote.generated.model.PlannedBlock
import com.nblaisdell.home.data.remote.generated.model.PlannedBlockChanges
import com.nblaisdell.home.data.remote.generated.model.PlannedBlockUpsert
import com.nblaisdell.home.data.remote.generated.model.PlannedBlockUpsertResult
import com.nblaisdell.home.data.remote.generated.model.EnforcementOverride
import com.nblaisdell.home.data.remote.generated.model.EnforcementOverrideChanges
import com.nblaisdell.home.data.remote.generated.model.EnforcementOverrideUpsert
import com.nblaisdell.home.data.remote.generated.model.EnforcementOverrideUpsertResult
import com.nblaisdell.home.data.remote.generated.model.EnforcementPause
import com.nblaisdell.home.data.remote.generated.model.EnforcementPauseChanges
import com.nblaisdell.home.data.remote.generated.model.EnforcementPauseUpsert
import com.nblaisdell.home.data.remote.generated.model.EnforcementPauseUpsertResult
import com.nblaisdell.home.data.todo.OverrideKind
import com.nblaisdell.home.data.local.SyncStateDao
import com.nblaisdell.home.data.local.SyncStateEntity
import com.nblaisdell.home.data.local.TimeBudgetDao
import com.nblaisdell.home.data.local.TimeBudgetEntity
import com.nblaisdell.home.data.local.TodoDao
import com.nblaisdell.home.data.local.TodoEntity
import com.nblaisdell.home.data.local.TodoIds
import com.nblaisdell.home.data.local.TodoOccurrenceDao
import com.nblaisdell.home.data.local.TodoOccurrenceEntity
import com.nblaisdell.home.data.local.TransactionRunner
import com.nblaisdell.home.data.remote.generated.api.TodosApi
import com.nblaisdell.home.data.remote.generated.infrastructure.Serializer
import com.nblaisdell.home.data.remote.generated.model.TimeBudget
import com.nblaisdell.home.data.remote.generated.model.TimeBudgetChanges
import com.nblaisdell.home.data.remote.generated.model.TimeBudgetUpsert
import com.nblaisdell.home.data.remote.generated.model.TimeBudgetUpsertResult
import com.nblaisdell.home.data.remote.generated.model.Todo
import com.nblaisdell.home.data.remote.generated.model.TodoChanges
import com.nblaisdell.home.data.remote.generated.model.TodoOccurrence
import com.nblaisdell.home.data.remote.generated.model.TodoOccurrenceChanges
import com.nblaisdell.home.data.remote.generated.model.TodoOccurrenceUpsert
import com.nblaisdell.home.data.remote.generated.model.TodoOccurrenceUpsertResult
import com.nblaisdell.home.data.remote.generated.model.TodoUpsert
import com.nblaisdell.home.data.remote.generated.model.TodoUpsertResult
import com.nblaisdell.home.data.todo.BudgetScope
import com.nblaisdell.home.data.todo.Enforcement
import com.nblaisdell.home.data.todo.Frequency
import com.nblaisdell.home.data.todo.OccurrenceStatus
import com.nblaisdell.home.data.todo.Recurrence
import com.nblaisdell.home.data.todo.TodoStep
import com.nblaisdell.home.data.todo.TodoType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

/**
 * To-do sync between two simulated devices and one fake server that applies the API's
 * last-write-wins rule. The CursorSync loop itself is covered by SyncEngineTest.
 */
class TodoSyncTest {
    private val server = FakeTodosServer()
    private val phone = Device(server)
    private val tablet = Device(server)

    private val todoId = UUID.randomUUID().toString()
    private val stepA = UUID.randomUUID().toString()
    private val stepB = UUID.randomUUID().toString()
    private val routine = TodoEntity(
        id = todoId,
        title = "Morning Routine",
        type = TodoType.NEED,
        dueTime = LocalTime.of(6, 30),
        estimateMinutes = 30,
        enforcement = Enforcement.BLOCKING,
        enforceStart = LocalTime.of(6, 0),
        enforceEnd = LocalTime.of(9, 0),
        steps = listOf(TodoStep(stepA, "Brush teeth"), TodoStep(stepB, "Make bed")),
        weeklyTargetMinutes = 210,
        jiraIssueId = "12630",
        modifiedAt = 1_000,
        pendingSync = true,
    ).withRecurrence(Recurrence(Frequency.WEEKLY, weekdays = Recurrence.WEEKDAYS, startsOn = LocalDate.of(2026, 11, 30)))

    @Test
    fun `a to-do round-trips every field through the server`() = runTest {
        phone.todos.upsert(routine)
        phone.sync()
        tablet.sync()

        val copy = tablet.todos.getById(todoId)!!
        assertEquals(routine.copy(pendingSync = false, serverVersion = copy.serverVersion), copy)
        assertEquals(routine.recurrence, copy.recurrence)
        assertFalse(phone.todos.getById(todoId)!!.pendingSync)
    }

    @Test
    fun `two devices completing the same occurrence end up as one row`() = runTest {
        phone.todos.upsert(routine)
        phone.sync()
        tablet.sync()

        val date = LocalDate.of(2026, 11, 30)
        val id = TodoIds.occurrence(todoId, date)
        fun done(at: Long) = TodoOccurrenceEntity(
            id = id, todoId = todoId, occurrenceDate = date, status = OccurrenceStatus.DONE,
            completedAt = at, spentMinutes = 30, checkedStepIds = listOf(stepA, stepB), modifiedAt = at, pendingSync = true,
        )
        phone.occurrences.upsert(done(5_000))
        tablet.occurrences.upsert(done(6_000)) // offline, completed a bit later

        phone.sync()
        tablet.sync()
        phone.sync()

        assertEquals(1, server.occurrences.size)
        assertEquals(6_000L, server.occurrences.getValue(id).let { parseInstant(it.modifiedAt) })
        assertEquals(phone.occurrences.getById(id)!!.completedAt, tablet.occurrences.getById(id)!!.completedAt)
        assertEquals(listOf(stepA, stepB), phone.occurrences.getById(id)!!.checkedStepIds)
    }

    @Test
    fun `an alarm's dismiss delay round-trips`() = runTest {
        val alarm = routine.copy(enforcement = Enforcement.ALARM, enforceStart = null, enforceEnd = null, dismissDelaySeconds = 300)
        phone.todos.upsert(alarm)
        phone.sync()
        tablet.sync()
        assertEquals(300, tablet.todos.getById(todoId)!!.dismissDelaySeconds)
    }

    @Test
    fun `silencing then dismissing an alarm on one device reaches the other (HOME-74)`() = runTest {
        val date = LocalDate.of(2026, 11, 30)
        val id = TodoIds.occurrence(todoId, date)
        val open = TodoOccurrenceEntity(id, todoId, date, OccurrenceStatus.OPEN, modifiedAt = 1_000, pendingSync = true)
        tablet.occurrences.upsert(open.copy(silencedAt = 1_000))
        tablet.sync()
        phone.sync()
        assertEquals(1_000L, phone.occurrences.getById(id)!!.silencedAt)
        assertNull(phone.occurrences.getById(id)!!.releasedAt)

        tablet.occurrences.upsert(open.copy(silencedAt = 1_000, releasedAt = 2_000, modifiedAt = 2_000))
        tablet.sync()
        phone.sync()
        assertEquals(2_000L, phone.occurrences.getById(id)!!.releasedAt)
        assertEquals(OccurrenceStatus.OPEN, phone.occurrences.getById(id)!!.status)
    }

    @Test
    fun `undo on one device after completion on the other reopens it everywhere`() = runTest {
        val id = TodoIds.occurrence(todoId, null)
        phone.occurrences.upsert(
            TodoOccurrenceEntity(id, todoId, null, OccurrenceStatus.DONE, completedAt = 1_000, modifiedAt = 1_000, pendingSync = true),
        )
        phone.sync()
        tablet.sync()
        tablet.occurrences.upsert(tablet.occurrences.getById(id)!!.copy(status = OccurrenceStatus.OPEN, completedAt = null, modifiedAt = 2_000, pendingSync = true))
        tablet.sync()
        phone.sync()
        assertEquals(OccurrenceStatus.OPEN, phone.occurrences.getById(id)!!.status)
    }

    @Test
    fun `an edit made offline doesn't reopen a to-do its closed Jira issue completed (HOME-92)`() = runTest {
        val id = TodoIds.occurrence(todoId, null)
        val planned = TodoOccurrenceEntity(id, todoId, plannedDate = LocalDate.of(2026, 12, 30), modifiedAt = 1_000, pendingSync = true)
        phone.occurrences.upsert(planned)
        phone.sync()
        server.closeIssue(id, at = 2_000)

        // Not seen yet: moving it to tomorrow is an edit of the open to-do, not a reopening.
        phone.occurrences.upsert(
            phone.occurrences.getById(id)!!.copy(plannedDate = LocalDate.of(2026, 12, 31), modifiedAt = 3_000, pendingSync = true),
        )
        phone.sync()
        val row = phone.occurrences.getById(id)!!
        assertEquals(OccurrenceStatus.DONE, row.status)
        assertFalse(row.pendingSync)

        // The tablet has never had a row for it.
        tablet.occurrences.upsert(planned.copy(modifiedAt = 4_000))
        tablet.sync()
        assertEquals(OccurrenceStatus.DONE, tablet.occurrences.getById(id)!!.status)

        phone.occurrences.upsert(row.copy(status = OccurrenceStatus.OPEN, completedAt = null, modifiedAt = 5_000, pendingSync = true))
        phone.sync()
        tablet.sync()
        assertEquals(OccurrenceStatus.OPEN, tablet.occurrences.getById(id)!!.status)
    }

    @Test
    fun `an override logged on one device reaches the other with where it happened (HOME-75)`() = runTest {
        val id = UUID.randomUUID().toString()
        phone.overrides.upsert(
            EnforcementOverrideEntity(
                id = id, todoId = todoId, occurrenceId = TodoIds.occurrence(todoId, LocalDate.of(2026, 11, 30)),
                kind = OverrideKind.BLOCKING, reason = "Fever", overriddenAt = 5_000, modifiedAt = 5_000, pendingSync = true,
            ),
        )
        phone.sync()
        tablet.sync()
        val copy = tablet.overrides.getById(id)!!
        assertEquals(OverrideKind.BLOCKING, copy.kind)
        assertEquals("Fever", copy.reason)
        assertEquals(5_000L, copy.overriddenAt)
        assertEquals("phone", copy.deviceName)
        assertFalse(phone.overrides.getById(id)!!.pendingSync)
    }

    @Test
    fun `a pause set on one device reaches the other, and resuming early does too (HOME-88)`() = runTest {
        val id = UUID.randomUUID().toString()
        val pause = EnforcementPauseEntity(
            id = id, startsAt = 10_000, endsAt = 90_000, includeReminders = true, reason = "Vacation",
            modifiedAt = 5_000, pendingSync = true,
        )
        phone.pauses.upsert(pause)
        phone.sync()
        tablet.sync()
        val copy = tablet.pauses.getById(id)!!
        assertEquals(90_000L, copy.endsAt)
        assertTrue(copy.includeReminders)
        assertEquals("phone", copy.deviceName)

        tablet.pauses.upsert(copy.copy(endsAt = 20_000, modifiedAt = 6_000, pendingSync = true))
        tablet.sync()
        phone.sync()
        assertEquals(20_000L, phone.pauses.getById(id)!!.endsAt)
    }

    @Test
    fun `time budgets converge on their derived id and removing one tombstones it`() = runTest {
        val id = TodoIds.timeBudget(BudgetScope.WEEKDAY, "1")
        phone.budgets.upsert(TimeBudgetEntity(id, BudgetScope.WEEKDAY, "1", 300, modifiedAt = 1_000, pendingSync = true))
        tablet.budgets.upsert(TimeBudgetEntity(id, BudgetScope.WEEKDAY, "1", 240, modifiedAt = 2_000, pendingSync = true))
        phone.sync()
        tablet.sync()
        phone.sync()
        assertEquals(240, phone.budgets.getById(id)!!.minutes)

        phone.budgets.upsert(phone.budgets.getById(id)!!.copy(deleted = true, modifiedAt = 3_000, pendingSync = true))
        phone.sync()
        tablet.sync()
        assertTrue(tablet.budgets.getById(id)!!.deleted)
    }

    @Test
    fun `a block placed on one device reaches the other, and moving and removing it do too (HOME-5)`() = runTest {
        val id = UUID.randomUUID().toString()
        val day = LocalDate.of(2026, 12, 1)
        phone.blocks.upsert(
            PlannedBlockEntity(
                id = id, todoId = todoId.toString(), occurrenceDate = day, date = day,
                startMinute = 19 * 60, minutes = 60, modifiedAt = 1_000, pendingSync = true,
            ),
        )
        phone.sync()
        tablet.sync()
        val copy = tablet.blocks.getById(id)!!
        assertEquals(day, copy.date)
        assertEquals(day, copy.occurrenceDate)
        assertEquals(19 * 60, copy.startMinute)
        assertEquals(null, copy.weekday)

        tablet.blocks.upsert(copy.copy(date = day.plusDays(1), startMinute = 600, minutes = 90, modifiedAt = 2_000, pendingSync = true))
        tablet.sync()
        phone.sync()
        assertEquals(600, phone.blocks.getById(id)!!.startMinute)
        assertEquals(day.plusDays(1), phone.blocks.getById(id)!!.date)

        phone.blocks.upsert(phone.blocks.getById(id)!!.copy(deleted = true, modifiedAt = 3_000, pendingSync = true))
        phone.sync()
        tablet.sync()
        assertTrue(tablet.blocks.getById(id)!!.deleted)
    }

    @Test
    fun `a template block round-trips with its weekday and no date`() = runTest {
        val id = UUID.randomUUID().toString()
        phone.blocks.upsert(
            PlannedBlockEntity(
                id = id, todoId = todoId.toString(), template = true, weekday = 3,
                startMinute = 420, minutes = 30, modifiedAt = 1_000, pendingSync = true,
            ),
        )
        phone.sync()
        tablet.sync()
        val copy = tablet.blocks.getById(id)!!
        assertTrue(copy.template)
        assertEquals(3, copy.weekday)
        assertEquals(null, copy.date)
    }

    @Test
    fun `day window budgets map to the API's snake_case scope names`() {
        val budget = TimeBudgetEntity(TodoIds.timeBudget(BudgetScope.DAY_START, "1"), BudgetScope.DAY_START, "1", 360, modifiedAt = 1)
        val upsert = budget.toUpsert()
        assertEquals("day_start", upsert.scope.value)
        val json = Json(Serializer.kotlinxSerializationJson) { explicitNulls = false }
        val decoded = json.decodeFromString(
            TimeBudget.serializer(),
            """{"id":"${budget.id}","scope":"day_end","key":"7","minutes":1380,
               "modifiedAt":"2026-11-28T12:00:00.000Z","deleted":false,"version":3}""",
        )
        assertEquals(BudgetScope.DAY_END, decoded.toEntity().scope)
    }

    @Test
    fun `the generated models decode the API's JSON, enums included`() {
        val json = Json(Serializer.kotlinxSerializationJson) { explicitNulls = false }
        val todo = json.decodeFromString(
            Todo.serializer(),
            """{"id":"$todoId","title":"Read","type":"want","enforcement":"none","steps":[],
               "recurrence":{"freq":"weekly","interval":2,"weekdays":5,"startsOn":"2026-11-30","carryOver":false},
               "modifiedAt":"2026-11-28T12:00:00.000Z","deleted":false,"version":7}""",
        )
        assertEquals(TodoType.WANT, todo.toEntity().type)
        assertEquals(Frequency.WEEKLY, todo.toEntity().recFreq)
        val encoded = json.encodeToString(TodoUpsert.serializer(), todo.toEntity().toUpsert())
        assertTrue(encoded, encoded.contains("\"type\":\"want\"") && encoded.contains("\"freq\":\"weekly\""))
    }

    /** One device: its own tables and sync classes, sharing the fake server. */
    private class Device(api: TodosApi) {
        val todos = FakeTodoDao()
        val occurrences = FakeOccurrenceDao()
        val budgets = FakeBudgetDao()
        val overrides = FakeOverrideDao()
        val pauses = FakePauseDao()
        val blocks = FakeBlockDao()
        private val state = FakeSyncStateDao()
        private val syncs = listOf(
            TodoSync(api, todos, state, NoTransaction),
            TodoOccurrenceSync(api, occurrences, state, NoTransaction),
            TimeBudgetSync(api, budgets, state, NoTransaction),
            EnforcementOverrideSync(api, overrides, state, NoTransaction),
            EnforcementPauseSync(api, pauses, state, NoTransaction),
            PlannedBlockSync(api, blocks, state, NoTransaction),
        )

        suspend fun sync() {
            SyncEngine(syncs).sync().also { check(it == SyncResult.Success) { "sync failed: $it" } }
        }
    }

    private object NoTransaction : TransactionRunner {
        override suspend fun <T> invoke(block: suspend () -> T): T = block()
    }

    /** Applies the API's rule: an upload wins only if strictly newer; each write bumps one shared version. */
    private class FakeTodosServer : TodosApi {
        private var version = 0L
        val todos = linkedMapOf<String, Todo>()
        val occurrences = linkedMapOf<String, TodoOccurrence>()
        val budgets = linkedMapOf<String, TimeBudget>()
        val overrides = linkedMapOf<String, EnforcementOverride>()
        val pauses = linkedMapOf<String, EnforcementPause>()
        val blocks = linkedMapOf<String, PlannedBlock>()

        private fun <T> write(rows: MutableMap<String, T>, id: String, modifiedAt: String, current: (T) -> String, build: (Long) -> T): Pair<Boolean, T> {
            val existing = rows[id]
            if (existing != null && parseInstant(current(existing)) >= parseInstant(modifiedAt)) return false to existing
            return true to build(++version).also { rows[id] = it }
        }

        override suspend fun upsertTodo(id: UUID, todoUpsert: TodoUpsert): Response<TodoUpsertResult> {
            val u = todoUpsert
            val (applied, row) = write(todos, id.toString(), u.modifiedAt, { it.modifiedAt }) { v ->
                Todo(id, u.title, u.type, u.enforcement, u.steps, u.modifiedAt, u.deleted ?: false, v, notes = u.notes,
                    dueDate = u.dueDate, dueTime = u.dueTime, estimateMinutes = u.estimateMinutes, enforceStart = u.enforceStart,
                    enforceEnd = u.enforceEnd, dismissDelaySeconds = u.dismissDelaySeconds, jiraIssueId = u.jiraIssueId, recurrence = u.recurrence,
                    weeklyTargetMinutes = u.weeklyTargetMinutes)
            }
            return Response.success(TodoUpsertResult(applied, row))
        }

        override suspend fun listTodoChanges(since: Long, limit: Int): Response<TodoChanges> {
            val rows = todos.values.filter { it.version > since }.sortedBy { it.version }
            return Response.success(TodoChanges(rows, rows.lastOrNull()?.version ?: since, false))
        }

        private val closeVersions = mutableMapOf<String, Long>()

        /** Completes an occurrence as the API does when its to-do's Jira issue closes. */
        fun closeIssue(id: String, at: Long) {
            val done = occurrences.getValue(id).copy(
                status = RemoteOccurrenceStatus.done, completedAt = formatInstant(at), modifiedAt = formatInstant(at), version = ++version,
            )
            occurrences[id] = done
            closeVersions[id] = done.version
        }

        override suspend fun upsertTodoOccurrence(id: UUID, todoOccurrenceUpsert: TodoOccurrenceUpsert): Response<TodoOccurrenceUpsertResult> {
            val u = todoOccurrenceUpsert
            val current = occurrences[id.toString()]
            if (current?.status == RemoteOccurrenceStatus.done && u.status != RemoteOccurrenceStatus.done &&
                (closeVersions[id.toString()] ?: 0) > u.baseVersion!!
            ) return Response.success(TodoOccurrenceUpsertResult(false, current))
            val (applied, row) = write(occurrences, id.toString(), u.modifiedAt, { it.modifiedAt }) { v ->
                TodoOccurrence(id, u.todoId, u.status, u.checkedStepIds, u.modifiedAt, u.deleted ?: false, v,
                    occurrenceDate = u.occurrenceDate, completedAt = u.completedAt, plannedDate = u.plannedDate,
                    spentMinutes = u.spentMinutes, silencedAt = u.silencedAt, releasedAt = u.releasedAt)
            }
            return Response.success(TodoOccurrenceUpsertResult(applied, row))
        }

        override suspend fun listTodoOccurrenceChanges(since: Long, limit: Int): Response<TodoOccurrenceChanges> {
            val rows = occurrences.values.filter { it.version > since }.sortedBy { it.version }
            return Response.success(TodoOccurrenceChanges(rows, rows.lastOrNull()?.version ?: since, false))
        }

        override suspend fun upsertEnforcementOverride(
            id: UUID,
            enforcementOverrideUpsert: EnforcementOverrideUpsert,
        ): Response<EnforcementOverrideUpsertResult> {
            val u = enforcementOverrideUpsert
            val existing = overrides[id.toString()]
            val (applied, row) = write(overrides, id.toString(), u.modifiedAt, { it.modifiedAt }) { v ->
                EnforcementOverride(id, u.todoId, u.occurrenceId, u.kind, u.reason, u.overriddenAt, u.modifiedAt,
                    u.deleted ?: false, v, deviceName = existing?.deviceName ?: deviceName)
            }
            return Response.success(EnforcementOverrideUpsertResult(applied, row))
        }

        override suspend fun listEnforcementOverrideChanges(since: Long, limit: Int): Response<EnforcementOverrideChanges> {
            val rows = overrides.values.filter { it.version > since }.sortedBy { it.version }
            return Response.success(EnforcementOverrideChanges(rows, rows.lastOrNull()?.version ?: since, false))
        }

        override suspend fun upsertEnforcementPause(
            id: UUID,
            enforcementPauseUpsert: EnforcementPauseUpsert,
        ): Response<EnforcementPauseUpsertResult> {
            val u = enforcementPauseUpsert
            val existing = pauses[id.toString()]
            val (applied, row) = write(pauses, id.toString(), u.modifiedAt, { it.modifiedAt }) { v ->
                EnforcementPause(id, u.startsAt, u.endsAt, u.includeReminders, u.reason, u.modifiedAt, u.deleted ?: false, v,
                    deviceName = existing?.deviceName ?: deviceName)
            }
            return Response.success(EnforcementPauseUpsertResult(applied, row))
        }

        override suspend fun listEnforcementPauseChanges(since: Long, limit: Int): Response<EnforcementPauseChanges> {
            val rows = pauses.values.filter { it.version > since }.sortedBy { it.version }
            return Response.success(EnforcementPauseChanges(rows, rows.lastOrNull()?.version ?: since, false))
        }

        /** The device name the real API stamps from the key that first writes an override. */
        var deviceName: String = "phone"

        override suspend fun upsertTimeBudget(id: UUID, timeBudgetUpsert: TimeBudgetUpsert): Response<TimeBudgetUpsertResult> {
            val u = timeBudgetUpsert
            val (applied, row) = write(budgets, id.toString(), u.modifiedAt, { it.modifiedAt }) { v ->
                TimeBudget(id, u.scope, u.key, u.minutes, u.modifiedAt, u.deleted ?: false, v)
            }
            return Response.success(TimeBudgetUpsertResult(applied, row))
        }

        override suspend fun listTimeBudgetChanges(since: Long, limit: Int): Response<TimeBudgetChanges> {
            val rows = budgets.values.filter { it.version > since }.sortedBy { it.version }
            return Response.success(TimeBudgetChanges(rows, rows.lastOrNull()?.version ?: since, false))
        }

        override suspend fun upsertPlannedBlock(id: UUID, plannedBlockUpsert: PlannedBlockUpsert): Response<PlannedBlockUpsertResult> {
            val u = plannedBlockUpsert
            val (applied, row) = write(blocks, id.toString(), u.modifiedAt, { it.modifiedAt }) { v ->
                PlannedBlock(
                    id = id, todoId = u.todoId, template = u.template, startMinute = u.startMinute, minutes = u.minutes,
                    modifiedAt = u.modifiedAt, deleted = u.deleted ?: false, version = v,
                    occurrenceDate = u.occurrenceDate, date = u.date, weekday = u.weekday,
                )
            }
            return Response.success(PlannedBlockUpsertResult(applied, row))
        }

        override suspend fun listPlannedBlockChanges(since: Long, limit: Int): Response<PlannedBlockChanges> {
            val rows = blocks.values.filter { it.version > since }.sortedBy { it.version }
            return Response.success(PlannedBlockChanges(rows, rows.lastOrNull()?.version ?: since, false))
        }
    }

    private class FakeBlockDao : PlannedBlockDao {
        private val rows = MutableStateFlow<Map<String, PlannedBlockEntity>>(emptyMap())
        override fun observeRange(from: LocalDate, to: LocalDate): Flow<List<PlannedBlockEntity>> =
            rows.map { r -> r.values.filter { !it.deleted && !it.template && it.date != null && it.date in from..to } }
        override fun observePlanned(): Flow<List<PlannedBlockEntity>> = rows.map { r -> r.values.filter { !it.deleted && !it.template } }
        override fun observeTemplate(): Flow<List<PlannedBlockEntity>> = rows.map { r -> r.values.filter { !it.deleted && it.template } }
        override suspend fun getForTodo(todoId: String) = rows.value.values.filter { !it.deleted && !it.template && it.todoId == todoId }
        override suspend fun getAllForTodo(todoId: String) = rows.value.values.filter { !it.deleted && it.todoId == todoId }
        override suspend fun getPlannedBetween(from: LocalDate, to: LocalDate) =
            rows.value.values.filter { !it.deleted && !it.template && it.date != null && it.date in from..to }
        override suspend fun getPlanned() = rows.value.values.filter { !it.deleted && !it.template }
        override suspend fun getTemplate() = rows.value.values.filter { !it.deleted && it.template }
        override suspend fun getById(id: String) = rows.value[id]
        override suspend fun getPending() = rows.value.values.filter { it.pendingSync }
        override suspend fun upsert(block: PlannedBlockEntity) {
            rows.value = rows.value + (block.id to block)
        }
        override suspend fun markSynced(id: String, uploadedModifiedAt: Long, serverVersion: Long) {
            val row = rows.value[id] ?: return
            if (row.modifiedAt == uploadedModifiedAt) upsert(row.copy(pendingSync = false, serverVersion = serverVersion))
        }
    }

    private class FakeTodoDao : TodoDao {
        private val rows = MutableStateFlow<Map<String, TodoEntity>>(emptyMap())
        override fun observeActive(): Flow<List<TodoEntity>> = rows.map { r -> r.values.filter { !it.deleted } }
        override suspend fun getById(id: String) = rows.value[id]
        override fun observeById(id: String): Flow<TodoEntity?> = rows.map { it[id] }
        override suspend fun getPending() = rows.value.values.filter { it.pendingSync }
        override suspend fun upsert(todo: TodoEntity) {
            rows.value = rows.value + (todo.id to todo)
        }
        override suspend fun markSynced(id: String, uploadedModifiedAt: Long, serverVersion: Long) {
            val row = rows.value[id] ?: return
            if (row.modifiedAt == uploadedModifiedAt) upsert(row.copy(pendingSync = false, serverVersion = serverVersion))
        }
    }

    private class FakeOccurrenceDao : TodoOccurrenceDao {
        private val rows = MutableStateFlow<Map<String, TodoOccurrenceEntity>>(emptyMap())
        override fun observeSince(from: LocalDate): Flow<List<TodoOccurrenceEntity>> = rows.map { r -> r.values.filter { !it.deleted } }
        override fun observeForTodo(todoId: String): Flow<List<TodoOccurrenceEntity>> = rows.map { r -> r.values.filter { it.todoId == todoId } }
        override suspend fun getForTodo(todoId: String) = rows.value.values.filter { it.todoId == todoId && !it.deleted }
        override suspend fun getById(id: String) = rows.value[id]
        override suspend fun getPending() = rows.value.values.filter { it.pendingSync }
        override suspend fun upsert(occurrence: TodoOccurrenceEntity) {
            rows.value = rows.value + (occurrence.id to occurrence)
        }
        override suspend fun markSynced(id: String, uploadedModifiedAt: Long, serverVersion: Long) {
            val row = rows.value[id] ?: return
            if (row.modifiedAt == uploadedModifiedAt) upsert(row.copy(pendingSync = false, serverVersion = serverVersion))
        }
    }

    private class FakeBudgetDao : TimeBudgetDao {
        private val rows = MutableStateFlow<Map<String, TimeBudgetEntity>>(emptyMap())
        override fun observeActive(): Flow<List<TimeBudgetEntity>> = rows.map { r -> r.values.filter { !it.deleted } }
        override fun observeById(id: String): Flow<TimeBudgetEntity?> = rows.map { it[id] }
        override suspend fun getById(id: String) = rows.value[id]
        override suspend fun getPending() = rows.value.values.filter { it.pendingSync }
        override suspend fun upsert(budget: TimeBudgetEntity) {
            rows.value = rows.value + (budget.id to budget)
        }
        override suspend fun markSynced(id: String, uploadedModifiedAt: Long, serverVersion: Long) {
            val row = rows.value[id] ?: return
            if (row.modifiedAt == uploadedModifiedAt) upsert(row.copy(pendingSync = false, serverVersion = serverVersion))
        }
    }

    private class FakeOverrideDao : EnforcementOverrideDao {
        private val rows = MutableStateFlow<Map<String, EnforcementOverrideEntity>>(emptyMap())
        override fun observeRecent(limit: Int): Flow<List<EnforcementOverrideEntity>> =
            rows.map { r -> r.values.filter { !it.deleted }.sortedByDescending { it.overriddenAt }.take(limit) }
        override fun observeBetween(fromMillis: Long, toMillis: Long): Flow<List<EnforcementOverrideEntity>> =
            rows.map { r -> r.values.filter { !it.deleted && it.overriddenAt >= fromMillis && it.overriddenAt < toMillis } }
        override suspend fun getById(id: String) = rows.value[id]
        override suspend fun getPending() = rows.value.values.filter { it.pendingSync }
        override suspend fun upsert(override: EnforcementOverrideEntity) {
            rows.value = rows.value + (override.id to override)
        }
        override suspend fun markSynced(id: String, uploadedModifiedAt: Long, serverVersion: Long) {
            val row = rows.value[id] ?: return
            if (row.modifiedAt == uploadedModifiedAt) upsert(row.copy(pendingSync = false, serverVersion = serverVersion))
        }
    }

    private class FakePauseDao : EnforcementPauseDao {
        private val rows = MutableStateFlow<Map<String, EnforcementPauseEntity>>(emptyMap())
        override fun observeAll(): Flow<List<EnforcementPauseEntity>> = rows.map { r -> r.values.filter { !it.deleted } }
        override suspend fun getAll() = rows.value.values.filter { !it.deleted }
        override suspend fun getById(id: String) = rows.value[id]
        override suspend fun getPending() = rows.value.values.filter { it.pendingSync }
        override suspend fun upsert(pause: EnforcementPauseEntity) {
            rows.value = rows.value + (pause.id to pause)
        }
        override suspend fun markSynced(id: String, uploadedModifiedAt: Long, serverVersion: Long) {
            val row = rows.value[id] ?: return
            if (row.modifiedAt == uploadedModifiedAt) upsert(row.copy(pendingSync = false, serverVersion = serverVersion))
        }
    }

    private class FakeSyncStateDao : SyncStateDao {
        private val values = mutableMapOf<String, String>()
        override suspend fun get(key: String) = values[key]
        override suspend fun put(entity: SyncStateEntity) {
            values[entity.key] = entity.value
        }
        override suspend fun clear() = values.clear()
    }
}
