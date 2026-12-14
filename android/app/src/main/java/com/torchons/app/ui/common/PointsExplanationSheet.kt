package com.torchons.app.ui.common

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.torchons.app.R
import com.torchons.app.data.model.CompletionPreview
import com.torchons.app.util.BonusMalus

private val BonusGreen = Color(0xFF2E7D32)
private val MalusOrange = Color(0xFFEF6C00)

/**
 * What the sheet says, derived from the single-participant preview (never from the share: the
 * « together » line is its own row). Pure, so the cases are testable without a composable.
 */
internal data class PointsExplanation(
    /** Points of the task by effort: the base. */
    val taskPoints: Int,
    /** Signed gap from the base to the total: + late bonus, − early malus, 0 none. */
    val delta: Int,
    /** What the person earns alone. */
    val total: Int,
    /** First completion of a recurring task: no judgement yet, said once. */
    val firstTime: Boolean,
    /** People sharing it (≥ 2) and the points each gets, null when the line is not shown. */
    val together: Pair<Int, Int>?,
) {
    companion object {
        /**
         * [sharedCount]: the people in « Ensemble » when 2 or more are picked, else everybody
         * assigned. The « together » line needs a task that earns points and 2 people or more.
         */
        fun of(preview: CompletionPreview, sharedCount: Int): PointsExplanation {
            val earns = preview.reason != BonusMalus.PERSO && preview.basePoints > 0
            return PointsExplanation(
                taskPoints = preview.basePoints,
                delta = preview.finalPoints - preview.basePoints,
                total = preview.finalPoints,
                firstTime = preview.reason == BonusMalus.FIRST_COMPLETION,
                together = if (earns && sharedCount >= 2) {
                    sharedCount to BonusMalus.splitPoints(preview.finalPoints, sharedCount)
                } else null,
            )
        }
    }
}

/**
 * The ⓘ that opens the explanation of the points line: a bottom sheet « task points + late
 * bonus / − early malus = what you earn », or the solo message for a personal task.
 *
 * Same size and tint as the ⓘ of the solo « 0 pt » line. [soloShownElsewhere]: the home card
 * already carries its own ⓘ beside « 0 pt », so a second one would only duplicate it.
 */
@Composable
fun PointsInfoIcon(
    preview: CompletionPreview,
    sharedCount: Int,
    modifier: Modifier = Modifier,
    soloShownElsewhere: Boolean = false,
    /** Opens the votes page of this task from the effort box; null = no such button. */
    onSeeVotes: (() -> Unit)? = null,
) {
    val solo = preview.reason == BonusMalus.PERSO
    if (solo && soloShownElsewhere) return
    var open by remember { mutableStateOf(false) }
    Icon(
        imageVector = Icons.Outlined.Info,
        contentDescription = stringResource(R.string.points_sheet_info_cd),
        tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
        modifier = modifier
            .size(18.dp)
            .clickable { open = true },
    )
    if (open) {
        if (solo) SoloPointsInfoDialog(onDismiss = { open = false })
        else PointsExplanationSheet(
            explanation = PointsExplanation.of(preview, sharedCount),
            onDismiss = { open = false },
            onSeeVotes = onSeeVotes?.let { see -> { open = false; see() } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PointsExplanationSheet(
    explanation: PointsExplanation,
    onDismiss: () -> Unit,
    onSeeVotes: (() -> Unit)?,
) {
    var showEffort by remember { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.points_sheet_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )

            PointsRow(
                label = stringResource(R.string.points_sheet_task_points),
                value = pts(explanation.taskPoints),
                hint = stringResource(R.string.points_sheet_by_effort),
                onHintInfo = { showEffort = true },
            )
            AdjustmentRow(explanation)

            HorizontalDivider()
            PointsRow(
                label = stringResource(R.string.points_sheet_total_label),
                value = pts(explanation.total),
                emphasis = true,
            )

            explanation.together?.let { (people, each) ->
                Text(
                    text = togetherText(people, each),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }

            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.points_sheet_rule),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
    if (showEffort) EffortDialog(onDismiss = { showEffort = false }, onSeeVotes = onSeeVotes)
}

/** What « effort » means, opened by the ⓘ under « selon son effort », and the way to the votes. */
@Composable
private fun EffortDialog(onDismiss: () -> Unit, onSeeVotes: (() -> Unit)?) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.points_sheet_effort_title)) },
        text = { Text(stringResource(R.string.points_sheet_effort_text)) },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_understood)) }
        },
        dismissButton = onSeeVotes?.let { see ->
            { TextButton(onClick = see) { Text(stringResource(R.string.points_sheet_see_votes)) } }
        },
    )
}

/** The one line between the task points and the total: late bonus, early malus, or nothing. */
@Composable
private fun AdjustmentRow(explanation: PointsExplanation) {
    val delta = explanation.delta
    if (delta > 0) {
        PointsRow(
            label = stringResource(R.string.points_sheet_bonus_label),
            value = pluralStringResource(R.plurals.points_sheet_bonus_value, delta, delta),
            hint = stringResource(R.string.points_sheet_bonus_hint),
            color = BonusGreen,
        )
    } else if (delta < 0) {
        PointsRow(
            label = stringResource(R.string.points_sheet_malus_label),
            value = pluralStringResource(R.plurals.points_sheet_malus_value, -delta, -delta),
            hint = stringResource(R.string.points_sheet_malus_hint),
            color = MalusOrange,
        )
    } else if (explanation.firstTime) {
        Text(
            text = stringResource(R.string.points_sheet_first_time),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun pts(n: Int) = pluralStringResource(R.plurals.suggestion_predicted_points, n, n)

@Composable
private fun togetherText(people: Int, each: Int): String = when (people) {
    2 -> pluralStringResource(R.plurals.points_sheet_together_two, each, each)
    3 -> pluralStringResource(R.plurals.points_sheet_together_three, each, each)
    else -> pluralStringResource(R.plurals.points_sheet_together_many, each, people, each)
}

/** One line of the sum: label (and an optional small hint under it, with its own ⓘ) and value. */
@Composable
private fun PointsRow(
    label: String,
    value: String,
    hint: String? = null,
    onHintInfo: (() -> Unit)? = null,
    color: Color = Color.Unspecified,
    emphasis: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.Top,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = label,
                style = if (emphasis) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
                fontWeight = if (emphasis) FontWeight.Bold else FontWeight.Normal,
            )
            if (hint != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = hint,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (onHintInfo != null) {
                        Spacer(Modifier.size(4.dp))
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = stringResource(R.string.points_sheet_effort_info_cd),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                            modifier = Modifier.size(18.dp).clickable(onClick = onHintInfo),
                        )
                    }
                }
            }
        }
        Text(
            text = value,
            style = if (emphasis) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge,
            fontWeight = if (emphasis) FontWeight.Bold else FontWeight.SemiBold,
            color = color,
        )
    }
}
