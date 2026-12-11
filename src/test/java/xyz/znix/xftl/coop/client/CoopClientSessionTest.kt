package xyz.znix.xftl.coop.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.SnapshotShip

class CoopClientSessionTest {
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
