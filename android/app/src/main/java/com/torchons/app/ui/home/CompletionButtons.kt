package com.torchons.app.ui.home

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.torchons.app.R
import com.torchons.app.data.model.CompletionPreview
import com.torchons.app.util.CompletionDateLabels
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/*
 * The two validation buttons of the home card (« Fait <jour> » and « Ensemble <jour> ▾ »),
 * shared with the task page since 2026-12-14 (Quentin: reuse them rather than add new ones).
 * The selected day and participants live in [CompletionSelection], hoisted so the caller can
 * show the points of the selected day above the buttons.
 */

/** Day and participants chosen on the two buttons; reset whenever [rememberCompletionSelection]'s key changes. */
@Stable
class CompletionSelection(private val today: LocalDate, memberIds: Set<String>) {
    var date by mutableStateOf(today)
    var participantIds by mutableStateOf(memberIds)

    /** Days back from today (0 = today). */
    val dayOffset: Int get() = ChronoUnit.DAYS.between(date, today).toInt()

    val isoDate: String get() = CompletionDateLabels.toIsoNoonUtc(date)
}

/**
 * The people the points sheet's « À deux : N pts chacun » line speaks of: those picked on the
 * Ensemble button when there are several, otherwise everybody ([memberCount]). The sheet shows
 * the line only from two people up.
 */
fun sharedParticipantCount(selection: CompletionSelection, memberCount: Int): Int =
    if (selection.participantIds.size > 1) selection.participantIds.size else memberCount

@Composable
fun rememberCompletionSelection(key: Any, memberIds: List<String>): CompletionSelection {
    val today = LocalDate.now()
    val selection = remember(key, memberIds) { CompletionSelection(today, memberIds.toSet()) }
    // Defensive clamp if the app crossed midnight while in memory.
    if (selection.date.isAfter(today)) selection.date = today
    return selection
}

/**
 * Points preview for the selected day (J-0 included), for one participant: the server's, or the
 * phone's own computation offline (CompletionChecks.preview). Null only until it has arrived, so
 * the caller keeps its own today prediction meanwhile. The points sheet reads it too.
 */
@Composable
fun rememberDatePreview(
    key: Any,
    selection: CompletionSelection,
    previewProvider: suspend (isoDate: String, numParticipants: Int) -> CompletionPreview?,
): CompletionPreview? {
    var preview by remember(key) { mutableStateOf<CompletionPreview?>(null) }
    LaunchedEffect(key, selection.date) {
        preview = previewProvider(selection.isoDate, 1)
    }
    return preview
}

/**
 * « Fait <jour> » (by me), then « Ensemble <jour> » with its ▾ participant chevron when the
 * household has two members or more. ‹ goes back a day (calendar past [MAX_ARROW_NAV_DAYS]),
 * the right slot opens the calendar at J-0 and goes forward a day otherwise.
 */
@Composable
fun CompletionButtons(
    selection: CompletionSelection,
    /** Household members as (userId, displayName) pairs, deduplicated. */
    members: List<Pair<String, String>>,
    currentUserId: String,
    /** Immediate completion by the current user, dated now (J-0 path). */
    onCompleteToday: () -> Unit,
    /** Backdated single completion; completedBy null = current user. */
    onCompleteAtDate: (isoDate: String, completedBy: String?) -> Unit,
    /** Collective completion by the given participants at the given date. */
    onCompleteCollective: (participantIds: List<String>, isoDate: String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val res = LocalContext.current.resources
    val today = LocalDate.now()
    var showDatePicker by remember(selection) { mutableStateOf(false) }
    var showParticipantsMenu by remember(selection) { mutableStateOf(false) }
    val dayOffset = selection.dayOffset
    val dayLabel = CompletionDateLabels.relativeDayLabel(res, selection.date, today)

    val atCalendarDepth = dayOffset >= MAX_ARROW_NAV_DAYS
    val leftIcon = if (atCalendarDepth) Icons.Default.CalendarMonth else Icons.AutoMirrored.Filled.KeyboardArrowLeft
    val leftCd = stringResource(
        if (atCalendarDepth) R.string.home_date_open_calendar_cd else R.string.home_date_prev_day_cd
    )
    val onLeftSlot: () -> Unit = {
        if (dayOffset >= MAX_ARROW_NAV_DAYS) showDatePicker = true
        else selection.date = selection.date.minusDays(1)
    }
    val rightIcon = if (dayOffset == 0) Icons.Default.CalendarMonth else Icons.AutoMirrored.Filled.KeyboardArrowRight
    val rightCd = stringResource(
        if (dayOffset == 0) R.string.home_date_open_calendar_cd else R.string.home_date_next_day_cd
    )
    val onRightSlot: () -> Unit = {
        if (dayOffset == 0) showDatePicker = true
        else selection.date = selection.date.plusDays(1)
    }

    Column(modifier) {
        // Button 1 — "Done <day>": completion by me.
        SegmentedCompletionButton(
            centerLabel = stringResource(R.string.home_done_day_format, dayLabel),
            leftIcon = leftIcon,
            leftContentDescription = leftCd,
            onLeftClick = onLeftSlot,
            rightIcon = rightIcon,
            rightContentDescription = rightCd,
            onRightClick = onRightSlot,
            onCenterClick = {
                if (dayOffset == 0) onCompleteToday() else onCompleteAtDate(selection.isoDate, null)
            },
            filled = true,
        )

        // Button 2 — "Together <day>" with participant chevron. Hidden for a single member.
        if (members.size >= 2) {
            Spacer(modifier = Modifier.height(8.dp))
            val memberIds = members.map { it.first }
            val selected = selection.participantIds
            val centerLabel = when {
                selected.size == memberIds.size -> stringResource(R.string.home_together_day_format, dayLabel)
                selected.size == 1 -> stringResource(
                    R.string.home_done_by_one_day_format,
                    members.firstOrNull { it.first == selected.first() }?.second.orEmpty(),
                    dayLabel,
                )
                else -> pluralStringResource(R.plurals.home_done_by_people_day, selected.size, selected.size, dayLabel)
            }
            SegmentedCompletionButton(
                centerLabel = centerLabel,
                leftIcon = leftIcon,
                leftContentDescription = leftCd,
                onLeftClick = onLeftSlot,
                rightIcon = rightIcon,
                rightContentDescription = rightCd,
                onRightClick = onRightSlot,
                onCenterClick = {
                    if (selected.size == 1) onCompleteAtDate(selection.isoDate, selected.first())
                    // Collective: the server response corrects the celebration with the exact split.
                    else onCompleteCollective(selected.toList(), selection.isoDate)
                },
                filled = false,
                chevronContentDescription = stringResource(R.string.home_participants_chevron_cd),
                onChevronClick = { showParticipantsMenu = true },
                chevronMenu = {
                    ParticipantsMenu(
                        expanded = showParticipantsMenu,
                        members = members,
                        currentUserId = currentUserId,
                        selectedIds = selected,
                        onSelectionChange = { selection.participantIds = it },
                        onDismiss = { showParticipantsMenu = false },
                    )
                },
            )
        }
    }

    if (showDatePicker) {
        PastOnlyDatePickerDialog(
            initialDate = selection.date,
            onDateSelected = {
                selection.date = it.coerceAtMost(today)
                showDatePicker = false
            },
            onDismiss = { showDatePicker = false },
        )
    }
}
