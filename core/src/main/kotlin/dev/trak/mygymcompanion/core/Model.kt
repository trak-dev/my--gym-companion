package dev.trak.mygymcompanion.core

import kotlinx.serialization.Serializable

/** The three sessions of a push / pull / legs split. */
enum class Day { PUSH, PULL, LEGS }

/** What the user wants to do with the load next session, decided after the last set. */
@Serializable
enum class Feel { UP, KEEP, DOWN }

/** What was done on one exercise on one day. At most one log per exercise and per date. */
@Serializable
data class SessionLog(
    /** ISO-8601 local date (`yyyy-MM-dd`), which sorts lexicographically. */
    val date: String,
    val weightKg: Double,
    val feel: Feel? = null,
)

@Serializable
data class Exercise(
    val id: String,
    val name: String,
    val sets: Int,
    /** Free text so that ranges and schemes fit: "8", "8-12", "AMRAP", "30 s". */
    val reps: String,
    /** Increment of the +/- buttons. */
    val stepKg: Double = Limits.DEFAULT_STEP_KG,
    /** Load to start from while there is no log yet (set at creation or by an import). */
    val baseWeightKg: Double? = null,
    /** Sorted by date, oldest first, capped to [Limits.MAX_LOGS]. */
    val logs: List<SessionLog> = emptyList(),
)

/** Everything the app persists. */
@Serializable
data class AppData(
    val version: Int = CURRENT_VERSION,
    val push: List<Exercise> = emptyList(),
    val pull: List<Exercise> = emptyList(),
    val legs: List<Exercise> = emptyList(),
) {
    companion object {
        const val CURRENT_VERSION = 1
    }
}

object Limits {
    const val MAX_NAME_LENGTH = 60
    const val MAX_REPS_LENGTH = 20
    const val MIN_SETS = 1
    const val MAX_SETS = 20
    const val MAX_WEIGHT_KG = 1000.0
    const val DEFAULT_STEP_KG = 2.5
    const val MIN_STEP_KG = 0.25
    const val MAX_STEP_KG = 50.0
    const val MAX_EXERCISES_PER_DAY = 40
    const val MAX_LOGS = 60

    /** Upper bound for an imported file, checked before any parsing. */
    const val MAX_IMPORT_BYTES = 256 * 1024
}

/** User input for creating or editing an exercise, also the unit of an imported program. */
data class ExerciseDraft(
    val name: String,
    val sets: Int,
    val reps: String,
    val stepKg: Double = Limits.DEFAULT_STEP_KG,
    /** Optional starting load. */
    val weightKg: Double? = null,
) {
    enum class Field { NAME, SETS, REPS, STEP, WEIGHT }

    /** Fields that break a rule of [Limits]; empty when the draft can be saved. */
    fun invalidFields(): Set<Field> = buildSet {
        val cleanName = cleanText(name)
        if (cleanName.isEmpty() || cleanName.length > Limits.MAX_NAME_LENGTH) add(Field.NAME)
        if (sets !in Limits.MIN_SETS..Limits.MAX_SETS) add(Field.SETS)
        val cleanReps = cleanText(reps)
        if (cleanReps.isEmpty() || cleanReps.length > Limits.MAX_REPS_LENGTH) add(Field.REPS)
        if (!stepKg.isFinite() || stepKg < Limits.MIN_STEP_KG || stepKg > Limits.MAX_STEP_KG) add(Field.STEP)
        if (weightKg != null && (!weightKg.isFinite() || weightKg < 0.0 || weightKg > Limits.MAX_WEIGHT_KG)) {
            add(Field.WEIGHT)
        }
    }

    val isValid: Boolean get() = invalidFields().isEmpty()

    /** Same draft with tidy text and loads rounded to the centigram-free 0.01 kg grid. */
    fun normalized(): ExerciseDraft = copy(
        name = cleanText(name),
        reps = cleanText(reps),
        stepKg = roundKg(stepKg),
        weightKg = weightKg?.let(::roundKg),
    )
}

/** A full push / pull / legs program, as read from an import file. */
data class ImportedProgram(
    val push: List<ExerciseDraft> = emptyList(),
    val pull: List<ExerciseDraft> = emptyList(),
    val legs: List<ExerciseDraft> = emptyList(),
) {
    operator fun get(day: Day): List<ExerciseDraft> = when (day) {
        Day.PUSH -> push
        Day.PULL -> pull
        Day.LEGS -> legs
    }

    val exerciseCount: Int get() = push.size + pull.size + legs.size
}

private val WHITESPACE = Regex("\\s+")

/** Replaces control characters (tabs, line breaks...) by spaces, collapses runs of spaces and trims. */
fun cleanText(raw: String): String =
    // isWhitespace covers what isISOControl does not: Unicode line / paragraph separators (which
    // would still break a line) and the non-breaking and other wide or thin spaces.
    raw.map { if (it.isISOControl() || it.isWhitespace()) ' ' else it }.joinToString("").replace(WHITESPACE, " ").trim()

/** Rounds a load to 0.01 kg so that repeated +/- steps do not accumulate floating point noise. */
fun roundKg(value: Double): Double = Math.round(value * 100.0) / 100.0
