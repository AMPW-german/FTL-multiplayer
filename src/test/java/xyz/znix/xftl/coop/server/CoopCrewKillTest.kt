package xyz.znix.xftl.coop.server

import org.intellij.lang.annotations.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.Ship
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.RoomPoint
import xyz.znix.xftl.testkit.InGameTest

class CoopCrewKillTest {
    @Test
    fun enemyBoardersOnRemoteFleetHullsPreventCrewKillVictory() {
        val kit = createKit()
        val state = kit.state
        val remote = state.addHeadlessCoopAlly(2, PLAYER_BLUEPRINT)
        state.debugSpawnShip(state.eventManager.getShip(ENEMY_SPEC), Difficulty.NORMAL, 0, 1)

        val opponent = state.opponents.single { it.coopSeatId == null }
        val enemy = opponent.ship
        val enemyCrew = enemy.crew.filterIsInstance<LivingCrew>()
        assertTrue(enemyCrew.size >= 2)

        val boarder = enemyCrew.first()
        boarder.teleportInstantlyTo(remote.rooms.first(), updateVisuals = false)
        for (crew in enemy.crew.filterIsInstance<LivingCrew>()) {
            crew.health = 0f
        }

        repeat(30) { state.updateGameState(0.1f) }
        assertTrue(boarder.health > 0f)
        assertTrue(opponent.hostile)

        boarder.health = 0f
        repeat(60) { state.updateGameState(0.1f) }
        assertFalse(opponent.hostile)
    }

    @Test
    fun mannedEnemyWithoutClonebayStopsAndDoesNotRespawn() {
        val kit = createKit()
        val state = kit.state
        state.addHeadlessCoopAlly(2, PLAYER_BLUEPRINT)
        state.debugSpawnShip(state.eventManager.getShip(ENEMY_SPEC), Difficulty.NORMAL, 0, 1)

        val opponent = state.opponents.single { it.coopSeatId == null }
        val enemy = opponent.ship
        for (crew in enemy.crew.filterIsInstance<LivingCrew>()) {
            crew.health = 0f
        }

        repeat(80) { state.updateGameState(0.1f) }
        assertFalse(opponent.hostile)

        repeat(100) { state.updateGameState(0.1f) }
        assertTrue(enemy.crew.filterIsInstance<LivingCrew>().none { it.ownerShip === enemy })
    }

    @Test
    fun enemyCrewOnlyHealInTheirOwnMedbay() {
        val kit = createKit()
        val state = kit.state
        state.debugFlags.noCrewAI.set = true
        val remote = state.addHeadlessCoopAlly(2, PLAYER_BLUEPRINT)
        state.debugSpawnShip(state.eventManager.getShip(MEDBAY_ENEMY_SPEC), Difficulty.NORMAL, 0, 1)

        val enemy = state.opponents.single { it.coopSeatId == null }.ship
        powerMedbay(enemy)
        powerMedbay(remote)
        val enemyMedbayRoom = enemy.medbay!!.room!!
        val remoteMedbayRoom = remote.medbay!!.room!!

        val crew = enemy.crew.filterIsInstance<LivingCrew>()
        val defender = crew[0]
        val boarder = crew[1]
        defender.jumpTo(RoomPoint(enemyMedbayRoom, ConstPoint(0, 0)))
        boarder.teleportInstantlyTo(remote.rooms.first(), updateVisuals = false)
        boarder.jumpTo(RoomPoint(remoteMedbayRoom, ConstPoint(0, 0)))
        defender.health = 50f
        boarder.health = 50f

        repeat(10) { state.updateGameState(0.1f) }
        assertTrue(defender.health > 50f)
        assertEquals(50f, boarder.health, 0.001f)
    }

    @Test
    fun automatedEnemyIsNotBeatenByCrewLoss() {
        val kit = createKit()
        val state = kit.state
        state.addHeadlessCoopAlly(2, PLAYER_BLUEPRINT)
        state.debugSpawnShip(state.eventManager.getShip(AUTO_ENEMY_SPEC), Difficulty.NORMAL, 0, 1)

        val opponent = state.opponents.single { it.coopSeatId == null }
        val enemy = opponent.ship
        assertTrue(enemy.isAutoScout)
        repeat(30) { state.updateGameState(0.1f) }
        assertTrue(opponent.hostile)

        enemy.health = 0
        repeat(30) { state.updateGameState(0.1f) }
        assertFalse(state.isShipPresent(enemy))
    }

    @Test
    fun multiShipCrewKillRewardsAreCopiedToEveryFleetHull() {
        val kit = createKit()
        val state = kit.state
        state.startHeadlessBattle(REWARD_ENEMY_SPEC, 2, 1)
        val remote = state.addHeadlessCoopAlly(2, PLAYER_BLUEPRINT)
        val primaryBefore = state.player.scrap
        val remoteBefore = remote.scrap

        for (opponent in state.opponents.filter { it.hostile }) {
            for (crew in opponent.ship.crew.filterIsInstance<LivingCrew>()) {
                crew.health = 0f
            }
        }
        repeat(30) { state.updateGameState(0.1f) }

        assertTrue(state.opponents.none { it.hostile })
        assertTrue(state.player.scrap > primaryBefore)
        assertEquals(state.player.scrap - primaryBefore, remote.scrap - remoteBefore)
    }

    @Test
    fun enabledEnemyClonebayRespawnsCrewAndKeepsFightActive() {
        val kit = createKit()
        val state = kit.state
        state.addHeadlessCoopAlly(2, PLAYER_BLUEPRINT)
        state.debugSpawnShip(state.eventManager.getShip(CLONEBAY_ENEMY_SPEC), Difficulty.NORMAL, 0, 1)

        val opponent = state.opponents.single { it.coopSeatId == null }
        val enemy = opponent.ship
        enemy.purchasedReactorPower = 30
        enemy.updateAvailablePower()
        if (enemy.clonebay!!.powerSelected == 0)
            enemy.clonebay!!.increasePower()
        assertTrue(enemy.clonebay!!.powerSelected > 0)

        for (crew in enemy.crew.filterIsInstance<LivingCrew>()) {
            crew.health = 0f
        }

        var respawned = false
        repeat(180) {
            state.updateGameState(0.1f)
            respawned = respawned || enemy.crew.filterIsInstance<LivingCrew>().any {
                it.ownerShip === enemy && it.health > 0f
            }
        }
        assertTrue(respawned)
        assertTrue(opponent.hostile)
    }

    @Test
    fun disabledEnemyClonebayDoesNotRespawnCrew() {
        val kit = createKit()
        val state = kit.state
        state.addHeadlessCoopAlly(2, PLAYER_BLUEPRINT)
        state.debugSpawnShip(state.eventManager.getShip(CLONEBAY_ENEMY_SPEC), Difficulty.NORMAL, 0, 1)

        val opponent = state.opponents.single { it.coopSeatId == null }
        val enemy = opponent.ship
        val clonebay = enemy.clonebay!!
        clonebay.damagedEnergyLevels = clonebay.energyLevels
        for (crew in enemy.crew.filterIsInstance<LivingCrew>()) {
            crew.health = 0f
        }

        repeat(100) { state.updateGameState(0.1f) }
        assertFalse(opponent.hostile)
        assertTrue(clonebay.queue.isEmpty())
        assertTrue(enemy.crew.filterIsInstance<LivingCrew>().none { it.ownerShip === enemy })
    }

    @Test
    fun battleSnapshotPublishesClonebayQueueState() {
        val kit = createKit()
        val state = kit.state
        state.addHeadlessCoopAlly(2, PLAYER_BLUEPRINT)
        state.debugSpawnShip(state.eventManager.getShip(CLONEBAY_ENEMY_SPEC), Difficulty.NORMAL, 0, 1)

        val enemy = state.opponents.single { it.coopSeatId == null }.ship
        val clonebay = enemy.clonebay!!
        val crew = enemy.crew.filterIsInstance<LivingCrew>().first()
        crew.info.name = "Queued Crew"
        crew.info.colour = 1
        crew.removeFromShip()
        clonebay.addDeadCrew(crew)
        clonebay.cloneProgress = 0.5f
        clonebay.dyingProgress = 0.25f

        val runtime = HeadlessBattleRuntime(state)
        val shipSnapshot = runtime.snapshot(1).ships.single { it.id == runtime.entityId(enemy) }
        val queued = shipSnapshot.clonebayQueue.single()

        assertEquals(runtime.entityId(crew), queued.id)
        assertEquals("Queued Crew", queued.name)
        assertEquals("human", queued.race)
        assertEquals(1, queued.colour)
        assertEquals(0.5f, shipSnapshot.clonebayProgress, 0.0001f)
        assertEquals(0.25f, shipSnapshot.clonebayDyingProgress, 0.0001f)
    }

    private fun powerMedbay(ship: Ship) {
        ship.purchasedReactorPower = 30
        ship.updateAvailablePower()
        ship.medbay!!.increasePower()
        assertTrue(ship.medbay!!.powerSelected >= 1)
    }

    private fun createKit(): InGameTest = InGameTest(
        extraBlueprints = listOf(BLUEPRINT_XML),
        extraEvents = listOf(EVENT_XML),
        playerShip = PLAYER_BLUEPRINT,
    )

    companion object {
        private const val PLAYER_BLUEPRINT = "PLAYER_SHIP_COOP_CREW_TEST"
        private const val ENEMY_SPEC = "TEST_COOP_CREW_ENEMY"
        private const val MEDBAY_ENEMY_SPEC = "TEST_COOP_CREW_MEDBAY_ENEMY"
        private const val AUTO_ENEMY_SPEC = "TEST_COOP_AUTO_ENEMY"
        private const val CLONEBAY_ENEMY_SPEC = "TEST_COOP_CLONEBAY_ENEMY"
        private const val REWARD_ENEMY_SPEC = "TEST_COOP_REWARD_ENEMY"

        @Language("XML")
        private const val BLUEPRINT_XML = """
<FTL>
    <systemBlueprint name="clonebay">
        <type>clonebay</type>
        <startPower>1</startPower>
        <maxPower>3</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>

    <shipBlueprint name="PLAYER_SHIP_COOP_CREW_TEST" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <systemList>
            <pilot power="1" max="1" room="1"/>
            <oxygen power="1" max="1" room="0"/>
            <medbay power="1" max="1" room="4">
                <slot>
                    <number>-2</number>
                </slot>
            </medbay>
        </systemList>
    </shipBlueprint>

    <shipBlueprint name="TEST_COOP_CREW_ENEMY_SHIP" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <crewCount amount="2" max="2" class="human"/>
        <systemList>
            <pilot power="1" max="1" room="1"/>
            <oxygen power="1" max="1" room="0"/>
        </systemList>
    </shipBlueprint>

    <shipBlueprint name="TEST_COOP_MEDBAY_ENEMY_SHIP" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <crewCount amount="2" max="2" class="human"/>
        <systemList>
            <pilot power="1" max="1" room="1"/>
            <oxygen power="1" max="1" room="0"/>
            <medbay power="1" max="1" room="4">
                <slot>
                    <number>-2</number>
                </slot>
            </medbay>
        </systemList>
    </shipBlueprint>

    <shipBlueprint name="TEST_COOP_CLONEBAY_ENEMY_SHIP" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <crewCount amount="2" max="2" class="human"/>
        <systemList>
            <pilot power="1" max="1" room="1"/>
            <oxygen power="1" max="1" room="0"/>
            <clonebay power="1" max="3" room="2"/>
        </systemList>
    </shipBlueprint>

    <shipBlueprint name="TEST_COOP_AUTO_ENEMY_SHIP" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <crewCount amount="0" max="0" class="human"/>
        <systemList>
            <pilot power="1" max="1" room="1"/>
            <oxygen power="1" max="1" room="0"/>
        </systemList>
    </shipBlueprint>
</FTL>
"""

        @Language("XML")
        private const val EVENT_XML = """
<FTL>
    <ship name="TEST_COOP_CREW_ENEMY" blueprint="TEST_COOP_CREW_ENEMY_SHIP"/>
    <ship name="TEST_COOP_CREW_MEDBAY_ENEMY" blueprint="TEST_COOP_MEDBAY_ENEMY_SHIP"/>
    <ship name="TEST_COOP_AUTO_ENEMY" blueprint="TEST_COOP_AUTO_ENEMY_SHIP"/>
    <ship name="TEST_COOP_CLONEBAY_ENEMY" blueprint="TEST_COOP_CLONEBAY_ENEMY_SHIP"/>
    <ship name="TEST_COOP_REWARD_ENEMY" blueprint="TEST_COOP_CREW_ENEMY_SHIP">
        <deadCrew>
            <autoReward level="LOW">scrap_only</autoReward>
        </deadCrew>
    </ship>
</FTL>
"""
    }
}
