package com.torchons.app.util

import com.google.gson.Gson
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.torchons.app.data.local.entities.CompletionEntity
import com.torchons.app.data.local.entities.TaskEntity
import com.torchons.app.data.model.BonusConfig
import com.torchons.app.data.model.RecurrenceRule
import com.torchons.app.data.repository.localCompletionPreview
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate

private const val VECTORS = "shared/test-vectors/bonus_malus.json"

/**
 * Scope: the offline copy of the bonus/malus formula (`BonusMalus`) and the local points preview
 * built on it (`localCompletionPreview`).
 * Covered paths:
 * - the formula against the table shared with the server (`tests/test_bonus_malus_vectors.py`):
 *   one-off, first completion, plateau, bonus and malus at every threshold of the three
 *   tolerances, malus ramp and floor, 1 pt floor, half-even rounding, personal task, split by
 *   2 and 3, household config overrides, and the four living rule types;
 * - the Float read of the household config (0.2f must behave as the server's 0.2);
 * - the history rebuilt from Room + the task row (first completion, server last completion,
 *   backdated date, pending local completion, personal task).
 * Not covered: the Room / API reads of CompletionChecks.preview (no JVM harness for the DAOs
 * here), and the sheet that explains the result (composable, seen in the dogfood).
 */
class BonusMalusTest {

    private fun vectors(): JsonObject {
        var dir: File? = File(System.getProperty("user.dir")).absoluteFile
        while (dir != null && !File(dir, VECTORS).isFile) dir = dir.parentFile
        val file = File(requireNotNull(dir) { "$VECTORS not found above user.dir" }, VECTORS)
        return JsonParser.parseString(file.readText()).asJsonObject
    }

    private fun instant(o: JsonObject, key: String): Instant? =
        o[key].takeIf { !it.isJsonNull }?.asString?.let(Instant::parse)

    /** The config as the app receives it: Floats. */
    private fun configOf(defaults: JsonObject, overrides: JsonObject?): BonusConfig {
        fun f(name: String) = (overrides?.get(name) ?: defaults[name]).asDouble.toFloat()
        return BonusConfig(
            seuilMalusStrict = f("seuil_malus_strict"), seuilMalusNormal = f("seuil_malus_normal"),
            seuilMalusSouple = f("seuil_malus_souple"), seuilBonusStrict = f("seuil_bonus_strict"),
            seuilBonusNormal = f("seuil_bonus_normal"), seuilBonusSouple = f("seuil_bonus_souple"),
            plancherMalus = f("plancher_malus"), bonusPct = f("bonus_pct"),
        )
    }

    @Test
    fun `formula matches the shared table`() {
        val table = vectors()
        val defaults = table.getAsJsonObject("default_config")
        val cases = table.getAsJsonArray("cases")
        assertTrue("empty table", cases.size() > 0)
        for (c in cases) {
            val case = c.asJsonObject
            val name = case["name"].asString
            val rule = case["rule"].takeIf { !it.isJsonNull }
                ?.let { Gson().fromJson(it, RecurrenceRule::class.java) }
            val overrides = case["config"]?.takeIf { it.isJsonObject }?.asJsonObject
            val params = BonusMalus.Params.from(configOf(defaults, overrides))

            val result = BonusMalus.computeMultiplier(
                rule = rule,
                tolerance = case["tolerance"].asString,
                lastBefore = instant(case, "last_before"),
                firstBefore = instant(case, "first_before"),
                countBefore = case["count_before"].asInt,
                completedAt = Instant.parse(case["completed_at"].asString),
                today = LocalDate.parse(case["now"].asString),
                params = params,
            )
            val preview = BonusMalus.preview(case["base_points"].asInt, result, case["participants"].asInt)

            val expect = case.getAsJsonObject("expect")
            assertEquals(name, expect["reason"].asString, preview.reason)
            val expectedMult = expect["multiplier"].asDouble
            val actualMult = if (preview.reason == BonusMalus.PERSO) 1.0 else result.multiplier
            assertEquals("$name: multiplier", expectedMult, actualMult, 1e-9)
            assertEquals("$name: days early", expect["days_early"].asInt, result.daysEarly)
            assertEquals("$name: days late", expect["days_late"].asInt, result.daysLate)
            assertEquals("$name: points", expect["final_points"].asInt, preview.finalPoints)
        }
    }

    @Test
    fun `table defaults are the app defaults`() {
        val defaults = vectors().getAsJsonObject("default_config")
        val p = BonusMalus.Params.from(BonusConfig())
        assertEquals(defaults["seuil_malus_strict"].asDouble, p.seuilMalusStrict, 0.0)
        assertEquals(defaults["seuil_malus_normal"].asDouble, p.seuilMalusNormal, 0.0)
        assertEquals(defaults["seuil_malus_souple"].asDouble, p.seuilMalusSouple, 0.0)
        assertEquals(defaults["seuil_bonus_strict"].asDouble, p.seuilBonusStrict, 0.0)
        assertEquals(defaults["seuil_bonus_normal"].asDouble, p.seuilBonusNormal, 0.0)
        assertEquals(defaults["seuil_bonus_souple"].asDouble, p.seuilBonusSouple, 0.0)
        assertEquals(defaults["plancher_malus"].asDouble, p.plancherMalus, 0.0)
        assertEquals(defaults["bonus_pct"].asDouble, p.bonusPct, 0.0)
    }

    @Test
    fun `a Float threshold reads as the server decimal`() {
        // 0.2f.toDouble() is 0.20000000298: 2 days late of 10 would miss a 20 % threshold.
        assertEquals(0.2, BonusMalus.Params.from(BonusConfig(seuilBonusNormal = 0.2f)).seuilBonusNormal, 0.0)
    }

    @Test
    fun `rounding is half to even like Python round`() {
        assertEquals(2, BonusMalus.applyMultiplier(5, 0.5)) // 2.5
        assertEquals(4, BonusMalus.applyMultiplier(3, 1.5)) // 4.5
        assertEquals(8, BonusMalus.applyMultiplier(5, 1.5)) // 7.5
        assertEquals(1, BonusMalus.applyMultiplier(1, 0.5)) // 0.5 -> 0 -> floor 1
        assertEquals(0, BonusMalus.applyMultiplier(0, 1.5))
    }

    // --- The history rebuilt from the phone ---

    private val every10 = RecurrenceRule(type = "interval", everyNDays = 10)
    private val noon = "T12:00:00Z"

    private fun task(
        lastCompletedAt: String? = null,
        firstCompletedAt: String? = null,
        assigned: List<String> = listOf("a", "b"),
        weight: Int = 4,
        rule: RecurrenceRule? = every10,
    ) = TaskEntity(
        id = "t", title = "t", description = null, assignedToIds = assigned, recurrenceRule = rule,
        weight = weight, tolerance = "NORMAL", isActive = true, sortOrder = 0,
        createdAt = "2026-01-01T00:00:00Z", updatedAt = "2026-01-01T00:00:00Z",
        lastCompletedAt = lastCompletedAt, firstCompletedAt = firstCompletedAt,
    )

    private fun done(day: String, id: String = day) =
        CompletionEntity(id, "t", "a", "$day$noon", 0, 1.0f, "NEUTRAL", null)

    private fun preview(task: TaskEntity, local: List<CompletionEntity>, day: String, n: Int = 1) =
        localCompletionPreview(
            task, local, Instant.parse("$day$noon"), n, BonusConfig(), LocalDate.parse(day),
        )

    @Test
    fun `no completion at all is a first completion`() {
        val p = preview(task(), emptyList(), "2026-06-13")
        assertEquals("FIRST_COMPLETION", p.reason)
        assertEquals(4, p.finalPoints)
    }

    @Test
    fun `a pending local completion is the last one`() {
        // Done 1 June, due 11 June, chosen 13 June: 2 days late = 20 % of 10 -> bonus.
        val p = preview(task(), listOf(done("2026-06-01")), "2026-06-13")
        assertEquals("BONUS_RETARD", p.reason)
        assertEquals(6, p.finalPoints)
        assertEquals(4, p.basePoints)
    }

    @Test
    fun `the server last completion stands in when Room holds none`() {
        val p = preview(task(lastCompletedAt = "2026-06-01T12:00:00Z"), emptyList(), "2026-06-13")
        assertEquals("BONUS_RETARD", p.reason)
    }

    @Test
    fun `the most recent of Room and the task row wins`() {
        val t = task(lastCompletedAt = "2026-06-01T12:00:00Z")
        // A local completion of 5 June moves the due date to 15 June: 13 June is plateau
        // (from the task row alone, 1 June, it would be a late bonus).
        val p = preview(t, listOf(done("2026-06-05")), "2026-06-13")
        assertEquals("NEUTRAL", p.reason)
    }

    @Test
    fun `a backdated day only sees the completions before it`() {
        val t = task(lastCompletedAt = "2026-06-12T12:00:00Z")
        val local = listOf(done("2026-06-01"), done("2026-06-12"))
        // 6 June: only 1 June is before it; due 11 June, 5 days early = 50 % -> malus.
        val p = preview(t, local, "2026-06-06")
        assertEquals("MALUS_AVANCE", p.reason)
        assertEquals(5, p.daysEarly)
    }

    @Test
    fun `a day before every completion is a first completion`() {
        val t = task(lastCompletedAt = "2026-06-12T12:00:00Z", firstCompletedAt = "2026-06-01T12:00:00Z")
        assertEquals("FIRST_COMPLETION", preview(t, listOf(done("2026-06-01")), "2026-05-20").reason)
    }

    @Test
    fun `a task with one assignee earns nothing and is personal`() {
        val p = preview(task(assigned = listOf("a")), listOf(done("2026-06-01")), "2026-06-13")
        assertEquals("PERSO", p.reason)
        assertEquals(0, p.finalPoints)
        assertEquals(0, p.basePoints)
    }

    @Test
    fun `participants split the points rounding up`() {
        val p = preview(task(), listOf(done("2026-06-01")), "2026-06-13", n = 2)
        assertEquals(3, p.finalPoints)
    }

    @Test
    fun `a one-off task is never judged`() {
        val p = preview(task(rule = null), listOf(done("2026-05-01")), "2026-06-13")
        assertEquals("NEUTRAL", p.reason)
        assertEquals(4, p.finalPoints)
    }
}
