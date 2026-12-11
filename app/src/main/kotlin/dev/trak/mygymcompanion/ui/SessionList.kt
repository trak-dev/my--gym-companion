package dev.trak.mygymcompanion.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.trak.mygymcompanion.R
import dev.trak.mygymcompanion.core.Exercise
import dev.trak.mygymcompanion.core.Feel
import dev.trak.mygymcompanion.core.Limits
import dev.trak.mygymcompanion.core.currentWeightKg
import dev.trak.mygymcompanion.core.previousLog
import dev.trak.mygymcompanion.core.todayLog
import java.time.LocalDate

/** Left to right: the way the load moves. */
private val FEEL_OPTIONS = listOf(Feel.DOWN, Feel.KEEP, Feel.UP)

@get:DrawableRes
private val Feel.icon: Int
    get() = when (this) {
        Feel.UP -> R.drawable.ic_arrow_up
        Feel.KEEP -> R.drawable.ic_equals
        Feel.DOWN -> R.drawable.ic_arrow_down
    }

/** The day's exercises during a session: what was done last time, and today's entry. */
@Composable
fun SessionList(
    exercises: List<Exercise>,
    today: LocalDate,
    listState: LazyListState,
    onStepWeight: (exerciseId: String, steps: Int) -> Unit,
    onSetWeight: (exerciseId: String, weightKg: Double) -> Unit,
    onSetFeel: (exerciseId: String, feel: Feel?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var typingWeightFor by rememberSaveable { mutableStateOf<String?>(null) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        state = listState,
        contentPadding = PaddingValues(ListPadding),
        verticalArrangement = Arrangement.spacedBy(ListSpacing),
    ) {
        items(exercises, key = { it.id }) { exercise ->
            SessionCard(
                exercise = exercise,
                today = today,
                onStep = { steps -> onStepWeight(exercise.id, steps) },
                onTypeWeight = { typingWeightFor = exercise.id },
                onFeel = { feel -> onSetFeel(exercise.id, feel) },
                modifier = Modifier.listItemWidth().animateItem(),
            )
        }
    }

    exercises.firstOrNull { it.id == typingWeightFor }?.let { exercise ->
        WeightDialog(
            exerciseName = exercise.name,
            initialKg = exercise.currentWeightKg(today),
            onConfirm = { weightKg ->
                typingWeightFor = null
                onSetWeight(exercise.id, weightKg)
            },
            onDismiss = { typingWeightFor = null },
        )
    }
}

@Composable
private fun SessionCard(
    exercise: Exercise,
    today: LocalDate,
    onStep: (Int) -> Unit,
    onTypeWeight: () -> Unit,
    onFeel: (Feel?) -> Unit,
    modifier: Modifier = Modifier,
) {
    val todayFeel = exercise.todayLog(today)?.feel
    val done = todayFeel != null
    val colors = MaterialTheme.colorScheme
    // A done card takes a light tint of the primary container, so what remains stands out.
    val container = if (done) {
        colors.primaryContainer.copy(alpha = 0.45f).compositeOver(colors.surfaceContainerLow)
    } else {
        colors.surfaceContainerHigh
    }
    Card(modifier = modifier, colors = CardDefaults.cardColors(containerColor = container)) {
        Column(Modifier.padding(CardPadding), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (done) {
                            Icon(
                                painter = painterResource(R.drawable.ic_check),
                                contentDescription = stringResource(R.string.exercise_done),
                                modifier = Modifier.size(20.dp),
                                tint = colors.primary,
                            )
                        }
                        Text(
                            text = exercise.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = stringResource(R.string.sets_reps, exercise.sets, exercise.reps),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurfaceVariant,
                    )
                }
                PreviousSession(exercise, today)
            }
            SideBySideOrStacked(spacing = 8.dp) {
                WeightStepper(
                    weightKg = exercise.currentWeightKg(today),
                    stepKg = exercise.stepKg,
                    onStep = onStep,
                    onTypeWeight = onTypeWeight,
                )
                NextSessionChoice(feel = todayFeel, onFeel = onFeel)
            }
        }
    }
}

/** Last session's load and date, and the decision taken then as a badge; else where to start from. */
@Composable
private fun PreviousSession(exercise: Exercise, today: LocalDate) {
    val previous = exercise.previousLog(today)
    val startKg = exercise.baseWeightKg
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    when {
        previous != null -> Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(horizontalAlignment = Alignment.End) {
                Text(kgText(previous.weightKg), style = MaterialTheme.typography.titleMedium, maxLines = 1)
                Text(
                    text = formatLogDate(previous.date, today),
                    style = MaterialTheme.typography.labelMedium,
                    color = muted,
                    maxLines = 1,
                )
            }
            previous.feel?.let { FeelBadge(it) }
        }

        else -> Text(
            text = if (startKg != null) {
                stringResource(R.string.previous_start, kgText(startKg))
            } else {
                stringResource(R.string.previous_none)
            },
            modifier = Modifier.widthIn(max = 132.dp),
            style = MaterialTheme.typography.bodyMedium,
            color = muted,
            textAlign = TextAlign.End,
        )
    }
}

/** What was decided at the previous session, readable at a glance: a glyph on its own colour. */
@Composable
private fun FeelBadge(feel: Feel) {
    val colors = feelColors(feel)
    Box(Modifier.size(40.dp).background(colors.container, CircleShape), contentAlignment = Alignment.Center) {
        Icon(
            painter = painterResource(feel.icon),
            contentDescription = stringResource(
                when (feel) {
                    Feel.UP -> R.string.previous_feel_up
                    Feel.KEEP -> R.string.previous_feel_keep
                    Feel.DOWN -> R.string.previous_feel_down
                },
            ),
            modifier = Modifier.size(26.dp),
            tint = colors.content,
        )
    }
}

/** Minus, today's load (tap to type an exact value), plus. */
@Composable
private fun WeightStepper(
    weightKg: Double,
    stepKg: Double,
    onStep: (Int) -> Unit,
    onTypeWeight: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val style = MaterialTheme.typography.titleLarge
    // Room for a typical long value, so that the buttons do not move as the load changes.
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val widestKg = stringResource(R.string.weight_kg, "888,8")
    val minTextWidth = remember(measurer, style, density, widestKg) {
        with(density) { measurer.measure(widestKg, style, maxLines = 1).size.width.toDp() }
    }
    val step = kgText(stepKg)
    val shape = MaterialTheme.shapes.medium

    Row(modifier, horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
        FilledTonalIconButton(onClick = { onStep(-1) }, modifier = Modifier.size(48.dp), enabled = weightKg > 0.0) {
            Icon(painterResource(R.drawable.ic_remove), stringResource(R.string.weight_decrease, step))
        }
        Box(
            modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .clip(shape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                .clickable(
                    onClickLabel = stringResource(R.string.weight_type),
                    role = Role.Button,
                    onClick = onTypeWeight,
                )
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = kgText(weightKg),
                modifier = Modifier.widthIn(min = minTextWidth),
                style = style,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
        FilledTonalIconButton(
            onClick = { onStep(1) },
            modifier = Modifier.size(48.dp),
            enabled = weightKg < Limits.MAX_WEIGHT_KG,
        ) {
            Icon(painterResource(R.drawable.ic_add), stringResource(R.string.weight_increase, step))
        }
    }
}

/** Down / keep / up for the next session; tapping the selected option clears it. */
@Composable
private fun NextSessionChoice(feel: Feel?, onFeel: (Feel?) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = stringResource(R.string.next_session),
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SingleChoiceSegmentedButtonRow {
            FEEL_OPTIONS.forEachIndexed { index, option ->
                val selected = feel == option
                val colors = feelColors(option)
                SegmentedButton(
                    selected = selected,
                    onClick = { onFeel(if (selected) null else option) },
                    shape = SegmentedButtonDefaults.itemShape(index, FEEL_OPTIONS.size),
                    colors = SegmentedButtonDefaults.colors(
                        activeContainerColor = colors.container,
                        activeContentColor = colors.content,
                    ),
                    // Icon only: no check mark slot, and no more side padding than the glyph needs.
                    contentPadding = PaddingValues(horizontal = 4.dp),
                    icon = {},
                ) {
                    Icon(painterResource(option.icon), stringResource(option.choiceLabel))
                }
            }
        }
    }
}

@get:StringRes
private val Feel.choiceLabel: Int
    get() = when (this) {
        Feel.UP -> R.string.feel_up
        Feel.KEEP -> R.string.feel_keep
        Feel.DOWN -> R.string.feel_down
    }

/**
 * Two children side by side (first at the start, second at the end) when both fit at their
 * preferred width, otherwise one above the other, each on the full width. Nothing is ever shrunk.
 */
@Composable
private fun SideBySideOrStacked(spacing: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { measurables, constraints ->
        val (first, second) = measurables
        val gap = spacing.roundToPx()
        val width = constraints.maxWidth
        val firstWidth = first.maxIntrinsicWidth(constraints.maxHeight)
        val secondWidth = second.maxIntrinsicWidth(constraints.maxHeight)
        if (firstWidth + gap + secondWidth <= width) {
            val start = first.measure(Constraints.fixedWidth(firstWidth))
            val end = second.measure(Constraints.fixedWidth(secondWidth))
            val height = maxOf(start.height, end.height)
            layout(width, height) {
                start.placeRelative(0, (height - start.height) / 2)
                end.placeRelative(width - end.width, (height - end.height) / 2)
            }
        } else {
            val top = first.measure(Constraints.fixedWidth(width))
            val bottom = second.measure(Constraints.fixedWidth(width))
            layout(width, top.height + gap + bottom.height) {
                top.placeRelative(0, 0)
                bottom.placeRelative(0, top.height + gap)
            }
        }
    }
}

/** Typing an exact load, with a comma or a dot. */
@Composable
private fun WeightDialog(
    exerciseName: String,
    initialKg: Double,
    onConfirm: (Double) -> Unit,
    onDismiss: () -> Unit,
) {
    // Starts fully selected: typing replaces the value.
    var field by rememberSaveable(stateSaver = TextFieldValue.Saver) {
        val text = formatKg(initialKg)
        mutableStateOf(TextFieldValue(text, TextRange(0, text.length)))
    }
    val weightKg = parseKg(field.text)?.takeIf { it <= Limits.MAX_WEIGHT_KG }
    val focusRequester = remember { FocusRequester() }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(exerciseName, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            // Requested from inside the dialog, once the field exists.
            LaunchedEffect(Unit) { focusRequester.requestFocus() }
            OutlinedTextField(
                value = field,
                onValueChange = { if (isDecimalInput(it.text)) field = it },
                modifier = Modifier.focusRequester(focusRequester),
                label = { Text(stringResource(R.string.weight_today)) },
                suffix = { Text(stringResource(R.string.unit_kg)) },
                supportingText = {
                    Text(stringResource(R.string.error_kg_range, formatKg(0.0), formatKg(Limits.MAX_WEIGHT_KG)))
                },
                isError = field.text.isNotEmpty() && weightKg == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { weightKg?.let(onConfirm) }),
                singleLine = true,
            )
        },
        confirmButton = {
            TextButton(onClick = { weightKg?.let(onConfirm) }, enabled = weightKg != null) {
                Text(stringResource(R.string.action_ok))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
