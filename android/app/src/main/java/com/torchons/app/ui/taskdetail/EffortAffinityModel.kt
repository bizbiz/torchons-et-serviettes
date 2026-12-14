package com.torchons.app.ui.taskdetail

import com.torchons.app.data.model.EffortVotesState

/** Minutes per effort point: the server stores points, the ratings list carries minutes. */
private const val MINUTES_PER_POINT = 5

/** Slider defaults of the page, the same as the rating dialog (RatingDialog.kt). */
internal const val DEFAULT_EFFORT_POINTS = 3
internal const val DEFAULT_AFFINITY = 5

/** One member of the task, with what they voted (null = not voted yet). */
internal data class VoteRow(
    val userId: String,
    val name: String,
    val isMe: Boolean,
    val effortPoints: Int?,
    val affinity: Int?,
)

/**
 * The rows of the page: me first, then the other assigned members in the task's order.
 * Effort comes from the effort votes state when it knows the member, else from the ratings
 * list (minutes / 5); affinity only from the ratings list.
 */
internal fun voteRows(
    assignedIds: List<String>,
    names: Map<String, String>,
    me: String?,
    ratings: List<TaskRating>,
    effortVotes: EffortVotesState?,
): List<VoteRow> {
    val ordered = assignedIds.distinct().sortedBy { if (it == me) 0 else 1 }
    return ordered.map { id ->
        val rating = ratings.firstOrNull { it.userId == id }
        val fromState = if (id == me) {
            effortVotes?.myPoints
        } else {
            effortVotes?.others?.firstOrNull { it.userId == id }?.points
        }
        VoteRow(
            userId = id,
            name = names[id] ?: rating?.displayName ?: "?",
            isMe = id == me,
            effortPoints = fromState ?: rating?.effortTimeMin?.let { it / MINUTES_PER_POINT },
            affinity = rating?.affinity,
        )
    }
}

/**
 * The server's rule for the task's points (`task.weight = round(avg)` in rating_votes.py):
 * the mean of the effort votes, rounded half to even like Python's `round`.
 */
internal fun roundedAverage(points: Collection<Int>): Int? =
    if (points.isEmpty()) null else Math.rint(points.average()).toInt()

/** Points of the task now (saved votes) and with my slider, null when nobody has voted. */
internal data class TaskPointsLine(val saved: Int?, val live: Int?)

/**
 * [myDraft] is my effort as the slider shows it, or null when I have no vote and did not move it.
 * The saved value counts my saved vote; the live one counts the slider in its place.
 */
internal fun taskPointsLine(rows: List<VoteRow>, myDraft: Int?): TaskPointsLine {
    val others = rows.filter { !it.isMe }.mapNotNull { it.effortPoints }
    val mySaved = rows.firstOrNull { it.isMe }?.effortPoints
    return TaskPointsLine(
        saved = roundedAverage(others + listOfNotNull(mySaved)),
        live = roundedAverage(others + listOfNotNull(myDraft ?: mySaved)),
    )
}

/** What the save button sends: only a vote that differs from the saved one. */
internal data class VoteChanges(val affinity: Int?, val effortPoints: Int?) {
    val isEmpty: Boolean get() = affinity == null && effortPoints == null
}

/** A draft of null means the slider was never moved: nothing to send for it. */
internal fun changedVotes(savedAffinity: Int?, savedEffort: Int?, draftAffinity: Int?, draftEffort: Int?) =
    VoteChanges(
        affinity = draftAffinity?.takeIf { it != savedAffinity },
        effortPoints = draftEffort?.takeIf { it != savedEffort },
    )
