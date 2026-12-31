package com.nblaisdell.home.data.local

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * v1 → v2 (HOME-2): stores become their own synced table, and items gain store_id, aisle,
 * note and purchased_at in place of the free-text `store` column.
 *
 * Old store names are turned into stores with [LegacyStoreIds], the same ids the API's
 * migration gives them, so items keep their store. Those stores are written with
 * modified_at = 0 and pending: uploading them is harmless (the server's copy is newer and wins)
 * and covers a store that only ever existed on this device. The items cursor is reset so the
 * next sync re-pulls everything in the new shape; unsynced local edits survive that as usual.
 */
val MIGRATION_1_2 = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS `stores` (
                `id` TEXT NOT NULL, `name` TEXT NOT NULL, `sort_order` INTEGER NOT NULL,
                `modified_at` INTEGER NOT NULL, `deleted` INTEGER NOT NULL,
                `server_version` INTEGER, `pending_sync` INTEGER NOT NULL, PRIMARY KEY(`id`))""",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_stores_pending_sync` ON `stores` (`pending_sync`)")

        // Old store names, newest spelling first so it becomes the store's name.
        val storeIdByName = mutableMapOf<String, String>()
        db.query(
            "SELECT store FROM shopping_items WHERE store IS NOT NULL ORDER BY modified_at DESC",
        ).use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0).trim(' ')
                if (name.isEmpty() || name in storeIdByName) continue
                val id = LegacyStoreIds.idFor(name)
                storeIdByName[name] = id
                db.execSQL(
                    """INSERT OR IGNORE INTO stores
                       (id, name, sort_order, modified_at, deleted, server_version, pending_sync)
                       VALUES (?, ?, 0, 0, 0, NULL, 1)""",
                    arrayOf(id, name),
                )
            }
        }

        // SQLite before 3.35 (Android < 14) can't drop columns, so rebuild the table.
        db.execSQL(
            """CREATE TABLE `shopping_items_new` (
                `id` TEXT NOT NULL, `name` TEXT NOT NULL, `store_id` TEXT, `aisle` TEXT,
                `note` TEXT, `purchased_at` INTEGER, `modified_at` INTEGER NOT NULL,
                `deleted` INTEGER NOT NULL, `server_version` INTEGER,
                `pending_sync` INTEGER NOT NULL, PRIMARY KEY(`id`))""",
        )
        db.query("SELECT id, store FROM shopping_items").use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0)
                val store = if (c.isNull(1)) null else c.getString(1).trim(' ').ifEmpty { null }
                db.execSQL(
                    """INSERT INTO shopping_items_new
                       (id, name, store_id, aisle, note, purchased_at, modified_at, deleted,
                        server_version, pending_sync)
                       SELECT id, name, ?, NULL, NULL, NULL, modified_at, deleted,
                              server_version, pending_sync
                       FROM shopping_items WHERE id = ?""",
                    arrayOf(store?.let { LegacyStoreIds.idFor(it) }, id),
                )
            }
        }
        db.execSQL("DROP TABLE shopping_items")
        db.execSQL("ALTER TABLE shopping_items_new RENAME TO shopping_items")
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_shopping_items_pending_sync` ON `shopping_items` (`pending_sync`)",
        )

        db.execSQL("DELETE FROM sync_state WHERE `key` = 'shopping_items.cursor'")
    }
}

/**
 * v2 → v3 (HOME-3): the to-do tables. New tables only, so nothing to transform; their cursors
 * start at 0 and the first sync pulls everything. DDL copied from schemas/3.json.
 */
val MIGRATION_2_3 = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        TODO_SCHEMA_V3.forEach(db::execSQL)
    }
}

/**
 * v3 → v4 (HOME-4): alarm fields. A to-do's dismiss delay, and each occurrence's silenced and
 * released times. Nullable columns, so existing rows need nothing.
 */
val MIGRATION_3_4 = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `todos` ADD COLUMN `dismiss_delay_seconds` INTEGER")
        db.execSQL("ALTER TABLE `todo_occurrences` ADD COLUMN `silenced_at` INTEGER")
        db.execSQL("ALTER TABLE `todo_occurrences` ADD COLUMN `released_at` INTEGER")
    }
}

/**
 * v4 → v5 (HOME-75): the emergency override log. A new table, so nothing to transform; its
 * cursor starts at 0 and the first sync pulls everything. DDL copied from schemas/5.json.
 */
val MIGRATION_4_5 = object : Migration(4, 5) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `enforcement_overrides` (`id` TEXT NOT NULL, `todo_id` TEXT NOT NULL, " +
                "`occurrence_id` TEXT NOT NULL, `kind` TEXT NOT NULL, `reason` TEXT NOT NULL, `overridden_at` INTEGER NOT NULL, " +
                "`device_name` TEXT, `modified_at` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `server_version` INTEGER, " +
                "`pending_sync` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS `index_enforcement_overrides_pending_sync` ON `enforcement_overrides` (`pending_sync`)",
        )
    }
}

/**
 * v5 → v6 (HOME-88): enforcement pauses (sick-day / vacation mode). A new table, so nothing to
 * transform; its cursor starts at 0 and the first sync pulls everything. DDL from schemas/6.json.
 */
val MIGRATION_5_6 = object : Migration(5, 6) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `enforcement_pauses` (`id` TEXT NOT NULL, `starts_at` INTEGER NOT NULL, " +
                "`ends_at` INTEGER NOT NULL, `include_reminders` INTEGER NOT NULL, `reason` TEXT NOT NULL, " +
                "`device_name` TEXT, `modified_at` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `server_version` INTEGER, " +
                "`pending_sync` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_enforcement_pauses_pending_sync` ON `enforcement_pauses` (`pending_sync`)")
    }
}

/**
 * v6 → v7 (HOME-5): planned blocks on the weekly plan, and the saved typical week. A new table,
 * so nothing to transform; its cursor starts at 0 and the first sync pulls everything. DDL from
 * schemas/7.json.
 */
val MIGRATION_6_7 = object : Migration(6, 7) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `planned_blocks` (`id` TEXT NOT NULL, `todo_id` TEXT NOT NULL, " +
                "`occurrence_date` TEXT, `template` INTEGER NOT NULL, `date` TEXT, `weekday` INTEGER, " +
                "`start_minute` INTEGER NOT NULL, `minutes` INTEGER NOT NULL, `modified_at` INTEGER NOT NULL, " +
                "`deleted` INTEGER NOT NULL, `server_version` INTEGER, `pending_sync` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_planned_blocks_pending_sync` ON `planned_blocks` (`pending_sync`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_planned_blocks_date` ON `planned_blocks` (`date`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_planned_blocks_todo_id` ON `planned_blocks` (`todo_id`)")
    }
}

/**
 * v7 → v8 (HOME-90): Jira projects, issues, choices and status, and a to-do's link to its Jira
 * issue. New tables, so nothing to transform; their cursors start at 0 and the first sync pulls
 * everything. DDL from schemas/8.json.
 */
val MIGRATION_7_8 = object : Migration(7, 8) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `todos` ADD COLUMN `jira_issue_id` TEXT")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `jira_projects` (`id` TEXT NOT NULL, `key` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                "`url` TEXT NOT NULL, `deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `jira_issues` (`id` TEXT NOT NULL, `project_id` TEXT NOT NULL, `key` TEXT NOT NULL, " +
                "`title` TEXT NOT NULL, `type` TEXT NOT NULL, `hierarchy_level` INTEGER NOT NULL, `status` TEXT NOT NULL, " +
                "`status_category` TEXT NOT NULL, `parent_id` TEXT, `rank` TEXT, `url` TEXT NOT NULL, " +
                "`deleted` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_jira_issues_project_id` ON `jira_issues` (`project_id`)")
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_jira_issues_parent_id` ON `jira_issues` (`parent_id`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `jira_choices` (`id` TEXT NOT NULL, `kind` TEXT NOT NULL, `jira_id` TEXT NOT NULL, " +
                "`modified_at` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `server_version` INTEGER, " +
                "`pending_sync` INTEGER NOT NULL, PRIMARY KEY(`id`))",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS `index_jira_choices_pending_sync` ON `jira_choices` (`pending_sync`)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS `jira_status` (`id` INTEGER NOT NULL, `connected` INTEGER NOT NULL, " +
                "`last_success_at` INTEGER, `problem` TEXT, PRIMARY KEY(`id`))",
        )
    }
}

/** v8 → v9 (HOME-93): when to suggest an epic's next story. Empty until an issue is added or a suggestion put off. */
val MIGRATION_8_9 = object : Migration(8, 9) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE `jira_choices` ADD COLUMN `last_added_at` INTEGER")
        db.execSQL("ALTER TABLE `jira_choices` ADD COLUMN `snoozed_until` TEXT")
    }
}

private val TODO_SCHEMA_V3 = listOf(
    "CREATE TABLE IF NOT EXISTS `todos` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `type` TEXT NOT NULL, `notes` TEXT, `due_date` TEXT, `due_time` TEXT, `estimate_minutes` INTEGER, `enforcement` TEXT NOT NULL, `enforce_start` TEXT, `enforce_end` TEXT, `rec_freq` TEXT, `rec_interval` INTEGER, `rec_weekdays` INTEGER, `rec_month_day` INTEGER, `rec_starts_on` TEXT, `rec_ends_on` TEXT, `rec_carry_over` INTEGER NOT NULL, `weekly_target_minutes` INTEGER, `steps` TEXT NOT NULL, `modified_at` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `server_version` INTEGER, `pending_sync` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    "CREATE INDEX IF NOT EXISTS `index_todos_pending_sync` ON `todos` (`pending_sync`)",
    "CREATE TABLE IF NOT EXISTS `todo_occurrences` (`id` TEXT NOT NULL, `todo_id` TEXT NOT NULL, `occurrence_date` TEXT, `status` TEXT NOT NULL, `completed_at` INTEGER, `planned_date` TEXT, `spent_minutes` INTEGER, `checked_step_ids` TEXT NOT NULL, `modified_at` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `server_version` INTEGER, `pending_sync` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    "CREATE INDEX IF NOT EXISTS `index_todo_occurrences_pending_sync` ON `todo_occurrences` (`pending_sync`)",
    "CREATE INDEX IF NOT EXISTS `index_todo_occurrences_todo_id` ON `todo_occurrences` (`todo_id`)",
    "CREATE TABLE IF NOT EXISTS `time_budgets` (`id` TEXT NOT NULL, `scope` TEXT NOT NULL, `key` TEXT NOT NULL, `minutes` INTEGER NOT NULL, `modified_at` INTEGER NOT NULL, `deleted` INTEGER NOT NULL, `server_version` INTEGER, `pending_sync` INTEGER NOT NULL, PRIMARY KEY(`id`))",
    "CREATE INDEX IF NOT EXISTS `index_time_budgets_pending_sync` ON `time_budgets` (`pending_sync`)",
)
