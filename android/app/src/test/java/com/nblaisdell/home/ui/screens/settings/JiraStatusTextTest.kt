package com.nblaisdell.home.ui.screens.settings

import com.nblaisdell.home.data.jira.JiraProblem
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
}
