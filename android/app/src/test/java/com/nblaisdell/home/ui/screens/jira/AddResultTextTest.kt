package com.nblaisdell.home.ui.screens.jira

import org.junit.Assert.assertEquals
import org.junit.Test

class AddResultTextTest {
    @Test
    fun `says whether the to-do was saved`() {
        assertEquals("Added HOME-2 to your to-dos", addResultText("HOME-2", added = true))
        assertEquals("HOME-2 already has a to-do, so this one wasn't saved", addResultText("HOME-2", added = false))
    }
}
