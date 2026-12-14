package com.mygymapp.ui.screen.activeroutine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pins the session-RPE gate (second sweep, ISM-01 remainder): 0..9 accepted,
 * anything else keeps the mandatory prompt open.
 */
class SessionRpeTest {

    @Test
    fun `ratings 0 through 9 are valid, everything else is not`() {
        for (rpe in 0..9) assertTrue("rpe=$rpe", isValidSessionRpe(rpe))
        assertFalse(isValidSessionRpe(-1))
        assertFalse(isValidSessionRpe(10))
        assertFalse(isValidSessionRpe(Int.MIN_VALUE))
        assertFalse(isValidSessionRpe(Int.MAX_VALUE))
    }

    @Test
    fun `effort faces map to increasing valid ratings on the stored 0-9 scale`() {
        val rpes = SESSION_EFFORT_LEVELS.map { it.rpe }
        assertEquals(listOf(2, 4, 6, 8, 9), rpes)
        rpes.forEach { assertTrue("rpe=$it", isValidSessionRpe(it)) }
        assertEquals(5, SESSION_EFFORT_LEVELS.map { it.face }.toSet().size)
    }

    @Test
    fun `staged rating selects its face, legacy or missing ratings select none`() {
        SESSION_EFFORT_LEVELS.forEachIndexed { i, level ->
            assertEquals(i, sessionEffortIndexOf(level.rpe))
        }
        assertNull(sessionEffortIndexOf(null))
        assertNull(sessionEffortIndexOf(3)) // old 0-9 chip draft
        assertNull(sessionEffortIndexOf(0))
    }
}
