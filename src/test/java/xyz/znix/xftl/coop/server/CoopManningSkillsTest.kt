package xyz.znix.xftl.coop.server

import org.intellij.lang.annotations.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.Ship
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.game.StoreData
import xyz.znix.xftl.sector.Event
import xyz.znix.xftl.systems.Drones
import xyz.znix.xftl.systems.Manning
import xyz.znix.xftl.systems.Oxygen
import xyz.znix.xftl.testkit.InGameTest
import xyz.znix.xftl.testkit.addCrew
import xyz.znix.xftl.weapons.DroneBlueprint
import kotlin.random.Random

class CoopManningSkillsTest {
    @Test
    fun headlessCoopDisablesExtendedManningForPlayerAndEnemyShips() {
        val singleplayer = createKit()
        installPoweredDrone(singleplayer)
        singleplayer.powerUpAll()
        val singleplayerCrew = singleplayer.addCrew(singleplayer.player, singleplayer.player.rooms.first())
        for (system in extendedSystems(singleplayer.player)) {
            assertTrue(system.isManningEnabled)
            assertTrue(
                "${system.blueprint.name}: computer=${system.configuration.computerPoint}, " +
                    "power=${system.powerSelected}, undamaged=${system.undamagedEnergy}",
                system.isMannableBy(singleplayerCrew),
            )
        }

        val kit = createKit()
        installPoweredDrone(kit)
        kit.powerUpAll()
        HeadlessBattleRuntime(kit.state)
        assertTrue(kit.state.isCoopMultiplayer)

        val crew = kit.addCrew(kit.player, kit.player.rooms.first())
        for ((system, skill) in extendedSystemsBySkill(kit.player)) {
            assertFalse(system.isManningEnabled)
            assertFalse(system.isMannableBy(crew))
            crew.info.skills[skill] = 1f
            assertNull(system.getSkillLevel(skill))
        }

        val remote = Ship(kit.state.blueprintManager.getShip("PLAYER_SHIP_COOP_MANNING"), kit.state, null, null, null)
        remote.loadDefaultContents()
        for (system in extendedSystems(remote)) {
            assertFalse(system.isManningEnabled)
        }
    }

    @Test
    fun headlessCoopKeepsExtendedSystemSpeedsAtBaseline() {
        val kit = createKit()
        kit.powerUpAll()
        HeadlessBattleRuntime(kit.state)

        val drones = kit.player.droneSystems.single()
        val hacking = kit.player.hackingSystems.single()
        val mind = kit.player.mindControl!!
        val oxygen = kit.player.oxygen!!
        assertEquals(1f, drones.manningSpeed, 0.0001f)
        assertEquals(1f, Manning.speed(hacking, Skill.DRONES), 0.0001f)
        assertEquals(1f, Manning.speed(mind, Skill.LIFE_SUPPORT), 0.0001f)
        assertEquals(
            Oxygen.refillMultiplier(oxygen.powerSelected) * Oxygen.ROOM_DRAIN_RATE,
            oxygen.refillRate,
            0.0001f,
        )
    }

    @Test
    fun headlessCoopDoesNotTrainExtendedManningSkills() {
        val kit = createKit()
        installPoweredDrone(kit)
        kit.powerUpAll()
        val manningCrew = extendedSystemsBySkill(kit.player).map { (system, skill) ->
            val crew = kit.addCrew(kit.player, system.room!!)
            crew.jumpTo(system.room!!, system.configuration.computerPoint!!)
            var steps = 0
            while (system.manningCrew == null && steps++ < 200)
                kit.updateSingle(0.1f)
            assertEquals(
                "${system.blueprint.name}: room=${system.room}, computer=${system.configuration.computerPoint}, " +
                    "crewRoom=${crew.room}, standing=${crew.standingPosition}, target=${crew.pathingTarget}/${crew.nextTargetPos}",
                crew,
                system.manningCrew,
            )
            assertEquals(AbstractCrew.Action.MANNING, crew.currentAction)
            Triple(system, skill, crew)
        }

        HeadlessBattleRuntime(kit.state)
        kit.updateSingle(0.1f)

        for ((system, skill, crew) in manningCrew) {
            assertNotEquals(AbstractCrew.Action.MANNING, crew.currentAction)
            system.addSkillPoint(skill)
            assertEquals(0f, crew.info.skills.getValue(skill), 0.0001f)
        }
    }

    @Test
    fun coopCrewPanelsUseOnlyTheStockSkills() {
        assertEquals(Skill.DISPLAY_ORDER, Skill.displayOrder(false))
        assertEquals(
            listOf(Skill.PILOTING, Skill.ENGINES, Skill.SHIELDS, Skill.WEAPONS, Skill.REPAIRS, Skill.COMBAT),
            Skill.displayOrder(true),
        )
    }

    @Test
    fun coopStoreCrewDoNotSpawnWithExtendedManningSkills() {
        val kit = createKit()
        HeadlessBattleRuntime(kit.state)
        var crewSeen = 0
        for (seed in 0 until 30) {
            val store = StoreData()
            store.generateRandomContents(kit.state, Random(seed), progress = 1f, fleetSize = 2)
            for (crew in store.crew.filterNotNull()) {
                crewSeen++
                assertEquals(0f, crew.skills.getValue(Skill.DRONES), 0.0001f)
                assertEquals(0f, crew.skills.getValue(Skill.LIFE_SUPPORT), 0.0001f)
            }
        }
        assertTrue(crewSeen > 0)
    }

    @Test
    fun coopEventCrewDoNotSpawnWithExtendedManningSkills() {
        val singleplayerKit = createKit()
        val singleplayerEvent = singleplayerKit.state.eventManager["TEST_COOP_MANNING_CREW"] as Event
        val singleplayerCrew = singleplayerEvent.resolveResources(singleplayerKit.state, Random(0)).crew.single()
        assertEquals(1f, singleplayerCrew.skills.getValue(Skill.DRONES), 0.0001f)
        assertEquals(1f, singleplayerCrew.skills.getValue(Skill.LIFE_SUPPORT), 0.0001f)

        val kit = createKit()
        HeadlessBattleRuntime(kit.state)
        val event = kit.state.eventManager["TEST_COOP_MANNING_CREW"] as Event
        val crew = event.resolveResources(kit.state, Random(0)).crew.single()
        assertEquals(1f, crew.skills.getValue(Skill.PILOTING), 0.0001f)
        assertEquals(1f, crew.skills.getValue(Skill.COMBAT), 0.0001f)
        assertEquals(0f, crew.skills.getValue(Skill.DRONES), 0.0001f)
        assertEquals(0f, crew.skills.getValue(Skill.LIFE_SUPPORT), 0.0001f)
    }

    private fun createKit() = InGameTest(
        extraBlueprints = listOf(BLUEPRINT_XML),
        extraEvents = listOf(EVENT_XML),
        playerShip = "PLAYER_SHIP_COOP_MANNING",
    ).also { it.state.debugFlags.noCrewAI.set = true }

    private fun installPoweredDrone(kit: InGameTest) {
        kit.player.dronesCount = 5
        val system = kit.player.droneSystems.single()
        val type = kit.state.blueprintManager["TEST_SHIELD_DRONE"] as DroneBlueprint
        system.drones[0] = Drones.DroneInfo(type, null)
        assertTrue(system.setDronePower(0, true))
    }

    private fun extendedSystems(ship: Ship) = listOf(
        ship.droneSystems.single(),
        ship.hackingSystems.single(),
        ship.mindControl!!,
        ship.oxygen!!,
    )

    private fun extendedSystemsBySkill(ship: Ship) = listOf(
        ship.droneSystems.single() to Skill.DRONES,
        ship.hackingSystems.single() to Skill.DRONES,
        ship.mindControl!! to Skill.LIFE_SUPPORT,
        ship.oxygen!! to Skill.LIFE_SUPPORT,
    )

    companion object {
        @Language("XML")
        private const val BLUEPRINT_XML = """
<FTL>
    <systemBlueprint name="drones">
        <type>drones</type>
        <startPower>1</startPower>
        <maxPower>1</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>
    <systemBlueprint name="hacking">
        <type>hacking</type>
        <startPower>1</startPower>
        <maxPower>1</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>
    <systemBlueprint name="mind">
        <type>mind</type>
        <startPower>1</startPower>
        <maxPower>1</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>
    <crewBlueprint name="human">
        <cost>1</cost>
        <rarity>1</rarity>
    </crewBlueprint>
    <droneBlueprint name="DRONE_HACKING">
        <type>HACKING</type>
        <power>0</power>
        <speed>15</speed>
    </droneBlueprint>
    <droneBlueprint name="TEST_SHIELD_DRONE">
        <type>SHIELD</type>
        <power>1</power>
        <cooldown>15000</cooldown>
        <speed>5</speed>
        <droneImage>drone_shield</droneImage>
    </droneBlueprint>

    <shipBlueprint name="PLAYER_SHIP_COOP_MANNING" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="1" room="1"/>
            <drones power="1" max="1" room="2"/>
            <hacking power="1" max="1" room="3"/>
            <mind power="1" max="1" room="4"/>
        </systemList>
    </shipBlueprint>
</FTL>
"""

        @Language("XML")
        private const val EVENT_XML = """
<FTL>
    <event name="TEST_COOP_MANNING_CREW">
        <text>A trained crew member joins.</text>
        <crewMember amount="1" class="human" all_skills="2"/>
    </event>
</FTL>
"""
    }
}
