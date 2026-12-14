package com.torchons.app.ui.taskdetail

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.QuestionMark
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.torchons.app.R
import com.torchons.app.data.model.RecurrenceTypes
import com.torchons.app.data.model.Task

/* The two banners above the task page's cards, moved out of TaskDetailScreen on 2026-12-14. */

/** « Pour tout le foyer » / « Pour Alice »: who the task concerns. */
@Composable
internal fun AssignedBanner(label: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.secondaryContainer)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            imageVector = Icons.Default.Person,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.size(18.dp),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

/** The votes I still owe on this task: frequency (votable rules only), affinity, effort. */
@Composable
internal fun missingVotes(task: Task, uiState: TaskDetailUiState, currentUserId: String?): List<String> {
    val freqMissing = RecurrenceTypes.isVotable(task.recurrenceRule) && uiState.frequencyVotes?.myDaysPerMonth == null
    val affMissing = uiState.ratings.firstOrNull { it.userId == currentUserId }?.affinity == null
    val effortMissing = uiState.effortVotes?.myPoints == null
    val missingFreq = stringResource(R.string.task_detail_missing_frequency)
    val missingAff = stringResource(R.string.task_detail_missing_affinity)
    val missingEff = stringResource(R.string.task_detail_missing_effort)
    return buildList {
        if (freqMissing) add(missingFreq)
        if (affMissing) add(missingAff)
        if (effortMissing) add(missingEff)
    }
}

/** « Tu n'as pas voté … » — a tap opens the rating dialog (it skips what is already voted). */
@Composable
internal fun MissingVotesBanner(missing: List<String>, onClick: () -> Unit) {
    val touchLabel = pluralStringResource(R.plurals.task_detail_no_vote_touch, missing.size.coerceAtLeast(1))
    val label = if (missing.size == 1) stringResource(R.string.task_detail_no_vote_one_format, missing[0])
    else stringResource(R.string.task_detail_no_vote_many)
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
    ) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = Icons.Default.QuestionMark,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
                Text(
                    text = touchLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        }
    }
}
