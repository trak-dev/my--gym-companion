package dev.trak.mygymcompanion.core

import java.time.LocalDate
import java.util.UUID

// Pure functions over AppData: reading what to show for a session, and producing the next state.
// Nothing here touches the disk or the clock; callers pass "today".

fun AppData.exercises(day: Day): List<Exercise> = when (day) {
    Day.PUSH -> push
    Day.PULL -> pull
    Day.LEGS -> legs
}

private fun AppData.withExercises(day: Day, exercises: List<Exercise>): AppData = when (day) {
    Day.PUSH -> copy(push = exercises)
    Day.PULL -> copy(pull = exercises)
    Day.LEGS -> copy(legs = exercises)
}

fun AppData.canAddExercise(day: Day): Boolean = exercises(day).size < Limits.MAX_EXERCISES_PER_DAY

// ---------------------------------------------------------------------------------------------
// Reading a session
// ---------------------------------------------------------------------------------------------

/** What was entered today for this exercise, if anything. */
fun Exercise.todayLog(today: LocalDate): SessionLog? {
    val key = today.toString()
    return logs.lastOrNull { it.date == key }
}

/** The most recent session that is not today: the one to compare against. */
fun Exercise.previousLog(today: LocalDate): SessionLog? {
    val key = today.toString()
    return logs.lastOrNull { it.date != key }
}

/** Load used at the previous session, or the starting load when there is no session yet. */
fun Exercise.previousWeightKg(today: LocalDate): Double? = previousLog(today)?.weightKg ?: baseWeightKg

/** Load to show in today's selector: today's entry if any, else the previous load, else 0. */
fun Exercise.currentWeightKg(today: LocalDate): Double =
    todayLog(today)?.weightKg ?: previousWeightKg(today) ?: 0.0

// ---------------------------------------------------------------------------------------------
// Logging a session
// ---------------------------------------------------------------------------------------------

/** Sets today's load for an exercise, keeping today's feel. */
fun AppData.withTodayWeight(day: Day, exerciseId: String, today: LocalDate, weightKg: Double): AppData =
    mapExercise(day, exerciseId) { it.withTodayLog(today, weightKg, it.todayLog(today)?.feel) }

/** Moves today's load by [steps] increments of the exercise's own step (negative to go down). */
fun AppData.withTodayWeightStep(day: Day, exerciseId: String, today: LocalDate, steps: Int): AppData =
    mapExercise(day, exerciseId) {
        it.withTodayLog(today, it.currentWeightKg(today) + steps * it.stepKg, it.todayLog(today)?.feel)
    }

/** Sets (or clears, with null) what to do next session, keeping today's load. */
fun AppData.withTodayFeel(day: Day, exerciseId: String, today: LocalDate, feel: Feel?): AppData =
    mapExercise(day, exerciseId) { it.withTodayLog(today, it.currentWeightKg(today), feel) }

private fun Exercise.withTodayLog(today: LocalDate, weightKg: Double, feel: Feel?): Exercise {
    if (!weightKg.isFinite()) return this
    val key = today.toString()
    val weight = roundKg(weightKg.coerceIn(0.0, Limits.MAX_WEIGHT_KG))
    val others = logs.filter { it.date != key }
    // An entry that says nothing new (same load as before, no feel) is not a session: drop it, so
    // that undoing a mis-tap leaves no trace and "previous session" keeps pointing at a real one.
    val saysNothing = feel == null && weight == (previousWeightKg(today) ?: 0.0)
    val logs = if (saysNothing) {
        others
    } else {
        (others + SessionLog(key, weight, feel)).sortedBy { it.date }.takeLast(Limits.MAX_LOGS)
    }
    return copy(logs = logs)
}

// ---------------------------------------------------------------------------------------------
// Editing a program
// ---------------------------------------------------------------------------------------------

/** Appends an exercise. The draft must be valid; nothing happens when the day is full. */
fun AppData.addExercise(
    day: Day,
    draft: ExerciseDraft,
    id: String = UUID.randomUUID().toString(),
): AppData {
    require(draft.isValid) { "invalid draft: ${draft.invalidFields()}" }
    if (!canAddExercise(day)) return this
    return withExercises(day, exercises(day) + draft.normalized().toExercise(id))
}

/** Changes the definition of an exercise and keeps its history. The draft must be valid. */
fun AppData.updateExercise(day: Day, exerciseId: String, draft: ExerciseDraft): AppData {
    require(draft.isValid) { "invalid draft: ${draft.invalidFields()}" }
    val clean = draft.normalized()
    return mapExercise(day, exerciseId) {
        it.copy(
            name = clean.name,
            sets = clean.sets,
            reps = clean.reps,
            stepKg = clean.stepKg,
            baseWeightKg = clean.weightKg ?: it.baseWeightKg,
        )
    }
}

fun AppData.removeExercise(day: Day, exerciseId: String): AppData =
    withExercises(day, exercises(day).filterNot { it.id == exerciseId })

/** Moves an exercise up (negative offset) or down in its day; out-of-range moves are clamped. */
fun AppData.moveExercise(day: Day, exerciseId: String, offset: Int): AppData {
    val list = exercises(day)
    val from = list.indexOfFirst { it.id == exerciseId }
    if (from < 0) return this
    // In Long: from + offset must not wrap around for an offset close to Int.MAX_VALUE.
    val to = (from.toLong() + offset).coerceIn(0L, list.lastIndex.toLong()).toInt()
    if (to == from) return this
    return withExercises(day, list.toMutableList().apply { add(to, removeAt(from)) })
}

/**
 * Replaces the three days by [program]. An exercise that already exists under the same name
 * (ignoring case and spacing) keeps its id and its history, preferably from the same day,
 * otherwise from another day; everything else is dropped.
 */
fun AppData.withImportedProgram(
    program: ImportedProgram,
    newId: () -> String = { UUID.randomUUID().toString() },
): AppData {
    val drafts = Day.entries.associateWith { day ->
        program[day].take(Limits.MAX_EXERCISES_PER_DAY).map { draft ->
            require(draft.isValid) { "invalid draft: ${draft.invalidFields()}" }
            draft.normalized()
        }
    }
    // Existing exercises still available for a match, by name.
    val pool = Day.entries
        .flatMap { day -> exercises(day).map { day to it } }
        .groupByTo(mutableMapOf()) { (_, exercise) -> nameKey(exercise.name) }
    val matches = HashMap<Pair<Day, Int>, Exercise>()

    // First pass: same name on the same day. Second pass: same name on any day that is left.
    for (sameDayOnly in listOf(true, false)) {
        for ((day, list) in drafts) {
            list.forEachIndexed { index, draft ->
                if ((day to index) in matches) return@forEachIndexed
                val candidates = pool[nameKey(draft.name)] ?: return@forEachIndexed
                val position = if (sameDayOnly) candidates.indexOfFirst { it.first == day } else 0
                if (position in candidates.indices) matches[day to index] = candidates.removeAt(position).second
            }
        }
    }

    fun build(day: Day): List<Exercise> = drafts.getValue(day).mapIndexed { index, draft ->
        val existing = matches[day to index] ?: return@mapIndexed draft.toExercise(newId())
        existing.copy(
            name = draft.name,
            sets = draft.sets,
            reps = draft.reps,
            stepKg = draft.stepKg,
            baseWeightKg = draft.weightKg ?: existing.baseWeightKg,
        )
    }
    return copy(push = build(Day.PUSH), pull = build(Day.PULL), legs = build(Day.LEGS))
}

/**
 * The exercises with a history that importing [program] would delete: the ones no imported
 * exercise takes over. To be shown to the user before [withImportedProgram], which has no undo.
 */
fun AppData.historyLostBy(program: ImportedProgram): List<Exercise> {
    val next = withImportedProgram(program)
    val keptIds = Day.entries.flatMapTo(HashSet()) { day -> next.exercises(day).map { it.id } }
    return Day.entries.flatMap(::exercises).filter { it.logs.isNotEmpty() && it.id !in keptIds }
}

private fun ExerciseDraft.toExercise(id: String) = Exercise(
    id = id,
    name = name,
    sets = sets,
    reps = reps,
    stepKg = stepKg,
    baseWeightKg = weightKg,
)

private fun nameKey(name: String): String = cleanText(name).lowercase()

private inline fun AppData.mapExercise(day: Day, exerciseId: String, transform: (Exercise) -> Exercise): AppData {
    val list = exercises(day)
    val index = list.indexOfFirst { it.id == exerciseId }
    if (index < 0) return this
    val updated = transform(list[index])
    if (updated == list[index]) return this
    return withExercises(day, list.toMutableList().also { it[index] = updated })
}
