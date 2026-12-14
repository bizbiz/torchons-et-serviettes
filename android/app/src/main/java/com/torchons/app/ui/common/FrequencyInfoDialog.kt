package com.torchons.app.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.torchons.app.R
import com.torchons.app.data.model.FrequencyVotesState
import com.torchons.app.util.DurationFormat
import android.content.res.Resources
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

/**
 * Modal "+ d'info" sur la frequence d'une tache (v0.28).
 *
 * Contenu (decisions design review Q9) :
 * - F1 : pedago courte sur le mecanisme du vote/consensus.
 * - G3 : ligne par voteur (nom + valeur + date) avec bouton "Modifier mon
 *   vote" (sur ma ligne) ou "Demander revote" (autres). Bouton desactive
 *   si pending (J1).
 * - H1 : lignes pour non-votants avec bouton "Demander a voter".
 * - K2 : monthly_variable -> tap pour deplier les 12 valeurs.
 *
 * @param foyerMembers liste des (user_id, display_name) du foyer assignes
 *   a la tache. Permet de calculer les non-votants.
 * @param currentUserId id de l'user courant pour distinguer "ma ligne".
 * @param onAskRevote callback pour demander a un user de revoter.
 * @param onEditMyVote callback pour ouvrir FrequencyVoteDialog.
 */
@Composable
fun FrequencyInfoDialog(
    state: FrequencyVotesState,
    foyerMembers: List<Pair<String, String>>,
    currentUserId: String?,
    onAskRevote: (targetUserId: String) -> Unit,
    onEditMyVote: () -> Unit,
    onDismiss: () -> Unit,
    /** Status of the re-vote request just made (or pending), shown under the member's row. */
    revoteNotice: RevoteNotice? = null,
) {
    // Etat local : quels votes "Selon le mois" sont deplies (cle = user_id).
    val expanded = remember { mutableStateMapOf<String, Boolean>() }

    // Set des user_ids ayant vote.
    val voterIds = buildSet {
        state.myDaysPerMonth?.let { currentUserId?.let { id -> add(id) } }
        addAll(state.others.map { it.userId })
    }
    // Without me: asking myself to vote is refused by the server (400 PROMPT_OWN_VOTE).
    val nonVoters = foyerMembers.filter { it.first !in voterIds && it.first != currentUserId }
    // A re-vote request becomes a VOTE_FREQUENCY prompt, which the server never
    // serves while auto_adjust is off: the request would stay pending forever.
    val canAskRevote = moduleEnabled(Modules.AUTO_ADJUST)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.frequency_info_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 540.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    text = stringResource(R.string.frequency_info_message) +
                        if (canAskRevote) " " + stringResource(R.string.vote_info_ask_revote_hint) else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(12.dp))

                // Mon vote (si vote)
                if (state.myDaysPerMonth != null && currentUserId != null) {
                    VoteRow(
                        name = stringResource(R.string.vote_info_me_label),
                        daysPerMonth = state.myDaysPerMonth,
                        updatedAt = state.myUpdatedAt,
                        isMe = true,
                        isExpanded = expanded[currentUserId] ?: false,
                        onToggleExpand = { expanded[currentUserId] = !(expanded[currentUserId] ?: false) },
                        actionButton = {
                            OutlinedButton(onClick = onEditMyVote) {
                                Text(
                                    stringResource(R.string.vote_info_button_edit_my),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        },
                    )
                    Spacer(Modifier.height(6.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(6.dp))
                }

                // Autres votes
                state.others.forEach { other ->
                    val isPending = other.userId in state.pendingRevoteUserIds
                    VoteRow(
                        name = other.displayName,
                        daysPerMonth = other.daysPerMonth,
                        updatedAt = other.updatedAt,
                        isMe = false,
                        isExpanded = expanded[other.userId] ?: false,
                        onToggleExpand = { expanded[other.userId] = !(expanded[other.userId] ?: false) },
                        actionButton = {
                            if (canAskRevote) OutlinedButton(
                                onClick = { onAskRevote(other.userId) },
                                enabled = !isPending,
                            ) {
                                Text(
                                    text = if (isPending) stringResource(R.string.vote_info_button_request_pending)
                                    else stringResource(R.string.vote_info_button_ask_revote),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        },
                    )
                    RevoteStatusLine(revoteNotice, other.userId)
                    Spacer(Modifier.height(6.dp))
                }

                // Non-votants
                if (nonVoters.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    HorizontalDivider()
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = stringResource(R.string.vote_info_no_votes_yet),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    nonVoters.forEach { (uid, name) ->
                        val isPending = uid in state.pendingRevoteUserIds
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = name,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(end = 8.dp),
                            )
                            Box(modifier = Modifier.width(8.dp))
                            Spacer(modifier = Modifier.weight(1f))
                            if (canAskRevote) OutlinedButton(
                                onClick = { onAskRevote(uid) },
                                enabled = !isPending,
                            ) {
                                Text(
                                    text = if (isPending) stringResource(R.string.vote_info_button_request_pending)
                                    else stringResource(R.string.vote_info_button_ask_to_vote),
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                        RevoteStatusLine(revoteNotice, uid)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.common_close)) }
        },
    )
}

@Composable
private fun VoteRow(
    name: String,
    daysPerMonth: Map<String, Int>,
    updatedAt: String?,
    isMe: Boolean,
    isExpanded: Boolean,
    onToggleExpand: () -> Unit,
    actionButton: @Composable () -> Unit,
) {
    val res = LocalContext.current.resources
    val values = daysPerMonth.values.toList()
    val isVariable = values.isNotEmpty() && values.any { it != values.first() }
    val summary = if (isVariable) stringResource(R.string.frequency_info_variable_label)
    else values.firstOrNull()?.let {
        stringResource(R.string.frequency_info_interval_format, DurationFormat.formatDaysHuman(res, it))
    } ?: stringResource(R.string.frequency_info_unknown)

    Column(modifier = Modifier.fillMaxWidth()) {
        TextWithTrailingAction(
            text = {
                Column {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (isMe) FontWeight.Bold else FontWeight.Medium,
                    )
                    Text(
                        text = summary + (formatVoteDate(res, updatedAt)?.let { " · $it" } ?: ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            action = actionButton,
        )
        if (isVariable) {
            TextButton(onClick = onToggleExpand) {
                Text(
                    text = if (isExpanded) stringResource(R.string.frequency_info_hide_months)
                    else stringResource(R.string.frequency_info_show_months),
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            if (isExpanded) {
                MonthDetailGrid(daysPerMonth)
            }
        }
    }
}

@Composable
private fun MonthDetailGrid(daysPerMonth: Map<String, Int>) {
    val labels = listOf(
        stringResource(R.string.month_short_jan),
        stringResource(R.string.month_short_feb),
        stringResource(R.string.month_short_mar),
        stringResource(R.string.month_short_apr),
        stringResource(R.string.month_short_may),
        stringResource(R.string.month_short_jun),
        stringResource(R.string.month_short_jul),
        stringResource(R.string.month_short_aug),
        stringResource(R.string.month_short_sep),
        stringResource(R.string.month_short_oct),
        stringResource(R.string.month_short_nov),
        stringResource(R.string.month_short_dec),
    )
    Column {
        // 4 colonnes x 3 rangees
        for (row in 0 until 3) {
            Row(modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                for (col in 0 until 4) {
                    val idx = row * 4 + col
                    val month = (idx + 1).toString()
                    val v = daysPerMonth[month] ?: 0
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 2.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.frequency_info_month_short_format, labels[idx], v),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(4.dp),
                        )
                    }
                }
            }
        }
    }
}

private val DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy")

/** « voté le dd/MM/yyyy », or null when the date is missing or unreadable. */
internal fun formatVoteDate(res: Resources, iso: String?): String? {
    if (iso.isNullOrBlank()) return null
    return try {
        val odt = OffsetDateTime.parse(iso)
        res.getString(R.string.vote_info_voted_on_format, odt.format(DATE_FMT))
    } catch (_: Exception) {
        null
    }
}
