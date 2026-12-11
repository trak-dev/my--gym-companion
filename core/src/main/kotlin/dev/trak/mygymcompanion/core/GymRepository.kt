package dev.trak.mygymcompanion.core

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Single source of truth for [AppData], stored as one small JSON file.
 *
 * Writes are serialized and atomic (temp file, fsync, rename), so a crash or a power cut leaves
 * either the previous or the next version on disk, never half of one. State is published only
 * after it has been written.
 */
class GymRepository(
    private val file: File,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val mutex = Mutex()
    private val state = MutableStateFlow<AppData?>(null)

    /** Null until [load] (or a first [update]) has completed. */
    val data: StateFlow<AppData?> = state.asStateFlow()

    /** Reads the file once. Throws [IOException] if the storage cannot be read. */
    suspend fun load() {
        mutex.withLock { loadLocked() }
    }

    /**
     * Applies [transform] to the current data and persists the result. Throws [IOException] if
     * the write fails, in which case the published data is left unchanged.
     */
    suspend fun update(transform: (AppData) -> AppData) {
        mutex.withLock {
            val current = loadLocked()
            val next = transform(current)
            if (next != current) {
                // Not cancellable once the write starts: a caller cancelled while the bytes reach
                // the disk would otherwise leave the published state behind what is stored.
                withContext(NonCancellable) {
                    withContext(io) { write(next) }
                    state.value = next
                }
            }
        }
    }

    private suspend fun loadLocked(): AppData =
        state.value ?: withContext(io) { read() }.also { state.value = it }

    private fun read(): AppData {
        if (!file.exists()) return AppData()
        val text = file.readText()
        return try {
            json.decodeFromString(AppData.serializer(), text)
        } catch (_: IllegalArgumentException) {
            // Covers SerializationException: not the JSON we wrote.
            quarantine()
            AppData()
        }
    }

    /** Sets an unreadable file aside instead of deleting it, and starts again from scratch. */
    private fun quarantine() {
        val target = File(file.parentFile, file.name + CORRUPT_SUFFIX)
        try {
            Files.move(file.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (_: IOException) {
            // Best effort: the next successful write replaces the unreadable file anyway.
        }
    }

    private fun write(data: AppData) {
        val bytes = json.encodeToString(AppData.serializer(), data).toByteArray()
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, file.name + TEMP_SUFFIX)
        FileOutputStream(temp).use { out ->
            out.write(bytes)
            out.fd.sync()
        }
        Files.move(
            temp.toPath(),
            file.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    }

    companion object {
        const val FILE_NAME = "gym.json"
        const val TEMP_SUFFIX = ".tmp"
        const val CORRUPT_SUFFIX = ".corrupt"

        // Defaults are written too, the version first of all: a later change of a default or of
        // the format must be able to tell what an old file meant.
        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
    }
}
