package dev.trak.mygymcompanion.core

import dev.trak.mygymcompanion.core.ImportError.Code
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Timeout
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail

// A hostile file must be answered quickly; a hang fails the test instead of blocking the build.
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class ProgramCodecTest {

    // ---------------------------------------------------------------------------------------------
    // Fixtures
    // ---------------------------------------------------------------------------------------------

    /**
     * One exercise as JSON text. Values are raw JSON (`"\"Bench\""`, `"4"`, `"null"`); a null value
     * removes the key.
     */
    private fun exerciseJson(vararg overrides: Pair<String, String?>): String {
        val fields = linkedMapOf<String, String?>("name" to "\"Bench\"", "sets" to "4", "reps" to "\"8-10\"")
        for ((key, value) in overrides) fields[key] = value
        return fields.filterValues { it != null }.entries.joinToString(",", "{", "}") { "\"${it.key}\":${it.value}" }
    }

    private fun programJson(push: String? = null, pull: String? = null, legs: String? = null, version: String? = null): String =
        listOfNotNull(
            version?.let { "\"version\":$it" },
            push?.let { "\"push\":$it" },
            pull?.let { "\"pull\":$it" },
            legs?.let { "\"legs\":$it" },
        ).joinToString(",", "{", "}")

    /** A program whose only push exercise is [exercise]. */
    private fun pushOf(exercise: String) = programJson(push = "[$exercise]")

    private fun quoted(text: String) = "\"$text\""

    private fun parsed(text: String): ImportedProgram = when (val result = ProgramCodec.parse(text)) {
        is ImportResult.Success -> result.program
        is ImportResult.Failure -> fail("expected a success but got ${result.errors} for ${text.take(200)}")
    }

    private fun errorsOf(text: String): List<ImportError> = when (val result = ProgramCodec.parse(text)) {
        is ImportResult.Success -> fail("expected a failure but got ${result.program} for ${text.take(200)}")
        is ImportResult.Failure -> {
            assertTrue(result.errors.isNotEmpty(), "a failure always carries an error")
            assertTrue(result.errors.size <= ProgramCodec.MAX_ERRORS, "errors are capped")
            result.errors
        }
    }

    /** The single exercise of a one-exercise push program. */
    private fun parsedExercise(exercise: String): ExerciseDraft = parsed(pushOf(exercise)).push.single()

    private fun assertOnlyError(expected: ImportError, text: String) {
        assertEquals(listOf(expected), errorsOf(text), "for ${text.take(200)}")
    }

    // ---------------------------------------------------------------------------------------------
    // Happy path
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `parses the documented format`() {
        val text = """
            {
              "version": 1,
              "push": [ { "name": "Développé couché", "sets": 4, "reps": "8-10", "weight": 60, "step": 2.5 } ],
              "pull": [ { "name": "Tractions", "sets": 3, "reps": "AMRAP" },
                        { "name": "Rowing", "sets": 4, "reps": "10", "weight": 42.5, "step": 1.25 } ],
              "legs": [ { "name": "Squat", "sets": 5, "reps": "5", "weight": 100 } ]
            }
        """.trimIndent()

        assertEquals(
            ImportedProgram(
                push = listOf(ExerciseDraft("Développé couché", 4, "8-10", 2.5, 60.0)),
                pull = listOf(
                    ExerciseDraft("Tractions", 3, "AMRAP", Limits.DEFAULT_STEP_KG, null),
                    ExerciseDraft("Rowing", 4, "10", 1.25, 42.5),
                ),
                legs = listOf(ExerciseDraft("Squat", 5, "5", Limits.DEFAULT_STEP_KG, 100.0)),
            ),
            parsed(text),
        )
    }

    @Test
    fun `weight and step are optional`() {
        assertEquals(ExerciseDraft("Bench", 4, "8-10", Limits.DEFAULT_STEP_KG, null), parsedExercise(exerciseJson()))
    }

    @Test
    fun `version is optional`() {
        assertEquals(1, parsed(pushOf(exerciseJson())).exerciseCount)
        assertEquals(1, parsed(programJson(push = "[${exerciseJson()}]", version = "1")).exerciseCount)
    }

    @Test
    fun `a UTF-8 byte order mark is skipped`() {
        val withBom = "\uFEFF" + pushOf(exerciseJson())
        assertEquals(parsed(pushOf(exerciseJson())), parsed(withBom))
    }

    @Test
    fun `surrounding whitespace and line endings do not matter`() {
        val text = "\r\n\t " + pushOf(exerciseJson()).replace(",", ",\r\n") + " \r\n"
        assertEquals(parsed(pushOf(exerciseJson())), parsed(text))
    }

    @Test
    fun `reps can be a string or a number`() {
        assertEquals("8-12", parsedExercise(exerciseJson("reps" to "\"8-12\"")).reps)
        assertEquals("8", parsedExercise(exerciseJson("reps" to "8")).reps)
        assertEquals("30 s", parsedExercise(exerciseJson("reps" to "\"30 s\"")).reps)
    }

    @Test
    fun `numbers can be given as strings`() {
        val exercise = parsedExercise(exerciseJson("sets" to "\"5\"", "weight" to "\"60\"", "step" to "\"1.25\""))
        assertEquals(ExerciseDraft("Bench", 5, "8-10", 1.25, 60.0), exercise)
    }

    @Test
    fun `numbers in strings may be padded with spaces`() {
        val exercise = parsedExercise(exerciseJson("sets" to "\" 5 \"", "weight" to "\" 60 \"", "step" to "\" 5 \""))
        assertEquals(ExerciseDraft("Bench", 5, "8-10", 5.0, 60.0), exercise)
    }

    @Test
    fun `a decimal comma is accepted in a string`() {
        val exercise = parsedExercise(exerciseJson("weight" to "\"62,5\"", "step" to "\"1,25\""))
        assertEquals(62.5, exercise.weightKg)
        assertEquals(1.25, exercise.stepKg)
    }

    @Test
    fun `the version can be given as a string`() {
        assertEquals(1, parsed(programJson(push = "[${exerciseJson()}]", version = "\"1\"")).exerciseCount)
    }

    @Test
    fun `missing days are empty`() {
        val program = parsed(programJson(pull = "[${exerciseJson()}]"))
        assertEquals(emptyList(), program.push)
        assertEquals(1, program.pull.size)
        assertEquals(emptyList(), program.legs)
    }

    @Test
    fun `an empty day next to a filled one is fine`() {
        val program = parsed(programJson(push = "[]", pull = "[]", legs = "[${exerciseJson()}]"))
        assertEquals(1, program.exerciseCount)
        assertEquals(1, program.legs.size)
    }

    @Test
    fun `null means absent for the version, a day, the weight and the step`() {
        val text = programJson(
            version = "null",
            push = "null",
            pull = "[${exerciseJson("weight" to "null", "step" to "null")}]",
            legs = "null",
        )

        val program = parsed(text)

        assertEquals(emptyList(), program.push)
        assertEquals(emptyList(), program.legs)
        assertEquals(listOf(ExerciseDraft("Bench", 4, "8-10", Limits.DEFAULT_STEP_KG, null)), program.pull)
    }

    @Test
    fun `unknown keys are ignored`() {
        val exercise = exerciseJson("notes" to "\"keep elbows in\"", "tempo" to "[3,1,1]", "meta" to "{\"a\":{\"b\":null}}")
        val text = """{"app":"other","comment":{"x":[1,2,3]},"push":[$exercise],"cardio":[{"name":1}]}"""

        assertEquals(ImportedProgram(push = listOf(ExerciseDraft("Bench", 4, "8-10"))), parsed(text))
    }

    @Test
    fun `the order of days and of exercises in the file is kept`() {
        fun names(vararg names: String) = names.joinToString(",", "[", "]") { exerciseJson("name" to quoted(it)) }
        val text = """{"legs":${names("L1", "L2")},"push":${names("P1", "P2", "P3")},"pull":${names("U1")}}"""

        val program = parsed(text)

        assertEquals(listOf("P1", "P2", "P3"), program.push.map { it.name })
        assertEquals(listOf("U1"), program.pull.map { it.name })
        assertEquals(listOf("L1", "L2"), program.legs.map { it.name })
    }

    @Test
    fun `the same name may appear several times`() {
        val program = parsed(programJson(push = "[${exerciseJson()},${exerciseJson()}]", legs = "[${exerciseJson()}]"))
        assertEquals(3, program.exerciseCount)
    }

    @Test
    fun `text is tidied and loads are rounded`() {
        val exercise = parsedExercise(
            exerciseJson(
                "name" to "\"  Bench\\n\\tpress  \"",
                "reps" to "\" 8 -  10 \"",
                "weight" to "60.004",
                "step" to "2.5000001",
            ),
        )
        assertEquals(ExerciseDraft("Bench press", 4, "8 - 10", 2.5, 60.0), exercise)
    }

    @Test
    fun `control characters and line breaks in a name become spaces`() {
        val exercise = parsedExercise(exerciseJson("name" to "\"Bench\\u0000press\\r\\n\\u001b[31m(heavy)\\u007f\""))
        assertEquals("Bench press [31m(heavy)", exercise.name)
        assertTrue(exercise.name.none { it.isISOControl() })
    }

    @Test
    fun `Unicode line separators and exotic spaces in a name become plain spaces`() {
        val exercise = parsedExercise(exerciseJson("name" to "\"Bench\\u2028press\\u2029\u2028(heavy)\u00A0\u3000!\""))
        assertEquals("Bench press (heavy) !", exercise.name)
        assertOnlyError(ImportError(Code.NAME_INVALID, "push[0].name"), pushOf(exerciseJson("name" to "\"\\u2028\\u00a0\u2029\"")))
        assertEquals("8 - 10", parsedExercise(exerciseJson("reps" to "\"8\u2028-\u00A010\"")).reps)
    }

    @Test
    fun `non-ASCII names survive, escaped or not`() {
        assertEquals("Développé couché 💪", parsedExercise(exerciseJson("name" to quoted("Développé couché 💪"))).name)
        assertEquals("Développé", parsedExercise(exerciseJson("name" to "\"D\\u00e9velopp\\u00E9\"")).name)
        assertEquals("a\"b\\c/d", parsedExercise(exerciseJson("name" to "\"a\\\"b\\\\c\\/d\"")).name)
    }

    // ---------------------------------------------------------------------------------------------
    // Limits: accepted on the boundary, rejected just past it
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `name length - 60 is accepted, 61 is NAME_INVALID`() {
        val max = "n".repeat(Limits.MAX_NAME_LENGTH)
        assertEquals(max, parsedExercise(exerciseJson("name" to quoted(max))).name)
        assertEquals(max, parsedExercise(exerciseJson("name" to quoted("  $max  "))).name)
        assertOnlyError(ImportError(Code.NAME_INVALID, "push[0].name"), pushOf(exerciseJson("name" to quoted(max + "n"))))
    }

    @Test
    fun `sets - 1 and 20 are accepted, 0 and 21 are SETS_INVALID`() {
        assertEquals(1, parsedExercise(exerciseJson("sets" to "1")).sets)
        assertEquals(20, parsedExercise(exerciseJson("sets" to "20")).sets)
        assertOnlyError(ImportError(Code.SETS_INVALID, "push[0].sets"), pushOf(exerciseJson("sets" to "0")))
        assertOnlyError(ImportError(Code.SETS_INVALID, "push[0].sets"), pushOf(exerciseJson("sets" to "21")))
    }

    @Test
    fun `reps length - 20 is accepted, 21 is REPS_INVALID`() {
        val max = "r".repeat(Limits.MAX_REPS_LENGTH)
        assertEquals(max, parsedExercise(exerciseJson("reps" to quoted(max))).reps)
        assertOnlyError(ImportError(Code.REPS_INVALID, "push[0].reps"), pushOf(exerciseJson("reps" to quoted(max + "r"))))
        assertOnlyError(ImportError(Code.REPS_INVALID, "push[0].reps"), pushOf(exerciseJson("reps" to "1".repeat(21))))
    }

    @Test
    fun `weight - 0 and 1000 are accepted, -0_01 and 1000_01 are WEIGHT_INVALID`() {
        assertEquals(0.0, parsedExercise(exerciseJson("weight" to "0")).weightKg)
        assertEquals(1000.0, parsedExercise(exerciseJson("weight" to "1000")).weightKg)
        assertEquals(1000.0, parsedExercise(exerciseJson("weight" to "\"1000,00\"")).weightKg)
        assertOnlyError(ImportError(Code.WEIGHT_INVALID, "push[0].weight"), pushOf(exerciseJson("weight" to "-0.01")))
        assertOnlyError(ImportError(Code.WEIGHT_INVALID, "push[0].weight"), pushOf(exerciseJson("weight" to "1000.01")))
        assertOnlyError(ImportError(Code.WEIGHT_INVALID, "push[0].weight"), pushOf(exerciseJson("weight" to "\"-0,01\"")))
    }

    @Test
    fun `step - 0_25 and 50 are accepted, 0_24 and 50_01 are STEP_INVALID`() {
        assertEquals(0.25, parsedExercise(exerciseJson("step" to "0.25")).stepKg)
        assertEquals(50.0, parsedExercise(exerciseJson("step" to "50")).stepKg)
        assertOnlyError(ImportError(Code.STEP_INVALID, "push[0].step"), pushOf(exerciseJson("step" to "0.24")))
        assertOnlyError(ImportError(Code.STEP_INVALID, "push[0].step"), pushOf(exerciseJson("step" to "50.01")))
        assertOnlyError(ImportError(Code.STEP_INVALID, "push[0].step"), pushOf(exerciseJson("step" to "0")))
        assertOnlyError(ImportError(Code.STEP_INVALID, "push[0].step"), pushOf(exerciseJson("step" to "-2.5")))
    }

    @Test
    fun `exercises per day - 40 are accepted, 41 are TOO_MANY_EXERCISES`() {
        fun day(count: Int) = (1..count).joinToString(",", "[", "]") { exerciseJson("name" to quoted("Exercise $it")) }

        val full = parsed(programJson(push = day(40), pull = day(40), legs = day(40)))
        assertEquals(120, full.exerciseCount)
        assertEquals("Exercise 40", full.legs.last().name)

        assertOnlyError(ImportError(Code.TOO_MANY_EXERCISES, "push"), programJson(push = day(41)))
        assertOnlyError(ImportError(Code.TOO_MANY_EXERCISES, "pull"), programJson(push = day(40), pull = day(41)))
        assertOnlyError(ImportError(Code.TOO_MANY_EXERCISES, "legs"), programJson(push = day(1), legs = day(41)))
    }

    @Test
    fun `file length - MAX_IMPORT_BYTES is accepted, one more is TOO_LARGE`() {
        val program = pushOf(exerciseJson())
        val atLimit = program + " ".repeat(Limits.MAX_IMPORT_BYTES - program.length)
        assertEquals(Limits.MAX_IMPORT_BYTES, atLimit.length)

        assertEquals(1, parsed(atLimit).exerciseCount)
        assertOnlyError(ImportError(Code.TOO_LARGE, ""), "$atLimit ")
    }

    @Test
    fun `an oversized file is TOO_LARGE whatever it contains`() {
        assertOnlyError(ImportError(Code.TOO_LARGE), "x".repeat(Limits.MAX_IMPORT_BYTES + 1))
        assertOnlyError(ImportError(Code.TOO_LARGE), "[".repeat(Limits.MAX_IMPORT_BYTES + 1))
        assertOnlyError(ImportError(Code.TOO_LARGE), " ".repeat(5 * 1024 * 1024))
    }

    // ---------------------------------------------------------------------------------------------
    // Every error code, with its path
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `INVALID_JSON for text that is not JSON`() {
        val inputs = listOf(
            "",
            "   ",
            "\n",
            "this is not json",
            "<html>\n<body>404 Not Found</body>\n</html>",
            "name,sets,reps\nBench,4,8",
            "{'push': []}",
            "{push: []}",
            "\u0000\u0001\u0002",
            "\uFEFF",
            "{\"push\":[${exerciseJson()}]} trailing",
            "{\"push\":[${exerciseJson()}]}{\"push\":[]}",
            "{\"push\":[${exerciseJson()},]}",
            "{\"push\":[${exerciseJson()}],}",
            "{\"push\":[{\"name\":\"a\",\"sets\":4,\"reps\":\"8\",\"weight\":60,5}]}",
        )
        for (input in inputs) assertOnlyError(ImportError(Code.INVALID_JSON, ""), input)
    }

    @Test
    fun `a single bare token is refused, as invalid JSON or as not an object`() {
        // Current behaviour: the JSON reader takes one unquoted run of characters for a literal, so
        // such a file is reported as NOT_AN_OBJECT rather than INVALID_JSON. Refused either way.
        for (input in listOf("hello", "<html><body>404</body></html>", "undefined", "NaN", "0x10", "1,5")) {
            val codes = errorsOf(input).map { it.code }
            assertTrue(codes == listOf(Code.NOT_AN_OBJECT) || codes == listOf(Code.INVALID_JSON), "$input gave $codes")
            assertEquals("", errorsOf(input).single().path)
        }
    }

    @Test
    fun `INVALID_JSON for truncated JSON`() {
        val whole = programJson(push = "[${exerciseJson("weight" to "60")}]", legs = "[${exerciseJson()}]")
        assertEquals(2, parsed(whole).exerciseCount)

        // Every proper prefix is a cut-off download: never a success, never a partial program.
        for (length in 0 until whole.length) {
            assertOnlyError(ImportError(Code.INVALID_JSON, ""), whole.substring(0, length))
        }
    }

    @Test
    fun `NOT_AN_OBJECT when the root is not an object`() {
        for (input in listOf("[]", "[${exerciseJson()}]", "[[]]", "\"push\"", "42", "-1.5e3", "true", "false", "null")) {
            assertOnlyError(ImportError(Code.NOT_AN_OBJECT, ""), input)
        }
    }

    @Test
    fun `UNSUPPORTED_VERSION for any version but 1`() {
        for (version in listOf("2", "0", "-1", "99999999999999999999", "1.5", "\"2\"", "\"v1\"", "\"\"", "true", "[1]", "{\"major\":1}")) {
            assertOnlyError(
                ImportError(Code.UNSUPPORTED_VERSION, "version"),
                programJson(push = "[${exerciseJson()}]", version = version),
            )
        }
    }

    @Test
    fun `UNSUPPORTED_VERSION is reported together with the other problems`() {
        val errors = errorsOf(programJson(push = "[${exerciseJson("sets" to "0")}]", pull = "5", version = "2"))
        assertEquals(
            listOf(
                ImportError(Code.UNSUPPORTED_VERSION, "version"),
                ImportError(Code.SETS_INVALID, "push[0].sets"),
                ImportError(Code.DAY_NOT_A_LIST, "pull"),
            ),
            errors,
        )
    }

    @Test
    fun `DAY_NOT_A_LIST when a day is not an array`() {
        for (value in listOf("{}", exerciseJson(), "\"Bench\"", "3", "true", "\"\"")) {
            assertOnlyError(ImportError(Code.DAY_NOT_A_LIST, "push"), programJson(push = value))
            assertOnlyError(ImportError(Code.DAY_NOT_A_LIST, "pull"), programJson(push = "[${exerciseJson()}]", pull = value))
            assertOnlyError(ImportError(Code.DAY_NOT_A_LIST, "legs"), programJson(legs = value))
        }
    }

    @Test
    fun `EXERCISE_NOT_AN_OBJECT when an entry of a day is not an object`() {
        for (value in listOf("\"Bench\"", "4", "null", "true", "[]", "[${exerciseJson()}]", "[[[]]]")) {
            assertOnlyError(
                ImportError(Code.EXERCISE_NOT_AN_OBJECT, "legs[1]"),
                programJson(legs = "[${exerciseJson()},$value,${exerciseJson()}]"),
            )
        }
    }

    @Test
    fun `NAME_INVALID when the name is missing, empty or not a string`() {
        val values = listOf(null, "null", "\"\"", "\"   \"", "\"\\n\\t\"", "\"\\u0000\"", "12", "true", "[\"Bench\"]", "{\"fr\":\"Bench\"}")
        for (value in values) {
            assertOnlyError(ImportError(Code.NAME_INVALID, "push[0].name"), pushOf(exerciseJson("name" to value)))
        }
    }

    @Test
    fun `SETS_INVALID when sets is missing or not a whole number in range`() {
        val values = listOf(
            null, "null", "-1", "3.5", "\"four\"", "\"\"", "\"4,0\"", "true", "[4]", "{\"n\":4}",
            "2147483648", "4294967297", "99999999999999999999999999", "-99999999999999999999999999",
        )
        for (value in values) {
            assertOnlyError(
                ImportError(Code.SETS_INVALID, "push[2].sets"),
                programJson(push = "[${exerciseJson()},${exerciseJson()},${exerciseJson("sets" to value)}]"),
            )
        }
    }

    @Test
    fun `sets written with a decimal part or an exponent is SETS_INVALID`() {
        // Current behaviour, debatable for 4.0: only a plain integer literal is a whole number.
        for (value in listOf("4.0", "1e1", "\"4.0\"", "4.")) {
            assertOnlyError(ImportError(Code.SETS_INVALID, "push[0].sets"), pushOf(exerciseJson("sets" to value)))
        }
        assertEquals(4, parsedExercise(exerciseJson("sets" to "\"+4\"")).sets)
        assertEquals(4, parsedExercise(exerciseJson("sets" to "04")).sets)
    }

    @Test
    fun `values the lenient readers accept beyond the documented format`() {
        // Current behaviour, left as is and listed in the report. None of these can produce an
        // invalid exercise: whatever is read still goes through the same validation.
        // 1. The JSON reader accepts unquoted words as values, so they work where text is expected.
        assertEquals("AMRAP", parsedExercise(exerciseJson("reps" to "AMRAP")).reps)
        assertEquals("true", parsedExercise(exerciseJson("reps" to "true")).reps)
        // ... but a name must be a quoted string.
        assertOnlyError(ImportError(Code.NAME_INVALID, "push[0].name"), pushOf(exerciseJson("name" to "Bench")))
        // 2. Numbers are read with the Java syntax, which knows type suffixes and hexadecimal floats.
        assertEquals(60.0, parsedExercise(exerciseJson("weight" to "\"60d\"")).weightKg)
        assertEquals(8.0, parsedExercise(exerciseJson("weight" to "\"0x1p3\"")).weightKg)
        assertEquals(5.0, parsedExercise(exerciseJson("step" to "\"5f\"")).stepKg)
        assertEquals(60.5, parsedExercise(exerciseJson("weight" to "6.05e1")).weightKg)
        // 3. The last of two identical keys wins.
        assertEquals(5, parsedExercise(exerciseJson("sets" to "3").dropLast(1) + ",\"sets\":5}").sets)
    }

    @Test
    fun `REPS_INVALID when reps is missing, empty or not a scalar`() {
        for (value in listOf(null, "null", "\"\"", "\"  \"", "\"\\n\"", "[8,10]", "{\"min\":8,\"max\":10}")) {
            assertOnlyError(ImportError(Code.REPS_INVALID, "pull[0].reps"), programJson(pull = "[${exerciseJson("reps" to value)}]"))
        }
    }

    @Test
    fun `WEIGHT_INVALID when the weight is not a number in range`() {
        val values = listOf(
            "-1", "1001", "1e9", "\"heavy\"", "\"\"", "\"60 kg\"", "\"1.000,5\"", "\"1,000.5\"", "true", "[60]", "{\"kg\":60}",
        )
        for (value in values) {
            assertOnlyError(ImportError(Code.WEIGHT_INVALID, "push[0].weight"), pushOf(exerciseJson("weight" to value)))
        }
    }

    @Test
    fun `STEP_INVALID when the step is not a number in range`() {
        for (value in listOf("0", "0.1", "-1", "51", "\"big\"", "\"\"", "\"2.5kg\"", "true", "[2.5]", "{\"kg\":2.5}")) {
            assertOnlyError(ImportError(Code.STEP_INVALID, "push[0].step"), pushOf(exerciseJson("step" to value)))
        }
    }

    @Test
    fun `EMPTY_PROGRAM when no day has an exercise`() {
        val inputs = listOf(
            "{}",
            " { } ",
            "{\"version\":1}",
            programJson(push = "[]", pull = "[]", legs = "[]", version = "1"),
            programJson(push = "null", pull = "null", legs = "null"),
            programJson(push = "[]"),
            "{\"cardio\":[${exerciseJson()}]}",
        )
        for (input in inputs) assertOnlyError(ImportError(Code.EMPTY_PROGRAM, ""), input)
    }

    @Test
    fun `day keys are read whatever their case`() {
        val result = ProgramCodec.parse("{\"Push\":[${exerciseJson()}],\"PULL\":[${exerciseJson()}],\"legs\":[]}")

        val program = assertIs<ImportResult.Success>(result).program
        assertEquals(listOf(1, 1, 0), listOf(program.push.size, program.pull.size, program.legs.size))
    }

    @Test
    fun `EMPTY_PROGRAM is not piled on top of other errors`() {
        assertOnlyError(ImportError(Code.DAY_NOT_A_LIST, "push"), programJson(push = "{}", pull = "[]"))
        assertOnlyError(ImportError(Code.UNSUPPORTED_VERSION, "version"), "{\"version\":3}")
    }

    @Test
    fun `every error code is reachable`() {
        fun day(count: Int) = (1..count).joinToString(",", "[", "]") { exerciseJson() }
        val samples = mapOf(
            Code.TOO_LARGE to " ".repeat(Limits.MAX_IMPORT_BYTES + 1),
            Code.INVALID_JSON to "{",
            Code.NOT_AN_OBJECT to "[]",
            Code.UNSUPPORTED_VERSION to programJson(push = day(1), version = "2"),
            Code.DAY_NOT_A_LIST to programJson(push = "{}"),
            Code.TOO_MANY_EXERCISES to programJson(push = day(41)),
            Code.EXERCISE_NOT_AN_OBJECT to programJson(push = "[1]"),
            Code.NAME_INVALID to pushOf(exerciseJson("name" to "\"\"")),
            Code.SETS_INVALID to pushOf(exerciseJson("sets" to "0")),
            Code.REPS_INVALID to pushOf(exerciseJson("reps" to "\"\"")),
            Code.WEIGHT_INVALID to pushOf(exerciseJson("weight" to "-1")),
            Code.STEP_INVALID to pushOf(exerciseJson("step" to "0")),
            Code.EMPTY_PROGRAM to "{}",
        )
        assertEquals(Code.entries.toSet(), samples.keys, "one sample per code")
        for ((code, text) in samples) {
            assertEquals(listOf(code), errorsOf(text).map { it.code }, "for $code")
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Several errors, and no partial import
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `every problem of one exercise is reported with its own path`() {
        val broken = """{"name":"","sets":0,"reps":"","weight":-1,"step":0}"""

        assertEquals(
            setOf(
                ImportError(Code.NAME_INVALID, "legs[1].name"),
                ImportError(Code.SETS_INVALID, "legs[1].sets"),
                ImportError(Code.REPS_INVALID, "legs[1].reps"),
                ImportError(Code.WEIGHT_INVALID, "legs[1].weight"),
                ImportError(Code.STEP_INVALID, "legs[1].step"),
            ),
            errorsOf(programJson(legs = "[${exerciseJson()},$broken]")).toSet(),
        )
    }

    @Test
    fun `an empty object as exercise misses its three required fields`() {
        assertEquals(
            setOf(
                ImportError(Code.NAME_INVALID, "push[0].name"),
                ImportError(Code.SETS_INVALID, "push[0].sets"),
                ImportError(Code.REPS_INVALID, "push[0].reps"),
            ),
            errorsOf(programJson(push = "[{}]")).toSet(),
        )
    }

    @Test
    fun `problems are reported across days, in file-independent day order`() {
        val text = programJson(
            push = "[${exerciseJson()},${exerciseJson("sets" to "99")}]",
            pull = "\"nope\"",
            legs = "[7,${exerciseJson("step" to "\"x\"")}]",
        )

        assertEquals(
            listOf(
                ImportError(Code.SETS_INVALID, "push[1].sets"),
                ImportError(Code.DAY_NOT_A_LIST, "pull"),
                ImportError(Code.EXERCISE_NOT_AN_OBJECT, "legs[0]"),
                ImportError(Code.STEP_INVALID, "legs[1].step"),
            ),
            errorsOf(text),
        )
    }

    @Test
    fun `one bad exercise among many good ones fails the whole import`() {
        fun day(count: Int, bad: Int? = null) = (0 until count).joinToString(",", "[", "]") {
            if (it == bad) exerciseJson("sets" to "0") else exerciseJson("name" to quoted("Exercise $it"))
        }
        val text = programJson(push = day(40), pull = day(40), legs = day(40, bad = 39))

        val result = ProgramCodec.parse(text)

        assertIs<ImportResult.Failure>(result)
        assertEquals(listOf(ImportError(Code.SETS_INVALID, "legs[39].sets")), result.errors)
    }

    @Test
    fun `errors are capped at MAX_ERRORS and the first ones are kept`() {
        val brokenDay = (1..Limits.MAX_EXERCISES_PER_DAY).joinToString(",", "[", "]") { "{}" }

        val errors = errorsOf(programJson(push = brokenDay, pull = brokenDay, legs = brokenDay))

        assertEquals(ProgramCodec.MAX_ERRORS, errors.size)
        assertEquals(ImportError(Code.NAME_INVALID, "push[0].name"), errors.first())
        assertTrue(errors.all { it.path.startsWith("push[") })
    }

    @Test
    fun `exactly MAX_ERRORS problems are all reported`() {
        val bad = (1..ProgramCodec.MAX_ERRORS).joinToString(",", "[", "]") { exerciseJson("sets" to "0") }
        val errors = errorsOf(programJson(push = bad))
        assertEquals((0 until ProgramCodec.MAX_ERRORS).map { ImportError(Code.SETS_INVALID, "push[$it].sets") }, errors)
    }

    // ---------------------------------------------------------------------------------------------
    // Hostile input
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `non-finite and overflowing numbers are rejected for the weight`() {
        // Bare NaN / Infinity are not JSON; whether the parser stops there (INVALID_JSON) or the
        // value check does (WEIGHT_INVALID), the file must be refused.
        for (value in listOf("NaN", "Infinity", "-Infinity", "+Infinity", "1e999", "-1e999", "1e400", "0x1p10", "1e309")) {
            val codes = errorsOf(pushOf(exerciseJson("weight" to value))).map { it.code }
            assertTrue(codes == listOf(Code.WEIGHT_INVALID) || codes == listOf(Code.INVALID_JSON), "weight=$value gave $codes")
        }
        for (value in listOf("NaN", "Infinity", "-Infinity", "+Infinity", "1e999", "-1e999", "nan", "inf")) {
            assertOnlyError(ImportError(Code.WEIGHT_INVALID, "push[0].weight"), pushOf(exerciseJson("weight" to quoted(value))))
        }
    }

    @Test
    fun `non-finite and overflowing numbers are rejected for the step`() {
        for (value in listOf("NaN", "Infinity", "-Infinity", "1e999", "-1e999")) {
            val codes = errorsOf(pushOf(exerciseJson("step" to value))).map { it.code }
            assertTrue(codes == listOf(Code.STEP_INVALID) || codes == listOf(Code.INVALID_JSON), "step=$value gave $codes")
        }
        for (value in listOf("NaN", "Infinity", "-Infinity", "1e999")) {
            assertOnlyError(ImportError(Code.STEP_INVALID, "push[0].step"), pushOf(exerciseJson("step" to quoted(value))))
        }
    }

    @Test
    fun `non-finite numbers are rejected for sets`() {
        for (value in listOf("NaN", "Infinity", "1e999", "\"NaN\"", "\"Infinity\"")) {
            val codes = errorsOf(pushOf(exerciseJson("sets" to value))).map { it.code }
            assertTrue(codes == listOf(Code.SETS_INVALID) || codes == listOf(Code.INVALID_JSON), "sets=$value gave $codes")
        }
    }

    @Test
    fun `tiny and denormal numbers do not slip through the bounds`() {
        assertOnlyError(ImportError(Code.STEP_INVALID, "push[0].step"), pushOf(exerciseJson("step" to "1e-320")))
        assertOnlyError(ImportError(Code.WEIGHT_INVALID, "push[0].weight"), pushOf(exerciseJson("weight" to "-1e-320")))
        assertEquals(0.0, parsedExercise(exerciseJson("weight" to "1e-320")).weightKg)
        assertEquals(0.0, parsedExercise(exerciseJson("weight" to "-0.0")).weightKg)
    }

    @Test
    fun `numbers with thousands of digits are handled`() {
        val digits = "9".repeat(50_000)

        assertOnlyError(ImportError(Code.SETS_INVALID, "push[0].sets"), pushOf(exerciseJson("sets" to digits)))
        assertOnlyError(ImportError(Code.WEIGHT_INVALID, "push[0].weight"), pushOf(exerciseJson("weight" to digits)))
        assertOnlyError(ImportError(Code.WEIGHT_INVALID, "push[0].weight"), pushOf(exerciseJson("weight" to quoted(digits))))
        assertOnlyError(ImportError(Code.STEP_INVALID, "push[0].step"), pushOf(exerciseJson("step" to "-$digits")))
        assertOnlyError(ImportError(Code.REPS_INVALID, "push[0].reps"), pushOf(exerciseJson("reps" to digits)))
        // A long fraction is still an ordinary number.
        assertEquals(60.0, parsedExercise(exerciseJson("weight" to "60.${"0".repeat(50_000)}")).weightKg)
        assertEquals(0.33, parsedExercise(exerciseJson("weight" to "0.${"3".repeat(50_000)}")).weightKg)
    }

    @Test
    fun `objects and arrays where scalars are expected are reported field by field`() {
        val exercise = """{"name":{"a":1},"sets":[4],"reps":{"min":8},"weight":[60],"step":{"kg":2.5}}"""
        assertEquals(
            setOf(
                ImportError(Code.NAME_INVALID, "push[0].name"),
                ImportError(Code.SETS_INVALID, "push[0].sets"),
                ImportError(Code.REPS_INVALID, "push[0].reps"),
                ImportError(Code.WEIGHT_INVALID, "push[0].weight"),
                ImportError(Code.STEP_INVALID, "push[0].step"),
            ),
            errorsOf(pushOf(exercise)).toSet(),
        )
    }

    @Test
    fun `arrays of arrays are not exercises`() {
        assertEquals(
            listOf(
                ImportError(Code.EXERCISE_NOT_AN_OBJECT, "push[0]"),
                ImportError(Code.EXERCISE_NOT_AN_OBJECT, "push[1]"),
                ImportError(Code.EXERCISE_NOT_AN_OBJECT, "push[2]"),
            ),
            errorsOf(programJson(push = "[[],[[${exerciseJson()}]],[[[1,2],[3]]]]")),
        )
    }

    @Test
    fun `a huge name is NAME_INVALID`() {
        val huge = "A".repeat(200_000)
        assertOnlyError(ImportError(Code.NAME_INVALID, "push[0].name"), pushOf(exerciseJson("name" to quoted(huge))))
    }

    @Test
    fun `a name made of invisible control characters only is NAME_INVALID`() {
        val invisible = "\\u0000\\u0008\\u001f\\u007f\\u009f\\r\\n\\t".repeat(100)
        assertOnlyError(ImportError(Code.NAME_INVALID, "push[0].name"), pushOf(exerciseJson("name" to quoted(invisible))))
    }

    @Test
    fun `raw line breaks inside a JSON string never give a multi-line name`() {
        // Raw control characters are illegal in a JSON string; a lenient parser may let them in.
        // Either way no line break may reach the program.
        when (val result = ProgramCodec.parse(pushOf(exerciseJson("name" to "\"Bench\npress\r\n\"")))) {
            is ImportResult.Failure -> assertEquals(listOf(Code.INVALID_JSON), result.errors.map { it.code })
            is ImportResult.Success -> assertEquals("Bench press", result.program.push.single().name)
        }
    }

    @Test
    fun `duplicate keys never give a partial or mixed result`() {
        val good = "[${exerciseJson()}]"
        val bad = "[${exerciseJson("sets" to "0")}]"
        // Whatever the parser does with duplicates (reject, first wins, last wins), a success must
        // only contain valid exercises.
        for (text in listOf("{\"push\":$good,\"push\":$bad}", "{\"push\":$bad,\"push\":$good}")) {
            when (val result = ProgramCodec.parse(text)) {
                is ImportResult.Failure -> assertTrue(result.errors.isNotEmpty())
                is ImportResult.Success -> assertTrue(result.program.push.all { it.isValid })
            }
        }
    }

    @Test
    fun `100 000 nested arrays are refused without blowing the stack`() {
        val depth = 100_000
        val inputs = mapOf(
            "unclosed arrays" to "[".repeat(depth),
            "balanced arrays" to "[".repeat(depth) + "]".repeat(depth),
            "arrays in a day" to "{\"push\":" + "[".repeat(depth) + "]".repeat(depth) + "}",
            "unclosed arrays in a day" to "{\"push\":" + "[".repeat(depth),
            "arrays in a field" to "{\"push\":[{\"name\":" + "[".repeat(depth) + "]".repeat(depth) + "}]}",
            "arrays in an unknown key" to "{\"x\":" + "[".repeat(depth) + "]".repeat(depth) + ",\"push\":[${exerciseJson()}]}",
        )
        for ((label, text) in inputs) {
            assertTrue(text.length <= Limits.MAX_IMPORT_BYTES, "$label must fit in the size limit to be a real test")
            val result = try {
                ProgramCodec.parse(text)
            } catch (error: Throwable) {
                fail("$label: parse threw ${error::class.simpleName}")
            }
            assertIs<ImportResult.Failure>(result, label)
            assertTrue(result.errors.isNotEmpty(), label)
        }
    }

    @Test
    fun `deeply nested objects and mixed nesting are refused without blowing the stack`() {
        val inputs = mapOf(
            "unclosed objects" to "{\"a\":".repeat(50_000),
            "balanced objects" to "{\"a\":".repeat(40_000) + "1" + "}".repeat(40_000),
            "objects in a day" to "{\"push\":[" + "{\"a\":".repeat(40_000) + "1" + "}".repeat(40_000) + "]}",
            "unclosed mixed" to "[{\"a\":".repeat(40_000),
            "balanced mixed" to "[{\"a\":".repeat(30_000) + "1" + "}]".repeat(30_000),
            "mixed in a day" to "{\"push\":" + "[{\"a\":".repeat(30_000) + "1" + "}]".repeat(30_000) + "}",
        )
        for ((label, text) in inputs) {
            assertTrue(text.length <= Limits.MAX_IMPORT_BYTES, "$label must fit in the size limit to be a real test")
            val result = try {
                ProgramCodec.parse(text)
            } catch (error: Throwable) {
                fail("$label: parse threw ${error::class.simpleName}")
            }
            assertIs<ImportResult.Failure>(result, label)
            assertTrue(result.errors.isNotEmpty(), label)
        }
    }

    @Test
    fun `moderate nesting inside unknown keys is still ignored`() {
        val nested = "[".repeat(10) + "{\"k\":" + "[{\"a\":".repeat(5) + "null" + "}]".repeat(5) + "}" + "]".repeat(10)
        val text = "{\"extra\":$nested,\"push\":[${exerciseJson("meta" to nested)}]}"
        assertEquals(1, parsed(text).exerciseCount)
    }

    @Test
    fun `brackets inside strings are text, not nesting`() {
        val brackets = "[{".repeat(Limits.MAX_NAME_LENGTH / 2)
        assertEquals(brackets, parsedExercise(exerciseJson("name" to quoted(brackets))).name)

        // Thousands of brackets in ignored strings, around escaped quotes and backslashes.
        val noise = "[{[{".repeat(5_000)
        val text = "{\"note\":\"$noise\",\"tricky\":\"\\\"$noise\\\\\",\"$noise\":1,\"push\":[${exerciseJson("why" to quoted("\\\\\\\"$noise"))}]}"
        assertEquals(1, parsed(text).exerciseCount)
    }

    @Test
    fun `closing brackets without an opening one do not make room for deeper nesting`() {
        val depth = 100_000
        for (text in listOf("]".repeat(1_000) + "[".repeat(depth), "{\"a\":\"\\\"\"}" + "}".repeat(500) + "[".repeat(depth))) {
            val result = try {
                ProgramCodec.parse(text)
            } catch (error: Throwable) {
                fail("parse threw ${error::class.simpleName}")
            }
            assertEquals(listOf(ImportError(Code.INVALID_JSON, "")), assertIs<ImportResult.Failure>(result).errors)
        }
    }

    @Test
    fun `nesting far beyond what the format needs is INVALID_JSON, even under a key that would be ignored`() {
        val deep = "[".repeat(1_000) + "]".repeat(1_000)
        assertOnlyError(ImportError(Code.INVALID_JSON, ""), "{\"extra\":$deep,\"push\":[${exerciseJson()}]}")
        assertOnlyError(ImportError(Code.INVALID_JSON, ""), programJson(push = deep))
        assertOnlyError(ImportError(Code.INVALID_JSON, ""), pushOf(exerciseJson("name" to deep)))
        assertOnlyError(ImportError(Code.INVALID_JSON, ""), deep)
    }

    @Test
    fun `deep nesting is refused on a small thread stack as well`() {
        // An import does not necessarily run on a thread with a roomy stack.
        var outcome: Result<ImportResult>? = null
        val thread = Thread(null, {
            outcome = runCatching { ProgramCodec.parse("{\"push\":" + "[".repeat(5_000) + "]".repeat(5_000) + "}") }
        }, "small-stack", 64L * 1024)
        thread.start()
        thread.join()

        val result = outcome ?: fail("the parsing thread died")
        assertIs<ImportResult.Failure>(result.getOrElse { fail("parse threw ${it::class.simpleName}") })
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    fun `thousands of invalid entries are answered quickly with a capped error list`() {
        val entries = 20_000
        val junk = (1..entries).joinToString(",", "[", "]") { "{}" }
        val scalars = (1..entries).joinToString(",", "[", "]") { "0" }
        assertTrue(programJson(push = junk, pull = scalars, legs = junk).length <= Limits.MAX_IMPORT_BYTES)

        val errors = errorsOf(programJson(push = junk, pull = scalars, legs = junk))

        assertEquals(
            listOf(
                ImportError(Code.TOO_MANY_EXERCISES, "push"),
                ImportError(Code.TOO_MANY_EXERCISES, "pull"),
                ImportError(Code.TOO_MANY_EXERCISES, "legs"),
            ),
            errors,
        )
    }

    @Test
    @Timeout(value = 10, unit = TimeUnit.SECONDS)
    fun `a file of the maximum size full of broken exercises is answered quickly`() {
        // 40 exercises per day, each as wrong as possible and padded with a huge unknown value.
        val padding = "x".repeat(500)
        val broken = """{"name":["$padding"],"sets":"$padding","reps":{"a":"$padding"},"weight":"$padding","step":"$padding"}"""
        val brokenDay = (1..Limits.MAX_EXERCISES_PER_DAY).joinToString(",", "[", "]") { broken }
        val text = programJson(push = brokenDay, pull = brokenDay, legs = "[]")
        assertTrue(text.length <= Limits.MAX_IMPORT_BYTES, "size ${text.length}")
        assertTrue(text.length > Limits.MAX_IMPORT_BYTES / 2, "size ${text.length}")

        repeat(20) {
            assertEquals(ProgramCodec.MAX_ERRORS, errorsOf(text).size)
        }
    }

    @Test
    fun `thousands of unknown keys are ignored`() {
        val noise = (1..5_000).joinToString(",") { "\"key$it\":{\"push\":[$it]}" }
        val program = parsed("{$noise,\"push\":[${exerciseJson()}]}")
        assertEquals(1, program.exerciseCount)
    }

    @Test
    fun `parse never throws and never returns an invalid program, whatever the input`() {
        val valid = """
            {"version":1,
             "push":[{"name":"Développé couché","sets":4,"reps":"8-10","weight":60,"step":2.5},
                     {"name":"Dips","sets":3,"reps":12}],
             "pull":[{"name":"Tractions","sets":"3","reps":"AMRAP","weight":"12,5"}],
             "legs":[{"name":"Squat","sets":5,"reps":"5","weight":100,"step":"1.25","note":null}]}
        """.trimIndent()
        val fragments = listOf(
            "{", "}", "[", "]", ",", ":", "\"", "\\", "null", "true", "NaN", "Infinity", "-", "1e999", "0x", ".", "e",
            "\u0000", "\uFEFF", "\uD83D", "\uDCAA", "\n", "\t", "/*", "//", "'", "{}", "[]", "[[", "{\"", "\"push\"", "\"name\"",
            "\"sets\"", "\"reps\"", "\"weight\"", "\"step\"", "\"version\"", "99999999999999999999", "-0", "1.", ".5", "\\u", "\\u00",
        )
        val random = Random(20261211)

        repeat(4_000) { round ->
            val text = StringBuilder(valid)
            repeat(1 + random.nextInt(4)) {
                when (random.nextInt(4)) {
                    0 -> text.setLength(random.nextInt(text.length + 1))
                    1 -> text.insert(random.nextInt(text.length + 1), fragments.random(random))
                    2 -> if (text.isNotEmpty()) text.deleteCharAt(random.nextInt(text.length))
                    else -> if (text.isNotEmpty()) text.setCharAt(random.nextInt(text.length), random.nextInt(0, 0x3000).toChar())
                }
            }
            val input = text.toString()

            val result = try {
                ProgramCodec.parse(input)
            } catch (error: Throwable) {
                fail("round $round: parse threw $error for input: $input")
            }

            when (result) {
                is ImportResult.Failure -> {
                    assertTrue(result.errors.isNotEmpty(), "round $round")
                    assertTrue(result.errors.size <= ProgramCodec.MAX_ERRORS, "round $round")
                }
                is ImportResult.Success -> {
                    val program = result.program
                    assertTrue(program.exerciseCount > 0, "round $round: empty success for $input")
                    for (day in Day.entries) {
                        assertTrue(program[day].size <= Limits.MAX_EXERCISES_PER_DAY)
                        for (exercise in program[day]) {
                            assertTrue(exercise.isValid, "round $round: invalid $exercise for $input")
                            assertEquals(exercise.normalized(), exercise, "round $round: not normalized for $input")
                        }
                    }
                    // What parse accepts, the rest of the core accepts.
                    AppData().withImportedProgram(program)
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Export, and the round trip
    // ---------------------------------------------------------------------------------------------

    private val sample = AppData(
        push = listOf(
            exercise(id = "bench", name = "Développé couché", sets = 4, reps = "8-10", stepKg = 2.5, baseWeightKg = 40.0,
                logs = listOf(log(day(-9), 57.5, Feel.UP), log(day(-2), 60.0))),
            exercise(id = "dips", name = "Dips \"lestés\" \\ 💪", sets = 3, reps = "AMRAP", stepKg = 1.25),
        ),
        pull = listOf(
            exercise(id = "row", name = "Rowing", sets = 5, reps = "30 s", stepKg = 0.25, baseWeightKg = 42.5),
        ),
        legs = listOf(
            exercise(id = "squat", name = "Squat", sets = 20, reps = "5", stepKg = 50.0,
                logs = listOf(log(day(-3), 100.0), log(TODAY, 62.75, Feel.DOWN))),
            exercise(id = "calf", name = "Mollets", sets = 1, reps = "15", stepKg = 2.5, baseWeightKg = 0.0),
        ),
    )

    @Test
    fun `export then parse gives the program back, with the last used load as weight`() {
        val program = parsed(ProgramCodec.export(sample))

        assertEquals(
            ImportedProgram(
                push = listOf(
                    ExerciseDraft("Développé couché", 4, "8-10", 2.5, 60.0), // last log, not the base weight
                    ExerciseDraft("Dips \"lestés\" \\ 💪", 3, "AMRAP", 1.25, null), // never loaded: no weight
                ),
                pull = listOf(ExerciseDraft("Rowing", 5, "30 s", 0.25, 42.5)), // no log: base weight
                legs = listOf(
                    ExerciseDraft("Squat", 20, "5", 50.0, 62.75), // today's entry is the last used load
                    ExerciseDraft("Mollets", 1, "15", 2.5, 0.0),
                ),
            ),
            program,
        )
    }

    @Test
    fun `export is a JSON document in the documented shape`() {
        val root = Json.parseToJsonElement(ProgramCodec.export(sample)).jsonObject

        assertEquals(setOf("version", "push", "pull", "legs"), root.keys)
        assertEquals(ProgramCodec.FORMAT_VERSION, root.getValue("version").jsonPrimitive.content.toInt())
        val bench = root.getValue("push").jsonArray[0].jsonObject
        assertEquals(setOf("name", "sets", "reps", "weight", "step"), bench.keys)
        assertTrue(bench.getValue("name").jsonPrimitive.isString)
        assertFalse(bench.getValue("sets").jsonPrimitive.isString)
        assertTrue(bench.getValue("reps").jsonPrimitive.isString)
        assertFalse(bench.getValue("weight").jsonPrimitive.isString)
        assertFalse(bench.getValue("step").jsonPrimitive.isString)
        val dips = root.getValue("push").jsonArray[1].jsonObject
        assertFalse("weight" in dips.keys, "no weight key for an exercise that was never loaded")
    }

    @Test
    fun `export writes whole numbers without a decimal part and keeps real decimals`() {
        val text = ProgramCodec.export(sample)
        val root = Json.parseToJsonElement(text).jsonObject
        fun field(day: String, index: Int, key: String) =
            root.getValue(day).jsonArray[index].jsonObject.getValue(key).jsonPrimitive.content

        assertEquals("60", field("push", 0, "weight"))
        assertEquals("2.5", field("push", 0, "step"))
        assertEquals("1.25", field("push", 1, "step"))
        assertEquals("42.5", field("pull", 0, "weight"))
        assertEquals("0.25", field("pull", 0, "step"))
        assertEquals("62.75", field("legs", 0, "weight"))
        assertEquals("50", field("legs", 0, "step"))
        assertEquals("0", field("legs", 1, "weight"))
        assertFalse(Regex("""\d\.0\b""").containsMatchIn(text), "no trailing .0 anywhere in:\n$text")
        assertFalse(Regex("""\dE[-+]?\d""").containsMatchIn(text), "no exponent notation in:\n$text")
    }

    @Test
    fun `export of the maximum load and smallest loads stays plain`() {
        val data = AppData(
            push = listOf(
                exercise(id = "a", name = "A", baseWeightKg = 1000.0, stepKg = 0.25),
                exercise(id = "b", name = "B", baseWeightKg = 0.01, stepKg = 49.99),
                exercise(id = "c", name = "C", baseWeightKg = 999.99, stepKg = 50.0),
            ),
        )

        val text = ProgramCodec.export(data)

        assertContains(text, "1000")
        assertFalse(Regex("""\dE[-+]?\d""").containsMatchIn(text), text)
        assertEquals(listOf(1000.0, 0.01, 999.99), parsed(text).push.map { it.weightKg })
        assertEquals(listOf(0.25, 49.99, 50.0), parsed(text).push.map { it.stepKg })
    }

    @Test
    fun `export of empty data is refused by parse as EMPTY_PROGRAM`() {
        val text = ProgramCodec.export(AppData())

        assertOnlyError(ImportError(Code.EMPTY_PROGRAM, ""), text)
        // Still a well-formed document.
        assertEquals(setOf("version", "push", "pull", "legs"), Json.parseToJsonElement(text).jsonObject.keys)
    }

    @Test
    fun `export then import onto the same data keeps ids and history`() {
        val program = parsed(ProgramCodec.export(sample))

        val after = sample.withImportedProgram(program) { error("nothing new expected") }

        for (day in Day.entries) {
            assertEquals(sample.exercises(day).map { it.id }, after.exercises(day).map { it.id })
            assertEquals(sample.exercises(day).map { it.logs }, after.exercises(day).map { it.logs })
            assertEquals(
                sample.exercises(day).map { it.currentWeightKg(TODAY) },
                after.exercises(day).map { it.currentWeightKg(TODAY) },
            )
        }
        // Exporting again gives the very same file: the round trip is a fixed point.
        assertEquals(ProgramCodec.export(sample), ProgramCodec.export(after))
    }

    @Test
    fun `export then import into an empty app rebuilds the program with its loads`() {
        var next = 0
        val rebuilt = AppData().withImportedProgram(parsed(ProgramCodec.export(sample))) { "id-${next++}" }

        for (day in Day.entries) {
            val original = sample.exercises(day)
            val copy = rebuilt.exercises(day)
            assertEquals(original.map { it.name }, copy.map { it.name })
            assertEquals(original.map { it.sets }, copy.map { it.sets })
            assertEquals(original.map { it.reps }, copy.map { it.reps })
            assertEquals(original.map { it.stepKg }, copy.map { it.stepKg })
            assertEquals(original.map { it.currentWeightKg(TODAY) }, copy.map { it.currentWeightKg(TODAY) })
            assertTrue(copy.all { it.logs.isEmpty() })
        }
    }

    @Test
    fun `export of the largest possible program fits in an import`() {
        // 3 x 40 exercises with the longest names and reps, made of characters JSON must escape.
        val name = "\"\\".repeat(Limits.MAX_NAME_LENGTH / 2)
        val reps = "\"".repeat(Limits.MAX_REPS_LENGTH)
        fun day(prefix: String) = (0 until Limits.MAX_EXERCISES_PER_DAY).map {
            exercise(id = "$prefix$it", name = name, sets = 20, reps = reps, stepKg = 49.99, baseWeightKg = 999.99)
        }
        val data = AppData(push = day("p"), pull = day("u"), legs = day("l"))

        val text = ProgramCodec.export(data)

        assertTrue(text.toByteArray().size <= Limits.MAX_IMPORT_BYTES, "export is ${text.toByteArray().size} bytes")
        val program = parsed(text)
        assertEquals(120, program.exerciseCount)
        assertTrue(Day.entries.all { day -> program[day].all { it.name == name && it.reps == reps } })
    }
}
