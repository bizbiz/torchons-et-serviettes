package com.torchons.app.ui.common

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/** One choice of a [FittingSegmentedRow]: its full label, and the short one used when space runs out. */
data class SegmentChoice(val full: String, val short: String = full)

// Fitting levels, tried in order at every layout pass.
private const val FULL_WITH_ICON = 0
private const val FULL_NO_ICON = 1
private const val SHORT_NO_ICON = 2

/**
 * A single-choice segmented row that never breaks a label in the middle of a word.
 *
 * Labels are judged on the real layout, not on guessed paddings. At each layout pass the row is
 * composed and measured level by level: full labels with the check icon, then full labels
 * without it, then short labels. The first level where no label wraps is the one placed, so the
 * choice is a function of the current width and font scale, with no state carried between frames.
 * The full label stays the accessibility description.
 */
@Composable
fun FittingSegmentedRow(
    choices: List<SegmentChoice>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    // wraps[level][idx]: did that label wrap at its last layout? Text calls onTextLayout during
    // its own measure, and only when its layout changes: the last value stays the right one.
    val wraps = remember(choices.size) { Array(3) { BooleanArray(choices.size) } }
    SubcomposeLayout(modifier = modifier.fillMaxWidth()) { constraints ->
        var placeable: Placeable? = null
        for (level in FULL_WITH_ICON..SHORT_NO_ICON) {
            val measured = subcompose(level) {
                SegmentRow(choices, selectedIndex, onSelect, enabled, level) { idx, wrapped ->
                    wraps[level][idx] = wrapped
                }
            }.map { it.measure(constraints) }.first()
            if (level == SHORT_NO_ICON || wraps[level].none { it }) {
                placeable = measured
                break
            }
        }
        val p = placeable!!
        layout(p.width, p.height) { p.placeRelative(0, 0) }
    }
}

@Composable
private fun SegmentRow(
    choices: List<SegmentChoice>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    enabled: Boolean,
    level: Int,
    onWrap: (Int, Boolean) -> Unit,
) {
    val short = level == SHORT_NO_ICON
    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
        choices.forEachIndexed { idx, choice ->
            val selected = idx == selectedIndex
            SegmentedButton(
                selected = selected,
                onClick = { onSelect(idx) },
                shape = SegmentedButtonDefaults.itemShape(idx, choices.size),
                enabled = enabled,
                modifier = Modifier.semantics { contentDescription = choice.full },
                icon = { if (level == FULL_WITH_ICON) SegmentedButtonDefaults.Icon(selected) },
            ) {
                Text(
                    text = if (short) choice.short else choice.full,
                    maxLines = if (short) 1 else 2,
                    overflow = TextOverflow.Ellipsis,
                    onTextLayout = { r -> onWrap(idx, r.lineCount > 1 || r.hasVisualOverflow) },
                )
            }
        }
    }
}

/**
 * A line of text with an action at its end, as in the "+ d'info" vote rows. When the action
 * leaves the text less room than its longest word (or less than 40 % of the line), the action
 * moves under the text, aligned to the end, instead of squeezing it to a letter per line.
 */
@Composable
fun TextWithTrailingAction(
    text: @Composable () -> Unit,
    action: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    Layout(contents = listOf(text, action), modifier = modifier.fillMaxWidth()) { (textM, actionM), c ->
        val gap = 8.dp.roundToPx()
        val width = c.maxWidth
        val actionP = actionM.first().measure(Constraints(maxWidth = width))
        val textMeasurable = textM.first()
        val room = width - actionP.width - gap
        val sideBySide = room >= textMeasurable.minIntrinsicWidth(Constraints.Infinity) &&
            room >= width * 2 / 5
        if (sideBySide) {
            val textP = textMeasurable.measure(Constraints(maxWidth = room))
            val height = maxOf(textP.height, actionP.height)
            layout(width, height) {
                textP.placeRelative(0, (height - textP.height) / 2)
                actionP.placeRelative(width - actionP.width, (height - actionP.height) / 2)
            }
        } else {
            val textP = textMeasurable.measure(Constraints(maxWidth = width))
            layout(width, textP.height + gap + actionP.height) {
                textP.placeRelative(0, 0)
                actionP.placeRelative(width - actionP.width, textP.height + gap)
            }
        }
    }
}
