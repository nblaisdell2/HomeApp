package com.nblaisdell.home.ui.screens.settings

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * What the "Pause enforcement" sheet is filling in (HOME-88). Pure, so the rules are unit-tested:
 * a pause starts now or at [startDate] + [startTime], and ends at [endDate] + [endTime].
 */
data class PauseForm(
    val startNow: Boolean = true,
    val startDate: LocalDate? = null,
    val startTime: LocalTime? = null,
    val endDate: LocalDate? = null,
    val endTime: LocalTime? = MORNING,
    val includeReminders: Boolean = false,
    val reason: String = "",
) {
    /** The start, or null when it starts now (or isn't fully set). */
    fun startAt(): LocalDateTime? = if (startNow) null else startDate?.let { d -> startTime?.let(d::atTime) }

    fun endAt(): LocalDateTime? = endDate?.let { d -> endTime?.let(d::atTime) }

    /** Quick end: the morning [days] days after the start (tomorrow morning when it starts now). */
    fun endingMorningAfter(days: Long, now: LocalDateTime): PauseForm {
        val from = (startAt() ?: now).toLocalDate()
        return copy(endDate = from.plusDays(days), endTime = MORNING)
    }

    companion object {
        /** When a pause ends by default: early enough for a morning routine. */
        val MORNING: LocalTime = LocalTime.of(6, 0)
    }
}

/** Why [form] can't be saved yet, or null when it can. */
fun pauseProblem(form: PauseForm, now: LocalDateTime): String? {
    if (!form.startNow && form.startAt() == null) return "Set when the pause starts."
    val start = form.startAt() ?: now
    if (!form.startNow && start <= now) return "A scheduled pause has to start in the future."
    val end = form.endAt() ?: return "Set when enforcement comes back."
    if (end <= start) return "The pause has to end after it starts."
    if (form.reason.isBlank()) return "Say why (it's logged)."
    return null
}

private val WHEN = DateTimeFormatter.ofPattern("EEE, MMM d, h:mm a", Locale.US)

/** "Wed, Dec 2, 6:00 AM". */
fun formatWhen(millis: Long, zone: ZoneId): String = Instant.ofEpochMilli(millis).atZone(zone).format(WHEN)

/** "Paused until Wed, Dec 2, 6:00 AM, reminders too". */
fun pausedUntilText(endMillis: Long, includeReminders: Boolean, zone: ZoneId): String =
    "Paused until ${formatWhen(endMillis, zone)}" + if (includeReminders) ", reminders too" else ""
