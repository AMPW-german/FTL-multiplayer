package xyz.znix.xftl.coop.server

import org.intellij.lang.annotations.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.game.FlagshipBoss
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.testkit.InGameTest

class CoopFlagshipEscortTest {
    private fun startFight(playerCount: Int): InGameTest {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINT_XML),
            extraEvents = listOf(EVENT_XML),
            playerShip = "PLAYER_SHIP_COOP_FLAGSHIP_TEST",
        )
        kit.state.setCoopMultiplayer(true)
        kit.player.coopFleetMember = true
        for (seat in 2..playerCount) {
            kit.state.addHeadlessCoopAlly(seat, "PLAYER_SHIP_COOP_FLAGSHIP_TEST").coopFleetMember = true
        }

        val finalInfo = kit.state.gameMap.sectors.last().single()
        val sector = kit.state.gameMap.generateSector(finalInfo, kit.state)
        val boss = sector.bosses.filterIsInstance<FlagshipBoss>().single()
        kit.state.currentBeacon = boss.beacon
        return kit
    }

    private fun activeEscorts(kit: InGameTest) = kit.state.wingmen.filter {
        it.hostile && !it.ally && !it.ship.isDead
    }

    @Test
    fun flagshipHasRebelEscortsMatchingThePlayerCount() {
        for (playerCount in 2..3) {
            val kit = startFight(playerCount)
            val escorts = activeEscorts(kit)

            assertEquals(playerCount - 1, escorts.size)
            assertEquals(playerCount, 1 + escorts.size)
            assertTrue(escorts.all { it.ship.spec?.name == "REBEL" })
        }
    }

    @Test
    fun destroyedEscortsRespawnAfterTenSeconds() {
        val kit = startFight(2)
        val escort = activeEscorts(kit).single().ship
        escort.health = 0

        repeat(19) { kit.state.updateGameState(0.5f) }
        assertTrue(activeEscorts(kit).isEmpty())

        kit.state.updateGameState(0.5f)
        val replacement = activeEscorts(kit).single().ship
        assertNotSame(escort, replacement)
        assertEquals("REBEL", replacement.spec?.name)
    }

    @Test
    fun shotsAtTheFlagshipCanHitAnEscortInstead() {
        val kit = startFight(2)
        val flagship = kit.state.enemy!!
        val escort = activeEscorts(kit).single().ship
        val flagshipRoom = flagship.rooms.first()

        val targets = (1..100).map {
            kit.state.coopFlagshipProjectileTarget(kit.player, flagshipRoom).ship
        }

        assertTrue(targets.any { it === flagship })
        assertTrue(targets.any { it === escort })
        assertTrue(targets.all { it === flagship || it === escort })
    }

    @Test
    fun escortRespawnTimersSurviveSaveLoading() {
        val kit = startFight(2)
        activeEscorts(kit).single().ship.health = 0
        kit.state.updateGameState(0.5f)

        val loaded = InGameState(null, kit.state.content, kit.state.saveGameState())
        loaded.setCoopMultiplayer(true)

        repeat(20) { loaded.updateGameState(0.5f) }
        val replacement = loaded.wingmen.single { it.hostile && !it.ally && !it.ship.isDead }.ship
        assertEquals("REBEL", replacement.spec?.name)
    }

    @Test
    fun escortsBreakOffWhenTheFlagshipIsDrivenAway() {
        val kit = startFight(3)
        val flagship = kit.state.enemy!!
        assertEquals(2, activeEscorts(kit).size)

        flagship.health = 0
        repeat(10) { kit.state.updateGameState(0.5f) }

        assertTrue(kit.state.wingmen.none { it.hostile })
    }

    companion object {
        @Language("XML")
        private const val BLUEPRINT_XML = """
<FTL>
    <shipBlueprint name="PLAYER_SHIP_COOP_FLAGSHIP_TEST" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="1" room="1"/>
            <engines power="1" max="1" room="2"/>
        </systemList>
    </shipBlueprint>

    <shipBlueprint name="BOSS_1_NORMAL_DLC" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <crewCount amount="0" max="0" class="test_crew"/>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="1" room="1"/>
            <engines power="1" max="1" room="2"/>
        </systemList>
    </shipBlueprint>

    <shipBlueprint name="TEST_REBEL_ESCORT_SHIP" layout="test_ship" img="test_ship">
        <health amount="10"/>
        <maxPower amount="10"/>
        <crewCount amount="0" max="0" class="test_crew"/>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="1" room="1"/>
            <engines power="1" max="1" room="2"/>
        </systemList>
    </shipBlueprint>
</FTL>
"""

        @Language("XML")
        private const val EVENT_XML = """
<FTL>
    <ship name="REBEL" auto_blueprint="TEST_REBEL_ESCORT_SHIP"/>
    <event name="BOSS_TEXT_1"/>
    <event name="BOSS_ESCAPED"/>
    <event name="LAST_STAND_START"/>
</FTL>
"""
    }
}
