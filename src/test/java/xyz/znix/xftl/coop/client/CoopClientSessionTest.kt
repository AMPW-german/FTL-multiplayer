package xyz.znix.xftl.coop.client

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.coop.protocol.CoopMessage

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

    private fun snapshot(encounterId: Long, tick: Long, revision: Long) =
        CoopMessage.BattleSnapshot("game", encounterId, tick, revision, "BATTLE", emptyList())
}
