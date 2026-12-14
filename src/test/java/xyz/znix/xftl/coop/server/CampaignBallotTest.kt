package xyz.znix.xftl.coop.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CampaignBallotTest {
    @Test
    fun silenceAndTiesDoNotCommitAndTimeoutReopensWithANewRevision() {
        val ballot = CampaignBallot(1, setOf(1, 2), listOf("jump-a", "jump-b"), 100, 50)
        assertNull(ballot.snapshot().resolvedChoiceId)

        assertTrue(ballot.vote(1, "jump-a", 0).accepted)
        val tied = ballot.vote(2, "jump-b", 1)
        assertNull(tied.snapshot.resolvedChoiceId)
        assertEquals(2, tied.snapshot.votes.size)
        assertFalse(ballot.reopenAfterTimeout(149))
        assertTrue(ballot.reopenAfterTimeout(150))
        val reopened = ballot.snapshot()
        assertEquals(3, reopened.revision)
        assertTrue(reopened.votes.isEmpty())

        val stale = ballot.vote(1, "jump-a", 2)
        assertFalse(stale.accepted)
        assertEquals("STALE_BALLOT_REVISION", stale.reason)
    }

    @Test
    fun strictMajorityResolvesAndNoMoreVotesAreAccepted() {
        val ballot = CampaignBallot(2, setOf(1, 2, 3), listOf("event-choice-1", "event-choice-2"), 0, 100)
        assertTrue(ballot.vote(1, "event-choice-1", 0).accepted)
        val resolved = ballot.vote(2, "event-choice-1", 1)
        assertEquals("event-choice-1", resolved.snapshot.resolvedChoiceId)
        assertFalse(ballot.vote(3, "event-choice-2", 2).accepted)
        assertEquals("BALLOT_RESOLVED", ballot.vote(3, "event-choice-2", 2).reason)
    }

    @Test
    fun eligibilityChangesDropDepartedVotesAndReevaluateTheMajority() {
        val ballot = CampaignBallot(3, setOf(1, 2, 3), listOf("continue", "retreat"), 0, 100)
        assertTrue(ballot.vote(1, "retreat", 0).accepted)
        val updated = ballot.updateEligibleSeats(setOf(1))
        assertEquals(2, updated.revision)
        assertEquals("retreat", updated.resolvedChoiceId)
        assertEquals(setOf(1), updated.eligibleSeatIds)
    }

    @Test
    fun navigationWaitsForEveryVoteAndKeepsTiesOpenForVoteChanges() {
        val ballot = CampaignBallot(
            4, setOf(1, 2), listOf("beacon-a", "beacon-b"), 0, 100,
            allVotesRequired = true,
        )
        val firstVote = ballot.vote(1, "beacon-a", 0)
        assertNull(firstVote.snapshot.resolvedChoiceId)

        val tie = ballot.vote(2, "beacon-b", firstVote.snapshot.revision)
        assertNull(tie.snapshot.resolvedChoiceId)
        assertEquals(2, tie.snapshot.votes.size)

        val resolved = ballot.vote(2, "beacon-a", tie.snapshot.revision)
        assertEquals("beacon-a", resolved.snapshot.resolvedChoiceId)
    }

    @Test
    fun unanimousBallotResolvesOnlyWhenEveryVoteSelectsTheSameChoice() {
        val ballot = CampaignBallot(
            5, setOf(1, 2, 3), listOf("beacon-a", "beacon-b"), 0, 100,
            allVotesRequired = true,
            unanimous = true,
        )
        var result = ballot.vote(1, "beacon-a", 0)
        assertNull(result.snapshot.resolvedChoiceId)
        result = ballot.vote(2, "beacon-a", result.snapshot.revision)
        assertNull(result.snapshot.resolvedChoiceId)

        result = ballot.vote(3, "beacon-b", result.snapshot.revision)
        assertNull(result.snapshot.resolvedChoiceId)
        assertEquals(3, result.snapshot.votes.size)

        result = ballot.vote(3, "beacon-a", result.snapshot.revision)
        assertEquals("beacon-a", result.snapshot.resolvedChoiceId)
    }
}
