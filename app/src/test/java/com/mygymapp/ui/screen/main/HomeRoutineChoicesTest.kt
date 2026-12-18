package com.mygymapp.ui.screen.main

import com.mygymapp.data.model.Routine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeRoutineChoicesTest {

    @Test
    fun `choices start today then include unfinished earlier days once`() {
        val routines = listOf(
            Routine("mon", "Monday routine", day = "monday"),
            Routine("tue", "Tuesday routine", day = "tuesday"),
            Routine("wed", "Wednesday routine", day = "wednesday"),
            Routine("wed", "Duplicate name", day = "wednesday"),
        )

        val choices = routineOptionsForColumn(2, routines, completedRoutineIds = emptySet())

        assertEquals(listOf("wed", "tue", "mon"), choices.map { it.routineId })
        assertEquals(listOf(2, 1, 0), choices.map { it.scheduledDayIndex })
    }

    @Test
    fun `completed routine is omitted`() {
        val routines = listOf(
            Routine("mon", "Monday routine", day = "monday"),
            Routine("tue", "Tuesday routine", day = "tuesday"),
        )

        val choices = routineOptionsForColumn(1, routines, completedRoutineIds = setOf("tue"))

        assertEquals(listOf("mon"), choices.map { it.routineId })
        assertTrue(choices.all { it.routineId != "tue" })
    }
}
