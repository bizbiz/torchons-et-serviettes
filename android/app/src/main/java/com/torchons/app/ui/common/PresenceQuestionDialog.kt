package com.torchons.app.ui.common

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.torchons.app.R
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The days a RESOLVE_PRESENCE prompt asks about, as dates, oldest first. Empty when the prompt
 * carries none (the old "simplified" prompt only has a count): the caller then opens the calendar.
 */
fun presenceQuestionDays(context: Map<String, Any?>): List<LocalDate> =
    (context["uncertain_days"] as? List<*>)
        .orEmpty()
        .mapNotNull { runCatching { LocalDate.parse(it.toString()) }.getOrNull() }
        .sorted()

/** The answer payload of the prompt resolution: every day mapped to [status] ("absent"/"present"). */
fun presenceAnswer(days: List<LocalDate>, status: String): Map<String, Any?> =
    mapOf("days" to days.associate { it.toString() to status })

/**
 * « We have not seen you at home from the 3rd to the 11th: were you away? » (decision (c) of
 * 2026-12-12). Raised by the server at the opening of the app, with or without the home Wi-Fi.
 * « Away » writes the days as absent (the freeze then applies after the fact), « At home » as
 * present, « Pick day by day » opens the calendar. Dismissing keeps the days uncertain, so the
 * question comes back at the next opening.
 */
@Composable
fun PresenceQuestionDialog(
    days: List<LocalDate>,
    onAnswer: (status: String) -> Unit,
    onPickDays: () -> Unit,
    onDismiss: () -> Unit,
) {
    val format = DateTimeFormatter.ofPattern("d MMM", Locale.getDefault())
    val first = days.first().format(format)
    val last = days.last().format(format)
    val question = if (days.size == 1) {
        stringResource(R.string.presence_question_one_day, first)
    } else {
        stringResource(R.string.presence_question_range, first, last)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.presence_question_title)) },
        text = {
            Column {
                Text(question)
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.presence_question_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onPickDays) {
                    Text(stringResource(R.string.presence_question_pick))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onAnswer("absent") }) {
                Text(stringResource(R.string.presence_question_absent))
            }
        },
        dismissButton = {
            TextButton(onClick = { onAnswer("present") }) {
                Text(stringResource(R.string.presence_question_present))
            }
        },
    )
}
