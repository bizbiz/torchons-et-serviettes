package com.torchons.app.ui.taskdetail

import com.torchons.app.data.model.EffortVotesState
import com.torchons.app.data.model.OtherEffortVote
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The pure part of the « Effort & affinity » page: rows, the task's points, what gets saved.
 *
 * Invariant: the points line says what the server will compute (`task.weight = round(avg)`,
 * rating_votes.py, half to even), and Save sends only a vote that changed. Paths:
 *  (1) rows from ratings only (effortVotes null)  ... COVERED (rowsPutMeFirst...)
 *  (2) rows with the effort votes state present   ... COVERED (effortVotesStateWins...)
 *  (3) rounding of a .5 mean, both parities       ... COVERED (roundedAverageRounds...)
 *  (4) slider moved, I had voted / had not voted  ... COVERED (pointsLine* tests)
 *  (5) nobody voted                               ... COVERED (pointsLineIsEmpty...)
 *  (6) save: nothing / one vote / never voted     ... COVERED (savingSendsOnlyWhatChanged)
 *  non couvert : the server-side rule itself (Python), measured by reading rating_votes.py:60-66,
 *    not by a cross-language vector; a member who left but whose vote still counts server-side
 *    is not a row here (the page lists assigned members only).
 *  non couvert : the composables and the sendOrQueue path (no emulator in this task).
 */
class EffortAffinityModelTest {

    private val names = mapOf("me" to "Robin", "a" to "Alex", "s" to "Sam")

    private fun rating(id: String, affinity: Int?, minutes: Int?) =
        TaskRating(userId = id, displayName = names.getValue(id), affinity = affinity, effortTimeMin = minutes)

    @Test
    fun rowsPutMeFirstAndKeepMembersWithoutVote() {
        val rows = voteRows(
            assignedIds = listOf("a", "s", "me"),
            names = names,
            me = "me",
            ratings = listOf(rating("a", 4, 100), rating("me", 7, 75)),
            effortVotes = null,
        )
        assertEquals(listOf("me", "a", "s"), rows.map { it.userId })
        assertEquals(15, rows[0].effortPoints)
        assertEquals(7, rows[0].affinity)
        assertEquals(20, rows[1].effortPoints)
        assertNull(rows[2].effortPoints)
        assertNull(rows[2].affinity)
    }

    @Test
    fun effortVotesStateWinsOverTheRatingsList() {
        val state = EffortVotesState(
            taskId = "t",
            myPoints = 6,
            others = listOf(OtherEffortVote(userId = "a", displayName = "Alex", points = 2)),
        )
        val rows = voteRows(listOf("me", "a"), names, "me", listOf(rating("a", null, 100)), state)
        assertEquals(6, rows[0].effortPoints)
        assertEquals(2, rows[1].effortPoints)
    }

    @Test
    fun roundedAverageRoundsHalfToEvenLikePython() {
        assertEquals(4, roundedAverage(listOf(4, 5)))   // 4.5 -> 4
        assertEquals(6, roundedAverage(listOf(5, 6)))   // 5.5 -> 6
        assertEquals(2, roundedAverage(listOf(2, 3)))   // 2.5 -> 2
        assertEquals(4, roundedAverage(listOf(3, 4, 5)))
        assertNull(roundedAverage(emptyList()))
    }

    @Test
    fun pointsLineFollowsMySlider() {
        val rows = voteRows(listOf("me", "a"), names, "me", listOf(rating("a", null, 20), rating("me", null, 15)), null)
        // Alex 4, me 3: saved mean 3.5 -> 4. Slider at 6: mean 5 -> 5.
        assertEquals(TaskPointsLine(saved = 4, live = 5), taskPointsLine(rows, myDraft = 6))
        assertEquals(TaskPointsLine(saved = 4, live = 4), taskPointsLine(rows, myDraft = null))
    }

    @Test
    fun pointsLineIgnoresMyUnmovedSliderWhenIHaveNotVoted() {
        val rows = voteRows(listOf("me", "a"), names, "me", listOf(rating("a", null, 20)), null)
        assertEquals(TaskPointsLine(saved = 4, live = 4), taskPointsLine(rows, myDraft = null))
        // Moved: it counts as a vote, the saved line still has Alex alone.
        assertEquals(TaskPointsLine(saved = 4, live = 6), taskPointsLine(rows, myDraft = 8))
    }

    @Test
    fun pointsLineIsEmptyWhenNobodyVoted() {
        val rows = voteRows(listOf("me", "a"), names, "me", emptyList(), null)
        assertEquals(TaskPointsLine(saved = null, live = null), taskPointsLine(rows, myDraft = null))
    }

    @Test
    fun savingSendsOnlyWhatChanged() {
        assertTrue(changedVotes(5, 3, null, null).isEmpty)
        assertTrue(changedVotes(5, 3, 5, 3).isEmpty)
        assertEquals(VoteChanges(affinity = 8, effortPoints = null), changedVotes(5, 3, 8, null))
        assertEquals(VoteChanges(affinity = null, effortPoints = 9), changedVotes(5, 3, 5, 9))
        // Never voted: a moved slider is a new vote, an unmoved one is nothing.
        assertEquals(VoteChanges(affinity = 5, effortPoints = null), changedVotes(null, null, 5, null))
    }
}
