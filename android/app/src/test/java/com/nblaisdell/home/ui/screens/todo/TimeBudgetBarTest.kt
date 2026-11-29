package com.nblaisdell.home.ui.screens.todo

import com.nblaisdell.home.data.todo.TodoType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimeBudgetBarTest {
    private fun minutes(need: Int = 0, have: Int = 0, want: Int = 0) =
        mapOf(TodoType.NEED to need, TodoType.HAVE to have, TodoType.WANT to want)

    @Test
    fun `segments are each type's share of the available time, then what's left`() {
        val segments = barSegments(minutes(need = 60, want = 120), availableMinutes = 480)
        assertEquals(listOf(TodoType.NEED, TodoType.WANT, null), segments.map { it.type })
        assertEquals(listOf(0.125f, 0.25f, 0.625f), segments.map { it.fraction })
        assertEquals(300, segments.last().minutes)
    }

    @Test
    fun `fully budgeted leaves no remaining segment`() {
        val segments = barSegments(minutes(have = 240), availableMinutes = 240)
        assertEquals(listOf(TodoType.HAVE), segments.map { it.type })
        assertEquals(1f, segments.single().fraction)
    }

    @Test
    fun `overbooked scales the planned time to fill the bar`() {
        val segments = barSegments(minutes(need = 300, have = 300), availableMinutes = 480)
        assertEquals(listOf(0.5f, 0.5f), segments.map { it.fraction })
        assertTrue(segments.none { it.type == null })
    }

    @Test
    fun `no hours set scales to what's planned, and an empty day has no segments`() {
        assertEquals(listOf(1f), barSegments(minutes(want = 30), availableMinutes = 0).map { it.fraction })
        assertTrue(barSegments(minutes(), availableMinutes = 0).isEmpty())
    }
}
