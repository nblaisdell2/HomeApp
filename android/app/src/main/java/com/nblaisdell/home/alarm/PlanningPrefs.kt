package com.nblaisdell.home.alarm

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

/**
 * This device's planning state (HOME-36, HOME-80), kept out of sync on purpose: snoozing a block's
 * start reminder is about this phone, and which planning reminder is on screen here.
 */
@Singleton
class PlanningPrefs @Inject constructor(private val settings: DataStore<Preferences>) {

    /** Block id → when its snoozed start reminder fires again. */
    val snoozes: Flow<Map<String, Long>> = settings.data.map { prefs -> parse(prefs[SNOOZES].orEmpty()) }

    /** Snoozes [blockId]'s start reminder until [untilMillis], and drops snoozes that have passed. */
    suspend fun snooze(blockId: String, untilMillis: Long, nowMillis: Long = System.currentTimeMillis()) {
        settings.edit { prefs ->
            val kept = parse(prefs[SNOOZES].orEmpty()).filter { (_, until) -> until > nowMillis } + (blockId to untilMillis)
            prefs[SNOOZES] = kept.map { (id, until) -> "$id@$until" }.toSet()
        }
    }

    /** The Monday of the week whose planning reminder is showing, if any. */
    suspend fun notifiedWeek(): LocalDate? = settings.data.first()[NOTIFIED_WEEK]?.let(LocalDate::parse)

    suspend fun setNotifiedWeek(monday: LocalDate?) {
        settings.edit { prefs -> if (monday == null) prefs.remove(NOTIFIED_WEEK) else prefs[NOTIFIED_WEEK] = monday.toString() }
    }

    private fun parse(entries: Set<String>): Map<String, Long> =
        entries.mapNotNull { entry ->
            val until = entry.substringAfterLast('@').toLongOrNull() ?: return@mapNotNull null
            entry.substringBeforeLast('@') to until
        }.toMap()

    private companion object {
        val SNOOZES = stringSetPreferencesKey("planning.snoozes")
        val NOTIFIED_WEEK = stringPreferencesKey("planning.notifiedWeek")
    }
}
