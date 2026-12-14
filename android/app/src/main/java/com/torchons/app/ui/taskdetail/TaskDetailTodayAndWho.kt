package com.torchons.app.ui.taskdetail

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.torchons.app.R
import com.torchons.app.core.today.handOffRecipients
import com.torchons.app.ui.today.TodayActionDialogs
import com.torchons.app.ui.today.TodayActionState
import com.torchons.app.ui.today.todayCardState
import com.torchons.app.util.TaskUrgencyCalculator

/*
 * The task page's « Confier » button (docs/plans/a-faire-aujourdhui.md), kept out of
 * TaskDetailScreen, which is at its size cap. Since 2026-12-14 the page validates with the home
 * card's two buttons (ui/home/CompletionButtons.kt): the « Date + Qui » dialog it used is gone.
 */

/** The state dot and label of the task page: grey instead of green for a task without cadence. */
@Composable
internal fun taskPageStateColor(
    state: com.torchons.app.util.TaskUrgencyCalculator.State,
    rule: com.torchons.app.data.model.RecurrenceRule?,
): Color = com.torchons.app.ui.common.taskStateColor(state, com.torchons.app.ui.common.hasNoCadence(rule))

/**
 * « Confier à Loriane » (one other member: a tap hands it), « Confier à… » (several: a tap asks
 * whom), red « Confiée à X » once handed. Nothing when the household switched the feature off,
 * or nobody else sees the task.
 */
@Composable
internal fun TaskDetailTodayButton(
    viewModel: TaskDetailViewModel,
    currentUserId: String,
    actions: TodayActionState,
    modifier: Modifier = Modifier,
) {
    val uiState by viewModel.uiState.collectAsState()
    val delegations by viewModel.today.byTask.collectAsState()
    val task = uiState.task ?: return
    val res = LocalContext.current.resources
    val delegation = delegations[task.id]
    val state = todayCardState(res, task.assignedToIds, delegation, uiState.userNames, currentUserId) ?: return
    TodayActionDialogs(
        state = actions,
        titleOf = { task.title },
        names = uiState.userNames,
        me = currentUserId,
        onHand = viewModel.today::hand,
    )
    val recipients = handOffRecipients(task.assignedToIds, uiState.userNames.keys.toList(), currentUserId)
    val label = state.line ?: when (recipients.size) {
        1 -> stringResource(R.string.task_detail_hand_to_format, uiState.userNames[recipients.single()] ?: "?")
        else -> stringResource(R.string.task_detail_hand_to_pick)
    }
    OutlinedButton(
        onClick = {
            actions.onTaskTap(
                task.id, task.assignedToIds, delegation, uiState.userNames.keys.toList(), currentUserId,
                viewModel.today,
            )
        },
        modifier = modifier,
        colors = if (state.lit) {
            ButtonDefaults.outlinedButtonColors(
                containerColor = TaskUrgencyCalculator.ROUGE,
                contentColor = Color.White,
            )
        } else {
            ButtonDefaults.outlinedButtonColors()
        },
    ) {
        Text("!", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Spacer(modifier = Modifier.width(6.dp))
        Text(label, maxLines = 2)
    }
}
