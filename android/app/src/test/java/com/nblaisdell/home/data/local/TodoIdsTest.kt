package com.nblaisdell.home.data.local

import com.nblaisdell.home.data.todo.BudgetScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.LocalDate

/**
 * Both devices must derive the same ids, so the formulas are pinned to values computed
 * independently (Python: uuid.UUID(bytes=md5(name).digest(), version=3)).
 */
class TodoIdsTest {
    private val todo = "0b6a7f3e-2f4e-4c2a-9a39-1d5d5d0f1a11"

    @Test
    fun `occurrence ids are pinned`() {
        assertEquals("e0247035-456b-3c17-ab6a-356cb86a1dd7", TodoIds.occurrence(todo, LocalDate.of(2026, 11, 30)))
        assertEquals("0670a80f-0d13-3f00-8498-a139407fe0ef", TodoIds.occurrence(todo, null))
    }

    @Test
    fun `occurrence ids ignore the case of the to-do id`() {
        assertEquals(TodoIds.occurrence(todo, null), TodoIds.occurrence(todo.uppercase(), null))
    }

    @Test
    fun `different dates give different ids`() {
        assertNotEquals(TodoIds.occurrence(todo, LocalDate.of(2026, 11, 30)), TodoIds.occurrence(todo, LocalDate.of(2026, 12, 1)))
    }

    @Test
    fun `ids of to-dos made from Jira issues are pinned`() {
        assertEquals("f58dba8e-2e50-32ad-aae7-1f77392d747f", TodoIds.forJiraIssue("12632"))
    }

    @Test
    fun `time budget ids are pinned`() {
        assertEquals("9a302f8c-0d41-3058-97e4-49c75e771ba1", TodoIds.timeBudget(BudgetScope.WEEKDAY, "1"))
    }
}
