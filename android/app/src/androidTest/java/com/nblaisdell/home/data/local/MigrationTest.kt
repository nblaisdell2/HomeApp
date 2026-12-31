package com.nblaisdell.home.data.local

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {

    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), HomeDatabase::class.java)

    @Test
    fun migrate1To2_turnsFreeTextStoresIntoStores() {
        helper.createDatabase(DB, 1).use { db ->
            db.execSQL(
                """INSERT INTO shopping_items (id, name, store, modified_at, deleted, server_version, pending_sync)
                   VALUES ('a', 'Milk', 'Costco', 200, 0, 5, 0),
                          ('b', 'Eggs', ' costco ', 100, 0, 6, 1),
                          ('c', 'Bread', NULL, 100, 0, 7, 0),
                          ('d', 'Jam', '', 100, 1, 8, 0)""",
            )
            db.execSQL("INSERT INTO sync_state (`key`, value) VALUES ('shopping_items.cursor', '8')")
        }

        // Also checks the migrated schema matches what Room expects for v2.
        val db = helper.runMigrationsAndValidate(DB, 2, true, MIGRATION_1_2)

        val costco = LegacyStoreIds.idFor("Costco")
        db.query("SELECT id, name, modified_at, pending_sync FROM stores").use { c ->
            assertEquals(1, c.count)
            c.moveToFirst()
            assertEquals(costco, c.getString(0))
            assertEquals("Costco", c.getString(1)) // spelling on the most recently edited item
            assertEquals(0L, c.getLong(2))
            assertEquals(1, c.getInt(3))
        }

        val rows = mutableMapOf<String, Pair<String?, Int>>()
        db.query("SELECT id, store_id, pending_sync, purchased_at FROM shopping_items").use { c ->
            while (c.moveToNext()) {
                rows[c.getString(0)] = (if (c.isNull(1)) null else c.getString(1)) to c.getInt(2)
                assertNull(if (c.isNull(3)) null else c.getLong(3))
            }
        }
        assertEquals(costco to 0, rows["a"])
        assertEquals(costco to 1, rows["b"]) // pending edit is kept
        assertEquals(null to 0, rows["c"])
        assertEquals(null to 0, rows["d"])

        db.query("SELECT COUNT(*) FROM sync_state WHERE `key` = 'shopping_items.cursor'").use { c ->
            c.moveToFirst()
            assertFalse(c.getInt(0) > 0)
        }
        db.close()
    }

    @Test
    fun migrate2To3_addsTodoTablesAndKeepsShoppingData() {
        helper.createDatabase(DB, 2).use { db ->
            db.execSQL(
                """INSERT INTO shopping_items (id, name, modified_at, deleted, pending_sync)
                   VALUES ('a', 'Milk', 100, 0, 1)""",
            )
        }

        // Validates that the new tables match what Room expects for v3.
        val db = helper.runMigrationsAndValidate(DB, 3, true, MIGRATION_2_3)

        db.query("SELECT name, pending_sync FROM shopping_items WHERE id = 'a'").use { c ->
            c.moveToFirst()
            assertEquals("Milk", c.getString(0))
            assertEquals(1, c.getInt(1))
        }
        db.execSQL(
            """INSERT INTO todos (id, title, type, enforcement, rec_carry_over, steps, modified_at, deleted, pending_sync)
               VALUES ('t', 'Laundry', 'NEED', 'NONE', 0, '[]', 1, 0, 1)""",
        )
        db.query("SELECT COUNT(*) FROM todos").use { c ->
            c.moveToFirst()
            assertEquals(1, c.getInt(0))
        }
        db.close()
    }

    @Test
    fun migrate3To4_addsAlarmFieldsAndKeepsTodos() {
        helper.createDatabase(DB, 3).use { db ->
            db.execSQL(
                """INSERT INTO todos (id, title, type, enforcement, rec_carry_over, steps, modified_at, deleted, pending_sync)
                   VALUES ('t', 'Wake up', 'NEED', 'ALARM', 0, '[]', 1, 0, 0)""",
            )
            db.execSQL(
                """INSERT INTO todo_occurrences (id, todo_id, status, checked_step_ids, modified_at, deleted, pending_sync)
                   VALUES ('o', 't', 'OPEN', '[]', 1, 0, 0)""",
            )
        }

        val db = helper.runMigrationsAndValidate(DB, 4, true, MIGRATION_3_4)

        db.query("SELECT title, enforcement, dismiss_delay_seconds FROM todos WHERE id = 't'").use { c ->
            c.moveToFirst()
            assertEquals("Wake up", c.getString(0))
            assertEquals("ALARM", c.getString(1))
            assertTrue(c.isNull(2))
        }
        db.query("SELECT silenced_at, released_at FROM todo_occurrences WHERE id = 'o'").use { c ->
            c.moveToFirst()
            assertTrue(c.isNull(0))
            assertTrue(c.isNull(1))
        }
        db.close()
    }

    @Test
    fun migrate4To5_addsOverrideLogAndKeepsTodos() {
        helper.createDatabase(DB, 4).use { db ->
            db.execSQL(
                """INSERT INTO todos (id, title, type, enforcement, rec_carry_over, steps, modified_at, deleted, pending_sync)
                   VALUES ('t', 'Wake up', 'NEED', 'ALARM', 0, '[]', 1, 0, 0)""",
            )
        }

        val db = helper.runMigrationsAndValidate(DB, 5, true, MIGRATION_4_5)

        db.query("SELECT title FROM todos WHERE id = 't'").use { c ->
            c.moveToFirst()
            assertEquals("Wake up", c.getString(0))
        }
        db.execSQL(
            """INSERT INTO enforcement_overrides (id, todo_id, occurrence_id, kind, reason, overridden_at, modified_at, deleted, pending_sync)
               VALUES ('o', 't', 'occ', 'ALARM', 'Sick day', 1, 1, 0, 1)""",
        )
        db.query("SELECT reason, device_name FROM enforcement_overrides").use { c ->
            c.moveToFirst()
            assertEquals("Sick day", c.getString(0))
            assertTrue(c.isNull(1))
        }
        db.close()
    }

    @Test
    fun migrate5To6_addsPausesAndKeepsOverrides() {
        helper.createDatabase(DB, 5).use { db ->
            db.execSQL(
                """INSERT INTO enforcement_overrides (id, todo_id, occurrence_id, kind, reason, overridden_at, modified_at, deleted, pending_sync)
                   VALUES ('o', 't', 'occ', 'ALARM', 'Sick day', 1, 1, 0, 0)""",
            )
        }

        val db = helper.runMigrationsAndValidate(DB, 6, true, MIGRATION_5_6)

        db.query("SELECT reason FROM enforcement_overrides WHERE id = 'o'").use { c ->
            c.moveToFirst()
            assertEquals("Sick day", c.getString(0))
        }
        db.execSQL(
            """INSERT INTO enforcement_pauses (id, starts_at, ends_at, include_reminders, reason, modified_at, deleted, pending_sync)
               VALUES ('p', 1, 2, 1, 'Vacation', 1, 0, 1)""",
        )
        db.query("SELECT reason, include_reminders FROM enforcement_pauses").use { c ->
            c.moveToFirst()
            assertEquals("Vacation", c.getString(0))
            assertEquals(1, c.getInt(1))
        }
        db.close()
    }

    @Test
    fun migrate6To7_addsPlannedBlocksAndKeepsPauses() {
        helper.createDatabase(DB, 6).use { db ->
            db.execSQL(
                """INSERT INTO enforcement_pauses (id, starts_at, ends_at, include_reminders, reason, modified_at, deleted, pending_sync)
                   VALUES ('p', 1, 2, 1, 'Vacation', 1, 0, 0)""",
            )
        }

        val db = helper.runMigrationsAndValidate(DB, 7, true, MIGRATION_6_7)

        db.query("SELECT reason FROM enforcement_pauses WHERE id = 'p'").use { c ->
            c.moveToFirst()
            assertEquals("Vacation", c.getString(0))
        }
        db.execSQL(
            """INSERT INTO planned_blocks (id, todo_id, occurrence_date, template, date, weekday, start_minute, minutes,
                                           modified_at, deleted, pending_sync)
               VALUES ('b', 't', '2026-12-01', 0, '2026-12-01', NULL, 1140, 60, 1, 0, 1)""",
        )
        db.query("SELECT date, start_minute, minutes FROM planned_blocks").use { c ->
            c.moveToFirst()
            assertEquals("2026-12-01", c.getString(0))
            assertEquals(1140, c.getInt(1))
            assertEquals(60, c.getInt(2))
        }
        db.close()
    }

    @Test
    fun migrate7To8_addsJiraTablesAndKeepsTodos() {
        helper.createDatabase(DB, 7).use { db ->
            db.execSQL(
                """INSERT INTO todos (id, title, type, enforcement, rec_carry_over, steps, modified_at, deleted, pending_sync)
                   VALUES ('t', 'Laundry', 'NEED', 'NONE', 0, '[]', 1, 0, 1)""",
            )
        }

        val db = helper.runMigrationsAndValidate(DB, 8, true, MIGRATION_7_8)

        db.query("SELECT title, pending_sync, jira_issue_id FROM todos WHERE id = 't'").use { c ->
            c.moveToFirst()
            assertEquals("Laundry", c.getString(0))
            assertEquals(1, c.getInt(1)) // pending edit is kept
            assertTrue(c.isNull(2))
        }
        db.execSQL(
            """INSERT INTO jira_issues (id, project_id, key, title, type, hierarchy_level, status, status_category, rank, url, deleted)
               VALUES ('2', '1', 'HOME-2', 'Second', 'Story', 0, 'To Do', 'TODO', '0|i005px:', 'u', 0),
                      ('1', '1', 'HOME-1', 'First', 'Story', 0, 'To Do', 'TODO', '0|i005pp:', 'u', 0)""",
        )
        db.query("SELECT key FROM jira_issues ORDER BY rank").use { c ->
            c.moveToFirst()
            assertEquals("HOME-1", c.getString(0))
        }
        db.close()
    }

    @Test
    fun migrate8To9_addsSuggestionTimingAndKeepsChoices() {
        helper.createDatabase(DB, 8).use { db ->
            db.execSQL(
                "INSERT INTO jira_choices (id, kind, jira_id, modified_at, deleted, pending_sync) VALUES ('c', 'EPIC', '12629', 5, 0, 1)",
            )
        }

        val db = helper.runMigrationsAndValidate(DB, 9, true, MIGRATION_8_9)

        db.query("SELECT jira_id, pending_sync, last_added_at, snoozed_until FROM jira_choices WHERE id = 'c'").use { c ->
            c.moveToFirst()
            assertEquals("12629", c.getString(0))
            assertEquals(1, c.getInt(1)) // pending edit is kept
            assertTrue(c.isNull(2))
            assertTrue(c.isNull(3))
        }
        db.execSQL("UPDATE jira_choices SET last_added_at = 9, snoozed_until = '2026-12-31'")
        db.close()
    }

    private companion object {
        const val DB = "migration-test.db"
    }
}
