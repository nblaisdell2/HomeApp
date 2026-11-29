package com.nblaisdell.home.ui.screens.settings

import com.nblaisdell.home.data.todo.OverrideKind
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class OverrideDetailsTest {
    private val zone = ZoneId.of("America/New_York")
    private val at = LocalDateTime.parse("2026-11-29T14:40").atZone(zone).toInstant().toEpochMilli()

    @Test
    fun `shows when, what and where`() {
        assertEquals("Sun, Nov 29, 2:40 PM · Alarm · phone", overrideDetails(at, OverrideKind.ALARM, "phone", zone))
    }

    @Test
    fun `leaves out the device until the override has synced`() {
        assertEquals("Sun, Nov 29, 2:40 PM · Blocking", overrideDetails(at, OverrideKind.BLOCKING, null, zone))
    }
}
