package dev.trak.mygymcompanion.core

import java.time.LocalDate

// Small builders shared by the tests. Defaults describe an ordinary, valid exercise so that a
// test only spells out what it is about.

internal val TODAY: LocalDate = LocalDate.of(2026, 12, 11)

/** A date relative to [TODAY]: `day(-7)` is a week ago. */
internal fun day(offset: Int): LocalDate = TODAY.plusDays(offset.toLong())

internal fun log(date: LocalDate, weightKg: Double, feel: Feel? = null) =
    SessionLog(date = date.toString(), weightKg = weightKg, feel = feel)

internal fun exercise(
    id: String = "bench",
    name: String = "Bench press",
    sets: Int = 4,
    reps: String = "8-10",
    stepKg: Double = 2.5,
    baseWeightKg: Double? = null,
    logs: List<SessionLog> = emptyList(),
) = Exercise(id, name, sets, reps, stepKg, baseWeightKg, logs)

internal fun draft(
    name: String = "Bench press",
    sets: Int = 4,
    reps: String = "8-10",
    stepKg: Double = 2.5,
    weightKg: Double? = null,
) = ExerciseDraft(name, sets, reps, stepKg, weightKg)

/** [count] logs on consecutive days, the last one on the day before [TODAY]; loads 1.0, 2.0, ... */
internal fun history(count: Int): List<SessionLog> =
    (1..count).map { index -> log(day(index - count - 1), index.toDouble()) }

/** A day filled with [count] distinct exercises. */
internal fun exercises(count: Int, prefix: String = "ex"): List<Exercise> =
    (0 until count).map { exercise(id = "$prefix-$it", name = "$prefix $it") }
