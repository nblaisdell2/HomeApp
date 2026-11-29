package com.nblaisdell.home.data.todo

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import kotlin.math.min

/*
 * Schedule math for recurring to-dos (HOME-72). Pure LocalDate arithmetic: no time zones, no
 * clock. Every date is computed from the anchor (startsOn), never by stepping from the previous
 * occurrence, so clamped month days don't drift (Jan 31 → Feb 28 → Mar 31).
 */

/** Weeks start on Monday: "This week" in the planner, weekly targets, and every-N-weeks parity. */
val WEEK_START: DayOfWeek = DayOfWeek.MONDAY

fun LocalDate.startOfWeek(): LocalDate = with(TemporalAdjusters.previousOrSame(WEEK_START))

fun weekOf(date: LocalDate): List<LocalDate> = date.startOfWeek().let { start -> (0L..6L).map(start::plusDays) }

/** The day of [month] a monthly rule lands on: [day], or the month's last day if it's shorter. */
private fun clampedDay(month: YearMonth, day: Int): LocalDate = month.atDay(min(day, month.lengthOfMonth()))

private val Recurrence.dayOfMonth: Int get() = monthDay ?: startsOn.dayOfMonth

/** True when an occurrence falls on [date]. */
fun Recurrence.isScheduled(date: LocalDate): Boolean {
    if (date < startsOn || (endsOn != null && date > endsOn)) return false
    val n = interval.coerceAtLeast(1).toLong()
    return when (freq) {
        Frequency.DAILY -> ChronoUnit.DAYS.between(startsOn, date) % n == 0L
        Frequency.WEEKLY ->
            hasDay(date.dayOfWeek) &&
                ChronoUnit.WEEKS.between(startsOn.startOfWeek(), date.startOfWeek()) % n == 0L
        Frequency.MONTHLY -> {
            val month = YearMonth.from(date)
            ChronoUnit.MONTHS.between(YearMonth.from(startsOn), month) % n == 0L &&
                date == clampedDay(month, dayOfMonth)
        }
    }
}

/** The first occurrence strictly after [date], or null if the rule has ended (or can't occur). */
fun Recurrence.nextAfter(date: LocalDate): LocalDate? {
    val from = maxOf(date.plusDays(1), startsOn)
    val n = interval.coerceAtLeast(1)
    val next = when (freq) {
        Frequency.DAILY -> {
            val steps = (ChronoUnit.DAYS.between(startsOn, from) + n - 1) / n
            startsOn.plusDays(steps * n)
        }
        // At most interval weeks to scan before a scheduled week comes round again.
        Frequency.WEEKLY -> if (weekdays == 0) null else
            generateSequence(from) { it.plusDays(1) }.take(7 * n + 7).firstOrNull(::isScheduled)
        Frequency.MONTHLY -> generateSequence(YearMonth.from(from)) { it.plusMonths(1) }
            .take(n + 1)
            .map { clampedDay(it, dayOfMonth) }
            .firstOrNull { it >= from && isScheduled(it) }
    }
    return next?.takeIf { endsOn == null || it <= endsOn }
}

/** The first occurrence on or after [date]. */
fun Recurrence.nextOnOrAfter(date: LocalDate): LocalDate? = nextAfter(date.minusDays(1))

/** The latest occurrence on or before [date], or null if none has happened yet. */
fun Recurrence.previousOrSame(date: LocalDate): LocalDate? {
    val to = if (endsOn != null && endsOn < date) endsOn else date
    if (to < startsOn) return null
    val n = interval.coerceAtLeast(1)
    return when (freq) {
        Frequency.DAILY -> to.minusDays(ChronoUnit.DAYS.between(startsOn, to).mod(n.toLong()))
        Frequency.WEEKLY -> if (weekdays == 0) null else
            generateSequence(to) { it.minusDays(1) }
                .take(7 * n + 7)
                .takeWhile { it >= startsOn }
                .firstOrNull(::isScheduled)
        Frequency.MONTHLY -> generateSequence(YearMonth.from(to)) { it.minusMonths(1) }
            .take(n + 1)
            .map { clampedDay(it, dayOfMonth) }
            .firstOrNull { it <= to && isScheduled(it) }
    }
}

/** Every occurrence from [start] to [end], inclusive. */
fun Recurrence.datesIn(start: LocalDate, end: LocalDate): List<LocalDate> =
    generateSequence(nextOnOrAfter(start)) { nextAfter(it) }.takeWhile { it <= end }.toList()

/** "Every day", "Mon, Wed, Fri", "Every 2 weeks on Tue", "Monthly on the 31st". */
fun Recurrence.describe(): String {
    val every = if (interval > 1) "Every $interval " else ""
    return when (freq) {
        Frequency.DAILY -> if (interval > 1) "${every}days" else "Every day"
        Frequency.WEEKLY -> {
            val days = DayOfWeek.entries.filter(::hasDay)
            val names = when (weekdays) {
                Recurrence.WEEKDAYS -> "weekdays"
                Recurrence.mask(DayOfWeek.entries) -> "every day"
                Recurrence.mask(listOf(DayOfWeek.SATURDAY, DayOfWeek.SUNDAY)) -> "weekends"
                else -> days.joinToString(", ") { it.shortName() }
            }
            if (interval > 1) "${every}weeks on $names" else names.replaceFirstChar(Char::uppercase)
        }
        Frequency.MONTHLY -> "${if (interval > 1) "${every}months" else "Monthly"} on the ${ordinal(dayOfMonth)}"
    }
}

fun DayOfWeek.shortName(): String = name.take(3).lowercase().replaceFirstChar(Char::uppercase)

fun ordinal(n: Int): String {
    val suffix = if (n % 100 in 11..13) "th" else when (n % 10) {
        1 -> "st"
        2 -> "nd"
        3 -> "rd"
        else -> "th"
    }
    return "$n$suffix"
}
