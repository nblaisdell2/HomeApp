package com.nblaisdell.home.data.repository

import com.nblaisdell.home.data.jira.JiraChoiceKind.EPIC
import com.nblaisdell.home.data.jira.JiraChoiceKind.PROJECT
import com.nblaisdell.home.data.local.JiraChoiceEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JiraChoiceTest {
    @Test
    fun `switching on for the first time creates the row both devices share`() {
        val row = nextChoice(null, PROJECT, "10137", chosen = true)!!
        assertEquals(JiraChoiceEntity.idFor(PROJECT, "10137"), row.id)
        assertEquals("10137", row.jiraId)
        assertFalse(row.deleted)
        assertTrue(row.pendingSync)
        assertEquals(EPIC, nextChoice(null, EPIC, "12629", chosen = true)!!.kind)
    }

    @Test
    fun `switching off and on again keeps the row, always with a later time`() {
        // Last changed on a device whose clock is ahead of this one.
        val ahead = System.currentTimeMillis() + 60_000
        val on = nextChoice(null, PROJECT, "10137", chosen = true)!!
            .copy(modifiedAt = ahead, serverVersion = 7, pendingSync = false)

        val off = nextChoice(on, PROJECT, "10137", chosen = false)!!
        assertEquals(on.copy(modifiedAt = ahead + 1, deleted = true, pendingSync = true), off)

        val onAgain = nextChoice(off, PROJECT, "10137", chosen = true)!!
        assertEquals(on.copy(modifiedAt = ahead + 2, pendingSync = true), onAgain)
    }

    @Test
    fun `nothing to save when it already says so`() {
        val on = nextChoice(null, PROJECT, "10137", chosen = true)!!
        assertNull(nextChoice(on, PROJECT, "10137", chosen = true))
        assertNull(nextChoice(on.copy(deleted = true), PROJECT, "10137", chosen = false))
        assertNull(nextChoice(null, PROJECT, "10137", chosen = false))
    }
}
