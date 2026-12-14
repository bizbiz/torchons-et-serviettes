package com.torchons.app.data.repository

import com.torchons.app.data.local.entities.CompletionEntity
import com.torchons.app.data.local.entities.TaskEntity
import com.torchons.app.data.model.BonusConfig
import com.torchons.app.data.model.CompletionPreview
import com.torchons.app.util.BonusMalus
import java.time.Instant
import java.time.LocalDate

/**
 * The points a completion dated [completedAt] would earn, computed from what the phone holds:
 * the offline twin of `GET /tasks/{id}/completion-preview` (see `BonusMalus` for the formula).
 *
 * What the server reads from its database is rebuilt from Room, whose completions include the
 * ones still waiting for their sync (that is what makes the points right right after an offline
 * completion). The task row's server-side `lastCompletedAt` / `firstCompletedAt` complete a
 * history Room may only hold in part. Only completions strictly before [completedAt] count, so a
 * backdated date is judged against the history of its day. None before = first completion.
 *
 * Base points: 0 for a task with at most one assignee (personal), otherwise `task.weight`, which
 * the server keeps equal to the rounded mean of the effort votes.
 */
internal fun localCompletionPreview(
    task: TaskEntity,
    completions: List<CompletionEntity>,
    completedAt: Instant,
    numParticipants: Int,
    config: BonusConfig,
    today: LocalDate,
): CompletionPreview {
    val before = completions.mapNotNull { parseInstant(it.completedAt) }.filter { it.isBefore(completedAt) }
    val fromTask = listOfNotNull(task.lastCompletedAt, task.firstCompletedAt)
        .mapNotNull(::parseInstant)
        .filter { it.isBefore(completedAt) }
    val known = before + fromTask
    val result = BonusMalus.computeMultiplier(
        rule = task.recurrenceRule,
        tolerance = task.tolerance,
        lastBefore = known.maxOrNull(),
        firstBefore = known.minOrNull(),
        countBefore = if (known.isEmpty()) 0 else maxOf(1, before.size),
        completedAt = completedAt,
        today = today,
        params = BonusMalus.Params.from(config),
    )
    val base = if (task.assignedToIds.size <= 1) 0 else task.weight
    return BonusMalus.preview(base, result, numParticipants)
}
