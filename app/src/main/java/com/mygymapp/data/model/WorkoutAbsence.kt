package com.mygymapp.data.model

/** A reason recorded for a missed scheduled workout day. */
enum class AbsenceReason {
    TOO_TIRED,
    BAD_WEATHER,
    ILL,
}

data class WorkoutAbsence(
    val date: String,
    val reason: AbsenceReason,
)
