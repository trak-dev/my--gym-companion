package dev.trak.mygymcompanion.ui

import android.content.ActivityNotFoundException
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.trak.mygymcompanion.GymViewModel
import dev.trak.mygymcompanion.ImportState
import dev.trak.mygymcompanion.R
import dev.trak.mygymcompanion.UiState
import dev.trak.mygymcompanion.core.Day
import dev.trak.mygymcompanion.core.ImportError
import dev.trak.mygymcompanion.core.ImportedProgram
import dev.trak.mygymcompanion.core.Limits
import dev.trak.mygymcompanion.core.ProgramCodec
import dev.trak.mygymcompanion.core.canAddExercise
import dev.trak.mygymcompanion.core.exercises
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

internal val ListPadding = 12.dp
internal val ListSpacing = 8.dp
internal val CardPadding = 12.dp

/** A list item as wide as the list, up to a comfortable maximum, centred beyond it (landscape, tablets). */
internal fun Modifier.listItemWidth(): Modifier =
    fillMaxWidth().wrapContentWidth().widthIn(max = 600.dp).fillMaxWidth()

private const val EXPORT_FILE_NAME = "my-gym-companion-programme.json"

// JSON files are often mislabelled by file managers and cloud providers.
private val IMPORT_MIME_TYPES = arrayOf("application/json", "text/*", "application/octet-stream")

@get:StringRes
private val Day.label: Int
    get() = when (this) {
        Day.PUSH -> R.string.day_push
        Day.PULL -> R.string.day_pull
        Day.LEGS -> R.string.day_legs
    }

@get:DrawableRes
private val Day.icon: Int
    get() = when (this) {
        Day.PUSH -> R.drawable.ic_day_push
        Day.PULL -> R.drawable.ic_day_pull
        Day.LEGS -> R.drawable.ic_day_legs
    }

@Composable
fun GymApp(viewModel: GymViewModel) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val importState by viewModel.importState.collectAsStateWithLifecycle()
    val ready = state as? UiState.Ready

    var dayIndex by rememberSaveable { mutableIntStateOf(0) }
    val day = Day.entries[dayIndex]
    var editMode by rememberSaveable { mutableStateOf(false) }
    var addingExercise by rememberSaveable { mutableStateOf(false) }
    val exercises = ready?.data?.exercises(day).orEmpty()

    val snackbarHostState = remember { SnackbarHostState() }
    val resources = LocalResources.current
    LaunchedEffect(viewModel, resources) {
        // The latest message replaces the one on screen.
        viewModel.messages.collectLatest { snackbarHostState.showSnackbar(resources.getString(it)) }
    }

    // Storage Access Framework only: the user picks the document, no permission is needed or kept.
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.importFrom(uri)
    }
    val exportPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri != null) viewModel.exportTo(uri)
    }
    val scope = rememberCoroutineScope()
    // A device without any documents UI is rare, but launching a picker must not crash on it.
    fun openPicker(launch: () -> Unit) {
        try {
            launch()
        } catch (_: ActivityNotFoundException) {
            scope.launch { snackbarHostState.showSnackbar(resources.getString(R.string.message_no_file_picker)) }
        }
    }
    val pickImportFile = { openPicker { importPicker.launch(IMPORT_MIME_TYPES) } }
    val pickExportFile = { openPicker { exportPicker.launch(EXPORT_FILE_NAME) } }
    // Each day keeps its own scroll position while the user moves between tabs.
    val dayStates = rememberSaveableStateHolder()

    BackHandler(enabled = editMode) { editMode = false }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(day.label)) },
                actions = {
                    if (ready != null) {
                        IconButton(onClick = { editMode = !editMode }) {
                            if (editMode) {
                                Icon(painterResource(R.drawable.ic_check), stringResource(R.string.action_done_editing))
                            } else {
                                Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.action_edit_program))
                            }
                        }
                        OverflowMenu(
                            canExport = Day.entries.any { ready.data.exercises(it).isNotEmpty() },
                            onImport = pickImportFile,
                            onExport = pickExportFile,
                        )
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                Day.entries.forEachIndexed { index, entry ->
                    NavigationBarItem(
                        selected = index == dayIndex,
                        onClick = { dayIndex = index },
                        icon = { Icon(painterResource(entry.icon), contentDescription = null) },
                        label = { Text(stringResource(entry.label)) },
                    )
                }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
        floatingActionButton = {
            if (editMode && exercises.isNotEmpty() && ready?.data?.canAddExercise(day) == true) {
                ExtendedFloatingActionButton(
                    onClick = { addingExercise = true },
                    icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    text = { Text(stringResource(R.string.action_add)) },
                )
            }
        },
        // Status and navigation bars, display cutout and keyboard.
        contentWindowInsets = WindowInsets.safeDrawing,
    ) { innerPadding ->
        // The bars are opaque, so the content simply stays between them.
        val contentModifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding)
        when (val current = state) {
            // Nothing but the scaffold: no flash of the empty state while the file is read.
            UiState.Loading -> Unit

            UiState.LoadError -> CenteredMessage(
                title = stringResource(R.string.load_error_title),
                text = stringResource(R.string.load_error_text),
                modifier = contentModifier,
            ) {
                Button(onClick = viewModel::load) { Text(stringResource(R.string.action_retry)) }
            }

            is UiState.Ready -> dayStates.SaveableStateProvider(day.name) {
                val listState = rememberLazyListState()
                when {
                    exercises.isEmpty() -> CenteredMessage(
                        title = stringResource(R.string.empty_title, stringResource(day.label)),
                        text = stringResource(R.string.empty_text),
                        modifier = contentModifier,
                        icon = R.drawable.ic_launcher_foreground,
                    ) {
                        Button(onClick = { addingExercise = true }) {
                            Text(stringResource(R.string.action_add_exercise))
                        }
                        OutlinedButton(onClick = pickImportFile) { Text(stringResource(R.string.action_import)) }
                    }

                    editMode -> EditList(
                        exercises = exercises,
                        listState = listState,
                        onMove = { id, offset -> viewModel.moveExercise(day, id, offset) },
                        onUpdate = { id, draft -> viewModel.updateExercise(day, id, draft) },
                        onDelete = { id -> viewModel.removeExercise(day, id) },
                        modifier = contentModifier,
                    )

                    else -> SessionList(
                        exercises = exercises,
                        today = current.today,
                        listState = listState,
                        onStepWeight = { id, steps -> viewModel.stepWeight(day, id, steps) },
                        onSetWeight = { id, weightKg -> viewModel.setWeight(day, id, weightKg) },
                        onSetFeel = { id, feel -> viewModel.setFeel(day, id, feel) },
                        modifier = contentModifier,
                    )
                }
            }
        }
    }

    if (addingExercise) {
        ExerciseDialog(
            exercise = null,
            onConfirm = { draft ->
                addingExercise = false
                viewModel.addExercise(day, draft)
            },
            onDismiss = { addingExercise = false },
        )
    }
    when (val pending = importState) {
        is ImportState.Confirm -> ImportConfirmDialog(
            program = pending.program,
            lostHistory = pending.lostHistory,
            onConfirm = viewModel::confirmImport,
            onDismiss = viewModel::dismissImport,
        )
        is ImportState.Errors -> ImportErrorsDialog(pending.errors, onDismiss = viewModel::dismissImport)
        null -> Unit
    }
}

@Composable
private fun OverflowMenu(canExport: Boolean, onImport: () -> Unit, onExport: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) {
            Icon(painterResource(R.drawable.ic_more_vert), stringResource(R.string.action_more))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_import)) },
                onClick = {
                    open = false
                    onImport()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_export)) },
                onClick = {
                    open = false
                    onExport()
                },
                // An empty program would export a file that cannot be imported back.
                enabled = canExport,
            )
        }
    }
}

/** Full-screen message with its actions: empty day, loading error. Scrolls if the screen is short. */
@Composable
private fun CenteredMessage(
    title: String,
    text: String,
    modifier: Modifier = Modifier,
    @DrawableRes icon: Int? = null,
    actions: @Composable () -> Unit,
) {
    Box(modifier.fillMaxSize().verticalScroll(rememberScrollState()), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier.widthIn(max = 420.dp).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (icon != null) {
                Icon(
                    painter = painterResource(icon),
                    contentDescription = null,
                    modifier = Modifier.size(96.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
            Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            Text(
                text = text,
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            actions()
        }
    }
}

@Composable
private fun ImportConfirmDialog(
    program: ImportedProgram,
    lostHistory: List<String>,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.import_confirm_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = stringResource(
                        R.string.import_summary,
                        pluralStringResource(R.plurals.exercise_count, program.push.size, program.push.size),
                        program.pull.size,
                        program.legs.size,
                    ),
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(stringResource(R.string.import_confirm_text))
                if (lostHistory.isNotEmpty()) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.import_history_lost,
                            lostHistory.size,
                            lostHistory.size,
                            lostHistory.joinToString(),
                        ),
                        color = MaterialTheme.colorScheme.error,
                        maxLines = 6,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = if (lostHistory.isEmpty()) {
                    ButtonDefaults.textButtonColors()
                } else {
                    ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)
                },
            ) { Text(stringResource(R.string.action_import_confirm)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun ImportErrorsDialog(errors: List<ImportError>, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.import_errors_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.import_errors_text))
                for (error in errors) {
                    Column {
                        if (error.path.isNotEmpty()) {
                            Text(
                                text = error.path,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Text(importErrorMessage(error.code))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } },
    )
}

@Composable
private fun importErrorMessage(code: ImportError.Code): String = when (code) {
    ImportError.Code.TOO_LARGE -> stringResource(R.string.import_error_too_large, Limits.MAX_IMPORT_BYTES / 1024)
    ImportError.Code.INVALID_JSON -> stringResource(R.string.import_error_invalid_json)
    ImportError.Code.NOT_AN_OBJECT -> stringResource(R.string.import_error_not_an_object)
    ImportError.Code.UNSUPPORTED_VERSION ->
        stringResource(R.string.import_error_unsupported_version, ProgramCodec.FORMAT_VERSION)
    ImportError.Code.DAY_NOT_A_LIST -> stringResource(R.string.import_error_day_not_a_list)
    ImportError.Code.TOO_MANY_EXERCISES ->
        stringResource(R.string.import_error_too_many_exercises, Limits.MAX_EXERCISES_PER_DAY)
    ImportError.Code.EXERCISE_NOT_AN_OBJECT -> stringResource(R.string.import_error_exercise_not_an_object)
    ImportError.Code.NAME_INVALID -> stringResource(R.string.import_error_name, Limits.MAX_NAME_LENGTH)
    ImportError.Code.SETS_INVALID -> stringResource(R.string.import_error_sets, Limits.MIN_SETS, Limits.MAX_SETS)
    ImportError.Code.REPS_INVALID -> stringResource(R.string.import_error_reps, Limits.MAX_REPS_LENGTH)
    ImportError.Code.WEIGHT_INVALID ->
        stringResource(R.string.import_error_weight, formatKg(0.0), formatKg(Limits.MAX_WEIGHT_KG))
    ImportError.Code.STEP_INVALID ->
        stringResource(R.string.import_error_step, formatKg(Limits.MIN_STEP_KG), formatKg(Limits.MAX_STEP_KG))
    ImportError.Code.EMPTY_PROGRAM -> stringResource(R.string.import_error_empty)
}
