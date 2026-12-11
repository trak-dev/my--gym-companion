package dev.trak.mygymcompanion.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.io.IOException
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class) // UnconfinedTestDispatcher, advanceUntilIdle
class GymRepositoryTest {

    @TempDir
    lateinit var dir: File

    private val file: File get() = File(dir, GymRepository.FILE_NAME)
    private val tempFile: File get() = File(dir, GymRepository.FILE_NAME + GymRepository.TEMP_SUFFIX)
    private val corruptFile: File get() = File(dir, GymRepository.FILE_NAME + GymRepository.CORRUPT_SUFFIX)

    /** A repository whose disk work runs on the scheduler of the test. */
    private fun TestScope.repository(target: File = file) = GymRepository(target, StandardTestDispatcher(testScheduler))

    /** What a brand new repository reads from the disk. */
    private suspend fun TestScope.reloaded(target: File = file): AppData? = repository(target).also { it.load() }.data.value

    private fun filesInDir(): Set<String> = dir.list().orEmpty().toSet()

    private val sample = AppData(
        push = listOf(
            exercise(id = "bench", name = "Développé couché 💪", baseWeightKg = 40.0,
                logs = listOf(log(day(-2), 57.5, Feel.UP), log(TODAY, 60.0))),
        ),
        pull = listOf(exercise(id = "row", name = "Rowing \"barre\" \\ T", sets = 3, reps = "AMRAP", stepKg = 1.25)),
        legs = listOf(exercise(id = "squat", name = "Squat", logs = listOf(log(TODAY, 100.0, Feel.DOWN)))),
    )

    // ---------------------------------------------------------------------------------------------
    // Loading
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `data is null before load and non-null after`() = runTest {
        val repository = repository()
        assertNull(repository.data.value)

        repository.load()

        assertNotNull(repository.data.value)
    }

    @Test
    fun `a missing file gives empty data and creates nothing`() = runTest {
        val repository = repository()

        repository.load()

        assertEquals(AppData(), repository.data.value)
        assertEquals(emptySet(), filesInDir())
    }

    @Test
    fun `a missing directory gives empty data and creates nothing`() = runTest {
        val nested = File(dir, "does/not/exist/${GymRepository.FILE_NAME}")
        val repository = repository(nested)

        repository.load()

        assertEquals(AppData(), repository.data.value)
        assertEquals(emptySet(), filesInDir())
    }

    @Test
    fun `load reads the file once`() = runTest {
        val repository = repository()
        repository.update { sample }
        file.writeText("""{"push":[]}""")

        repository.load()

        assertEquals(sample, repository.data.value)
    }

    @Test
    fun `waiting for the first non-null value works for a collector that came first`() = runTest {
        val repository = repository()
        val first = async { repository.data.first { it != null } }

        repository.load()

        assertEquals(AppData(), first.await())
    }

    // ---------------------------------------------------------------------------------------------
    // Updating and persisting
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `update persists, and a new repository on the same file reads the same data back`() = runTest {
        val repository = repository()
        repository.load()

        repository.update { sample }

        assertEquals(sample, repository.data.value)
        assertEquals(sample, reloaded())
    }

    @Test
    fun `update leaves no temporary file behind`() = runTest {
        val repository = repository()
        repository.update { sample }
        repository.update { it.withTodayWeight(Day.PUSH, "bench", TODAY, 62.5) }

        assertEquals(setOf(GymRepository.FILE_NAME), filesInDir())
        assertFalse(tempFile.exists())
    }

    @Test
    fun `update works without a prior load and starts from what is on disk`() = runTest {
        repository().update { sample }

        val second = repository()
        assertNull(second.data.value)
        second.update { it.removeExercise(Day.PULL, "row") }

        assertEquals(sample.copy(pull = emptyList()), second.data.value)
        assertEquals(sample.copy(pull = emptyList()), reloaded())
    }

    @Test
    fun `update passes the current data to the transform`() = runTest {
        val repository = repository()
        repository.update { sample }
        var seen: AppData? = null

        repository.update { current -> seen = current; current }

        assertEquals(sample, seen)
    }

    @Test
    fun `successive updates build on each other`() = runTest {
        val repository = repository()

        repository.update { it.addExercise(Day.PUSH, draft(name = "Bench", weightKg = 40.0), id = "bench") }
        repository.update { it.withTodayWeightStep(Day.PUSH, "bench", TODAY, 2) }
        repository.update { it.withTodayFeel(Day.PUSH, "bench", TODAY, Feel.UP) }
        repository.update { it.addExercise(Day.LEGS, draft(name = "Squat"), id = "squat") }

        val expected = AppData(
            push = listOf(Exercise("bench", "Bench", 4, "8-10", 2.5, 40.0, listOf(log(TODAY, 45.0, Feel.UP)))),
            legs = listOf(Exercise("squat", "Squat", 4, "8-10", 2.5, null, emptyList())),
        )
        assertEquals(expected, repository.data.value)
        assertEquals(expected, reloaded())
    }

    @Test
    fun `update creates the missing parent directories`() = runTest {
        val nested = File(dir, "files/data/${GymRepository.FILE_NAME}")

        repository(nested).update { sample }

        assertEquals(sample, reloaded(nested))
        assertEquals(setOf(GymRepository.FILE_NAME), nested.parentFile.list().orEmpty().toSet())
    }

    @Test
    fun `an update that changes nothing does not create the file`() = runTest {
        val repository = repository()

        repository.update { it }
        repository.update { it.copy() }
        repository.update { AppData() }

        assertEquals(AppData(), repository.data.value)
        assertEquals(emptySet(), filesInDir())
    }

    @Test
    fun `an update whose transform returns equal data does not touch the file`() = runTest {
        val repository = repository()
        repository.update { sample }
        // If the repository wrote again, the marker would be replaced and the temp file recreated.
        file.writeText("marker")
        val published = repository.data.value

        repository.update { it }
        repository.update { it.copy(push = it.push.toList()) }
        repository.update { it.withTodayWeight(Day.PUSH, "nope", TODAY, 10.0) }
        repository.update { it.removeExercise(Day.PUSH, "nope") }

        assertEquals("marker", file.readText())
        assertEquals(setOf(GymRepository.FILE_NAME), filesInDir())
        assertEquals(published, repository.data.value)
    }

    @Test
    fun `the collected flow sees each published state in order`() = runTest {
        val repository = repository()
        val seen = mutableListOf<AppData?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { repository.data.toList(seen) }

        repository.load()
        repository.update { it.addExercise(Day.PUSH, draft(name = "A"), id = "a") }
        repository.update { it } // nothing new to publish
        repository.update { it.addExercise(Day.PUSH, draft(name = "B"), id = "b") }

        assertEquals(listOf(null, emptyList(), listOf("a"), listOf("a", "b")), seen.map { data -> data?.push?.map { it.id } })
    }

    @Test
    fun `concurrent updates are all applied`() = runTest {
        val repository = repository()
        val count = 3 * Limits.MAX_EXERCISES_PER_DAY

        val jobs = (0 until count).map { index ->
            launch {
                repository.update { it.addExercise(Day.entries[index % 3], draft(name = "Exercise $index"), id = "id-$index") }
            }
        }
        jobs.joinAll()

        val data = assertNotNull(repository.data.value)
        val ids = (data.push + data.pull + data.legs).map { it.id }
        assertEquals((0 until count).map { "id-$it" }.toSet(), ids.toSet())
        assertEquals(count, ids.size)
        assertEquals(data, reloaded())
        assertEquals(setOf(GymRepository.FILE_NAME), filesInDir())
    }

    @Test
    fun `concurrent updates and loads from several threads lose nothing`() = runTest {
        // Real threads and real disk dispatcher this time: the mutex is what is under test.
        val repository = GymRepository(file)
        val count = 3 * Limits.MAX_EXERCISES_PER_DAY

        withContext(Dispatchers.Default) {
            (0 until count).map { index ->
                async {
                    if (index % 10 == 0) repository.load()
                    repository.update { it.addExercise(Day.entries[index % 3], draft(name = "Exercise $index"), id = "id-$index") }
                }
            }.awaitAll()
        }

        val data = assertNotNull(repository.data.value)
        assertEquals((0 until count).map { "id-$it" }.toSet(), (data.push + data.pull + data.legs).map { it.id }.toSet())
        assertEquals(data, GymRepository(file).also { it.load() }.data.value)
        assertEquals(setOf(GymRepository.FILE_NAME), filesInDir())
    }

    @Test
    fun `a transform that throws changes nothing and does not block later updates`() = runTest {
        val repository = repository()
        repository.update { sample }

        assertFailsWith<IllegalArgumentException> {
            repository.update { it.addExercise(Day.PUSH, draft(name = "")) }
        }
        assertFailsWith<IllegalStateException> { repository.update { error("boom") } }

        assertEquals(sample, repository.data.value)
        assertEquals(sample, reloaded())

        repository.update { it.removeExercise(Day.LEGS, "squat") }
        assertEquals(sample.copy(legs = emptyList()), reloaded())
    }

    @Test
    fun `everything the model can hold survives the disk`() = runTest {
        val everything = AppData(
            push = listOf(
                Exercise("id with spaces", "n".repeat(Limits.MAX_NAME_LENGTH), Limits.MAX_SETS, "r".repeat(Limits.MAX_REPS_LENGTH),
                    Limits.MAX_STEP_KG, Limits.MAX_WEIGHT_KG, history(Limits.MAX_LOGS - 2) +
                        listOf(log(TODAY, 0.01, Feel.KEEP), log(day(1), 999.99, Feel.DOWN))),
                Exercise("", "日本語 é́ 🏋️ \"quoted\" \\ </script>", 1, "8", Limits.MIN_STEP_KG, null, emptyList()),
            ),
            pull = exercises(Limits.MAX_EXERCISES_PER_DAY, "pull"),
            legs = listOf(exercise(id = "zero", name = "Zero", baseWeightKg = 0.0)),
        )

        repository().update { everything }

        assertEquals(everything, reloaded())
    }

    // ---------------------------------------------------------------------------------------------
    // Corrupt or unexpected files
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `an unreadable file is set aside as corrupt and the app starts from empty data`() = runTest {
        val unreadable = mapOf(
            "garbage" to "\u0000\u0001 not json at all }{",
            "empty file" to "",
            "blank file" to "  \n\t ",
            "truncated" to """{"version":1,"push":[{"id":"bench","name":"Ben""",
            "array root" to "[1,2,3]",
            "string root" to "\"gym\"",
            "number root" to "42",
            "null root" to "null",
            "day of the wrong type" to """{"version":1,"push":"bench","pull":[],"legs":[]}""",
            "null day" to """{"push":null}""",
            "exercise without id" to """{"push":[{"name":"Bench","sets":4,"reps":"8"}]}""",
            "sets of the wrong type" to """{"push":[{"id":"a","name":"Bench","sets":"four","reps":"8"}]}""",
            "unknown feel" to """{"push":[{"id":"a","name":"Bench","sets":4,"reps":"8","logs":[{"date":"2026-12-01","weightKg":60,"feel":"MEH"}]}]}""",
            "log without weight" to """{"push":[{"id":"a","name":"Bench","sets":4,"reps":"8","logs":[{"date":"2026-12-01"}]}]}""",
            "version of the wrong type" to """{"version":"one"}""",
            "trailing garbage" to """{"version":1} garbage""",
            "program exchange format" to """{"version":1,"push":[{"name":"Bench","sets":4,"reps":"8-10","weight":60}]}""",
        )

        for ((label, content) in unreadable) {
            file.writeText(content)
            corruptFile.delete()
            val repository = repository()

            repository.load()

            assertEquals(AppData(), repository.data.value, label)
            assertFalse(file.exists(), "$label: the bad file must not stay in place")
            assertTrue(corruptFile.exists(), "$label: the bad file must be kept aside")
            assertEquals(content, corruptFile.readText(), "$label: the bad file must be kept as it was")
            assertEquals(setOf(corruptFile.name), filesInDir(), label)
        }
    }

    @Test
    fun `binary garbage is set aside byte for byte`() = runTest {
        val bytes = ByteArray(4096) { (it * 31 + 7).toByte() }
        file.writeBytes(bytes)
        val repository = repository()

        repository.load()

        assertEquals(AppData(), repository.data.value)
        assertContentEquals(bytes, corruptFile.readBytes())
    }

    @Test
    fun `after a corrupt file the app works normally and the corrupt copy stays`() = runTest {
        file.writeText("garbage")
        val repository = repository()
        repository.load()

        repository.update { sample }

        assertEquals(sample, reloaded())
        assertEquals("garbage", corruptFile.readText())
        assertEquals(setOf(file.name, corruptFile.name), filesInDir())
    }

    @Test
    fun `update on a corrupt file starts from empty data too`() = runTest {
        file.writeText("garbage")
        var seen: AppData? = null

        repository().update { current -> seen = current; sample }

        assertEquals(AppData(), seen)
        assertEquals(sample, reloaded())
        assertEquals("garbage", corruptFile.readText())
    }

    @Test
    fun `a second corrupt file replaces the copy set aside earlier`() = runTest {
        // Current behaviour: only the latest unreadable file is kept.
        corruptFile.writeText("older garbage")
        file.writeText("newer garbage")

        repository().load()

        assertEquals("newer garbage", corruptFile.readText())
        assertFalse(file.exists())
    }

    @Test
    fun `a corrupt file that cannot be set aside still gives empty data, and the next write replaces it`() = runTest {
        // Something un-replaceable sits where the corrupt copy should go.
        assertTrue(corruptFile.mkdir())
        File(corruptFile, "keep").writeText("x")
        file.writeText("garbage")
        val repository = repository()

        repository.load()
        assertEquals(AppData(), repository.data.value)

        repository.update { sample }
        assertEquals(sample, reloaded())
        assertEquals("x", File(corruptFile, "keep").readText())
    }

    @Test
    fun `no file content makes load throw`() = runTest {
        val deep = 100_000
        val contents: Map<String, ByteArray> = mapOf(
            "a megabyte of [" to "[".repeat(1_000_000).toByteArray(),
            "deep arrays under an unknown key" to ("{\"x\":" + "[".repeat(deep) + "]".repeat(deep) + "}").toByteArray(),
            "deep arrays under a known key" to ("{\"push\":" + "[".repeat(deep) + "]".repeat(deep) + "}").toByteArray(),
            "deep objects under an unknown key" to ("{\"x\":" + "{\"a\":".repeat(deep) + "1" + "}".repeat(deep) + "}").toByteArray(),
            "unclosed deep objects" to "{\"a\":".repeat(deep).toByteArray(),
            "invalid UTF-8" to byteArrayOf(0x7B, 0x22, 0xFF.toByte(), 0xFE.toByte(), 0xC0.toByte(), 0x80.toByte(), 0x22, 0x3A, 0x31, 0x7D),
            "NUL bytes" to ByteArray(10_000),
            "huge version" to """{"version":99999999999999999999}""".toByteArray(),
            "fractional version" to """{"version":1.5}""".toByteArray(),
            "overflowing sets" to """{"push":[{"id":"a","name":"x","sets":1e999,"reps":"8"}]}""".toByteArray(),
            "NaN load" to """{"push":[{"id":"a","name":"x","sets":4,"reps":"8","logs":[{"date":"d","weightKg":NaN}]}]}""".toByteArray(),
            "infinite load" to """{"push":[{"id":"a","name":"x","sets":4,"reps":"8","logs":[{"date":"d","weightKg":1e999}]}]}""".toByteArray(),
            "a hundred thousand unknown keys" to ((1..100_000).joinToString(",", "{", "}") { "\"k$it\":[$it]" }).toByteArray(),
            "megabytes of blanks" to ByteArray(3_000_000) { ' '.code.toByte() },
        )

        for ((label, bytes) in contents) {
            file.writeBytes(bytes)
            corruptFile.delete()
            val repository = repository()

            try {
                repository.load()
            } catch (error: Throwable) {
                kotlin.test.fail("$label: load threw $error")
            }

            val data = assertNotNull(repository.data.value, label)
            // Either the file was understood, or it was set aside whole.
            if (corruptFile.exists()) {
                assertEquals(AppData(), data, label)
                assertContentEquals(bytes, corruptFile.readBytes(), label)
            } else {
                assertTrue(file.exists(), label)
            }
        }
    }

    @Test
    fun `unknown extra keys in a valid file are tolerated`() = runTest {
        file.writeText(
            """
            {
              "version": 1,
              "futureSetting": {"theme": "dark", "list": [1, 2, {"deep": null}]},
              "push": [
                {"id": "bench", "name": "Bench", "sets": 4, "reps": "8-10", "stepKg": 1.25, "baseWeightKg": 40.0,
                 "muscle": "chest", "tags": ["a", "b"],
                 "logs": [{"date": "2026-12-09", "weightKg": 57.5, "feel": "UP", "rpe": 8, "notes": {"x": []}}]}
              ],
              "pull": [],
              "legs": [],
              "cardio": [{"id": "run"}]
            }
            """.trimIndent(),
        )
        val repository = repository()

        repository.load()

        assertEquals(
            AppData(push = listOf(Exercise("bench", "Bench", 4, "8-10", 1.25, 40.0, listOf(log(day(-2), 57.5, Feel.UP))))),
            repository.data.value,
        )
        assertEquals(setOf(file.name), filesInDir())
    }

    @Test
    fun `fields with a default may be absent from the file`() = runTest {
        file.writeText("""{"legs":[{"id":"squat","name":"Squat","sets":5,"reps":"5","logs":[{"date":"2026-12-09","weightKg":100}]}]}""")
        val repository = repository()

        repository.load()

        assertEquals(
            AppData(legs = listOf(Exercise("squat", "Squat", 5, "5", Limits.DEFAULT_STEP_KG, null, listOf(log(day(-2), 100.0))))),
            repository.data.value,
        )
        assertFalse(corruptFile.exists())
    }

    @Test
    fun `an empty JSON object is a valid, empty file`() = runTest {
        // Current behaviour: every field has a default, so "{}" (or a file with unknown keys only)
        // reads as empty data and is not set aside.
        file.writeText("""{"somethingElse":true}""")
        val repository = repository()

        repository.load()

        assertEquals(AppData(), repository.data.value)
        assertTrue(file.exists())
        assertFalse(corruptFile.exists())
    }

    @Test
    fun `the file is UTF-8 JSON`() = runTest {
        repository().update { sample }

        val root = Json.parseToJsonElement(file.readBytes().toString(Charsets.UTF_8)).jsonObject

        assertEquals("Développé couché 💪", root.getValue("push").jsonArray[0].jsonObject.getValue("name").jsonPrimitive.content)
        assertEquals(setOf("version", "push", "pull", "legs"), root.keys)
    }

    @Test
    fun `fields that hold their default value are written too, the version included`() = runTest {
        // So that a later change of CURRENT_VERSION or DEFAULT_STEP_KG cannot reinterpret old files.
        repository().update { AppData(push = listOf(exercise(stepKg = Limits.DEFAULT_STEP_KG))) }

        val root = Json.parseToJsonElement(file.readText()).jsonObject

        assertEquals(AppData.CURRENT_VERSION, root.getValue("version").jsonPrimitive.int)
        assertEquals(Limits.DEFAULT_STEP_KG, root.getValue("push").jsonArray[0].jsonObject.getValue("stepKg").jsonPrimitive.double)
    }

    @Test
    fun `a file from another data version is read as it is`() = runTest {
        // Current behaviour: the version is neither checked nor migrated, and it is kept on write.
        file.writeText("""{"version":7,"push":[{"id":"a","name":"Bench","sets":4,"reps":"8"}]}""")
        val repository = repository()

        repository.update { it.withTodayWeight(Day.PUSH, "a", TODAY, 60.0) }

        assertEquals(7, repository.data.value?.version)
        assertEquals(7, reloaded()?.version)
        assertFalse(corruptFile.exists())
    }

    // ---------------------------------------------------------------------------------------------
    // Failing storage
    // ---------------------------------------------------------------------------------------------

    @Test
    fun `a write under a path whose parent is a regular file fails with IOException`() = runTest {
        val notADirectory = File(dir, "plain-file").apply { writeText("I am a file") }
        val repository = repository(File(notADirectory, GymRepository.FILE_NAME))
        repository.load()
        assertEquals(AppData(), repository.data.value)

        assertFailsWith<IOException> { repository.update { sample } }

        assertEquals(AppData(), repository.data.value)
        assertEquals("I am a file", notADirectory.readText())
    }

    @Test
    fun `a failing write leaves the published data and the file unchanged, and the repository usable`() = runTest {
        val repository = repository()
        repository.update { sample }
        val onDisk = file.readText()
        // The temp file cannot be opened for writing while a directory sits at its path.
        assertTrue(tempFile.mkdir())

        assertFailsWith<IOException> { repository.update { it.removeExercise(Day.PUSH, "bench") } }

        assertEquals(sample, repository.data.value)
        assertEquals(onDisk, file.readText())

        // Once the storage works again, so does the repository; the failed change was not half-applied.
        assertTrue(tempFile.delete())
        repository.update { it.removeExercise(Day.LEGS, "squat") }
        assertEquals(sample.copy(legs = emptyList()), repository.data.value)
        assertEquals(sample.copy(legs = emptyList()), reloaded())
    }

    @Test
    fun `a write whose final rename fails throws IOException and publishes nothing`() = runTest {
        val repository = repository()
        repository.load()
        // After the load, something that cannot be replaced by a rename appears at the target.
        assertTrue(file.mkdir())
        File(file, "child").writeText("x")

        assertFailsWith<IOException> { repository.update { sample } }

        assertEquals(AppData(), repository.data.value)
        assertEquals("x", File(file, "child").readText())
    }

    @Test
    fun `a write into a read-only directory fails with IOException and changes nothing`() = runTest {
        val repository = repository()
        repository.update { sample }
        val onDisk = file.readText()
        assumeTrue(dir.setWritable(false), "cannot make the directory read-only")
        try {
            assumeTrue(!File(dir, "probe").createNewFileOrFalse(), "read-only directories are not enforced (running as root?)")

            assertFailsWith<IOException> { repository.update { it.removeExercise(Day.PUSH, "bench") } }

            assertEquals(sample, repository.data.value)
            assertEquals(onDisk, file.readText())
            assertEquals(setOf(file.name), filesInDir())
        } finally {
            dir.setWritable(true)
        }

        repository.update { it.removeExercise(Day.PUSH, "bench") }
        assertEquals(sample.copy(push = emptyList()), reloaded())
    }

    private fun File.createNewFileOrFalse(): Boolean = try {
        createNewFile()
    } catch (_: IOException) {
        false
    }

    @Test
    fun `storage that cannot be read fails with IOException and publishes nothing`() = runTest {
        // A directory where the file should be: it exists, and it cannot be read as a file.
        assertTrue(file.mkdir())
        val repository = repository()

        assertFailsWith<IOException> { repository.load() }
        assertNull(repository.data.value)
        assertFailsWith<IOException> { repository.update { sample } }
        assertNull(repository.data.value)

        assertTrue(file.isDirectory, "the unreadable storage is not destroyed")
        assertFalse(corruptFile.exists())
    }

    @Test
    fun `an unreadable file fails with IOException instead of being treated as corrupt`() = runTest {
        repository().update { sample }
        assumeTrue(file.setReadable(false), "cannot make the file unreadable")
        try {
            assumeTrue(!file.canRead(), "file permissions are not enforced (running as root?)")
            val repository = repository()

            assertFailsWith<IOException> { repository.load() }

            assertNull(repository.data.value)
            assertFalse(corruptFile.exists(), "a file that could not be read is not a corrupt file")
            assertTrue(file.exists())
        } finally {
            file.setReadable(true)
        }
        assertEquals(sample, reloaded())
    }

    @Test
    fun `a temp file left by an interrupted write is ignored and then replaced`() = runTest {
        repository().update { sample }
        tempFile.writeText("""{"version":1,"push":[{"id":"half","name":"written""")

        val repository = repository()
        repository.load()
        assertEquals(sample, repository.data.value)

        repository.update { it.removeExercise(Day.PULL, "row") }
        assertEquals(sample.copy(pull = emptyList()), reloaded())
        assertEquals(setOf(file.name), filesInDir())
    }

    @Test
    fun `an update cancelled while its write completes leaves memory and disk in agreement`() = runTest {
        // The caller is cancelled after the bytes are on disk but before update() resumes. Whatever
        // the outcome for the caller, the published data must be what a restart would read.
        var victim: Job? = null
        val scheduler = StandardTestDispatcher(testScheduler)
        val cancelAfterWrite = object : CoroutineDispatcher() {
            override fun dispatch(context: CoroutineContext, block: Runnable) {
                scheduler.dispatch(context, Runnable {
                    block.run()
                    victim?.cancel()
                })
            }
        }
        val repository = GymRepository(file, cancelAfterWrite)
        repository.update { sample }

        val job = launch { repository.update { it.removeExercise(Day.PUSH, "bench") } }
        victim = job
        job.join()
        victim = null
        advanceUntilIdle()

        assertEquals(reloaded(), repository.data.value)

        // And the next update builds on that same state.
        repository.update { it.removeExercise(Day.LEGS, "squat") }
        assertEquals(reloaded(), repository.data.value)
        assertEquals(sample.copy(push = emptyList(), legs = emptyList()), repository.data.value)
    }

    @Test
    fun `an update cancelled before it starts writing changes nothing`() = runTest {
        val repository = repository()
        repository.update { sample }

        val job = launch { repository.update { it.removeExercise(Day.PUSH, "bench") } }
        job.cancel()
        job.join()

        assertEquals(sample, repository.data.value)
        assertEquals(sample, reloaded())
        // The mutex is free again.
        repository.update { it.removeExercise(Day.LEGS, "squat") }
        assertEquals(sample.copy(legs = emptyList()), reloaded())
    }
}
