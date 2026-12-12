package com.torchons.app.ui.common

import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the « were you away? » question reads from the RESOLVE_PRESENCE prompt and writes back
 * (decision (c) of 2026-12-12).
 *
 * PATHS that build the payload: PromptModal -> PresenceQuestionDialog -> presenceAnswer, the only
 * writer of the `days` map; HomeScreen forwards it to resolveCurrentPrompt unchanged.
 * non couvert : le rendu du dialogue et le formatage « 3 déc. » (DateTimeFormatter de la locale du
 * téléphone), à constater à l'écran.
 */
class PresenceQuestionDaysTest {

    @Test
    fun `the days come from the prompt context, sorted`() {
        val ctx = mapOf<String, Any?>("uncertain_days" to listOf("2026-12-05", "2026-12-03", "2026-12-04"))
        assertEquals(
            listOf(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 4), LocalDate.of(2026, 12, 5)),
            presenceQuestionDays(ctx),
        )
    }

    @Test
    fun `a prompt without a day list gives none, so the calendar opens instead`() {
        // The old "simplified" prompt only carries a count.
        assertTrue(presenceQuestionDays(mapOf("uncertain_days_count" to 40)).isEmpty())
        assertTrue(presenceQuestionDays(emptyMap()).isEmpty())
        assertTrue(presenceQuestionDays(mapOf("uncertain_days" to listOf("not a date"))).isEmpty())
    }

    @Test
    fun `the answer maps every day to the chosen status`() {
        val days = listOf(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 4))
        assertEquals(
            mapOf("days" to mapOf("2026-12-03" to "absent", "2026-12-04" to "absent")),
            presenceAnswer(days, "absent"),
        )
        assertEquals(
            mapOf("days" to mapOf("2026-12-03" to "present", "2026-12-04" to "present")),
            presenceAnswer(days, "present"),
        )
    }
}
