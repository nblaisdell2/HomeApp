package com.nblaisdell.home.ui.screens.todo

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.util.TimeZone

/** The date picker's millis are UTC midnight; converting must never shift the day. */
class DateTimeFieldsTest {
    @Test
    fun `picker millis round-trip to the same date, DST days included`() {
        val original = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("America/New_York"))
            for (date in listOf("2026-03-08", "2026-11-01", "2026-12-31", "2028-02-29").map(LocalDate::parse)) {
                assertEquals(date, utcMillisToDate(dateToUtcMillis(date)))
            }
            // 2026-11-28T00:00Z is still Nov 27 in New York, but it is the picker's Nov 28.
            assertEquals(LocalDate.parse("2026-11-28"), utcMillisToDate(1_795_824_000_000))
        } finally {
            TimeZone.setDefault(original)
        }
    }
}
