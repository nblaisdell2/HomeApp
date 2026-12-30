package com.nblaisdell.home.ui.screens.settings

import com.nblaisdell.home.data.jira.JiraProblem
import com.nblaisdell.home.data.local.JiraProjectSummary
import com.nblaisdell.home.data.local.JiraStatusEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class JiraStatusTextTest {
    private val zone = ZoneId.of("America/New_York")
    private val at = LocalDateTime.parse("2026-12-28T15:40").atZone(zone).toInstant().toEpochMilli()

    private fun text(status: JiraStatusEntity?, projects: Int = 9) = jiraStatusText(status, projects, zone)

    @Test
    fun `shows the project count and when it last updated`() {
        assertEquals(
            JiraStatusText("Connected. 9 projects available.", "Last updated Mon, Dec 28, 3:40 PM"),
            text(JiraStatusEntity(connected = true, lastSuccessAt = at)),
        )
        assertEquals("Connected. 1 project available.", text(JiraStatusEntity(connected = true, lastSuccessAt = at), 1).summary)
    }

    @Test
    fun `every problem says why, and keeps the last update time`() {
        for (problem in JiraProblem.entries) {
            val text = text(JiraStatusEntity(connected = true, lastSuccessAt = at, problem = problem))
            assertTrue(text.isError)
            assertEquals("Last updated Mon, Dec 28, 3:40 PM", text.updated)
        }
        assertTrue(text(JiraStatusEntity(connected = true, problem = JiraProblem.AUTH)).summary.contains("expired"))
    }

    @Test
    fun `covers not synced, not connected and not updated yet`() {
        assertTrue(text(null).summary.contains("once this device has synced"))
        val off = text(JiraStatusEntity(connected = false, lastSuccessAt = at))
        assertTrue(off.summary.startsWith("Not connected."))
        assertNull(off.updated)
        assertFalse(off.isError)
        assertEquals("Connected. Waiting for the first update.", text(JiraStatusEntity(connected = true)).summary)
    }

    private val read = JiraStatusEntity(connected = true, lastSuccessAt = 1_000)
    private val failing = read.copy(problem = JiraProblem.UNREACHABLE)
    private val home = JiraProjectSummary("10137", "HOME", "Home", active = true, chosenAt = 500)

    @Test
    fun `a project that is off shows only its key`() {
        assertEquals("HOME", jiraProjectText(home.copy(active = false), read))
        // Just switched off: its issues may still be here for a moment.
        assertEquals("HOME", jiraProjectText(home.copy(active = false, pendingSync = true, issueCount = 9, openCount = 4), read))
    }

    @Test
    fun `an active project shows its open issues`() {
        assertEquals("HOME · 31 open issues", jiraProjectText(home.copy(issueCount = 84, openCount = 31), read))
        assertEquals("HOME · 1 open issue", jiraProjectText(home.copy(issueCount = 84, openCount = 1), read))
        assertEquals("HOME · No open issues", jiraProjectText(home.copy(issueCount = 84), read))
        assertEquals("HOME · No open issues", jiraProjectText(home, read)) // read since, and empty
        assertEquals("HOME · 31 open issues", jiraProjectText(home.copy(issueCount = 84, openCount = 31), failing))
    }

    @Test
    fun `a project just switched on says what it is waiting for`() {
        val justOn = home.copy(chosenAt = 2_000)
        assertEquals("HOME · Waiting to sync", jiraProjectText(justOn.copy(pendingSync = true), read))
        assertEquals("HOME · Loading issues…", jiraProjectText(justOn, read))
        assertEquals("HOME · Loading issues…", jiraProjectText(justOn, JiraStatusEntity(connected = true)))
        assertEquals("HOME · Issues not loaded yet", jiraProjectText(justOn, failing))
    }

    @Test
    fun `hints above three active projects`() {
        assertNull(activeProjectsHint(0))
        assertNull(activeProjectsHint(3))
        assertTrue(activeProjectsHint(4)!!.startsWith("4 projects are active."))
    }
}
