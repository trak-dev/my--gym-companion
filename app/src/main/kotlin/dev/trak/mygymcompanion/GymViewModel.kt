package dev.trak.mygymcompanion

import android.content.ContentResolver
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import dev.trak.mygymcompanion.core.AppData
import dev.trak.mygymcompanion.core.Day
import dev.trak.mygymcompanion.core.ExerciseDraft
import dev.trak.mygymcompanion.core.Feel
import dev.trak.mygymcompanion.core.GymRepository
import dev.trak.mygymcompanion.core.ImportError
import dev.trak.mygymcompanion.core.ImportResult
import dev.trak.mygymcompanion.core.ImportedProgram
import dev.trak.mygymcompanion.core.Limits
import dev.trak.mygymcompanion.core.ProgramCodec
import dev.trak.mygymcompanion.core.addExercise
import dev.trak.mygymcompanion.core.historyLostBy
import dev.trak.mygymcompanion.core.moveExercise
import dev.trak.mygymcompanion.core.removeExercise
import dev.trak.mygymcompanion.core.updateExercise
import dev.trak.mygymcompanion.core.withImportedProgram
import dev.trak.mygymcompanion.core.withTodayFeel
import dev.trak.mygymcompanion.core.withTodayWeight
import dev.trak.mygymcompanion.core.withTodayWeightStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.time.LocalDate

sealed interface UiState {
    data object Loading : UiState

    /** The storage could not be read; the user can retry. */
    data object LoadError : UiState

    data class Ready(val data: AppData, val today: LocalDate) : UiState
}

/** Outcome of reading an import file, waiting for the user. */
sealed interface ImportState {
    /** [lostHistory]: names of the exercises whose history the import would delete. */
    data class Confirm(val program: ImportedProgram, val lostHistory: List<String>) : ImportState

    data class Errors(val errors: List<ImportError>) : ImportState
}

class GymViewModel(
    private val repository: GymRepository,
    private val contentResolver: ContentResolver,
) : ViewModel() {
    private val today = MutableStateFlow(LocalDate.now())
    private val loadFailed = MutableStateFlow(false)
    private val pendingImport = MutableStateFlow<ImportState?>(null)
    private val messageChannel = Channel<Int>(Channel.BUFFERED)

    val uiState: StateFlow<UiState> =
        combine(repository.data, today, loadFailed) { data, date, failed ->
            when {
                data != null -> UiState.Ready(data, date)
                failed -> UiState.LoadError
                else -> UiState.Loading
            }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, UiState.Loading)

    /** Kept here rather than in the UI so that it survives a rotation. */
    val importState: StateFlow<ImportState?> = pendingImport.asStateFlow()

    /** One-shot messages for the snackbar, as string resource ids. */
    val messages: Flow<Int> = messageChannel.receiveAsFlow()

    init {
        load()
    }

    fun load() {
        loadFailed.value = false
        viewModelScope.launch {
            try {
                repository.load()
            } catch (_: IOException) {
                loadFailed.value = true
            }
        }
    }

    /** Called on resume and before every session entry, so "today" is never a stale date. */
    fun refreshToday(): LocalDate = LocalDate.now().also { today.value = it }

    // --- Session -------------------------------------------------------------------------------

    fun stepWeight(day: Day, exerciseId: String, steps: Int) {
        val now = refreshToday()
        save { it.withTodayWeightStep(day, exerciseId, now, steps) }
    }

    fun setWeight(day: Day, exerciseId: String, weightKg: Double) {
        val now = refreshToday()
        save { it.withTodayWeight(day, exerciseId, now, weightKg) }
    }

    fun setFeel(day: Day, exerciseId: String, feel: Feel?) {
        val now = refreshToday()
        save { it.withTodayFeel(day, exerciseId, now, feel) }
    }

    // --- Program -------------------------------------------------------------------------------

    fun addExercise(day: Day, draft: ExerciseDraft) {
        if (draft.isValid) save { it.addExercise(day, draft) }
    }

    fun updateExercise(day: Day, exerciseId: String, draft: ExerciseDraft) {
        if (draft.isValid) save { it.updateExercise(day, exerciseId, draft) }
    }

    fun removeExercise(day: Day, exerciseId: String) = save { it.removeExercise(day, exerciseId) }

    fun moveExercise(day: Day, exerciseId: String, offset: Int) = save { it.moveExercise(day, exerciseId, offset) }

    // --- Import / export -----------------------------------------------------------------------

    /** Reads and checks a file picked by the user; the result waits in [importState]. */
    fun importFrom(uri: Uri) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { readCapped(uri)?.let(::parseProgram) }
            if (result == null) {
                messageChannel.trySend(R.string.message_import_unreadable)
                return@launch
            }
            pendingImport.value = when (result) {
                is ImportResult.Success -> {
                    // The import has no undo: say beforehand what it deletes.
                    val current = try {
                        repository.load()
                        repository.data.value
                    } catch (_: IOException) {
                        null
                    }
                    if (current == null) {
                        messageChannel.trySend(R.string.message_import_unreadable)
                        return@launch
                    }
                    ImportState.Confirm(result.program, current.historyLostBy(result.program).map { it.name })
                }
                is ImportResult.Failure -> ImportState.Errors(result.errors)
            }
        }
    }

    fun confirmImport() {
        val program = (pendingImport.value as? ImportState.Confirm)?.program ?: return
        pendingImport.value = null
        save(R.string.message_import_done) { it.withImportedProgram(program) }
    }

    fun dismissImport() {
        pendingImport.value = null
    }

    fun exportTo(uri: Uri) {
        viewModelScope.launch {
            // After a process death the picker result can arrive before the data: load first.
            val data = try {
                repository.load()
                repository.data.value
            } catch (_: IOException) {
                null
            }
            val written = data != null &&
                withContext(Dispatchers.IO) { write(uri, ProgramCodec.export(data).toByteArray()) }
            messageChannel.trySend(if (written) R.string.message_export_done else R.string.message_export_failed)
        }
    }

    // --- Internals -----------------------------------------------------------------------------

    /** Every change goes through the repository: persisted first, then published. */
    private fun save(@StringRes successMessage: Int? = null, transform: (AppData) -> AppData) {
        viewModelScope.launch {
            try {
                repository.update(transform)
                successMessage?.let(messageChannel::trySend)
            } catch (_: IOException) {
                messageChannel.trySend(R.string.message_save_failed)
            }
        }
    }

    /**
     * Reads at most one byte more than the import limit, never the whole stream: the file is
     * untrusted. Returns null when it cannot be read. The provider behind the URI is third-party
     * code, so besides [IOException] and [SecurityException] it may fail with other runtime
     * exceptions carried over Binder.
     */
    private fun readCapped(uri: Uri): ByteArray? = try {
        val buffer = ByteArray(Limits.MAX_IMPORT_BYTES + 1)
        var size = 0
        (contentResolver.openInputStream(uri) ?: throw IOException("no stream")).use { input ->
            while (size < buffer.size) {
                val read = input.read(buffer, size, buffer.size - size)
                if (read < 0) break
                size += read
            }
        }
        buffer.copyOf(size)
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        null
    }

    private fun parseProgram(bytes: ByteArray): ImportResult {
        if (bytes.size > Limits.MAX_IMPORT_BYTES) return failure(ImportError.Code.TOO_LARGE)
        val text = try {
            // Strict decoding: malformed UTF-8 is reported instead of silently replaced.
            Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: CharacterCodingException) {
            return failure(ImportError.Code.INVALID_JSON)
        }
        return ProgramCodec.parse(text)
    }

    private fun failure(code: ImportError.Code) = ImportResult.Failure(listOf(ImportError(code)))

    private fun write(uri: Uri, bytes: ByteArray): Boolean = try {
        // "wt": truncate, in case the provider hands back an existing document.
        (contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no stream")).use { it.write(bytes) }
        true
    } catch (_: IOException) {
        false
    } catch (_: RuntimeException) {
        false
    }

    companion object {
        val Factory: ViewModelProvider.Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                GymViewModel(
                    repository = GymRepository(File(app.filesDir, GymRepository.FILE_NAME)),
                    contentResolver = app.contentResolver,
                )
            }
        }
    }
}
