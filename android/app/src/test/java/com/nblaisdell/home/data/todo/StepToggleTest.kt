package com.nblaisdell.home.data.todo

import org.junit.Assert.assertEquals
import org.junit.Test

class StepToggleTest {
    private val steps = listOf(TodoStep("a", "Brush teeth"), TodoStep("b", "Make bed"), TodoStep("c", "Vitamins"))

    @Test
    fun `checking a step keeps the occurrence open until the last one`() {
        val result = toggleStep(steps, emptyList(), "a", OccurrenceStatus.OPEN)
        assertEquals(StepToggle(listOf("a"), OccurrenceStatus.OPEN), result)
    }

    @Test
    fun `checking the last step completes it, in step order`() {
        val result = toggleStep(steps, listOf("c", "a"), "b", OccurrenceStatus.OPEN)
        assertEquals(StepToggle(listOf("a", "b", "c"), OccurrenceStatus.DONE), result)
    }

    @Test
    fun `unchecking a step on a completed occurrence reopens it`() {
        val result = toggleStep(steps, listOf("a", "b", "c"), "b", OccurrenceStatus.DONE)
        assertEquals(StepToggle(listOf("a", "c"), OccurrenceStatus.OPEN), result)
    }

    @Test
    fun `ids of removed steps are dropped and don't count`() {
        val result = toggleStep(steps.take(2), listOf("a", "gone"), "b", OccurrenceStatus.OPEN)
        assertEquals(StepToggle(listOf("a", "b"), OccurrenceStatus.DONE), result)
    }

    @Test
    fun `a skipped occurrence stays skipped while steps change`() {
        assertEquals(OccurrenceStatus.SKIPPED, toggleStep(steps, emptyList(), "a", OccurrenceStatus.SKIPPED).status)
    }
}
