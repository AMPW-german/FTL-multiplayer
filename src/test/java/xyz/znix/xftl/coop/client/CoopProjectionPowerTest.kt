package xyz.znix.xftl.coop.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.Ship
import xyz.znix.xftl.coop.protocol.SnapshotPowerSource
import xyz.znix.xftl.coop.protocol.SnapshotSystem
import xyz.znix.xftl.coop.protocol.SnapshotSystemDamage
import xyz.znix.xftl.coop.protocol.SnapshotWeapon
import xyz.znix.xftl.systems.Artillery
import xyz.znix.xftl.systems.MainSystem
import xyz.znix.xftl.systems.MindControl
import xyz.znix.xftl.testkit.InGameTest

class CoopProjectionPowerTest {
    @Test
    fun poweredWeaponsKeepTheirSystemPowerInProjectionShips() {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINTS),
            playerShip = "PLAYER_SHIP_PROJECTION_POWER",
        )
        val ship = Ship(
            kit.state.blueprintManager.getShip("PLAYER_SHIP_PROJECTION_POWER"),
            kit.state,
            null,
            null,
            null,
        )
        ship.loadDefaultContents()
        ship.purchasedReactorPower = 8
        ship.updateAvailablePower()

        val selectedPower = mapOf(
            "oxygen" to 1,
            "engines" to 2,
            "weapons" to 2,
            "medbay" to 1,
        )
        val systems = ship.systems.filterIsInstance<MainSystem>()
        val systemSnapshots = systems.mapIndexed { index, system ->
            SnapshotSystem(
                index + 1L,
                system.codename,
                selectedPower[system.codename] ?: 0,
                system.energyLevels,
                system.undamagedEnergy,
            )
        }
        syncCoopProjectionPowerState(
            ship,
            systemSnapshots,
            listOf(SnapshotWeapon(0, "TEST_PROJECTION_LASER", powered = true, chargeProgress = 0f, targetRoomId = null, autofire = false)),
        )

        val weapon = ship.hardpoints[0].weapon!!
        assertTrue(weapon.isPowered)
        assertEquals(2, ship.weaponSystems.single().powerSelected)
        assertEquals(2, ship.powerAvailable)
    }

    @Test
    fun snapshotBlueprintInstallsMissingWeaponsInProjectionShips() {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINTS),
            playerShip = "PLAYER_SHIP_PROJECTION_POWER",
        )
        val ship = Ship(
            kit.state.blueprintManager.getShip("PLAYER_SHIP_PROJECTION_POWER"),
            kit.state,
            null,
            null,
            null,
        )
        ship.loadDefaultContents()
        ship.hardpoints[0].weapon = null

        syncCoopProjectionPowerState(
            ship,
            emptyList(),
            listOf(
                SnapshotWeapon(
                    slot = 0,
                    blueprintId = "TEST_PROJECTION_LASER",
                    powered = true,
                    chargeProgress = 0f,
                    targetRoomId = null,
                    autofire = false,
                ),
            ),
        )

        val weapon = ship.hardpoints[0].weapon!!
        assertEquals("TEST_PROJECTION_LASER", weapon.type.name)
        assertTrue(weapon.isPowered)
    }

    @Test
    fun artilleryChargeProgressInstallsIntoProjectionSystem() {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINTS),
            playerShip = "PLAYER_SHIP_PROJECTION_ARTILLERY",
        )
        val ship = Ship(
            kit.state.blueprintManager.getShip("PLAYER_SHIP_PROJECTION_ARTILLERY"),
            kit.state,
            null,
            null,
            null,
        )
        ship.loadDefaultContents()
        val artillery = ship.systems.filterIsInstance<Artillery>().single()
        val systems = ship.systems.filterIsInstance<MainSystem>()
        val systemSnapshots = systems.mapIndexed { index, system ->
            SnapshotSystem(
                index + 1L,
                system.codename,
                system.powerSelected,
                system.energyLevels,
                system.undamagedEnergy,
                artilleryChargeProgress = if (system is Artillery) 0.625f else null,
            )
        }

        syncCoopProjectionPowerState(ship, systemSnapshots, emptyList())

        assertEquals(0.625f, artillery.chargeProgress, 0.0001f)
    }

    @Test
    fun mindControlTimerInstallsAndUpdatesFromSnapshots() {
        val kit = InGameTest(
            extraBlueprints = listOf(MIND_CONTROL_BLUEPRINT),
            playerShip = "PLAYER_SHIP_PROJECTION_MIND",
        )
        val ship = kit.player
        val mind = ship.mindControl!!
        val systems = ship.systems.filterIsInstance<MainSystem>()

        fun applyTimer(remaining: Float) {
            syncCoopProjectionPowerState(
                ship,
                systems.mapIndexed { index, system ->
                    SnapshotSystem(
                        index + 1L,
                        system.codename,
                        system.powerSelected,
                        system.energyLevels,
                        system.undamagedEnergy,
                        mindControlTimeRemaining = if (system is MindControl) remaining else null,
                    )
                },
                emptyList(),
            )
        }

        applyTimer(12f)
        assertEquals(12f, mind.timeRemaining)
        assertTrue(mind.active)
        applyTimer(8f)
        assertEquals(8f, mind.timeRemaining)
    }

    @Test
    fun damageStateInstallsIntoMainAndSubsystems() {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINTS),
            playerShip = "PLAYER_SHIP_PROJECTION_POWER",
        )
        val ship = Ship(
            kit.state.blueprintManager.getShip("PLAYER_SHIP_PROJECTION_POWER"),
            kit.state,
            null,
            null,
            null,
        )
        ship.loadDefaultContents()

        val weapons = ship.weaponSystems.single()
        syncCoopProjectionDamageState(weapons, SnapshotSystemDamage(3, 1, 0.25f, 0.5f, 7.5f, 1))
        val piloting = ship.piloting!!
        syncCoopProjectionDamageState(piloting, SnapshotSystemDamage(2, 1, 0.5f, 0f, 4f, null))

        assertEquals(3, weapons.energyLevels)
        assertEquals(1, weapons.damagedEnergyLevels)
        assertEquals(1, weapons.undamagedEnergy)
        assertEquals(0.25f, weapons.repairProgress, 0.0001f)
        assertEquals(0.5f, weapons.damageProgress, 0.0001f)
        assertEquals(7.5f, weapons.ionTimer, 0.0001f)
        assertEquals(1, weapons.ionPowerLimit)
        assertTrue(weapons.isIonised)
        assertEquals("orange", weapons.iconColourName)
        assertEquals(2, piloting.energyLevels)
        assertEquals(1, piloting.damagedEnergyLevels)
        assertEquals(1, piloting.undamagedEnergy)
        assertEquals(0.5f, piloting.repairProgress, 0.0001f)
        assertEquals(4f, piloting.ionTimer, 0.0001f)
        assertNull(piloting.ionPowerLimit)
        assertTrue(piloting.isIonised)
        assertEquals("orange", piloting.iconColourName)
    }

    @Test
    fun authoritativePowerLimitAndReservePreventImpossibleProjectionIncreases() {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINTS),
            playerShip = "PLAYER_SHIP_PROJECTION_POWER",
        )
        val ship = Ship(
            kit.state.blueprintManager.getShip("PLAYER_SHIP_PROJECTION_POWER"),
            kit.state,
            null,
            null,
            null,
        )
        ship.loadDefaultContents()
        ship.purchasedReactorPower = 5
        val selectedPower = mapOf(
            "oxygen" to 1,
            "engines" to 2,
            "weapons" to 0,
            "medbay" to 1,
        )
        ship.systems.filterIsInstance<MainSystem>().forEach { system ->
            system.setCoopProjectionPower(selectedPower[system.codename] ?: 0)
        }
        ship.updateAvailablePower()

        val engines = ship.engineSystems.single()
        engines.setCoopProjectionPower(1)
        ship.updateAvailablePower()
        assertEquals(2, ship.powerAvailable)

        engines.setCoopProjectionPowerLimit(1)
        engines.increasePower()
        assertEquals(1, engines.powerSelected)
        assertEquals(2, ship.powerAvailable)

        syncCoopProjectionPowerReserve(
            ship,
            listOf(SnapshotPowerSource("reactor", 0)),
            blockedReactorPower = 2,
        )
        val medbay = ship.medbaySystems.single()
        medbay.setCoopProjectionPower(0)
        medbay.increasePower()
        assertEquals(0, medbay.powerSelected)
        assertEquals(0, ship.powerAvailable)
        assertEquals(2, ship.blockedReactorPower)
    }

    companion object {
        private const val MIND_CONTROL_BLUEPRINT = """
<FTL>
    <systemBlueprint name="mind">
        <type>mind</type>
        <startPower>1</startPower>
        <maxPower>3</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>

    <shipBlueprint name="PLAYER_SHIP_PROJECTION_MIND" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="10"/>
        <systemList>
            <pilot power="1" max="2" room="1"/>
            <mind power="1" max="3" room="2"/>
        </systemList>
    </shipBlueprint>
</FTL>
"""

        private const val BLUEPRINTS = """
<FTL>
    <weaponBlueprint name="TEST_PROJECTION_LASER">
        <type>LASER</type>
        <damage>1</damage>
        <shots>1</shots>
        <cooldown>10</cooldown>
        <power>2</power>
        <cost>10</cost>
        <rarity>0</rarity>
        <weaponArt>generic_test_weapon</weaponArt>
        <iconImage>dummy_anim</iconImage>
    </weaponBlueprint>

    <shipBlueprint name="PLAYER_SHIP_PROJECTION_POWER" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="8"/>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="2" room="1"/>
            <engines power="2" max="2" room="2"/>
            <weapons power="3" max="3" room="3"/>
            <medbay power="1" max="1" room="4"/>
        </systemList>
        <weaponList count="1" missiles="0">
            <weapon name="TEST_PROJECTION_LASER"/>
        </weaponList>
    </shipBlueprint>

    <systemBlueprint name="artillery">
        <type>artillery</type>
        <startPower>2</startPower>
        <maxPower>4</maxPower>
        <cost>150</cost>
        <rarity>0</rarity>
        <upgradeCost><level>30</level><level>50</level><level>80</level></upgradeCost>
    </systemBlueprint>
    <weaponBlueprint name="TEST_ARTILLERY_BEAM">
        <type>BEAM</type>
        <damage>1</damage>
        <length>1</length>
        <cooldown>40</cooldown>
        <power>1</power>
        <weaponArt>generic_test_weapon</weaponArt>
        <image>dummy_anim</image>
    </weaponBlueprint>
    <shipBlueprint name="PLAYER_SHIP_PROJECTION_ARTILLERY" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="8"/>
        <systemList>
            <pilot power="1" max="2" room="1"/>
            <artillery power="2" room="4" weapon="TEST_ARTILLERY_BEAM"/>
        </systemList>
    </shipBlueprint>
</FTL>
"""
    }
}
