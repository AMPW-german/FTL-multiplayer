package xyz.znix.xftl.coop.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.Ship
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.coop.protocol.SnapshotBackupBattery
import xyz.znix.xftl.coop.protocol.SnapshotPowerSource
import xyz.znix.xftl.coop.protocol.SnapshotRoom
import xyz.znix.xftl.coop.protocol.SnapshotSubSystem
import xyz.znix.xftl.coop.protocol.SnapshotSystem
import xyz.znix.xftl.coop.protocol.SnapshotSystemDamage
import xyz.znix.xftl.coop.protocol.SnapshotWeapon
import xyz.znix.xftl.systems.Artillery
import xyz.znix.xftl.systems.Cloaking
import xyz.znix.xftl.systems.Hacking
import xyz.znix.xftl.systems.MainSystem
import xyz.znix.xftl.systems.MindControl
import xyz.znix.xftl.testkit.InGameTest
import xyz.znix.xftl.testkit.addCrew

class CoopProjectionPowerTest {
    private fun systemRoomSnapshots(ship: Ship, systemSnapshots: List<SnapshotSystem>): List<SnapshotRoom> {
        val systems = ship.systems.filterIsInstance<MainSystem>()
        return systemSnapshots.mapIndexedNotNull { index, snapshot ->
            val room = systems.getOrNull(index)?.room ?: return@mapIndexedNotNull null
            SnapshotRoom(1_000L + room.id, room.id, snapshot.id)
        }
    }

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
            systemRoomSnapshots(ship, systemSnapshots),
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
            emptyList(),
        )

        val weapon = ship.hardpoints[0].weapon!!
        assertEquals("TEST_PROJECTION_LASER", weapon.type.name)
        assertTrue(weapon.isPowered)
    }

    @Test
    fun projectionWeaponChargeOnlyAdvancesWhenAllowed() {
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
        val weapon = ship.hardpoints[0].weapon!!
        weapon.setCoopProjectionState(true, 0.25f)

        weapon.updateCoopProjectionWeaponState(0.5f, canCharge = false)
        assertEquals(2.5f, weapon.timeCharged, 0.0001f)
        weapon.updateCoopProjectionWeaponState(0.5f, canCharge = true)
        assertEquals(3f, weapon.timeCharged, 0.0001f)
    }

    @Test
    fun chainWeaponSnapshotInstallsCountBeforeChargeProgress() {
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

        syncCoopProjectionPowerState(
            ship,
            emptyList(),
            listOf(
                SnapshotWeapon(
                    slot = 0,
                    blueprintId = "TEST_PROJECTION_LASER",
                    powered = true,
                    chargeProgress = 0.5f,
                    chainCount = 2,
                    targetRoomId = null,
                    autofire = false,
                ),
            ),
            emptyList(),
        )

        val weapon = ship.hardpoints[0].weapon!!
        assertEquals(2, weapon.chainCount)
        assertEquals(6f, weapon.chargeTime, 0.0001f)
        assertEquals(3f, weapon.timeCharged, 0.0001f)
    }

    @Test
    fun multiChargeWeaponSnapshotInstallsAndAdvancesExtraCharges() {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINTS),
            playerShip = "PLAYER_SHIP_PROJECTION_POWER",
        )
        val ship = kit.player

        syncCoopProjectionPowerState(
            ship,
            emptyList(),
            listOf(
                SnapshotWeapon(
                    slot = 0,
                    blueprintId = "TEST_PROJECTION_CHARGE_LASER",
                    powered = true,
                    chargeProgress = 0.5f,
                    targetRoomId = null,
                    autofire = false,
                    extraCharges = 1,
                ),
            ),
            emptyList(),
        )

        val weapon = ship.hardpoints[0].weapon!!
        assertEquals(1, weapon.extraCharges)
        assertEquals(5f, weapon.timeCharged, 0.0001f)

        weapon.updateCoopProjectionWeaponState(5f, canCharge = true)
        assertEquals(2, weapon.extraCharges)
        assertEquals(0f, weapon.timeCharged, 0.0001f)
        weapon.updateCoopProjectionWeaponState(10f, canCharge = true)
        assertEquals(3, weapon.totalReadyCharges)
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

        syncCoopProjectionPowerState(ship, systemSnapshots, emptyList(), systemRoomSnapshots(ship, systemSnapshots))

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
            val systemSnapshots = systems.mapIndexed { index, system ->
                SnapshotSystem(
                    index + 1L,
                    system.codename,
                    system.powerSelected,
                    system.energyLevels,
                    system.undamagedEnergy,
                    mindControlTimeRemaining = if (system is MindControl) remaining else null,
                )
            }
            syncCoopProjectionPowerState(
                ship,
                systemSnapshots,
                emptyList(),
                systemRoomSnapshots(ship, systemSnapshots),
            )
        }

        applyTimer(12f)
        assertEquals(12f, mind.timeRemaining)
        assertTrue(mind.active)
        applyTimer(8f)
        assertEquals(8f, mind.timeRemaining)
    }

    @Test
    fun cloakStateInstallsAndAdvancesInProjectionShips() {
        val kit = InGameTest(
            extraBlueprints = listOf(CLOAKING_BLUEPRINT),
            playerShip = "PLAYER_SHIP_PROJECTION_CLOAKING",
        )
        val ship = kit.player
        val cloak = ship.cloaking!!
        val systems = ship.systems.filterIsInstance<MainSystem>()

        fun apply(remaining: Float?, animationTimer: Float?) {
            val systemSnapshots = systems.mapIndexed { index, system ->
                SnapshotSystem(
                    index + 1L,
                    system.codename,
                    system.powerSelected,
                    system.energyLevels,
                    system.undamagedEnergy,
                    cloakTimeRemaining = if (system is Cloaking) remaining else null,
                    cloakAnimationTimer = if (system is Cloaking) animationTimer else null,
                )
            }
            syncCoopProjectionPowerState(
                ship,
                systemSnapshots,
                emptyList(),
                systemRoomSnapshots(ship, systemSnapshots),
            )
        }

        apply(remaining = 5f, animationTimer = 0f)
        assertTrue(cloak.active)
        assertTrue(ship.isCloakActive)
        assertEquals(1f, cloak.cloakFade, 0.0001f)
        assertEquals(0.5f, ship.interiorAlpha, 0.0001f)

        cloak.updateCoopProjection(0.25f)
        assertEquals(4.75f, cloak.timeRemaining!!, 0.0001f)

        apply(remaining = null, animationTimer = Cloaking.FADE_TIMER)
        assertFalse(cloak.active)
        assertFalse(ship.isCloakActive)
        assertEquals(1f, cloak.cloakFade, 0.0001f)

        cloak.updateCoopProjection(0.25f)
        assertEquals(0.5f, cloak.cloakFade, 0.0001f)
        assertEquals(0.75f, ship.interiorAlpha, 0.0001f)
    }

    @Test
    fun backupBatteryStateInstallsAndAdvancesInProjectionShips() {
        val kit = InGameTest(
            extraBlueprints = listOf(BATTERY_BLUEPRINT),
            playerShip = "PLAYER_SHIP_PROJECTION_BATTERY",
        )
        val ship = kit.player
        assertNull(ship.backupBattery)

        fun apply(remaining: Float?) {
            syncCoopProjectionBackupBatteries(
                ship,
                listOf(SnapshotBackupBattery(42, remaining)),
                listOf(SnapshotRoom(1, 2, 42)),
            )
        }

        apply(12f)
        val battery = ship.backupBattery!!
        assertEquals(12f, battery.timeRemaining!!, 0.0001f)
        assertEquals(2, battery.contributedPower)

        battery.updateCoopProjection(0.25f)
        assertEquals(11.75f, battery.timeRemaining!!, 0.0001f)

        apply(null)
        assertNull(battery.timeRemaining)
        assertEquals(0, battery.contributedPower)
    }

    @Test
    fun hackingStateInstallsAndClearsFromSnapshots() {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINTS),
            playerShip = "PLAYER_SHIP_PROJECTION_HACKING",
        )
        val ship = kit.player
        val hacking = ship.hacking!!
        val weapons = ship.weaponSystems.single()
        val systems = ship.systems.filterIsInstance<MainSystem>()

        fun apply(launched: Boolean, landed: Boolean, pulse: Float?, hacked: Boolean, active: Boolean) {
            val systemSnapshots = systems.mapIndexed { index, system ->
                SnapshotSystem(
                    index + 1L,
                    system.codename,
                    system.powerSelected,
                    system.energyLevels,
                    system.undamagedEnergy,
                    hackingProbeLaunched = if (system is Hacking) launched else null,
                    hackingProbeLanded = if (system is Hacking) landed else null,
                    hackingPulseTimeRemaining = if (system is Hacking) pulse else null,
                    hackedPoweredUp = if (system == weapons) hacked else false,
                    hackedActive = if (system == weapons) active else false,
                )
            }
            syncCoopProjectionPowerState(
                ship,
                systemSnapshots,
                emptyList(),
                systemRoomSnapshots(ship, systemSnapshots),
            )
        }

        apply(launched = true, landed = true, pulse = 4.25f, hacked = true, active = true)
        assertTrue(hacking.droneLaunched)
        assertTrue(hacking.droneLanded)
        assertFalse(hacking.droneInFlight)
        assertTrue(hacking.active)
        assertTrue(weapons.isHackedPoweredUp)
        assertTrue(weapons.isHackActive)

        apply(launched = false, landed = false, pulse = null, hacked = false, active = false)
        assertFalse(hacking.droneLaunched)
        assertFalse(hacking.droneLanded)
        assertFalse(hacking.active)
        assertFalse(weapons.isHackedPoweredUp)
        assertFalse(weapons.isHackActive)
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
    fun subsystemSnapshotInstallsMissingDoorControlAndPowerState() {
        val kit = InGameTest(
            extraBlueprints = listOf(DOORS_BLUEPRINT),
            playerShip = "PLAYER_SHIP_PROJECTION_DOORS",
        )
        val ship = kit.player
        assertNull(ship.doorsSystem)

        syncCoopProjectionSubsystemState(
            ship,
            listOf(SnapshotSubSystem(42, "doors", 2, 2, hackedPoweredUp = true, hackedActive = false)),
            listOf(SnapshotRoom(1, 1, 42)),
        )

        val doors = ship.doorsSystem!!
        assertEquals(2, doors.energyLevels)
        assertEquals(2, doors.undamagedEnergy)
        assertEquals(2, doors.effectivePower)
        assertTrue(doors.isHackedPoweredUp)
        assertFalse(doors.isHackActive)

        val boarder = kit.addCrew(ship, ship.rooms[1], AbstractCrew.SlotType.INTRUDER, null)
        assertTrue(ship.doors.first().isLockedFor(boarder))

        syncCoopProjectionSubsystemState(
            ship,
            listOf(SnapshotSubSystem(42, "doors", 2, 0)),
            listOf(SnapshotRoom(1, 1, 42)),
        )

        assertEquals(0, doors.undamagedEnergy)
        assertFalse(ship.doors.first().isLockedFor(boarder))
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

    @Test
    fun augmentBlueprintIdsInstallAndClearProjectionAugments() {
        val kit = InGameTest(extraBlueprints = listOf(AUGMENT_BLUEPRINT))
        val ship = kit.player
        assertTrue(ship.augments.isEmpty())

        syncCoopProjectionAugments(
            ship,
            listOf("TEST_PROJECTION_AUGMENT"),
            listOf("TEST_OVERFLOW_AUGMENT"),
        )

        assertEquals(listOf("TEST_PROJECTION_AUGMENT"), ship.augments.map { it.name })
        assertEquals(listOf("TEST_OVERFLOW_AUGMENT"), ship.overflowAugments.map { it.name })
        assertTrue(ship.hasAugment("TEST_PROJECTION_AUGMENT"))
        assertFalse(ship.hasAugment("TEST_OVERFLOW_AUGMENT"))

        syncCoopProjectionAugments(ship, emptyList(), emptyList())

        assertTrue(ship.augments.isEmpty())
        assertTrue(ship.overflowAugments.isEmpty())
        assertFalse(ship.hasAugment("TEST_PROJECTION_AUGMENT"))
    }

    @Test
    fun equipmentBlueprintIdsInstallAndClearProjectionCargoAndDrones() {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINTS),
            playerShip = "PLAYER_SHIP_PROJECTION_EQUIPMENT",
        )
        val ship = kit.player
        val weapon = kit.state.blueprintManager.getOrNull("TEST_PROJECTION_LASER")!!
        assertTrue(ship.cargoBlueprints.all { it == null })
        assertTrue(ship.droneSystems.single().drones.all { it == null })

        syncCoopProjectionEquipment(
            ship,
            listOf("TEST_PROJECTION_LASER", ""),
            listOf("TEST_PROJECTION_DRONE", ""),
            listOf("TEST_PROJECTION_LASER"),
        )

        assertSame(weapon, ship.cargoBlueprints[0])
        assertNull(ship.cargoBlueprints[1])
        assertSame(weapon, ship.overflowItems.single())
        assertEquals("TEST_PROJECTION_DRONE", ship.droneSystems.single().drones[0]?.type?.name)
        assertNull(ship.droneSystems.single().drones[1])

        syncCoopProjectionEquipment(
            ship,
            listOf("", ""),
            listOf("", ""),
            emptyList(),
        )

        assertTrue(ship.cargoBlueprints.all { it == null })
        assertTrue(ship.overflowItems.isEmpty())
        assertTrue(ship.droneSystems.single().drones.all { it == null })
    }

    @Test
    fun systemSnapshotReplacesAnIncompatibleSystemInTheSameSlot() {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINTS),
            playerShip = "PLAYER_SHIP_PROJECTION_REPLACE",
        )
        val ship = kit.player
        val medbay = ship.medbay!!
        val room = medbay.room!!
        assertNull(ship.clonebay)

        syncCoopProjectionPowerState(
            ship,
            listOf(SnapshotSystem(42, "clonebay", 1, 2, 1)),
            emptyList(),
            listOf(SnapshotRoom(1, room.id, 42)),
        )

        assertNull(ship.medbay)
        assertNotNull(ship.clonebay)
        assertSame(room, ship.clonebay!!.room)
    }

    companion object {
        private const val AUGMENT_BLUEPRINT = """
<FTL>
    <augBlueprint name="TEST_PROJECTION_AUGMENT">
        <cost>10</cost>
        <rarity>1</rarity>
        <stackable>true</stackable>
    </augBlueprint>
    <augBlueprint name="TEST_OVERFLOW_AUGMENT">
        <cost>10</cost>
        <rarity>1</rarity>
        <stackable>true</stackable>
    </augBlueprint>
</FTL>
"""

        private const val DOORS_BLUEPRINT = """
<FTL>
    <systemBlueprint name="doors">
        <type>doors</type>
        <startPower>2</startPower>
        <maxPower>2</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>

    <shipBlueprint name="PLAYER_SHIP_PROJECTION_DOORS" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="10"/>
        <systemList>
            <pilot power="1" max="2" room="0"/>
            <doors power="2" max="2" room="1" start="false"/>
        </systemList>
    </shipBlueprint>
</FTL>
"""

        private const val BATTERY_BLUEPRINT = """
<FTL>
    <systemBlueprint name="battery">
        <type>battery</type>
        <startPower>1</startPower>
        <maxPower>2</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>

    <shipBlueprint name="PLAYER_SHIP_PROJECTION_BATTERY" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="10"/>
        <systemList>
            <pilot power="1" max="2" room="1"/>
            <battery power="1" max="2" room="2" start="false"/>
        </systemList>
    </shipBlueprint>
</FTL>
"""

        private const val CLOAKING_BLUEPRINT = """
<FTL>
    <systemBlueprint name="cloaking">
        <type>cloaking</type>
        <startPower>1</startPower>
        <maxPower>3</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>

    <shipBlueprint name="PLAYER_SHIP_PROJECTION_CLOAKING" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="10"/>
        <systemList>
            <pilot power="1" max="2" room="1"/>
            <cloaking power="1" max="3" room="2"/>
        </systemList>
    </shipBlueprint>
</FTL>
"""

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
        <boost>
            <type>cooldown</type>
            <amount>2</amount>
            <count>3</count>
        </boost>
        <power>2</power>
        <cost>10</cost>
        <rarity>0</rarity>
        <weaponArt>generic_test_weapon</weaponArt>
        <iconImage>dummy_anim</iconImage>
    </weaponBlueprint>

    <weaponBlueprint name="TEST_PROJECTION_CHARGE_LASER">
        <type>LASER</type>
        <damage>1</damage>
        <shots>1</shots>
        <cooldown>10</cooldown>
        <chargeLevels>3</chargeLevels>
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

    <droneBlueprint name="TEST_PROJECTION_DRONE">
        <type>COMBAT</type>
        <power>1</power>
        <rarity>0</rarity>
    </droneBlueprint>
    <systemBlueprint name="drones">
        <type>drones</type>
        <startPower>2</startPower>
        <maxPower>4</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>
    <systemBlueprint name="clonebay">
        <type>clonebay</type>
        <startPower>1</startPower>
        <maxPower>3</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>
    <shipBlueprint name="PLAYER_SHIP_PROJECTION_EQUIPMENT" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="8"/>
        <maxCargo>2</maxCargo>
        <droneSlots>2</droneSlots>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="2" room="1"/>
            <drones power="2" max="2" room="3"/>
        </systemList>
    </shipBlueprint>
    <shipBlueprint name="PLAYER_SHIP_PROJECTION_REPLACE" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="8"/>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="2" room="1"/>
            <medbay power="1" room="3" start="true"/>
            <clonebay power="1" room="3" start="false"/>
        </systemList>
    </shipBlueprint>

    <systemBlueprint name="hacking">
        <type>hacking</type>
        <startPower>1</startPower>
        <maxPower>3</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>
    <shipBlueprint name="PLAYER_SHIP_PROJECTION_HACKING" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="8"/>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="2" room="1"/>
            <weapons power="1" max="1" room="3"/>
            <hacking power="1" max="3" room="4"/>
        </systemList>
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
