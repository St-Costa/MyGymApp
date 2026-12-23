package com.mygymapp.data.model

/** A reason recorded for a missed scheduled workout day. */
enum class AbsenceReason {
    TOO_TIRED,
    BAD_WEATHER,
    ILL,
    WORK,
}

data class WorkoutAbsence(
    val date: String,
    val reason: AbsenceReason,
)
