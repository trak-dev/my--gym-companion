package dev.trak.mygymcompanion.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.trak.mygymcompanion.R
import dev.trak.mygymcompanion.core.Exercise
import dev.trak.mygymcompanion.core.ExerciseDraft
import dev.trak.mygymcompanion.core.Limits

/** The day's exercises while editing the program: reorder, edit, delete. */
@Composable
fun EditList(
    exercises: List<Exercise>,
    listState: LazyListState,
    onMove: (exerciseId: String, offset: Int) -> Unit,
    onUpdate: (exerciseId: String, draft: ExerciseDraft) -> Unit,
    onDelete: (exerciseId: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }
    var deletingId by rememberSaveable { mutableStateOf<String?>(null) }

    // A new exercise goes to the end of the list: bring it into view.
    var knownCount by remember { mutableIntStateOf(exercises.size) }
    LaunchedEffect(exercises.size) {
        if (exercises.size > knownCount) listState.animateScrollToItem(exercises.lastIndex)
        knownCount = exercises.size
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        state = listState,
        // Bottom room so that the "add" button never hides the actions of the last card.
        contentPadding = PaddingValues(start = ListPadding, top = ListPadding, end = ListPadding, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(ListSpacing),
    ) {
        itemsIndexed(exercises, key = { _, exercise -> exercise.id }) { index, exercise ->
            EditCard(
                exercise = exercise,
                canMoveUp = index > 0,
                canMoveDown = index < exercises.lastIndex,
                onMove = { offset -> onMove(exercise.id, offset) },
                onEdit = { editingId = exercise.id },
                onDelete = { deletingId = exercise.id },
                modifier = Modifier.animateItem().listItemWidth(),
            )
        }
    }

    exercises.firstOrNull { it.id == editingId }?.let { exercise ->
        ExerciseDialog(
            exercise = exercise,
            onConfirm = { draft ->
                editingId = null
                onUpdate(exercise.id, draft)
            },
            onDismiss = { editingId = null },
        )
    }
    exercises.firstOrNull { it.id == deletingId }?.let { exercise ->
        AlertDialog(
            onDismissRequest = { deletingId = null },
            title = { Text(stringResource(R.string.delete_title, exercise.name)) },
            text = { Text(stringResource(R.string.delete_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deletingId = null
                        onDelete(exercise.id)
                    },
                ) {
                    Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deletingId = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun EditCard(
    exercise: Exercise,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onMove: (offset: Int) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(start = CardPadding, top = CardPadding, end = CardPadding)) {
            Text(
                text = exercise.name,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = stringResource(R.string.sets_reps, exercise.sets, exercise.reps),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // The actions sit on their own row: next to the name they would squeeze it on a narrow screen.
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            IconButton(onClick = { onMove(-1) }, enabled = canMoveUp) {
                Icon(painterResource(R.drawable.ic_arrow_up), stringResource(R.string.move_up, exercise.name))
            }
            IconButton(onClick = { onMove(1) }, enabled = canMoveDown) {
                Icon(painterResource(R.drawable.ic_arrow_down), stringResource(R.string.move_down, exercise.name))
            }
            Spacer(Modifier.weight(1f))
            IconButton(onClick = onEdit) {
                Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.edit_exercise, exercise.name))
            }
            IconButton(onClick = onDelete) {
                Icon(painterResource(R.drawable.ic_delete), stringResource(R.string.delete_exercise, exercise.name))
            }
        }
    }
}

/** Creates an exercise ([exercise] is null) or edits one. Only a valid draft can be confirmed. */
@Composable
fun ExerciseDialog(exercise: Exercise?, onConfirm: (ExerciseDraft) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf(exercise?.name.orEmpty()) }
    var sets by rememberSaveable { mutableStateOf(exercise?.sets?.toString().orEmpty()) }
    var reps by rememberSaveable { mutableStateOf(exercise?.reps.orEmpty()) }
    var step by rememberSaveable { mutableStateOf(formatKg(exercise?.stepKg ?: Limits.DEFAULT_STEP_KG)) }
    var startWeight by rememberSaveable { mutableStateOf("") }

    // Anything unreadable becomes a value that the draft itself reports as invalid.
    val draft = ExerciseDraft(
        name = name,
        sets = sets.toIntOrNull() ?: 0,
        reps = reps,
        stepKg = parseKg(step) ?: Double.NaN,
        weightKg = if (startWeight.isEmpty()) null else parseKg(startWeight) ?: Double.NaN,
    )
    val invalid = draft.invalidFields()
    val isNew = exercise == null
    val focusRequester = remember { FocusRequester() }
    // The keyboard hides the dialog buttons on a small screen: its own "done" key confirms too.
    val submit = KeyboardActions(onDone = { if (invalid.isEmpty()) onConfirm(draft) })

    val next = ImeAction.Next
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (isNew) R.string.exercise_new_title else R.string.exercise_edit_title)) },
        text = {
            // Scrolls: with the keyboard open, the form is taller than what is left of a small screen.
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                // A new exercise starts with its name; requested from inside the dialog, once the field exists.
                if (isNew) LaunchedEffect(Unit) { focusRequester.requestFocus() }
                DraftField(
                    value = name,
                    onValueChange = { name = it },
                    label = stringResource(R.string.field_name),
                    // An empty field is not shown in red, the disabled button says enough.
                    error = stringResource(R.string.error_length, Limits.MAX_NAME_LENGTH)
                        .takeIf { name.isNotEmpty() && ExerciseDraft.Field.NAME in invalid },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = next),
                    modifier = Modifier.focusRequester(focusRequester),
                )
                val half = Modifier.weight(1f)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DraftField(
                        value = sets,
                        onValueChange = { if (isIntInput(it)) sets = it },
                        label = stringResource(R.string.field_sets),
                        error = stringResource(R.string.error_int_range, Limits.MIN_SETS, Limits.MAX_SETS)
                            .takeIf { sets.isNotEmpty() && ExerciseDraft.Field.SETS in invalid },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = next),
                        modifier = half,
                    )
                    DraftField(
                        value = reps,
                        onValueChange = { reps = it },
                        label = stringResource(R.string.field_reps),
                        placeholder = stringResource(R.string.field_reps_example),
                        error = stringResource(R.string.error_length, Limits.MAX_REPS_LENGTH)
                            .takeIf { reps.isNotEmpty() && ExerciseDraft.Field.REPS in invalid },
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = next),
                        modifier = half,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    DraftField(
                        value = step,
                        onValueChange = { if (isDecimalInput(it)) step = it },
                        label = stringResource(R.string.field_step),
                        error = stringResource(
                            R.string.error_kg_range,
                            formatKg(Limits.MIN_STEP_KG),
                            formatKg(Limits.MAX_STEP_KG),
                        ).takeIf { step.isNotEmpty() && ExerciseDraft.Field.STEP in invalid },
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Decimal,
                            imeAction = if (isNew) next else ImeAction.Done,
                        ),
                        keyboardActions = submit,
                        modifier = half,
                    )
                    // Only at creation: afterwards the load comes from the sessions.
                    if (isNew) {
                        DraftField(
                            value = startWeight,
                            onValueChange = { if (isDecimalInput(it)) startWeight = it },
                            label = stringResource(R.string.field_start_weight),
                            hint = stringResource(R.string.field_optional),
                            error = stringResource(R.string.error_kg_range, formatKg(0.0), formatKg(Limits.MAX_WEIGHT_KG))
                                .takeIf { ExerciseDraft.Field.WEIGHT in invalid },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                            keyboardActions = submit,
                            modifier = half,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(draft) }, enabled = invalid.isEmpty()) {
                Text(stringResource(if (isNew) R.string.action_add else R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** One single-line field of the exercise form; [error] is its message when the value is invalid. */
// The supporting line only exists when there is something to say, to keep the form short.
@Composable
private fun DraftField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    error: String?,
    keyboardOptions: KeyboardOptions,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    hint: String? = null,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier.fillMaxWidth(),
        label = { Text(label) },
        placeholder = placeholder?.let { { Text(it) } },
        supportingText = (error ?: hint)?.let { { Text(it) } },
        isError = error != null,
        keyboardOptions = keyboardOptions,
        keyboardActions = keyboardActions,
        singleLine = true,
    )
}
