package com.torchons.app.ui.taskdetail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.torchons.app.R
import com.torchons.app.ui.common.Modules
import com.torchons.app.ui.common.PrimaryTopBar
import com.torchons.app.ui.common.RevoteNotice
import com.torchons.app.ui.common.RevoteStatusLine
import com.torchons.app.ui.common.effortPointsToTime
import com.torchons.app.ui.common.moduleEnabled
import kotlin.math.roundToInt

/**
 * « Effort & affinité »: the votes of everybody on one task, my two sliders, and what my effort
 * does to the task's points. Replaces the three windows (effort info, affinity info, rating
 * dialog) the task page used to open. Shares the task page's [TaskDetailViewModel]. Not assigned:
 * read only. Save sends only the vote that changed, and never touches the frequency.
 */
@Composable
internal fun EffortAffinityPage(
    uiState: TaskDetailUiState,
    currentUserId: String?,
    gamificationVisible: Boolean,
    viewModel: TaskDetailViewModel,
    revoteViewModel: RevoteFeedbackViewModel = hiltViewModel(),
) {
    val task = uiState.task ?: return
    BackHandler { viewModel.dismissVotesPage() }
    val rows = voteRows(task.assignedToIds, uiState.userNames, currentUserId, uiState.ratings, uiState.effortVotes)
    val mine = rows.firstOrNull { it.isMe }
    // A null draft = slider not moved: nothing to send, and an unvoted slider rests on the default.
    var draftEffort by remember { mutableStateOf<Int?>(null) }
    var draftAffinity by remember { mutableStateOf<Int?>(null) }
    val changes = changedVotes(mine?.affinity, mine?.effortPoints, draftAffinity, draftEffort)
    RevoteWatch(uiState, currentUserId, viewModel, revoteViewModel)

    Scaffold(
        topBar = {
            PrimaryTopBar(
                title = stringResource(R.string.effort_affinity_title),
                onBack = { viewModel.dismissVotesPage() },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(task.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(8.dp))
            EffortSection(
                rows = rows,
                draft = draftEffort,
                onDraft = { draftEffort = it },
                uiState = uiState,
                showPoints = gamificationVisible && task.assignedToIds.size > 1,
                viewModel = viewModel,
                revoteViewModel = revoteViewModel,
            )
            Spacer(Modifier.height(8.dp))
            AffinitySection(rows, draftAffinity) { draftAffinity = it }
            if (mine != null) {
                Button(
                    onClick = { viewModel.submitVotes(changes.affinity, changes.effortPoints) },
                    enabled = !changes.isEmpty,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                ) { Text(stringResource(R.string.common_save)) }
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

@Composable
private fun EffortSection(
    rows: List<VoteRow>,
    draft: Int?,
    onDraft: (Int) -> Unit,
    uiState: TaskDetailUiState,
    showPoints: Boolean,
    viewModel: TaskDetailViewModel,
    revoteViewModel: RevoteFeedbackViewModel,
) {
    val notice by revoteViewModel.notice.collectAsState()
    // A re-vote request becomes a VOTE_EFFORT prompt, never served while auto_adjust is off.
    val canAskRevote = moduleEnabled(Modules.AUTO_ADJUST)
    val requestSent = stringResource(R.string.revote_request_sent)
    val pendingIds = uiState.effortVotes?.pendingRevoteUserIds ?: emptyList()

    SectionTitle(stringResource(R.string.effort_affinity_effort_header))
    rows.forEach { row ->
        val askButton: (@Composable () -> Unit)? = if (!row.isMe && canAskRevote) {
            {
                AskButton(row.userId in pendingIds, row.effortPoints != null) {
                    revoteViewModel.request(row.userId, row.name, "effort") { viewModel.showMessage(requestSent) }
                }
            }
        } else null
        val shown = if (row.isMe) draft ?: row.effortPoints else row.effortPoints
        val notVoted = notVotedLabel(row.effortPoints, draft, row.isMe)
        VoteLine(row, shown?.let { effortPointsToTime(it) }, notVoted, askButton)
        if (row.isMe) {
            Slider(
                value = (draft ?: row.effortPoints ?: DEFAULT_EFFORT_POINTS).toFloat(),
                onValueChange = { onDraft(it.roundToInt()) },
                valueRange = 1f..12f,
                steps = 10,
            )
        }
        RevoteStatusLine(notice, row.userId)
    }
    if (showPoints) PointsLine(rows, draft)
}

@Composable
private fun AffinitySection(rows: List<VoteRow>, draft: Int?, onDraft: (Int) -> Unit) {
    SectionTitle(stringResource(R.string.effort_affinity_affinity_header))
    rows.forEach { row ->
        val shown = if (row.isMe) draft ?: row.affinity else row.affinity
        VoteLine(row, shown?.let { "$it/10" }, notVotedLabel(row.affinity, draft, row.isMe), null)
        if (row.isMe) {
            Slider(
                value = (draft ?: row.affinity ?: DEFAULT_AFFINITY).toFloat(),
                onValueChange = { onDraft(it.roundToInt()) },
                valueRange = 1f..10f,
                steps = 8,
            )
        }
    }
    Text(
        text = stringResource(R.string.effort_affinity_affinity_hint),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** « Demander à voter » / « Demander revote » / « Demande envoyée » (same labels as the old dialog). */
@Composable
private fun AskButton(pending: Boolean, hasVoted: Boolean, onClick: () -> Unit) {
    OutlinedButton(onClick = onClick, enabled = !pending) {
        Text(
            text = stringResource(
                when {
                    pending -> R.string.vote_info_button_request_pending
                    hasVoted -> R.string.vote_info_button_ask_revote
                    else -> R.string.vote_info_button_ask_to_vote
                },
            ),
            style = MaterialTheme.typography.labelSmall,
        )
    }
}

/** « pas encore voté », when [saved] holds nothing and, for me, the slider was not moved. */
@Composable
private fun notVotedLabel(saved: Int?, draft: Int?, isMe: Boolean): String? =
    if (saved == null && (!isMe || draft == null)) stringResource(R.string.effort_affinity_not_voted) else null

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

/** The name on the left, the vote (or « pas encore voté », in italic) and an optional button. */
@Composable
private fun VoteLine(row: VoteRow, value: String?, notVoted: String?, action: (@Composable () -> Unit)?) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text(
            text = if (row.isMe) stringResource(R.string.vote_info_me_label) else row.name,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = if (row.isMe) FontWeight.Bold else FontWeight.Medium,
            modifier = Modifier.weight(1f),
        )
        if (value != null) {
            Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
        } else if (notVoted != null) {
            Text(
                text = notVoted,
                style = MaterialTheme.typography.bodySmall,
                fontStyle = FontStyle.Italic,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (action != null) {
            Spacer(Modifier.padding(start = 8.dp))
            action()
        }
    }
}

/** « La tâche vaut 4 pts », or « 4 pts → 5 pts » while my slider moves it. */
@Composable
private fun PointsLine(rows: List<VoteRow>, draftEffort: Int?) {
    val line = taskPointsLine(rows, draftEffort)
    val live = line.live ?: return
    val liveText = pluralStringResource(R.plurals.suggestion_predicted_points, live, live)
    val saved = line.saved
    Text(
        text = if (saved != null && saved != live) {
            val savedText = pluralStringResource(R.plurals.suggestion_predicted_points, saved, saved)
            stringResource(R.string.effort_affinity_points_change, savedText, liveText)
        } else {
            stringResource(R.string.effort_affinity_points_line, liveText)
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** Feedback of a re-vote request while the page is open (same rules as the old info dialog). */
@Composable
private fun RevoteWatch(
    uiState: TaskDetailUiState,
    currentUserId: String?,
    viewModel: TaskDetailViewModel,
    revoteViewModel: RevoteFeedbackViewModel,
) {
    val notice: RevoteNotice? by revoteViewModel.notice.collectAsState()
    // A new status (request sent, answer received) changes who is pending: fetch the votes again.
    LaunchedEffect(notice) { if (notice != null) viewModel.refreshVotes() }
    val pendingId = uiState.effortVotes?.pendingRevoteUserIds?.firstOrNull { it != currentUserId }
    LaunchedEffect(pendingId) {
        if (pendingId != null) revoteViewModel.onPendingSeen(pendingId, uiState.userNames[pendingId] ?: "?", "effort")
    }
    DisposableEffect(Unit) { onDispose { revoteViewModel.onDialogClosed() } }
}
