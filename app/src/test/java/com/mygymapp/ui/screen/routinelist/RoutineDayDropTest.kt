package com.mygymapp.ui.screen.routinelist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RoutineDayDropTest {

    private val sections = listOf(
        DropSection("Monday", 0f),
        DropSection("Tuesday", 100f),
        DropSection("Wednesday", 300f),
        DropSection(null, 500f), // fixed daily routine
    )

    @Test
    fun centreInsideSectionPicksItsDay() {
        assertEquals("Monday", dropTargetDay(sections, 50f))
        assertEquals("Tuesday", dropTargetDay(sections, 100f))
        assertEquals("Wednesday", dropTargetDay(sections, 499f))
    }

    @Test
    fun belowLastWeekdayIsNotATarget() {
        assertNull(dropTargetDay(sections, 600f))
    }

    @Test
    fun aboveFirstVisibleHeaderUsesPreviousSection() {
        val scrolled = listOf(
            DropSection("Monday", null),
            DropSection("Tuesday", 200f),
            DropSection("Wednesday", 400f),
        )
        assertEquals("Monday", dropTargetDay(scrolled, 150f))
    }

    @Test
    fun aboveFirstSectionHasNoTarget() {
        assertNull(dropTargetDay(sections, -10f))
        assertNull(dropTargetDay(listOf(DropSection("Monday", null)), 10f))
    }
}
