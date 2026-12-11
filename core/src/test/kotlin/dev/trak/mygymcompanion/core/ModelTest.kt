package dev.trak.mygymcompanion.core

import dev.trak.mygymcompanion.core.ExerciseDraft.Field
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ModelTest {

    // ---------------------------------------------------------------------------------------------
    // cleanText
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `cleanText trims and collapses runs of spaces`() {
        assertEquals("Bench press", cleanText("   Bench     press  "))
    }

    @Test
    fun `cleanText replaces tabs, line breaks and other control characters by one space`() {
        assertEquals("Bench press", cleanText("Bench\tpress"))
        assertEquals("Bench press", cleanText("Bench\r\npress\n"))
        assertEquals("Bench press", cleanText("\u0000Bench\u0000\u001F\u007F\u0085press\u0007"))
    }

    @Test
    fun `cleanText replaces Unicode line and paragraph separators too`() {
        // They are not ISO control characters, yet a text view breaks the line on them.
        assertEquals("Bench press", cleanText("Bench\u2028press"))
        assertEquals("Bench press", cleanText("Bench\u2029\u2028 \u2029press\u2028"))
        assertEquals("Bench press", cleanText("Bench\u000B\u000Cpress"))
    }

    @Test
    fun `cleanText treats non-breaking and other Unicode spaces as spaces`() {
        assertEquals("Bench press", cleanText("\u00A0Bench\u00A0\u00A0press\u00A0"))
        assertEquals("Bench press", cleanText("Bench\u202F \u2009\u3000press"))
        assertEquals("", cleanText("\u00A0\u2028\u3000"))
    }

    @Test
    fun `cleanText leaves a single plain space as the only blank character`() {
        val messy = "\u00A0 a\t\u2028b\u3000\u3000c \r\n d\u0085"
        val clean = cleanText(messy)
        assertEquals("a b c d", clean)
        assertTrue(clean.none { it != ' ' && (it.isWhitespace() || it.isISOControl()) })
    }

    @Test
    fun `cleanText of blank or control-only text is empty`() {
        for (raw in listOf("", " ", "   ", "\t\n\r", "\u0000\u0001\u001B", " \u0000 ")) {
            assertEquals("", cleanText(raw), "for ${raw.map { it.code }}")
        }
    }

    @Test
    fun `cleanText keeps accents, punctuation and emoji`() {
        assertEquals("Développé couché (haltères) 💪", cleanText(" Développé  couché (haltères) 💪 "))
    }

    @Test
    fun `cleanText is idempotent`() {
        for (raw in listOf("  a \t b\n", "x", "", "Développé\u0000couché", "   a   ")) {
            val once = cleanText(raw)
            assertEquals(once, cleanText(once))
        }
    }

    // ---------------------------------------------------------------------------------------------
    // roundKg
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `roundKg removes floating point noise`() {
        assertEquals(0.3, roundKg(0.1 + 0.2))
        assertEquals(62.5, roundKg(62.499999999))
        assertEquals(62.5, roundKg(62.500000001))
        assertEquals(1.1, roundKg(1.1000000000000003))
    }

    @Test
    fun `roundKg keeps values that are already on the grid`() {
        for (value in listOf(0.0, 0.01, 0.25, 1.25, 2.5, 62.5, 99.99, 1000.0)) {
            assertEquals(value, roundKg(value))
        }
    }

    @Test
    fun `roundKg rounds to the nearest hundredth`() {
        assertEquals(60.12, roundKg(60.123))
        assertEquals(60.13, roundKg(60.127))
        assertEquals(-2.5, roundKg(-2.5))
    }

    @Test
    fun `roundKg never produces a negative zero`() {
        // data class equality tells 0.0 and -0.0 apart, so a -0.0 would break log comparisons.
        assertEquals(0.0, roundKg(-0.0))
        assertEquals(0.0, roundKg(-0.004))
    }

    // ---------------------------------------------------------------------------------------------
    // ExerciseDraft validation
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `an ordinary draft is valid`() {
        assertEquals(emptySet(), draft().invalidFields())
        assertTrue(draft().isValid)
        assertTrue(draft(weightKg = 60.0).isValid)
    }

    @Test
    fun `a name made of invisible format characters only is accepted`() {
        // Current behaviour, left as is: zero-width and bidi characters (category Cf) are neither
        // control characters nor spaces, so cleanText keeps them and such a name counts as text.
        assertTrue(draft(name = "\u200B").isValid)
        assertTrue(draft(name = "\u200B\u202E\uFEFF").isValid)
    }

    @Test
    fun `name must not be blank`() {
        for (name in listOf("", "   ", "\n\t", "\u0000", "\u00A0", "\u2028\u2029")) {
            assertEquals(setOf(Field.NAME), draft(name = name).invalidFields(), "for ${name.map { it.code }}")
        }
    }

    @Test
    fun `name length limit applies to the cleaned text`() {
        val max = "n".repeat(Limits.MAX_NAME_LENGTH)
        assertTrue(draft(name = max).isValid)
        assertTrue(draft(name = "   $max\n\n").isValid, "surrounding blanks do not count")
        assertEquals(setOf(Field.NAME), draft(name = max + "n").invalidFields())
        // 31 + 1 + 29 = 61 once the run of spaces is collapsed.
        assertEquals(setOf(Field.NAME), draft(name = "a".repeat(31) + "    " + "b".repeat(29)).invalidFields())
    }

    @Test
    fun `sets must be within 1 to 20`() {
        for (sets in listOf(1, 2, 19, 20)) assertTrue(draft(sets = sets).isValid, "sets=$sets")
        for (sets in listOf(0, -1, 21, Int.MIN_VALUE, Int.MAX_VALUE)) {
            assertEquals(setOf(Field.SETS), draft(sets = sets).invalidFields(), "sets=$sets")
        }
    }

    @Test
    fun `reps must not be blank nor longer than 20 characters`() {
        for (reps in listOf("8", "8-12", "AMRAP", "30 s", "r".repeat(Limits.MAX_REPS_LENGTH))) {
            assertTrue(draft(reps = reps).isValid, "reps=$reps")
        }
        for (reps in listOf("", "  ", "\t", "r".repeat(Limits.MAX_REPS_LENGTH + 1))) {
            assertEquals(setOf(Field.REPS), draft(reps = reps).invalidFields(), "reps=$reps")
        }
    }

    @Test
    fun `step must be a finite number within its bounds`() {
        for (step in listOf(Limits.MIN_STEP_KG, 1.25, 2.5, Limits.MAX_STEP_KG)) {
            assertTrue(draft(stepKg = step).isValid, "step=$step")
        }
        val invalid = listOf(
            0.0, -2.5, 0.24, 0.2499, 50.01, 1e9,
            Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.MIN_VALUE,
        )
        for (step in invalid) {
            assertEquals(setOf(Field.STEP), draft(stepKg = step).invalidFields(), "step=$step")
        }
    }

    @Test
    fun `weight is optional but must be finite and within 0 to 1000`() {
        for (weight in listOf(null, 0.0, 0.01, 62.5, Limits.MAX_WEIGHT_KG)) {
            assertTrue(draft(weightKg = weight).isValid, "weight=$weight")
        }
        val invalid = listOf(
            -0.01, -1.0, 1000.01, 1e9,
            Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY,
        )
        for (weight in invalid) {
            assertEquals(setOf(Field.WEIGHT), draft(weightKg = weight).invalidFields(), "weight=$weight")
        }
    }

    @Test
    fun `every invalid field is reported at once`() {
        val broken = ExerciseDraft(name = " ", sets = 0, reps = "", stepKg = 0.0, weightKg = -1.0)
        assertEquals(Field.entries.toSet(), broken.invalidFields())
        assertFalse(broken.isValid)
    }

    @Test
    fun `normalized tidies the text and rounds the loads`() {
        val raw = ExerciseDraft(
            name = "  Bench\n press\t",
            sets = 4,
            reps = " 8 -  10 ",
            stepKg = 1.2500000001,
            weightKg = 62.4999999,
        )
        assertEquals(ExerciseDraft("Bench press", 4, "8 - 10", 1.25, 62.5), raw.normalized())
    }

    @Test
    fun `normalized keeps an absent weight absent`() {
        assertEquals(null, draft(weightKg = null).normalized().weightKg)
    }

    @Test
    fun `a valid draft is still valid once normalized`() {
        val edgeCases = listOf(
            draft(stepKg = Limits.MIN_STEP_KG, weightKg = 0.0),
            draft(stepKg = Limits.MAX_STEP_KG, weightKg = Limits.MAX_WEIGHT_KG),
            draft(stepKg = 0.2549, weightKg = 999.999),
            draft(stepKg = 49.996, weightKg = 0.004),
            draft(name = " " + "n".repeat(Limits.MAX_NAME_LENGTH) + " ", reps = "\t8\t"),
        )
        for (candidate in edgeCases) {
            assertTrue(candidate.isValid, "precondition: $candidate")
            assertTrue(candidate.normalized().isValid, "normalized: ${candidate.normalized()}")
            assertEquals(candidate.normalized(), candidate.normalized().normalized())
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Small accessors and defaults
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `ImportedProgram is indexed by day and counts its exercises`() {
        val program = ImportedProgram(
            push = listOf(draft("a"), draft("b")),
            pull = listOf(draft("c")),
            legs = emptyList(),
        )
        assertEquals(listOf("a", "b"), program[Day.PUSH].map { it.name })
        assertEquals(listOf("c"), program[Day.PULL].map { it.name })
        assertEquals(emptyList(), program[Day.LEGS])
        assertEquals(3, program.exerciseCount)
        assertEquals(0, ImportedProgram().exerciseCount)
    }

    @Test
    fun `AppData exposes each day and starts empty at the current version`() {
        val data = AppData(push = exercises(1, "p"), pull = exercises(2, "q"), legs = exercises(3, "l"))
        assertEquals(data.push, data.exercises(Day.PUSH))
        assertEquals(data.pull, data.exercises(Day.PULL))
        assertEquals(data.legs, data.exercises(Day.LEGS))

        val empty = AppData()
        assertEquals(AppData.CURRENT_VERSION, empty.version)
        assertTrue(Day.entries.all { empty.exercises(it).isEmpty() })
    }

    @Test
    fun `a new exercise defaults to the standard step, no base weight and no log`() {
        val created = Exercise(id = "x", name = "Squat", sets = 5, reps = "5")
        assertEquals(Limits.DEFAULT_STEP_KG, created.stepKg)
        assertEquals(null, created.baseWeightKg)
        assertEquals(emptyList(), created.logs)
        assertTrue(ExerciseDraft("Squat", 5, "5").isValid, "default step must be a valid step")
    }
}
