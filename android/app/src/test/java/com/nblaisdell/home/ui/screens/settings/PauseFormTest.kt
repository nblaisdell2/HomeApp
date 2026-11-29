package com.nblaisdell.home.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

class PauseFormTest {
    private val now = LocalDateTime.parse("2026-11-29T15:00")
    private val zone = ZoneId.of("America/New_York")

    @Test
    fun `next morning, 3 days and a week count from today when it starts now`() {
        val form = PauseForm(reason = "Sick")
        assertEquals(LocalDateTime.parse("2026-11-30T06:00"), form.endingMorningAfter(1, now).endAt())
        assertEquals(LocalDateTime.parse("2026-12-06T06:00"), form.endingMorningAfter(7, now).endAt())
    }

    @Test
    fun `quick ends count from a scheduled start`() {
        val form = PauseForm(startNow = false, startDate = LocalDate.of(2026, 12, 18), startTime = LocalTime.of(18, 0))
        assertEquals(LocalDateTime.parse("2026-12-21T06:00"), form.endingMorningAfter(3, now).endAt())
    }

    @Test
    fun `a pause starting now needs an end after now and a reason`() {
        val ok = PauseForm(reason = "Sick day").endingMorningAfter(1, now)
        assertNull(pauseProblem(ok, now))
        assertEquals("Say why (it's logged).", pauseProblem(ok.copy(reason = "  "), now))
        assertEquals("The pause has to end after it starts.", pauseProblem(ok.copy(endDate = LocalDate.of(2026, 11, 29), endTime = LocalTime.of(9, 0)), now))
        assertEquals("Set when enforcement comes back.", pauseProblem(ok.copy(endDate = null), now))
    }

    @Test
    fun `a scheduled pause needs a future start`() {
        val later = PauseForm(startNow = false, startDate = LocalDate.of(2026, 12, 18), startTime = LocalTime.of(18, 0), reason = "Vacation")
            .endingMorningAfter(3, now)
        assertNull(pauseProblem(later, now))
        assertEquals("A scheduled pause has to start in the future.", pauseProblem(later.copy(startDate = LocalDate.of(2026, 11, 28)), now))
        assertEquals("Set when the pause starts.", pauseProblem(later.copy(startTime = null), now))
    }

    @Test
    fun `texts`() {
        val end = LocalDateTime.parse("2026-12-02T06:00").atZone(zone).toInstant().toEpochMilli()
        val start = LocalDateTime.parse("2026-11-30T18:00").atZone(zone).toInstant().toEpochMilli()
        assertEquals("Paused until Wed, Dec 2, 6:00 AM, reminders too", pausedUntilText(end, true, zone))
        assertEquals("Paused until Wed, Dec 2, 6:00 AM", pausedUntilText(end, false, zone))
        assertEquals(
            "Mon, Nov 30, 6:00 PM to Wed, Dec 2, 6:00 AM · reminders too · phone",
            pauseDetails(start, end, true, "phone", zone),
        )
    }
}
