package com.torchons.app.ui.taskdetail

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.hilt.navigation.compose.hiltViewModel
import com.torchons.app.R
import com.torchons.app.ui.common.FrequencyInfoDialog

/**
 * The "+ d'info" dialog of the frequency vote, with the feedback of a re-vote request: the
 * status line, and the answer when the push carrying it reaches the open dialog. The effort
 * and affinity votes have their own page now (EffortAffinityPage.kt).
 */
@Composable
fun VoteInfoDialogs(
    uiState: TaskDetailUiState,
    currentUserId: String?,
    viewModel: TaskDetailViewModel,
    revoteViewModel: RevoteFeedbackViewModel = hiltViewModel(),
) {
    val notice by revoteViewModel.notice.collectAsState()
    val task = uiState.task ?: return
    val members = task.assignedToIds.map { uid -> uid to (uiState.userNames[uid] ?: "?") }
    val requestSent = stringResource(R.string.revote_request_sent)

    // A new status (request sent, answer received) changes who is pending: fetch the votes again.
    LaunchedEffect(notice) { if (notice != null) viewModel.refreshVotes() }

    // The dialog opens on a request made earlier, still pending: wait for its answer here too.
    val freq = uiState.frequencyVotes?.takeIf { uiState.showFrequencyInfo }
    val pendingId = freq?.pendingRevoteUserIds?.firstOrNull { it != currentUserId }
    LaunchedEffect(pendingId) {
        if (pendingId == null) return@LaunchedEffect
        val name = uiState.userNames[pendingId] ?: "?"
        revoteViewModel.onPendingSeen(pendingId, name, "frequency")
    }

    if (freq != null) {
        FrequencyInfoDialog(
            state = freq,
            foyerMembers = members,
            currentUserId = currentUserId,
            onAskRevote = { uid -> ask(revoteViewModel, viewModel, uiState, uid, "frequency", requestSent) },
            onEditMyVote = {
                revoteViewModel.onDialogClosed()
                viewModel.dismissFrequencyInfo()
                viewModel.openFrequencyVoteDialog()
            },
            onDismiss = {
                revoteViewModel.onDialogClosed()
                viewModel.dismissFrequencyInfo()
            },
            revoteNotice = notice,
        )
    }
}

private fun ask(
    revote: RevoteFeedbackViewModel,
    detail: TaskDetailViewModel,
    uiState: TaskDetailUiState,
    userId: String,
    kind: String,
    sentMessage: String,
) {
    revote.request(userId, uiState.userNames[userId] ?: "?", kind) { detail.showMessage(sentMessage) }
}
