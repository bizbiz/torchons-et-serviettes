package com.torchons.app.ui.taskdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.torchons.app.R
import com.torchons.app.data.model.CompletionPreview
import com.torchons.app.data.model.RecurrenceTypes
import com.torchons.app.data.model.Task
import com.torchons.app.data.model.TaskContextRef

/*
 * The two cards at the top of the task page, simplified on 2026-12-14 (mock-up validated by
 * Quentin): the state with the points the task earns, then one line per section, each with an ⓘ
 * that explains and a pencil that edits only that section. The vote details (who voted what)
 * moved into the ⓘ dialogs.
 */

private val BonusGreen = Color(0xFF2E7D32)
private val MalusOrange = Color(0xFFEF6C00)

/**
 * State dot + countdown (+ [headlineInfo], the ⓘ explaining the points), then the points of the
 * selected day ([preview] null = unknown).
 */
@Composable
internal fun TaskStateCard(
    stateColor: Color,
    headline: String,
    preview: CompletionPreview?,
    headlineInfo: (@Composable () -> Unit)? = null,
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(modifier = Modifier.size(14.dp).clip(CircleShape).background(stateColor))
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = headline,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = stateColor,
                )
                if (headlineInfo != null) {
                    Spacer(modifier = Modifier.width(8.dp))
                    headlineInfo()
                }
            }
            if (preview != null) {
                Spacer(modifier = Modifier.height(6.dp))
                PreviewPointsLine(preview)
            }
        }
    }
}

/** « 💰 3 pts  🔥 +1 pt bonus retard », or the early malus. */
@Composable
private fun PreviewPointsLine(preview: CompletionPreview) {
    val delta = preview.finalPoints - preview.basePoints
    val color = when {
        delta > 0 -> BonusGreen
        delta < 0 -> MalusOrange
        else -> MaterialTheme.colorScheme.onSurface
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text = "💰 ", style = MaterialTheme.typography.bodyMedium)
        Text(
            text = pluralStringResource(
                R.plurals.suggestion_predicted_points, preview.finalPoints, preview.finalPoints,
            ),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Bold,
            color = color,
        )
        val deltaText = when {
            delta > 0 -> pluralStringResource(R.plurals.suggestion_bonus_delta_points, delta, delta)
            delta < 0 -> pluralStringResource(R.plurals.suggestion_malus_delta_points, -delta, -delta)
            else -> null
        }
        if (deltaText != null) {
            Spacer(Modifier.width(8.dp))
            Text(text = deltaText, style = MaterialTheme.typography.labelMedium, color = color)
        }
    }
}

/** Description, contexts, effort & affinity, frequency, tolerance: one line each. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskInfoCard(
    task: Task,
    uiState: TaskDetailUiState,
    currentUserId: String?,
    isCurrentUserAssigned: Boolean,
    viewModel: TaskDetailViewModel,
    onEdit: (String) -> Unit,
) {
    var editingTolerance by remember { mutableStateOf(false) }
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
    ) {
        Column(modifier = Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 12.dp)) {
            if (!task.description.isNullOrBlank()) {
                SectionHeader(stringResource(R.string.task_detail_section_description))
                Text(
                    task.description,
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.padding(end = 12.dp),
                )
                SectionDivider()
            }

            if (task.contexts.isNotEmpty()) {
                SectionHeader(
                    title = stringResource(R.string.task_detail_section_room),
                    onEdit = { onEdit(task.id) },
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.padding(end = 12.dp),
                ) {
                    task.contexts.forEach { ContextPill(it) }
                }
                SectionDivider()
            }

            EffortAffinitySection(uiState, currentUserId, isCurrentUserAssigned, viewModel)
            SectionDivider()

            if (task.recurrenceRule != null) {
                FrequencySection(task, uiState, isCurrentUserAssigned, viewModel, onEdit)
                SectionDivider()
            }

            SectionHeader(
                title = stringResource(R.string.task_detail_section_tolerance),
                infoText = com.torchons.app.ui.common.toleranceInfoText(),
                onEdit = { editingTolerance = true },
            )
            Text(text = toleranceLabel(task.tolerance), style = MaterialTheme.typography.bodyLarge)
        }
    }
    if (editingTolerance) {
        ToleranceDialog(
            current = task.tolerance,
            onSelect = { viewModel.updateTolerance(it); editingTolerance = false },
            onDismiss = { editingTolerance = false },
        )
    }
}

/**
 * « Tous les 1 semaine »: the ⓘ shows who voted what; the pencil votes on a votable rule and
 * opens the edit page otherwise (calendar, one-off rules have no vote).
 */
@Composable
private fun FrequencySection(
    task: Task,
    uiState: TaskDetailUiState,
    isCurrentUserAssigned: Boolean,
    viewModel: TaskDetailViewModel,
    onEdit: (String) -> Unit,
) {
    val rule = task.recurrenceRule ?: return
    val votable = RecurrenceTypes.isVotable(rule)
    SectionHeader(
        title = stringResource(R.string.task_detail_section_frequency),
        onInfo = if (votable && uiState.frequencyVotes != null) {
            { viewModel.openFrequencyInfo() }
        } else null,
        infoText = stringResource(R.string.help_task_detail_4_text),
        onEdit = when {
            votable && isCurrentUserAssigned -> ({ viewModel.openFrequencyVoteDialog() })
            votable -> null
            else -> ({ onEdit(task.id) })
        },
    )
    Text(text = formatRecurrence(rule, task.inferredIntervalDays), style = MaterialTheme.typography.bodyLarge)
}

/** « ⏱ 10 min    ♥ Mon affinité 4/10 »: the household's effort and my own affinity only. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EffortAffinitySection(
    uiState: TaskDetailUiState,
    currentUserId: String?,
    isCurrentUserAssigned: Boolean,
    viewModel: TaskDetailViewModel,
) {
    SectionHeader(
        title = stringResource(R.string.task_detail_section_effort_affinity),
        onInfo = { viewModel.openVotesPage() },
        onEdit = if (isCurrentUserAssigned) ({ viewModel.openVotesPage() }) else null,
    )
    val myAffinity = uiState.ratings.firstOrNull { it.userId == currentUserId }?.affinity
    FlowRow(horizontalArrangement = Arrangement.spacedBy(20.dp), modifier = Modifier.padding(end = 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Default.Timer, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            Text(
                text = uiState.avgEffortTimeMin?.let { formatMinutes(it) }
                    ?: stringResource(R.string.task_detail_no_value_dash),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.clickable { viewModel.openVotesPage() },
        ) {
            Icon(Icons.Default.Favorite, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.width(6.dp))
            Text(
                text = if (myAffinity != null) stringResource(R.string.task_detail_my_affinity_format, myAffinity)
                else stringResource(R.string.task_detail_my_affinity_none),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
    }
}

/**
 * A section title, its ⓘ and its pencil. The ⓘ opens [onInfo] when given (the vote details),
 * otherwise a plain explanation [infoText]; no ⓘ when neither is given.
 */
@Composable
private fun SectionHeader(
    title: String,
    onInfo: (() -> Unit)? = null,
    infoText: String? = null,
    onEdit: (() -> Unit)? = null,
) {
    var showInfo by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().height(48.dp)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (onInfo != null || infoText != null) {
            IconButton(onClick = { if (onInfo != null) onInfo() else showInfo = true }) {
                Icon(
                    Icons.Outlined.Info,
                    contentDescription = stringResource(R.string.task_detail_section_info_cd, title),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(18.dp),
                )
            }
        }
        Spacer(Modifier.weight(1f))
        if (onEdit != null) {
            IconButton(onClick = onEdit) {
                Icon(
                    Icons.Default.Edit,
                    contentDescription = stringResource(R.string.task_detail_section_edit_cd, title),
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
    if (showInfo && infoText != null) {
        AlertDialog(
            onDismissRequest = { showInfo = false },
            title = { Text(title) },
            text = { Text(infoText) },
            confirmButton = {
                TextButton(onClick = { showInfo = false }) { Text(stringResource(R.string.common_understood_excl)) }
            },
        )
    }
}

@Composable
private fun SectionDivider() {
    Spacer(modifier = Modifier.height(12.dp))
    HorizontalDivider(modifier = Modifier.padding(end = 12.dp))
}

@Composable
private fun ContextPill(context: TaskContextRef) {
    val label = if (!context.emoji.isNullOrBlank()) "${context.emoji} ${context.name}" else context.name
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSecondaryContainer)
    }
}

private val TOLERANCES = listOf("STRICT", "NORMAL", "SOUPLE")

@Composable
private fun toleranceLabel(tolerance: String): String = when (tolerance) {
    "STRICT" -> stringResource(R.string.task_tolerance_strict)
    "NORMAL" -> stringResource(R.string.task_tolerance_normal)
    "SOUPLE" -> stringResource(R.string.task_tolerance_souple)
    else -> tolerance
}

/** Strict / Normal / Souple: a tap saves and closes. */
@Composable
private fun ToleranceDialog(current: String, onSelect: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.task_detail_section_tolerance)) },
        text = {
            Column {
                TOLERANCES.forEach { value ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .selectable(selected = value == current, role = Role.RadioButton) { onSelect(value) },
                    ) {
                        RadioButton(selected = value == current, onClick = null)
                        Spacer(Modifier.width(12.dp))
                        Text(toleranceLabel(value), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_cancel)) }
        },
    )
}
