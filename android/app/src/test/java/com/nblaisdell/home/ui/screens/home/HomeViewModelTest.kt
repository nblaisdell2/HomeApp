package com.nblaisdell.home.ui.screens.home

import com.nblaisdell.home.ui.navigation.TopLevelDestination
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalTime

class HomeViewModelTest {

    @Test
    fun `greeting follows the time of day`() {
        assertEquals("Good morning", greetingFor(LocalTime.of(7, 0)))
        assertEquals("Good afternoon", greetingFor(LocalTime.of(13, 30)))
        assertEquals("Good evening", greetingFor(LocalTime.of(21, 0)))
        assertEquals("Good evening", greetingFor(LocalTime.of(2, 0)))
    }

    @Test
    fun `shopping tile shows the item count`() {
        fun summary(count: Int) =
            dashboardTiles(count).single { it.destination == TopLevelDestination.Shopping }.summary

        assertEquals("Nothing on the list", summary(0))
        assertEquals("1 item on the list", summary(1))
        assertEquals("4 items on the list", summary(4))
    }

    @Test
    fun `to-do tile says what's left today and the free time`() {
        assertEquals("Nothing left today", todoSummary(0, null))
        assertEquals("1 left today · 2h free", todoSummary(1, 120))
        assertEquals("3 left today · overbooked by 30m", todoSummary(3, -30))
    }

    @Test
    fun `calendar tile counts what's coming up this week`() {
        assertEquals("Nothing in the next 7 days", calendarSummary(0))
        assertEquals("2 in the next 7 days", calendarSummary(2))
        val tile = dashboardTiles(0, calendarSummary = calendarSummary(1)).single { it.destination == TopLevelDestination.Calendar }
        assertEquals("1 in the next 7 days", tile.summary)
    }
}
