package dev.trak.mygymcompanion.core

import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SessionTest {

    private val id = "bench"

    /** Data with one push exercise, the one most tests work on. */
    private fun dataWith(exercise: Exercise) = AppData(push = listOf(exercise))

    private val AppData.bench: Exercise get() = push.single { it.id == id }

    // ---------------------------------------------------------------------------------------------
    // Reading a session
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `todayLog finds today's entry and previousLog ignores it`() {
        val bench = exercise(
            logs = listOf(log(day(-7), 55.0), log(day(-2), 57.5, Feel.UP), log(TODAY, 60.0, Feel.KEEP)),
        )

        assertEquals(log(TODAY, 60.0, Feel.KEEP), bench.todayLog(TODAY))
        assertEquals(log(day(-2), 57.5, Feel.UP), bench.previousLog(TODAY))
        assertEquals(57.5, bench.previousWeightKg(TODAY))
        assertEquals(60.0, bench.currentWeightKg(TODAY))
    }

    @Test
    fun `without an entry today, todayLog is null and previousLog is the latest session`() {
        val bench = exercise(logs = listOf(log(day(-7), 55.0), log(day(-2), 57.5)))

        assertNull(bench.todayLog(TODAY))
        assertEquals(log(day(-2), 57.5), bench.previousLog(TODAY))
    }

    @Test
    fun `with only an entry today there is no previous session`() {
        val bench = exercise(logs = listOf(log(TODAY, 60.0)))

        assertEquals(log(TODAY, 60.0), bench.todayLog(TODAY))
        assertNull(bench.previousLog(TODAY))
        assertNull(bench.previousWeightKg(TODAY))
    }

    @Test
    fun `what counts as today depends on the date passed in`() {
        val bench = exercise(logs = listOf(log(day(-1), 55.0), log(TODAY, 60.0)))

        assertEquals(log(day(-1), 55.0), bench.todayLog(day(-1)))
        // Seen from tomorrow, today's entry has become the previous session.
        assertNull(bench.todayLog(day(1)))
        assertEquals(log(TODAY, 60.0), bench.previousLog(day(1)))
    }

    @Test
    fun `previousWeightKg prefers the last session over the base weight`() {
        val bench = exercise(baseWeightKg = 40.0, logs = listOf(log(day(-2), 57.5)))
        assertEquals(57.5, bench.previousWeightKg(TODAY))
    }

    @Test
    fun `previousWeightKg falls back to the base weight, then to nothing`() {
        assertEquals(40.0, exercise(baseWeightKg = 40.0).previousWeightKg(TODAY))
        assertEquals(40.0, exercise(baseWeightKg = 40.0, logs = listOf(log(TODAY, 60.0))).previousWeightKg(TODAY))
        assertNull(exercise().previousWeightKg(TODAY))
    }

    @Test
    fun `currentWeightKg falls back from today to previous to base weight to zero`() {
        val earlier = log(day(-2), 57.5)

        assertEquals(60.0, exercise(baseWeightKg = 40.0, logs = listOf(earlier, log(TODAY, 60.0))).currentWeightKg(TODAY))
        assertEquals(57.5, exercise(baseWeightKg = 40.0, logs = listOf(earlier)).currentWeightKg(TODAY))
        assertEquals(40.0, exercise(baseWeightKg = 40.0).currentWeightKg(TODAY))
        assertEquals(0.0, exercise().currentWeightKg(TODAY))
    }

    @Test
    fun `a load of zero entered today is a real value, not a missing one`() {
        val bench = exercise(baseWeightKg = 40.0, logs = listOf(log(day(-2), 57.5), log(TODAY, 0.0)))
        assertEquals(0.0, bench.currentWeightKg(TODAY))
    }

    @Test
    fun `a log dated after today counts as the previous session`() {
        // Current behaviour, not stated by the KDoc: "previous" means "latest that is not today",
        // so after a clock or time zone change a future-dated log is the reference.
        val bench = exercise(logs = listOf(log(day(-2), 57.5), log(day(1), 62.5)))
        assertEquals(log(day(1), 62.5), bench.previousLog(TODAY))
    }

    // ---------------------------------------------------------------------------------------------
    // Logging: upsert, ordering, cap
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `withTodayWeight adds today's log after the earlier ones`() {
        val before = dataWith(exercise(logs = listOf(log(day(-7), 55.0), log(day(-2), 57.5))))

        val after = before.withTodayWeight(Day.PUSH, id, TODAY, 60.0)

        assertEquals(listOf(log(day(-7), 55.0), log(day(-2), 57.5), log(TODAY, 60.0)), after.bench.logs)
    }

    @Test
    fun `logging twice on the same date keeps exactly one log for that date`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5))))

        val after = before
            .withTodayWeight(Day.PUSH, id, TODAY, 60.0)
            .withTodayWeight(Day.PUSH, id, TODAY, 62.5)
            .withTodayFeel(Day.PUSH, id, TODAY, Feel.UP)
            .withTodayWeightStep(Day.PUSH, id, TODAY, 1)

        assertEquals(listOf(log(day(-2), 57.5), log(TODAY, 65.0, Feel.UP)), after.bench.logs)
    }

    @Test
    fun `withTodayWeight keeps today's feel`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5), log(TODAY, 57.5, Feel.DOWN))))

        val after = before.withTodayWeight(Day.PUSH, id, TODAY, 55.0)

        assertEquals(log(TODAY, 55.0, Feel.DOWN), after.bench.todayLog(TODAY))
    }

    @Test
    fun `withTodayWeightStep keeps today's feel`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5), log(TODAY, 57.5, Feel.UP))))

        val after = before.withTodayWeightStep(Day.PUSH, id, TODAY, -2)

        assertEquals(log(TODAY, 52.5, Feel.UP), after.bench.todayLog(TODAY))
    }

    @Test
    fun `withTodayFeel keeps today's load`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5), log(TODAY, 60.0))))

        val after = before.withTodayFeel(Day.PUSH, id, TODAY, Feel.KEEP)

        assertEquals(log(TODAY, 60.0, Feel.KEEP), after.bench.todayLog(TODAY))
    }

    @Test
    fun `withTodayFeel replaces an earlier feel`() {
        val before = dataWith(exercise(logs = listOf(log(TODAY, 60.0, Feel.UP))))

        val after = before.withTodayFeel(Day.PUSH, id, TODAY, Feel.DOWN)

        assertEquals(listOf(log(TODAY, 60.0, Feel.DOWN)), after.bench.logs)
    }

    @Test
    fun `withTodayFeel without an entry today records the previous load`() {
        val before = dataWith(exercise(baseWeightKg = 40.0, logs = listOf(log(day(-2), 57.5))))

        val after = before.withTodayFeel(Day.PUSH, id, TODAY, Feel.UP)

        assertEquals(listOf(log(day(-2), 57.5), log(TODAY, 57.5, Feel.UP)), after.bench.logs)
    }

    @Test
    fun `withTodayFeel on a new exercise records its base weight`() {
        val after = dataWith(exercise(baseWeightKg = 40.0)).withTodayFeel(Day.PUSH, id, TODAY, Feel.KEEP)
        assertEquals(listOf(log(TODAY, 40.0, Feel.KEEP)), after.bench.logs)
    }

    @Test
    fun `withTodayWeightStep moves by the exercise's own step from the load on screen`() {
        val fromPrevious = dataWith(exercise(stepKg = 1.25, logs = listOf(log(day(-2), 20.0))))
        assertEquals(log(TODAY, 23.75), fromPrevious.withTodayWeightStep(Day.PUSH, id, TODAY, 3).bench.todayLog(TODAY))
        assertEquals(log(TODAY, 18.75), fromPrevious.withTodayWeightStep(Day.PUSH, id, TODAY, -1).bench.todayLog(TODAY))

        val fromToday = dataWith(exercise(stepKg = 5.0, logs = listOf(log(day(-2), 20.0), log(TODAY, 30.0))))
        assertEquals(log(TODAY, 35.0), fromToday.withTodayWeightStep(Day.PUSH, id, TODAY, 1).bench.todayLog(TODAY))

        val fromBase = dataWith(exercise(stepKg = 2.5, baseWeightKg = 40.0))
        assertEquals(log(TODAY, 42.5), fromBase.withTodayWeightStep(Day.PUSH, id, TODAY, 1).bench.todayLog(TODAY))
    }

    @Test
    fun `logs stay sorted when today falls between existing dates`() {
        val before = dataWith(exercise(logs = listOf(log(day(-3), 50.0), log(day(2), 55.0), log(day(5), 57.5))))

        val after = before.withTodayWeight(Day.PUSH, id, TODAY, 60.0)

        assertEquals(
            listOf(log(day(-3), 50.0), log(TODAY, 60.0), log(day(2), 55.0), log(day(5), 57.5)),
            after.bench.logs,
        )
    }

    @Test
    fun `logs stay sorted across a year boundary`() {
        val newYear = java.time.LocalDate.of(2027, 1, 1)
        val before = dataWith(exercise(logs = listOf(log(java.time.LocalDate.of(2026, 12, 31), 50.0))))

        val after = before.withTodayWeight(Day.PUSH, id, newYear, 52.5)

        assertEquals(listOf("2026-12-31", "2027-01-01"), after.bench.logs.map { it.date })
    }

    @Test
    fun `history is capped at MAX_LOGS and the oldest log is dropped`() {
        val full = history(Limits.MAX_LOGS)
        val before = dataWith(exercise(logs = full))

        val after = before.withTodayWeight(Day.PUSH, id, TODAY, 500.0)

        assertEquals(Limits.MAX_LOGS, after.bench.logs.size)
        assertEquals(full.drop(1) + log(TODAY, 500.0), after.bench.logs)
    }

    @Test
    fun `changing today's entry of a full history drops nothing more`() {
        val logs = history(Limits.MAX_LOGS - 1) + log(TODAY, 500.0)
        val before = dataWith(exercise(logs = logs))

        val after = before
            .withTodayWeight(Day.PUSH, id, TODAY, 502.5)
            .withTodayFeel(Day.PUSH, id, TODAY, Feel.UP)
            .withTodayWeightStep(Day.PUSH, id, TODAY, 1)

        assertEquals(logs.dropLast(1) + log(TODAY, 505.0, Feel.UP), after.bench.logs)
    }

    @Test
    fun `one history below the cap is left whole`() {
        val logs = history(Limits.MAX_LOGS - 1)
        val after = dataWith(exercise(logs = logs)).withTodayWeight(Day.PUSH, id, TODAY, 500.0)
        assertEquals(logs + log(TODAY, 500.0), after.bench.logs)
    }

    @Test
    fun `undoing a tap on a full history has already cost the oldest log`() {
        // Current behaviour, at odds with "undoing a mis-tap leaves no trace": the +1 pushes the
        // 61st log out, and the -1 that removes today's entry cannot bring it back. Left as is,
        // because it cannot be avoided without storing more than MAX_LOGS; see the report.
        val full = history(Limits.MAX_LOGS)
        val before = dataWith(exercise(logs = full))

        val after = before
            .withTodayWeightStep(Day.PUSH, id, TODAY, 1)
            .withTodayWeightStep(Day.PUSH, id, TODAY, -1)

        assertEquals(full.drop(1), after.bench.logs)
    }

    // ---------------------------------------------------------------------------------------------
    // Logging: clamping, rounding, bad input
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `a load above the maximum is clamped to it`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5))))

        assertEquals(1000.0, before.withTodayWeight(Day.PUSH, id, TODAY, 1000.01).bench.currentWeightKg(TODAY))
        assertEquals(1000.0, before.withTodayWeight(Day.PUSH, id, TODAY, 1e300).bench.currentWeightKg(TODAY))
        assertEquals(1000.0, before.withTodayWeight(Day.PUSH, id, TODAY, Double.MAX_VALUE).bench.currentWeightKg(TODAY))
    }

    @Test
    fun `a negative load is clamped to zero`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5))))

        assertEquals(log(TODAY, 0.0), before.withTodayWeight(Day.PUSH, id, TODAY, -0.01).bench.todayLog(TODAY))
        assertEquals(log(TODAY, 0.0), before.withTodayWeight(Day.PUSH, id, TODAY, -1e300).bench.todayLog(TODAY))
        // -0.0 must not leak into the data: data class equality tells it apart from 0.0.
        assertEquals(log(TODAY, 0.0), before.withTodayWeight(Day.PUSH, id, TODAY, -0.0).bench.todayLog(TODAY))
    }

    @Test
    fun `stepping below zero stops at zero`() {
        val before = dataWith(exercise(stepKg = 2.5, logs = listOf(log(day(-2), 4.0))))

        assertEquals(log(TODAY, 1.5), before.withTodayWeightStep(Day.PUSH, id, TODAY, -1).bench.todayLog(TODAY))
        assertEquals(log(TODAY, 0.0), before.withTodayWeightStep(Day.PUSH, id, TODAY, -2).bench.todayLog(TODAY))
        assertEquals(log(TODAY, 0.0), before.withTodayWeightStep(Day.PUSH, id, TODAY, -1000).bench.todayLog(TODAY))
        assertEquals(log(TODAY, 0.0), before.withTodayWeightStep(Day.PUSH, id, TODAY, Int.MIN_VALUE).bench.todayLog(TODAY))
    }

    @Test
    fun `stepping above the maximum stops at the maximum`() {
        val before = dataWith(exercise(stepKg = 50.0, logs = listOf(log(day(-2), 980.0))))

        assertEquals(log(TODAY, 1000.0), before.withTodayWeightStep(Day.PUSH, id, TODAY, 1).bench.todayLog(TODAY))
        assertEquals(log(TODAY, 1000.0), before.withTodayWeightStep(Day.PUSH, id, TODAY, Int.MAX_VALUE).bench.todayLog(TODAY))
    }

    @Test
    fun `stepping up from the maximum changes nothing`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), Limits.MAX_WEIGHT_KG))))
        assertSame(before, before.withTodayWeightStep(Day.PUSH, id, TODAY, 1))
    }

    @Test
    fun `logging tidies a history that was stored unsorted or over the cap`() {
        // Such data cannot come from these functions, only from a file written by something else.
        val stored = (history(Limits.MAX_LOGS + 15) + log(TODAY, 3.0)).reversed()
        val before = dataWith(exercise(logs = stored))

        val after = before.withTodayWeight(Day.PUSH, id, TODAY, 500.0)

        assertEquals(Limits.MAX_LOGS, after.bench.logs.size)
        assertEquals(after.bench.logs.sortedBy { it.date }, after.bench.logs)
        assertEquals(log(TODAY, 500.0), after.bench.logs.last())
        assertEquals(1, after.bench.logs.count { it.date == TODAY.toString() })
    }

    @Test
    fun `a load is stored rounded to the hundredth`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5))))

        assertEquals(log(TODAY, 60.12), before.withTodayWeight(Day.PUSH, id, TODAY, 60.123456).bench.todayLog(TODAY))
        assertEquals(log(TODAY, 0.3), before.withTodayWeight(Day.PUSH, id, TODAY, 0.1 + 0.2).bench.todayLog(TODAY))
    }

    @Test
    fun `a non-finite load is ignored`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5), log(TODAY, 60.0, Feel.UP))))

        for (bad in listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            assertSame(before, before.withTodayWeight(Day.PUSH, id, TODAY, bad), "weight=$bad")
        }
    }

    @Test
    fun `a non-finite load is ignored on a new exercise too`() {
        val before = dataWith(exercise())
        assertSame(before, before.withTodayWeight(Day.PUSH, id, TODAY, Double.NaN))
        assertSame(before, before.withTodayWeight(Day.PUSH, id, TODAY, Double.POSITIVE_INFINITY))
    }

    @Test
    fun `many steps up then down come back exactly, without floating point drift`() {
        for (step in listOf("0.25", "1.25", "2.5", "0.35", "1.1", "0.3", "3.33")) {
            val stepKg = step.toDouble()
            val start = dataWith(exercise(stepKg = stepKg, logs = listOf(log(day(-2), 10.0))))
            val count = 250

            var data = start
            for (k in 1..count) {
                data = data.withTodayWeightStep(Day.PUSH, id, TODAY, 1)
                val exact = (BigDecimal("10") + BigDecimal(step) * BigDecimal(k)).toDouble()
                assertEquals(exact, data.bench.currentWeightKg(TODAY), "step $step, after $k steps up")
            }
            for (k in 1..count) data = data.withTodayWeightStep(Day.PUSH, id, TODAY, -1)

            // Back on the previous load exactly: the entry says nothing and is gone.
            assertEquals(start, data, "step $step")
        }
    }

    @Test
    fun `alternating steps never leave the hundredth grid`() {
        var data = dataWith(exercise(stepKg = 0.35))
        // +3 -2 repeated: one net step per round.
        for (round in 1..300) {
            data = data.withTodayWeightStep(Day.PUSH, id, TODAY, 3).withTodayWeightStep(Day.PUSH, id, TODAY, -2)
            val exact = (BigDecimal("0.35") * BigDecimal(round)).toDouble()
            assertEquals(exact, data.bench.currentWeightKg(TODAY), "round $round")
        }
        assertEquals(1, data.bench.logs.size)
    }

    @Test
    fun `a step of zero increments changes nothing`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5))))
        assertSame(before, before.withTodayWeightStep(Day.PUSH, id, TODAY, 0))

        val withToday = dataWith(exercise(logs = listOf(log(day(-2), 57.5), log(TODAY, 60.0))))
        assertSame(withToday, withToday.withTodayWeightStep(Day.PUSH, id, TODAY, 0))
    }

    // ---------------------------------------------------------------------------------------------
    // Logging: unknown target, isolation
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `an unknown exercise id leaves the data untouched`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5))))

        assertSame(before, before.withTodayWeight(Day.PUSH, "nope", TODAY, 60.0))
        assertSame(before, before.withTodayWeightStep(Day.PUSH, "nope", TODAY, 1))
        assertSame(before, before.withTodayFeel(Day.PUSH, "nope", TODAY, Feel.UP))
        assertSame(before, before.withTodayWeight(Day.PUSH, "", TODAY, 60.0))
    }

    @Test
    fun `an exercise looked up on the wrong day leaves the data untouched`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5))))

        for (wrongDay in listOf(Day.PULL, Day.LEGS)) {
            assertSame(before, before.withTodayWeight(wrongDay, id, TODAY, 60.0))
            assertSame(before, before.withTodayWeightStep(wrongDay, id, TODAY, 1))
            assertSame(before, before.withTodayFeel(wrongDay, id, TODAY, Feel.UP))
        }
    }

    @Test
    fun `logging one exercise touches neither its neighbours nor the other days`() {
        val before = AppData(
            version = 1,
            push = listOf(exercise(id = "a", name = "A"), exercise(id = id), exercise(id = "c", name = "C")),
            pull = listOf(exercise(id = "row", name = "Row", logs = listOf(log(day(-1), 70.0)))),
            legs = listOf(exercise(id = "squat", name = "Squat", baseWeightKg = 100.0)),
        )

        val after = before
            .withTodayWeight(Day.PUSH, id, TODAY, 60.0)
            .withTodayFeel(Day.PUSH, id, TODAY, Feel.UP)

        assertEquals(listOf("a", id, "c"), after.push.map { it.id })
        assertSame(before.push[0], after.push[0])
        assertSame(before.push[2], after.push[2])
        assertSame(before.pull, after.pull)
        assertSame(before.legs, after.legs)
        assertEquals(before.version, after.version)
        assertEquals(before.bench.copy(logs = listOf(log(TODAY, 60.0, Feel.UP))), after.bench)
    }

    @Test
    fun `the same id on two days is addressed through its day`() {
        val before = AppData(push = listOf(exercise(id = "dup")), pull = listOf(exercise(id = "dup")))

        val after = before.withTodayWeight(Day.PULL, "dup", TODAY, 60.0)

        assertEquals(emptyList(), after.push.single().logs)
        assertEquals(listOf(log(TODAY, 60.0)), after.pull.single().logs)
    }

    @Test
    fun `logging does not change the original data`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5))))
        val snapshot = before.copy()

        before.withTodayWeight(Day.PUSH, id, TODAY, 60.0)
        before.withTodayFeel(Day.PUSH, id, TODAY, Feel.UP)

        assertEquals(snapshot, before)
    }

    // ---------------------------------------------------------------------------------------------
    // The "says nothing" rule
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `one step up then one step down leaves no entry for today`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5))))

        val up = before.withTodayWeightStep(Day.PUSH, id, TODAY, 1)
        assertEquals(log(TODAY, 60.0), up.bench.todayLog(TODAY))

        assertEquals(before, up.withTodayWeightStep(Day.PUSH, id, TODAY, -1))
    }

    @Test
    fun `setting a feel then clearing it leaves no entry for today`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5))))

        val withFeel = before.withTodayFeel(Day.PUSH, id, TODAY, Feel.KEEP)
        assertEquals(log(TODAY, 57.5, Feel.KEEP), withFeel.bench.todayLog(TODAY))

        assertEquals(before, withFeel.withTodayFeel(Day.PUSH, id, TODAY, null))
    }

    @Test
    fun `an entry with a feel is kept even at the previous load`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5))))

        val after = before
            .withTodayWeightStep(Day.PUSH, id, TODAY, 1)
            .withTodayFeel(Day.PUSH, id, TODAY, Feel.DOWN)
            .withTodayWeightStep(Day.PUSH, id, TODAY, -1)

        assertEquals(log(TODAY, 57.5, Feel.DOWN), after.bench.todayLog(TODAY))
    }

    @Test
    fun `an entry with a different load is kept once its feel is cleared`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5))))

        val after = before
            .withTodayFeel(Day.PUSH, id, TODAY, Feel.UP)
            .withTodayWeight(Day.PUSH, id, TODAY, 60.0)
            .withTodayFeel(Day.PUSH, id, TODAY, null)

        assertEquals(log(TODAY, 60.0), after.bench.todayLog(TODAY))
    }

    @Test
    fun `setting the previous load again removes a feel-less entry`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5))))

        val after = before
            .withTodayWeight(Day.PUSH, id, TODAY, 80.0)
            .withTodayWeight(Day.PUSH, id, TODAY, 57.5)

        assertEquals(before, after)
    }

    @Test
    fun `a load that rounds to the previous one says nothing`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5))))
        assertSame(before, before.withTodayWeight(Day.PUSH, id, TODAY, 57.5000001))
    }

    @Test
    fun `entering the previous load or clearing an absent feel creates no entry`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5))))

        assertSame(before, before.withTodayWeight(Day.PUSH, id, TODAY, 57.5))
        assertSame(before, before.withTodayFeel(Day.PUSH, id, TODAY, null))
    }

    @Test
    fun `the reference is the previous session, not the base weight`() {
        val before = dataWith(exercise(baseWeightKg = 40.0, logs = listOf(log(day(-2), 57.5))))

        assertEquals(log(TODAY, 40.0), before.withTodayWeight(Day.PUSH, id, TODAY, 40.0).bench.todayLog(TODAY))
        assertSame(before, before.withTodayWeight(Day.PUSH, id, TODAY, 57.5))
    }

    @Test
    fun `the reference is the latest earlier session, not an older one`() {
        val before = dataWith(exercise(logs = listOf(log(day(-9), 50.0), log(day(-2), 57.5))))

        assertEquals(log(TODAY, 50.0), before.withTodayWeight(Day.PUSH, id, TODAY, 50.0).bench.todayLog(TODAY))
    }

    @Test
    fun `dropping today's load to zero is a real entry when the previous load was not zero`() {
        val before = dataWith(exercise(logs = listOf(log(day(-2), 57.5))))
        assertEquals(log(TODAY, 0.0), before.withTodayWeight(Day.PUSH, id, TODAY, 0.0).bench.todayLog(TODAY))
    }

    @Test
    fun `first session without a base weight - a step up then down leaves no log`() {
        val before = dataWith(exercise(stepKg = 2.5))

        val up = before.withTodayWeightStep(Day.PUSH, id, TODAY, 1)
        assertEquals(listOf(log(TODAY, 2.5)), up.bench.logs)

        val down = up.withTodayWeightStep(Day.PUSH, id, TODAY, -1)
        assertEquals(before, down)
        assertEquals(0.0, down.bench.currentWeightKg(TODAY))
    }

    @Test
    fun `first session without a base weight - zero without a feel is not a session`() {
        val before = dataWith(exercise())

        assertSame(before, before.withTodayWeight(Day.PUSH, id, TODAY, 0.0))
        assertSame(before, before.withTodayWeightStep(Day.PUSH, id, TODAY, -1))
        assertSame(before, before.withTodayFeel(Day.PUSH, id, TODAY, null))
    }

    @Test
    fun `first session without a base weight - a feel alone is a session, until it is cleared`() {
        val before = dataWith(exercise())

        val withFeel = before.withTodayFeel(Day.PUSH, id, TODAY, Feel.UP)
        assertEquals(listOf(log(TODAY, 0.0, Feel.UP)), withFeel.bench.logs)

        assertEquals(before, withFeel.withTodayFeel(Day.PUSH, id, TODAY, null))
    }

    @Test
    fun `first session with a base weight - the base weight is the reference`() {
        val before = dataWith(exercise(baseWeightKg = 40.0))

        assertSame(before, before.withTodayWeight(Day.PUSH, id, TODAY, 40.0))
        assertEquals(listOf(log(TODAY, 42.5)), before.withTodayWeightStep(Day.PUSH, id, TODAY, 1).bench.logs)
        assertEquals(
            before,
            before.withTodayWeightStep(Day.PUSH, id, TODAY, 1).withTodayWeightStep(Day.PUSH, id, TODAY, -1),
        )
        // 0 differs from the base weight, so it is worth keeping.
        assertEquals(listOf(log(TODAY, 0.0)), before.withTodayWeight(Day.PUSH, id, TODAY, 0.0).bench.logs)
    }

    @Test
    fun `removing today's entry keeps every other log`() {
        val earlier = listOf(log(day(-9), 50.0, Feel.UP), log(day(-2), 57.5, Feel.KEEP))
        val before = dataWith(exercise(logs = earlier + log(TODAY, 60.0)))

        val after = before.withTodayWeight(Day.PUSH, id, TODAY, 57.5)

        assertEquals(earlier, after.bench.logs)
    }

    @Test
    fun `an earlier session at an unchanged load is never removed`() {
        // Only today's entry is subject to the rule.
        val logs = listOf(log(day(-9), 57.5), log(day(-2), 57.5))
        val before = dataWith(exercise(logs = logs))

        val after = before.withTodayFeel(Day.PUSH, id, TODAY, Feel.UP).withTodayFeel(Day.PUSH, id, TODAY, null)

        assertEquals(logs, after.bench.logs)
    }

    // ---------------------------------------------------------------------------------------------
    // Editing a program: add
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `addExercise appends a tidy exercise with the given id, base weight and no log`() {
        val before = AppData(pull = listOf(exercise(id = "row", name = "Row")))

        val after = before.addExercise(
            Day.PULL,
            ExerciseDraft(name = "  Lat\tpulldown ", sets = 3, reps = " 10-12\n", stepKg = 5.0000001, weightKg = 45.004),
            id = "lat",
        )

        assertEquals(
            listOf(before.pull.single(), Exercise("lat", "Lat pulldown", 3, "10-12", 5.0, 45.0, emptyList())),
            after.pull,
        )
        assertEquals(emptyList(), after.push)
        assertEquals(emptyList(), after.legs)
    }

    @Test
    fun `addExercise without a weight leaves the base weight empty`() {
        val after = AppData().addExercise(Day.LEGS, draft(name = "Squat"), id = "squat")
        assertNull(after.legs.single().baseWeightKg)
        assertEquals(0.0, after.legs.single().currentWeightKg(TODAY))
    }

    @Test
    fun `addExercise generates distinct non-blank ids by default`() {
        val after = AppData()
            .addExercise(Day.PUSH, draft(name = "A"))
            .addExercise(Day.PUSH, draft(name = "A"))
            .addExercise(Day.PULL, draft(name = "A"))

        val ids = after.push.map { it.id } + after.pull.map { it.id }
        assertEquals(3, ids.toSet().size)
        assertTrue(ids.none { it.isBlank() })
    }

    @Test
    fun `addExercise rejects an invalid draft`() {
        val invalid = listOf(
            draft(name = " "),
            draft(name = "n".repeat(Limits.MAX_NAME_LENGTH + 1)),
            draft(sets = 0),
            draft(sets = Limits.MAX_SETS + 1),
            draft(reps = ""),
            draft(stepKg = 0.0),
            draft(stepKg = Double.NaN),
            draft(weightKg = -1.0),
            draft(weightKg = Double.POSITIVE_INFINITY),
        )
        for (bad in invalid) {
            assertFailsWith<IllegalArgumentException>("for $bad") { AppData().addExercise(Day.PUSH, bad) }
        }
    }

    @Test
    fun `addExercise fills a day up to the limit, then does nothing`() {
        val almostFull = AppData(push = exercises(Limits.MAX_EXERCISES_PER_DAY - 1))
        assertTrue(almostFull.canAddExercise(Day.PUSH))

        val full = almostFull.addExercise(Day.PUSH, draft(name = "Last one"), id = "last")
        assertEquals(Limits.MAX_EXERCISES_PER_DAY, full.push.size)
        assertEquals("last", full.push.last().id)
        assertFalse(full.canAddExercise(Day.PUSH))

        assertSame(full, full.addExercise(Day.PUSH, draft(name = "One too many"), id = "extra"))
    }

    @Test
    fun `a full day does not prevent adding to another day`() {
        val full = AppData(push = exercises(Limits.MAX_EXERCISES_PER_DAY))
        assertTrue(full.canAddExercise(Day.PULL))

        val after = full.addExercise(Day.PULL, draft(name = "Row"), id = "row")

        assertEquals(listOf("row"), after.pull.map { it.id })
        assertEquals(full.push, after.push)
    }

    // ---------------------------------------------------------------------------------------------
    // Editing a program: update
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `updateExercise changes the definition and keeps id, logs and position`() {
        val logs = listOf(log(day(-2), 57.5, Feel.UP), log(TODAY, 60.0))
        val before = AppData(
            push = listOf(exercise(id = "a", name = "A"), exercise(id = id, baseWeightKg = 40.0, logs = logs), exercise(id = "c", name = "C")),
        )

        val after = before.updateExercise(
            Day.PUSH,
            id,
            ExerciseDraft(name = " Incline\nbench ", sets = 5, reps = " 5 ", stepKg = 1.25, weightKg = null),
        )

        assertEquals(Exercise(id, "Incline bench", 5, "5", 1.25, 40.0, logs), after.push[1])
        assertEquals(listOf(before.push[0], before.push[2]), listOf(after.push[0], after.push[2]))
    }

    @Test
    fun `updateExercise without a weight keeps the base weight`() {
        val before = dataWith(exercise(baseWeightKg = 40.0))
        val after = before.updateExercise(Day.PUSH, id, draft(name = "Renamed", weightKg = null))
        assertEquals(40.0, after.bench.baseWeightKg)
    }

    @Test
    fun `updateExercise with a weight replaces the base weight`() {
        val before = dataWith(exercise(baseWeightKg = 40.0))

        val after = before.updateExercise(Day.PUSH, id, draft(weightKg = 45.004))

        assertEquals(45.0, after.bench.baseWeightKg)
        assertEquals(45.0, after.bench.currentWeightKg(TODAY))
    }

    @Test
    fun `updateExercise can set the base weight to zero`() {
        val after = dataWith(exercise(baseWeightKg = 40.0)).updateExercise(Day.PUSH, id, draft(weightKg = 0.0))
        assertEquals(0.0, after.bench.baseWeightKg)
    }

    @Test
    fun `updateExercise with a weight does not rewrite history - the last session still wins`() {
        // Current behaviour: the base weight only matters while there is no log.
        val logs = listOf(log(day(-2), 57.5))
        val before = dataWith(exercise(baseWeightKg = 40.0, logs = logs))

        val after = before.updateExercise(Day.PUSH, id, draft(weightKg = 80.0))

        assertEquals(80.0, after.bench.baseWeightKg)
        assertEquals(logs, after.bench.logs)
        assertEquals(57.5, after.bench.currentWeightKg(TODAY))
    }

    @Test
    fun `updateExercise with a new step applies it to the next tap`() {
        val before = dataWith(exercise(stepKg = 2.5, logs = listOf(log(day(-2), 57.5))))

        val after = before
            .updateExercise(Day.PUSH, id, draft(stepKg = 1.25))
            .withTodayWeightStep(Day.PUSH, id, TODAY, 1)

        assertEquals(58.75, after.bench.currentWeightKg(TODAY))
    }

    @Test
    fun `updateExercise rejects an invalid draft`() {
        val before = dataWith(exercise())
        for (bad in listOf(draft(name = ""), draft(sets = 21), draft(reps = " "), draft(stepKg = 51.0), draft(weightKg = 1001.0))) {
            assertFailsWith<IllegalArgumentException>("for $bad") { before.updateExercise(Day.PUSH, id, bad) }
        }
    }

    @Test
    fun `updateExercise on an unknown id or the wrong day changes nothing`() {
        val before = dataWith(exercise())

        assertSame(before, before.updateExercise(Day.PUSH, "nope", draft(name = "Other")))
        assertSame(before, before.updateExercise(Day.LEGS, id, draft(name = "Other")))
    }

    @Test
    fun `updateExercise with an identical definition changes nothing`() {
        val before = dataWith(exercise(baseWeightKg = 40.0))
        assertSame(before, before.updateExercise(Day.PUSH, id, draft(weightKg = null)))
        assertSame(before, before.updateExercise(Day.PUSH, id, draft(name = " Bench  press ", weightKg = 40.0)))
    }

    // ---------------------------------------------------------------------------------------------
    // Editing a program: remove
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `removeExercise removes that exercise only`() {
        val before = AppData(
            push = listOf(exercise(id = "a", name = "A"), exercise(id = id), exercise(id = "c", name = "C")),
            pull = listOf(exercise(id = "row", name = "Row")),
        )

        val after = before.removeExercise(Day.PUSH, id)

        assertEquals(listOf("a", "c"), after.push.map { it.id })
        assertEquals(before.pull, after.pull)
        assertEquals(before.legs, after.legs)
    }

    @Test
    fun `removeExercise on an unknown id or the wrong day changes nothing`() {
        val before = AppData(push = listOf(exercise()), pull = listOf(exercise(id = "row", name = "Row")))

        assertEquals(before, before.removeExercise(Day.PUSH, "nope"))
        assertEquals(before, before.removeExercise(Day.PULL, id))
        assertEquals(before, before.removeExercise(Day.LEGS, id))
    }

    @Test
    fun `removing the last exercise leaves an empty day and room to add again`() {
        val after = dataWith(exercise()).removeExercise(Day.PUSH, id)
        assertEquals(emptyList(), after.push)
        assertTrue(after.canAddExercise(Day.PUSH))
    }

    // ---------------------------------------------------------------------------------------------
    // Editing a program: move
    // ---------------------------------------------------------------------------------------------

    private val abcd = AppData(
        push = listOf("a", "b", "c", "d").map { exercise(id = it, name = it.uppercase()) },
        pull = listOf("x", "y").map { exercise(id = it, name = it.uppercase()) },
    )

    private fun AppData.pushOrder() = push.joinToString("") { it.id }

    @Test
    fun `moveExercise moves down and up by the given offset`() {
        assertEquals("acbd", abcd.moveExercise(Day.PUSH, "b", 1).pushOrder())
        assertEquals("acdb", abcd.moveExercise(Day.PUSH, "b", 2).pushOrder())
        assertEquals("bacd", abcd.moveExercise(Day.PUSH, "b", -1).pushOrder())
        assertEquals("dabc", abcd.moveExercise(Day.PUSH, "d", -3).pushOrder())
        assertEquals("bcda", abcd.moveExercise(Day.PUSH, "a", 3).pushOrder())
    }

    @Test
    fun `moveExercise clamps a move past the top`() {
        assertEquals("cabd", abcd.moveExercise(Day.PUSH, "c", -100).pushOrder())
        assertEquals("cabd", abcd.moveExercise(Day.PUSH, "c", Int.MIN_VALUE).pushOrder())
        assertEquals("dabc", abcd.moveExercise(Day.PUSH, "d", Int.MIN_VALUE).pushOrder())
    }

    @Test
    fun `moveExercise clamps a move past the bottom`() {
        assertEquals("acdb", abcd.moveExercise(Day.PUSH, "b", 100).pushOrder())
        assertEquals("bcda", abcd.moveExercise(Day.PUSH, "a", Int.MAX_VALUE).pushOrder())
    }

    @Test
    fun `moveExercise clamps the largest offset to the bottom, whatever the position`() {
        // from + offset must not wrap around to the top.
        assertEquals("acdb", abcd.moveExercise(Day.PUSH, "b", Int.MAX_VALUE).pushOrder())
        assertEquals("abdc", abcd.moveExercise(Day.PUSH, "c", Int.MAX_VALUE).pushOrder())
        assertEquals("abdc", abcd.moveExercise(Day.PUSH, "c", Int.MAX_VALUE - 1).pushOrder())
    }

    @Test
    fun `moveExercise that goes nowhere returns the same data`() {
        assertSame(abcd, abcd.moveExercise(Day.PUSH, "b", 0))
        assertSame(abcd, abcd.moveExercise(Day.PUSH, "a", -1))
        assertSame(abcd, abcd.moveExercise(Day.PUSH, "d", 1))
        assertSame(abcd, abcd.moveExercise(Day.PUSH, "d", Int.MAX_VALUE))
        assertSame(abcd, abcd.moveExercise(Day.PUSH, "nope", 1))
        assertSame(abcd, abcd.moveExercise(Day.LEGS, "b", 1))
        assertSame(abcd, abcd.moveExercise(Day.PULL, "b", 1))
    }

    @Test
    fun `moveExercise keeps every exercise intact and leaves the other days alone`() {
        val after = abcd.moveExercise(Day.PUSH, "a", 2)

        assertEquals(abcd.push.toSet(), after.push.toSet())
        assertEquals(abcd.push.size, after.push.size)
        assertSame(abcd.pull, after.pull)
        assertSame(abcd.legs, after.legs)
    }

    @Test
    fun `moveExercise in a single-exercise day is a no-op`() {
        val single = dataWith(exercise())
        assertSame(single, single.moveExercise(Day.PUSH, id, 1))
        assertSame(single, single.moveExercise(Day.PUSH, id, -1))
    }

    // ---------------------------------------------------------------------------------------------
    // Importing a program
    // ---------------------------------------------------------------------------------------------

    /** Ids "new-1", "new-2"... in the order they are asked for. */
    private class Ids {
        var count = 0
            private set
        val next: () -> String = { "new-${++count}" }
    }

    private val benchHistory = listOf(log(day(-9), 55.0, Feel.UP), log(day(-2), 57.5))

    @Test
    fun `import keeps id and history of an exercise with the same name, ignoring case and spacing`() {
        val before = AppData(push = listOf(exercise(id = "old", name = "Bench Press", baseWeightKg = 40.0, logs = benchHistory)))
        val ids = Ids()

        val after = before.withImportedProgram(
            ImportedProgram(push = listOf(ExerciseDraft("  bench \t PRESS\n", 5, "5", 1.25, null))),
            ids.next,
        )

        assertEquals(listOf(Exercise("old", "bench PRESS", 5, "5", 1.25, 40.0, benchHistory)), after.push)
        assertEquals(0, ids.count)
    }

    @Test
    fun `import matches accented names whatever their case`() {
        val before = AppData(push = listOf(exercise(id = "old", name = "Développé couché", logs = benchHistory)))

        val after = before.withImportedProgram(ImportedProgram(push = listOf(draft(name = "DÉVELOPPÉ COUCHÉ"))))

        assertEquals("old", after.push.single().id)
        assertEquals(benchHistory, after.push.single().logs)
    }

    @Test
    fun `import matches names that differ by the kind of space only`() {
        val before = AppData(push = listOf(exercise(id = "old", name = "Bench press", logs = benchHistory)))

        val after = before.withImportedProgram(ImportedProgram(push = listOf(draft(name = "Bench\u00A0press"))))

        assertEquals("old", after.push.single().id)
        assertEquals("Bench press", after.push.single().name)
    }

    @Test
    fun `import does not match names that differ by more than case and spacing`() {
        val before = AppData(push = listOf(exercise(id = "old", name = "Bench press", logs = benchHistory)))
        val ids = Ids()

        val after = before.withImportedProgram(
            ImportedProgram(push = listOf(draft(name = "Benchpress"), draft(name = "Bench press 2"), draft(name = "Bench"))),
            ids.next,
        )

        assertEquals(listOf("new-1", "new-2", "new-3"), after.push.map { it.id })
        assertTrue(after.push.all { it.logs.isEmpty() })
    }

    @Test
    fun `import takes the weight of the file as base weight, or keeps the existing one`() {
        val before = AppData(
            push = listOf(
                exercise(id = "a", name = "A", baseWeightKg = 40.0),
                exercise(id = "b", name = "B", baseWeightKg = 40.0),
            ),
        )

        val after = before.withImportedProgram(
            ImportedProgram(push = listOf(draft(name = "A", weightKg = 62.5), draft(name = "B", weightKg = null))),
        )

        assertEquals(listOf(62.5, 40.0), after.push.map { it.baseWeightKg })
    }

    @Test
    fun `import prefers the same-day exercise over an earlier day's namesake`() {
        val before = AppData(
            push = listOf(exercise(id = "push-squat", name = "Squat", logs = listOf(log(day(-1), 10.0)))),
            legs = listOf(exercise(id = "legs-squat", name = "Squat", logs = listOf(log(day(-3), 100.0)))),
        )

        val after = before.withImportedProgram(ImportedProgram(legs = listOf(draft(name = "squat"))))

        assertEquals("legs-squat", after.legs.single().id)
        assertEquals(listOf(log(day(-3), 100.0)), after.legs.single().logs)
        assertEquals(emptyList(), after.push)
    }

    @Test
    fun `import prefers the same-day exercise over a later day's namesake`() {
        val before = AppData(
            push = listOf(exercise(id = "push-squat", name = "Squat", logs = listOf(log(day(-1), 10.0)))),
            legs = listOf(exercise(id = "legs-squat", name = "Squat", logs = listOf(log(day(-3), 100.0)))),
        )

        val after = before.withImportedProgram(ImportedProgram(push = listOf(draft(name = "squat"))))

        assertEquals("push-squat", after.push.single().id)
        assertEquals(emptyList(), after.legs)
    }

    @Test
    fun `import does not let an earlier day steal a history that belongs to a later day`() {
        // "Squat" exists on legs only; the file has it on push and on legs. Push comes first in
        // day order, but the same-day match must win.
        val before = AppData(legs = listOf(exercise(id = "legs-squat", name = "Squat", logs = benchHistory)))
        val ids = Ids()

        val after = before.withImportedProgram(
            ImportedProgram(push = listOf(draft(name = "Squat")), legs = listOf(draft(name = "Squat"))),
            ids.next,
        )

        assertEquals(Exercise("new-1", "Squat", 4, "8-10", 2.5, null, emptyList()), after.push.single())
        assertEquals("legs-squat", after.legs.single().id)
        assertEquals(benchHistory, after.legs.single().logs)
    }

    @Test
    fun `import gives each namesake its own day, then hands leftovers to other days`() {
        val before = AppData(
            push = listOf(exercise(id = "push-squat", name = "Squat", logs = listOf(log(day(-1), 10.0)))),
            legs = listOf(exercise(id = "legs-squat", name = "Squat", logs = listOf(log(day(-3), 100.0)))),
        )

        val after = before.withImportedProgram(
            ImportedProgram(pull = listOf(draft(name = "Squat")), legs = listOf(draft(name = "Squat"))),
        )

        assertEquals(emptyList(), after.push)
        assertEquals("push-squat", after.pull.single().id)
        assertEquals("legs-squat", after.legs.single().id)
    }

    @Test
    fun `import keeps the history of an exercise moved to another day`() {
        for ((from, to) in listOf(Day.PUSH to Day.LEGS, Day.LEGS to Day.PUSH, Day.PULL to Day.PUSH, Day.PUSH to Day.PULL)) {
            val moved = exercise(id = "dips", name = "Dips", baseWeightKg = 5.0, logs = benchHistory)
            val before = when (from) {
                Day.PUSH -> AppData(push = listOf(moved))
                Day.PULL -> AppData(pull = listOf(moved))
                Day.LEGS -> AppData(legs = listOf(moved))
            }
            val program = when (to) {
                Day.PUSH -> ImportedProgram(push = listOf(draft(name = "dips")))
                Day.PULL -> ImportedProgram(pull = listOf(draft(name = "dips")))
                Day.LEGS -> ImportedProgram(legs = listOf(draft(name = "dips")))
            }

            val after = before.withImportedProgram(program)

            assertEquals(emptyList(), after.exercises(from), "$from -> $to")
            assertEquals(
                listOf(Exercise("dips", "dips", 4, "8-10", 2.5, 5.0, benchHistory)),
                after.exercises(to),
                "$from -> $to",
            )
        }
    }

    @Test
    fun `import of two drafts with one existing namesake gives the history to one of them only`() {
        val before = AppData(push = listOf(exercise(id = "old", name = "Curl", logs = benchHistory)))
        val ids = Ids()

        val after = before.withImportedProgram(
            ImportedProgram(push = listOf(draft(name = "Curl", sets = 3), draft(name = "curl", sets = 2))),
            ids.next,
        )

        assertEquals(listOf("old", "new-1"), after.push.map { it.id })
        assertEquals(listOf(benchHistory, emptyList()), after.push.map { it.logs })
        assertEquals(listOf(3, 2), after.push.map { it.sets })
    }

    @Test
    fun `import of two drafts on different days with one existing namesake does not duplicate the history`() {
        val before = AppData(pull = listOf(exercise(id = "old", name = "Curl", logs = benchHistory)))
        val ids = Ids()

        val after = before.withImportedProgram(
            ImportedProgram(push = listOf(draft(name = "Curl")), legs = listOf(draft(name = "Curl"))),
            ids.next,
        )

        val all = after.push + after.pull + after.legs
        assertEquals(2, all.size)
        assertEquals(1, all.count { it.id == "old" })
        assertEquals(1, all.count { it.logs == benchHistory })
        assertEquals(2, all.map { it.id }.toSet().size)
        // Cross-day leftovers are handed out in day order.
        assertEquals("old", after.push.single().id)
    }

    @Test
    fun `import of one draft with two existing namesakes keeps the first and drops the other`() {
        val before = AppData(
            push = listOf(
                exercise(id = "first", name = "Curl", logs = listOf(log(day(-1), 10.0))),
                exercise(id = "second", name = "CURL", logs = listOf(log(day(-2), 20.0))),
            ),
        )

        val after = before.withImportedProgram(ImportedProgram(push = listOf(draft(name = "curl"))))

        assertEquals(listOf("first"), after.push.map { it.id })
    }

    @Test
    fun `import pairs repeated names in order`() {
        val before = AppData(
            push = listOf(
                exercise(id = "first", name = "Curl", logs = listOf(log(day(-1), 10.0))),
                exercise(id = "second", name = "Curl", logs = listOf(log(day(-2), 20.0))),
            ),
        )

        val after = before.withImportedProgram(
            ImportedProgram(push = listOf(draft(name = "Curl", sets = 1), draft(name = "Curl", sets = 2))),
        )

        assertEquals(listOf("first" to 1, "second" to 2), after.push.map { it.id to it.sets })
    }

    @Test
    fun `import drops unmatched exercises, creates new ones and follows the order of the file`() {
        val before = AppData(
            push = listOf(
                exercise(id = "bench", name = "Bench", logs = benchHistory),
                exercise(id = "dips", name = "Dips", logs = listOf(log(day(-1), 5.0))),
                exercise(id = "fly", name = "Fly"),
            ),
            pull = listOf(exercise(id = "row", name = "Row")),
            legs = listOf(exercise(id = "squat", name = "Squat")),
        )
        val ids = Ids()

        val after = before.withImportedProgram(
            ImportedProgram(
                push = listOf(draft(name = "Fly"), draft(name = "Press"), draft(name = "Bench")),
                pull = listOf(draft(name = "Pull-up", weightKg = 10.0)),
            ),
            ids.next,
        )

        assertEquals(listOf("fly", "new-1", "bench"), after.push.map { it.id })
        assertEquals(listOf("Fly", "Press", "Bench"), after.push.map { it.name })
        assertEquals(benchHistory, after.push[2].logs)
        assertEquals(listOf(Exercise("new-2", "Pull-up", 4, "8-10", 2.5, 10.0, emptyList())), after.pull)
        assertEquals(emptyList(), after.legs)
        assertEquals(2, ids.count)

        val everyId = (after.push + after.pull + after.legs).map { it.id }
        assertFalse("dips" in everyId)
        assertFalse("row" in everyId)
        assertFalse("squat" in everyId)
    }

    @Test
    fun `import creates distinct ids by default`() {
        val after = AppData().withImportedProgram(
            ImportedProgram(
                push = listOf(draft(name = "A"), draft(name = "A")),
                pull = listOf(draft(name = "A")),
                legs = listOf(draft(name = "B")),
            ),
        )

        val ids = (after.push + after.pull + after.legs).map { it.id }
        assertEquals(4, ids.toSet().size)
        assertTrue(ids.none { it.isBlank() })
    }

    @Test
    fun `import tidies the drafts it stores`() {
        val after = AppData().withImportedProgram(
            ImportedProgram(push = listOf(ExerciseDraft(" Bench\npress ", 4, " 8 ", 2.5000001, 60.004))),
            newId = { "n" },
        )
        assertEquals(listOf(Exercise("n", "Bench press", 4, "8", 2.5, 60.0, emptyList())), after.push)
    }

    @Test
    fun `import rejects an invalid draft and an empty program clears everything`() {
        val before = AppData(push = listOf(exercise(logs = benchHistory)), legs = listOf(exercise(id = "squat", name = "Squat")))

        assertFailsWith<IllegalArgumentException> {
            before.withImportedProgram(ImportedProgram(pull = listOf(draft(name = "Row"), draft(sets = 0))))
        }
        assertEquals(AppData(version = before.version), before.withImportedProgram(ImportedProgram()))
    }

    @Test
    fun `import keeps the data version`() {
        val before = AppData(version = 7, push = listOf(exercise()))
        assertEquals(7, before.withImportedProgram(ImportedProgram(push = listOf(draft(name = "Other")))).version)
    }

    @Test
    fun `import of the same program twice is stable`() {
        val before = AppData(push = listOf(exercise(id = "bench", name = "Bench", logs = benchHistory)))
        val program = ImportedProgram(
            push = listOf(draft(name = "Bench", weightKg = 60.0), draft(name = "Dips")),
            legs = listOf(draft(name = "Squat")),
        )

        val once = before.withImportedProgram(program)
        val twice = once.withImportedProgram(program) { error("no new exercise expected") }

        assertEquals(once, twice)
    }

    @Test
    fun `import keeps at most MAX_EXERCISES_PER_DAY per day`() {
        // Current behaviour, not stated by the KDoc: the excess is cut silently. ProgramCodec never
        // produces such a program (TOO_MANY_EXERCISES), so this only guards hand-built programs.
        val tooMany = (0..Limits.MAX_EXERCISES_PER_DAY).map { draft(name = "Exercise $it") }

        val after = AppData().withImportedProgram(ImportedProgram(pull = tooMany))

        assertEquals(tooMany.take(Limits.MAX_EXERCISES_PER_DAY).map { it.name }, after.pull.map { it.name })
    }

    @Test
    fun `an imported exercise with history shows its last session, not the weight of the file`() {
        // Current behaviour: a weight edited in the file is stored as base weight and is therefore
        // invisible for an exercise that already has logs.
        val before = AppData(push = listOf(exercise(id = "bench", name = "Bench", logs = benchHistory)))

        val after = before.withImportedProgram(ImportedProgram(push = listOf(draft(name = "Bench", weightKg = 100.0))))

        assertEquals(100.0, after.push.single().baseWeightKg)
        assertEquals(57.5, after.push.single().currentWeightKg(TODAY))
        assertNotEquals(100.0, after.push.single().currentWeightKg(TODAY))
    }

    @Test
    fun `historyLostBy lists the exercises with a history that an import would delete`() {
        val before = AppData(
            push = listOf(
                exercise(id = "kept", name = "Bench press", logs = history(2)),
                exercise(id = "renamed", name = "Elevations laterales", logs = history(1)),
                exercise(id = "no-history", name = "Dips"),
            ),
            pull = listOf(exercise(id = "moved", name = "Rowing", logs = history(1))),
            legs = listOf(exercise(id = "absent-day", name = "Squat", logs = history(3))),
        )
        val program = ImportedProgram(
            push = listOf(draft(name = "bench  PRESS"), draft(name = "Élévations latérales"), draft(name = "Rowing")),
        )

        assertEquals(listOf("renamed", "absent-day"), before.historyLostBy(program).map { it.id })
        // An exercise without any log is never reported, even when the import drops it.
        assertEquals(emptyList(), AppData(push = listOf(exercise(id = "no-history"))).historyLostBy(ImportedProgram(pull = listOf(draft(name = "Rowing")))))
        assertEquals(emptyList(), AppData().historyLostBy(program))
    }
}
