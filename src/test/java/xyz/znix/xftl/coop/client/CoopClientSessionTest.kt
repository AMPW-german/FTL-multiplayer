package xyz.znix.xftl.coop.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.coop.protocol.CampaignBallotKind
import xyz.znix.xftl.coop.protocol.CampaignEventPresentation
import xyz.znix.xftl.coop.protocol.CoopGameOutcome
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.CoopPlayerScore
import xyz.znix.xftl.coop.protocol.SnapshotShip
import xyz.znix.xftl.game.SaveProfile

class CoopClientSessionTest {
    @Test
    fun roomIdsChooseLobbyInvitesAndGameIdsChooseSeatReclaim() {
        assertEquals(CoopJoinTarget.LOBBY_INVITE, coopJoinTarget("abcdef12"))
        assertEquals(CoopJoinTarget.LOBBY_INVITE, coopJoinTarget("ABCDEF12"))
        assertEquals(CoopJoinTarget.SEAT_RECLAIM, coopJoinTarget("3f6f9810-6f64-4b33-a96f-23ba82b63f4e"))
        assertNull(coopJoinTarget("not a valid id"))
    }

    @Test
    fun pingHexAcceptsSixDigitsWithOptionalHash() {
        assertEquals(0xFF59BF, parseCoopPingHex("FF59BF"))
        assertEquals(0x33AA55, parseCoopPingHex("#33aa55"))
        assertEquals("FF59BF", formatCoopPingHex(0xFF59BF))
        assertNull(parseCoopPingHex("pink"))
        assertNull(parseCoopPingHex("12345"))
        assertNull(parseCoopPingHex("1234567"))
    }

    @Test
    fun pingColourRoundTripsThroughProfile() {
        val profile = SaveProfile.createBlank()
        profile.coopPingColour = "33AA55"

        assertEquals("33AA55", SaveProfile.fromDocument(profile.save()).coopPingColour)
    }

    @Test
    fun acceptsNewTicksEvenWhenRevisionIsUnchanged() {
        val current = snapshot(encounterId = 2, tick = 4, revision = 7)

        assertTrue(isNewerBattleSnapshot(current, snapshot(encounterId = 2, tick = 8, revision = 7)))
    }

    @Test
    fun usesRevisionToOrderChangesWithinOneTick() {
        val current = snapshot(encounterId = 2, tick = 8, revision = 7)

        assertTrue(isNewerBattleSnapshot(current, snapshot(encounterId = 2, tick = 8, revision = 8)))
        assertFalse(isNewerBattleSnapshot(current, snapshot(encounterId = 2, tick = 8, revision = 7)))
    }

    @Test
    fun rejectsOlderTicksAndEncounters() {
        val current = snapshot(encounterId = 3, tick = 4, revision = 7)

        assertFalse(isNewerBattleSnapshot(current, snapshot(encounterId = 3, tick = 0, revision = 8)))
        assertFalse(isNewerBattleSnapshot(current, snapshot(encounterId = 2, tick = 100, revision = 8)))
        assertTrue(isNewerBattleSnapshot(current, snapshot(encounterId = 4, tick = 0, revision = 0)))
    }

    @Test
    fun restartClearsStaleControlStateAndRejectsSnapshotsFromThePreviousRun() {
        val session = CoopClientSession(CoopClient("127.0.0.1", 1, "build", "fingerprint"))
        session.handleMessage(snapshot(encounterId = 4, tick = 9, revision = 20))
        session.handleMessage(CoopMessage.PauseState(true, 1, false, 20))
        session.handleMessage(
            CoopMessage.CampaignEventState(
                CampaignEventPresentation(true, 3, "OLD_EVENT", "old", "", null, emptyList()),
            ),
        )
        session.handleMessage(
            CoopMessage.CampaignBallotState(2, CampaignBallotKind.EVENT, 4, listOf(1), emptyList(), emptyMap(), null, 0),
        )
        session.handleMessage(CoopMessage.CommandResult(8, true, 9, 20, "accepted"))
        val finished = CoopMessage.GameFinished(
            CoopGameOutcome.VICTORY,
            listOf(CoopPlayerScore(1, "captain", 2450, 830, 1)),
        )
        session.handleMessage(finished)
        assertEquals(finished, session.gameFinished)

        val restarted = CoopMessage.GameRestarted("game", 5, 30)
        session.handleMessage(restarted)

        assertEquals(restarted, session.gameRestarted)
        assertNull(session.snapshot)
        assertNull(session.pause)
        assertNull(session.event)
        assertNull(session.ballot)
        assertNull(session.gameFinished)
        assertTrue(session.commandResults.isEmpty())

        session.handleMessage(snapshot(encounterId = 4, tick = 99, revision = 99))
        assertNull(session.snapshot)

        val freshSnapshot = snapshot(encounterId = 5, tick = 0, revision = 30)
        val freshPause = CoopMessage.PauseState(false, null, false, 30)
        session.handleMessage(freshSnapshot)
        session.handleMessage(freshPause)

        assertEquals(freshSnapshot, session.snapshot)
        assertEquals(freshPause, session.pause)
    }

    @Test
    fun opponentWindowStatesKeepCrewKilledNeutralShips() {
        val states = coopOpponentWindowStates(
            listOf(
                ship(id = 1, hostile = true, ally = false),
                ship(id = 2, hostile = false, ally = false),
                ship(id = 3, hostile = false, ally = true),
            ),
        )

        assertEquals(listOf(1L to true, 2L to false), states)
    }

    private fun snapshot(encounterId: Long, tick: Long, revision: Long) =
        CoopMessage.BattleSnapshot("game", encounterId, tick, revision, "BATTLE", emptyList())

    private fun ship(id: Long, hostile: Boolean, ally: Boolean) =
        SnapshotShip(
            id, "PLAYER_SHIP_HARD", 30f, 30f, hostile, ally,
            emptyList(), emptyList(), emptyList(), emptyList(),
            0, emptyList(), 0, emptyList(),
        )
}
