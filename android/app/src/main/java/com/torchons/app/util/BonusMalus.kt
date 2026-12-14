package com.torchons.app.util

import com.torchons.app.data.model.BonusConfig
import com.torchons.app.data.model.CompletionPreview
import com.torchons.app.data.model.RecurrenceRule
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.max
import kotlin.math.min

/**
 * Late bonus / early malus, computed on the device so that the points shown are right offline.
 *
 * Twin of `compute_multiplier`, `apply_multiplier_to_points`, `resolve_stored_reason_and_mult`
 * and the `ceil(effective / n)` split of `completion_preview` (backend `services/bonus_malus.py`,
 * `api/completions.py`). Both sides are checked against `shared/test-vectors/bonus_malus.json`
 * (`BonusMalusTest.kt` here, `tests/test_bonus_malus_vectors.py` on the server): a rule changed
 * on one side only fails that side's test.
 *
 * Same conventions as the server:
 * - whole days in UTC (the completion date and the due date are UTC dates);
 * - [Instant]s are strictly BEFORE the chosen date, the caller selects them;
 * - `today` is the server's `now`: `calendar` reads it, not the chosen date; `monthly_variable`
 *   reads the month of the last completion (decided 2026-12-14);
 * - the nominal interval is the float one of `interval_hours`, not the rounded
 *   `TaskUrgencyCalculator.nominalIntervalDays` (which sizes the orange window only);
 * - Python's `round` is banker's rounding, hence `Math.rint`.
 */
object BonusMalus {

    /** Same names as the server's `CompletionReason` values. */
    const val NEUTRAL = "NEUTRAL"
    const val BONUS_RETARD = "BONUS_RETARD"
    const val MALUS_AVANCE = "MALUS_AVANCE"
    const val FIRST_COMPLETION = "FIRST_COMPLETION"
    const val PERSO = "PERSO"

    /** The eight household knobs the formula reads (the `bump_*` ones are not part of it). */
    data class Params(
        val seuilMalusStrict: Double = 0.10,
        val seuilMalusNormal: Double = 0.30,
        val seuilMalusSouple: Double = 0.50,
        val seuilBonusStrict: Double = 0.10,
        val seuilBonusNormal: Double = 0.20,
        val seuilBonusSouple: Double = 0.40,
        val plancherMalus: Double = 0.50,
        val bonusPct: Double = 0.50,
    ) {
        companion object {
            /**
             * The API sends doubles, Gson reads them as Float: `0.2f` widened to Double is
             * 0.20000000298, which would fail `pct >= 0.2` where the server passes. The shortest
             * decimal of the Float is the server's value back.
             */
            fun from(c: BonusConfig) = Params(
                seuilMalusStrict = c.seuilMalusStrict.toDec(),
                seuilMalusNormal = c.seuilMalusNormal.toDec(),
                seuilMalusSouple = c.seuilMalusSouple.toDec(),
                seuilBonusStrict = c.seuilBonusStrict.toDec(),
                seuilBonusNormal = c.seuilBonusNormal.toDec(),
                seuilBonusSouple = c.seuilBonusSouple.toDec(),
                plancherMalus = c.plancherMalus.toDec(),
                bonusPct = c.bonusPct.toDec(),
            )

            private fun Float.toDec(): Double = toString().toDouble()
        }

        internal fun malus(tolerance: String) = when (tolerance) {
            "STRICT" -> seuilMalusStrict
            "SOUPLE" -> seuilMalusSouple
            else -> seuilMalusNormal
        }

        internal fun bonus(tolerance: String) = when (tolerance) {
            "STRICT" -> seuilBonusStrict
            "SOUPLE" -> seuilBonusSouple
            else -> seuilBonusNormal
        }
    }

    data class Result(
        val multiplier: Double,
        val reason: String,
        val daysEarly: Int = 0,
        val daysLate: Int = 0,
        val pctCycle: Double = 0.0,
    )

    private val ONE_OFF_OR_UNJUDGED = Result(1.0, NEUTRAL)

    /**
     * Twin of `compute_multiplier`. [countBefore] is the number of live completions strictly before
     * [completedAt]; [lastBefore] / [firstBefore] the latest / earliest of them.
     */
    fun computeMultiplier(
        rule: RecurrenceRule?,
        tolerance: String,
        lastBefore: Instant?,
        firstBefore: Instant?,
        countBefore: Int,
        completedAt: Instant,
        today: LocalDate,
        params: Params,
    ): Result {
        if (rule == null) return ONE_OFF_OR_UNJUDGED
        if (countBefore == 0) return Result(1.0, FIRST_COMPLETION)

        val intervalDays = intervalDays(rule, lastBefore) ?: return ONE_OFF_OR_UNJUDGED
        if (!(intervalDays > 0.0)) return ONE_OFF_OR_UNJUDGED

        val due = serverDueDate(rule, lastBefore, firstBefore, today) ?: return ONE_OFF_OR_UNJUDGED
        val completedDate = completedAt.atZone(ZoneOffset.UTC).toLocalDate()
        val deltaDays = (completedDate.toEpochDay() - due.toEpochDay()).toInt()
        val pctCycle = deltaDays / intervalDays
        val daysEarly = max(0, -deltaDays)
        val daysLate = max(0, deltaDays)

        if (deltaDays > 0) {
            return if (pctCycle >= params.bonus(tolerance)) {
                Result(1.0 + params.bonusPct, BONUS_RETARD, daysEarly, daysLate, pctCycle)
            } else {
                Result(1.0, NEUTRAL, daysEarly, daysLate, pctCycle)
            }
        }

        val pctAdvance = -pctCycle
        val seuilM = params.malus(tolerance)
        if (pctAdvance <= seuilM) return Result(1.0, NEUTRAL, daysEarly, daysLate, pctCycle)

        val excess = min(1.0, (pctAdvance - seuilM) / max(1e-9, 1.0 - seuilM))
        var mult = 1.0 - excess * (1.0 - params.plancherMalus)
        mult = max(params.plancherMalus, min(1.0, mult))
        return Result(mult, MALUS_AVANCE, daysEarly, daysLate, pctCycle)
    }

    /** Twin of `apply_multiplier_to_points`: banker's rounding, at least 1 pt, 0 stays 0. */
    fun applyMultiplier(basePoints: Int, multiplier: Double): Int {
        if (basePoints <= 0) return 0
        val rounded = Math.rint(basePoints * multiplier).toInt()
        return max(1, rounded)
    }

    /** Twin of `math.ceil(effective / n)` of the preview route (n floored at 1). */
    fun splitPoints(effective: Int, participants: Int): Int {
        val n = max(1, participants)
        return if (effective > 0) (effective + n - 1) / n else 0
    }

    /**
     * Twin of `completion_preview`: [basePoints] is 0 for a task with at most one assignee
     * (`compute_base_points_for_task`), else the effort consensus, which is `task.weight`.
     */
    fun preview(
        basePoints: Int,
        result: Result,
        participants: Int,
    ): CompletionPreview {
        val perso = basePoints <= 0
        val reason = if (perso) PERSO else result.reason
        val multiplier = if (perso) 1.0 else result.multiplier
        val effective = applyMultiplier(basePoints, result.multiplier)
        return CompletionPreview(
            basePoints = basePoints,
            multiplier = multiplier.toFloat(),
            finalPoints = splitPoints(effective, participants),
            reason = reason,
            daysEarly = result.daysEarly,
            daysLate = result.daysLate,
            pctCycle = (Math.rint(result.pctCycle * 10_000) / 10_000).toFloat(),
        )
    }

    /**
     * Twin of the cycle interval of `compute_multiplier`, null where the server has none
     * (infinite). It is `interval_hours(rule) / 24.0`, except for `monthly_variable` with a last
     * completion: then it is the delay of the due date (month of that completion, decided
     * 2026-12-14), not the current month's.
     */
    internal fun intervalDays(rule: RecurrenceRule, last: Instant?): Double? {
        val hours = when (rule.type) {
            "interval" -> (rule.everyNDays ?: 1) * 24.0
            "monthly_variable" -> monthlyVariableDays(rule, last) * 24.0
            "calendar" -> {
                val count = rule.months?.takeIf { it.isNotEmpty() }?.size ?: 1
                (365.0 / max(1, count)) * 24.0
            }
            "anniversary" -> anniversaryMonths(rule) * 365.0 / 12 * 24.0
            "uncertain" -> 7.0 * 24.0
            else -> return null
        }
        return hours / 24.0
    }

    private fun anniversaryMonths(rule: RecurrenceRule): Int = (rule.everyNMonths ?: 12).coerceIn(1, 1200)

    /**
     * Twin of `monthly_variable_days`: the delay of the month of the last completion (UTC month),
     * else the integer mean of the entries, 30 when there are none. No completion: the month
     * is unknown, the 30.44-day fallback of `interval_hours` applies.
     */
    private fun monthlyVariableDays(rule: RecurrenceRule, last: Instant?): Double {
        if (last == null) return 30.44
        val month = last.atZone(ZoneOffset.UTC).monthValue.toString()
        val n = rule.daysPerMonth?.get(month)
        return (n ?: TaskUrgencyCalculator.nominalIntervalDays(rule)).toDouble()
    }

    /**
     * Twin of `compute_due_date(rule, last, first_completed=first)` for a task that was done.
     * Delegates to [TaskUrgencyCalculator.computeDueDate], the due date the screens show: for
     * `monthly_variable` both read the month of the last completion (decided 2026-12-14).
     */
    internal fun serverDueDate(
        rule: RecurrenceRule,
        last: Instant?,
        first: Instant?,
        today: LocalDate,
    ): LocalDate? {
        if (last == null) return null
        return TaskUrgencyCalculator.computeDueDate(
            lastCompletedAt = last.toString(),
            rule = rule,
            createdAt = null,
            zone = ZoneOffset.UTC,
            today = today,
            firstCompletedAt = first?.toString(),
        )
    }
}
