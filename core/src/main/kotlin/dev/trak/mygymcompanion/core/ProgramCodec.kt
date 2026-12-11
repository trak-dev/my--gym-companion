package dev.trak.mygymcompanion.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One problem found in an import file. [path] locates it, e.g. `push[2].sets`; empty for the file itself. */
data class ImportError(val code: Code, val path: String = "") {
    enum class Code {
        TOO_LARGE,
        INVALID_JSON,
        NOT_AN_OBJECT,
        UNSUPPORTED_VERSION,
        DAY_NOT_A_LIST,
        TOO_MANY_EXERCISES,
        EXERCISE_NOT_AN_OBJECT,
        NAME_INVALID,
        SETS_INVALID,
        REPS_INVALID,
        WEIGHT_INVALID,
        STEP_INVALID,
        EMPTY_PROGRAM,
    }
}

sealed interface ImportResult {
    data class Success(val program: ImportedProgram) : ImportResult

    /** Nothing is imported when at least one error is found. [errors] is never empty. */
    data class Failure(val errors: List<ImportError>) : ImportResult
}

/**
 * Reads and writes the program exchange format, a small JSON document:
 *
 * ```json
 * {
 *   "version": 1,
 *   "push": [ { "name": "Développé couché", "sets": 4, "reps": "8-10", "weight": 60, "step": 2.5 } ],
 *   "pull": [ ... ],
 *   "legs": [ ... ]
 * }
 * ```
 *
 * `name`, `sets` and `reps` are required; `weight` (starting load, kg) and `step` (increment of the
 * +/- buttons, kg) are optional. Unknown keys are ignored. The input is untrusted: every value is
 * checked against [Limits] and the whole file is rejected if anything is wrong.
 */
object ProgramCodec {
    const val FORMAT_VERSION = 1

    /** Stop reporting after this many errors; a broken file does not need hundreds of lines. */
    const val MAX_ERRORS = 20

    /**
     * The format is 3 levels deep. Far deeper input is refused before the JSON parser, which is
     * recursive, can run out of stack on a thread that has little of it.
     */
    private const val MAX_NESTING = 32

    private const val KEY_VERSION = "version"
    private const val KEY_NAME = "name"
    private const val KEY_SETS = "sets"
    private const val KEY_REPS = "reps"
    private const val KEY_WEIGHT = "weight"
    private const val KEY_STEP = "step"

    private val prettyJson = Json { prettyPrint = true }

    fun parse(text: String): ImportResult {
        // A char is at least one byte in UTF-8, so this also bounds the size of what gets parsed.
        if (text.length > Limits.MAX_IMPORT_BYTES) return failure(ImportError.Code.TOO_LARGE)

        if (nestsTooDeep(text)) return failure(ImportError.Code.INVALID_JSON)

        val root = try {
            Json.parseToJsonElement(text.removePrefix("\uFEFF"))
        } catch (_: Exception) {
            return failure(ImportError.Code.INVALID_JSON)
        }
        if (root !is JsonObject) return failure(ImportError.Code.NOT_AN_OBJECT)

        val errors = ArrayList<ImportError>()
        root[KEY_VERSION]?.takeUnless { it is JsonNull }?.let { version ->
            if (version.asInt() != FORMAT_VERSION) errors += ImportError(ImportError.Code.UNSUPPORTED_VERSION, KEY_VERSION)
        }

        // "Push" or "PUSH" must not be skipped as an unknown key: that would import half a program
        // without a word.
        val byKey = root.entries.associate { (key, value) -> key.lowercase() to value }
        val days = Day.entries.associateWith { day -> parseDay(byKey[day.key], day.key, errors) }
        if (errors.isEmpty() && days.values.all { it.isEmpty() }) {
            errors += ImportError(ImportError.Code.EMPTY_PROGRAM)
        }
        if (errors.isNotEmpty()) return ImportResult.Failure(errors.take(MAX_ERRORS))

        return ImportResult.Success(
            ImportedProgram(
                push = days.getValue(Day.PUSH),
                pull = days.getValue(Day.PULL),
                legs = days.getValue(Day.LEGS),
            ),
        )
    }

    /** The current program in the exchange format, with the last used load as starting load. */
    fun export(data: AppData): String {
        val root = buildJsonObject {
            put(KEY_VERSION, FORMAT_VERSION)
            for (day in Day.entries) {
                put(
                    day.key,
                    buildJsonArray {
                        for (exercise in data.exercises(day)) {
                            add(
                                buildJsonObject {
                                    put(KEY_NAME, exercise.name)
                                    put(KEY_SETS, exercise.sets)
                                    put(KEY_REPS, exercise.reps)
                                    (exercise.logs.lastOrNull()?.weightKg ?: exercise.baseWeightKg)?.let {
                                        put(KEY_WEIGHT, it.asJsonNumber())
                                    }
                                    put(KEY_STEP, exercise.stepKg.asJsonNumber())
                                },
                            )
                        }
                    },
                )
            }
        }
        return prettyJson.encodeToString(JsonObject.serializer(), root)
    }

    private fun parseDay(element: JsonElement?, path: String, errors: MutableList<ImportError>): List<ExerciseDraft> {
        if (element == null || element is JsonNull) return emptyList()
        if (element !is JsonArray) {
            errors += ImportError(ImportError.Code.DAY_NOT_A_LIST, path)
            return emptyList()
        }
        if (element.size > Limits.MAX_EXERCISES_PER_DAY) {
            errors += ImportError(ImportError.Code.TOO_MANY_EXERCISES, path)
            return emptyList()
        }
        return element.mapIndexedNotNull { index, item ->
            // Keep the work bounded on a hostile file: past the cap, stop looking.
            if (errors.size >= MAX_ERRORS) null else parseExercise(item, "$path[$index]", errors)
        }
    }

    private fun parseExercise(element: JsonElement, path: String, errors: MutableList<ImportError>): ExerciseDraft? {
        if (element !is JsonObject) {
            errors += ImportError(ImportError.Code.EXERCISE_NOT_AN_OBJECT, path)
            return null
        }
        val weight = element[KEY_WEIGHT]?.takeUnless { it is JsonNull }
        val step = element[KEY_STEP]?.takeUnless { it is JsonNull }
        val draft = ExerciseDraft(
            name = (element[KEY_NAME] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty(),
            sets = element[KEY_SETS]?.asInt() ?: 0,
            // Numbers are welcome too: "reps": 8 reads as "8".
            reps = (element[KEY_REPS] as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content.orEmpty(),
            stepKg = if (step == null) Limits.DEFAULT_STEP_KG else step.asDouble() ?: Double.NaN,
            weightKg = if (weight == null) null else weight.asDouble() ?: Double.NaN,
        )
        val invalid = draft.invalidFields()
        for (field in invalid) {
            errors += when (field) {
                ExerciseDraft.Field.NAME -> ImportError(ImportError.Code.NAME_INVALID, "$path.$KEY_NAME")
                ExerciseDraft.Field.SETS -> ImportError(ImportError.Code.SETS_INVALID, "$path.$KEY_SETS")
                ExerciseDraft.Field.REPS -> ImportError(ImportError.Code.REPS_INVALID, "$path.$KEY_REPS")
                ExerciseDraft.Field.STEP -> ImportError(ImportError.Code.STEP_INVALID, "$path.$KEY_STEP")
                ExerciseDraft.Field.WEIGHT -> ImportError(ImportError.Code.WEIGHT_INVALID, "$path.$KEY_WEIGHT")
            }
        }
        return if (invalid.isEmpty()) draft.normalized() else null
    }

    private fun failure(code: ImportError.Code) = ImportResult.Failure(listOf(ImportError(code)))

    /** True when brackets, outside of strings, open more than [MAX_NESTING] levels. */
    private fun nestsTooDeep(text: String): Boolean {
        var depth = 0
        var inString = false
        var index = 0
        while (index < text.length) {
            val char = text[index]
            when {
                inString -> if (char == '\\') index++ else if (char == '"') inString = false
                char == '"' -> inString = true
                char == '[' || char == '{' -> if (++depth > MAX_NESTING) return true
                char == ']' || char == '}' -> if (depth > 0) depth--
            }
            index++
        }
        return false
    }

    private val Day.key: String get() = name.lowercase()

    /** A whole number, written as a JSON number or as a string ("4"). */
    private fun JsonElement.asInt(): Int? = (this as? JsonPrimitive)?.content?.trim()?.toIntOrNull()

    /** A decimal number, written as a JSON number or as a string, with a dot or a comma. */
    private fun JsonElement.asDouble(): Double? =
        (this as? JsonPrimitive)?.content?.trim()?.replace(',', '.')?.toDoubleOrNull()

    /** 60.0 is written 60, 62.5 stays 62.5. */
    private fun Double.asJsonNumber(): JsonPrimitive =
        if (this % 1.0 == 0.0) JsonPrimitive(toLong()) else JsonPrimitive(this)
}
