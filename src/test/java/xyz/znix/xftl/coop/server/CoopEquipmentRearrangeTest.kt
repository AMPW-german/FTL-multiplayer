package xyz.znix.xftl.coop.server

import org.intellij.lang.annotations.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.StoreSaleSlot
import xyz.znix.xftl.systems.Drones
import xyz.znix.xftl.testkit.InGameTest
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint

class CoopEquipmentRearrangeTest {
    @Test
    fun equipsWeaponFromCargoIntoEmptyHardpoint() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val laser = kit.weapon("TEST_REARRANGE_LASER")
        kit.player.hardpoints[0].weapon = null
        kit.player.cargoBlueprints[0] = laser

        val result = runtime.applyRearrangeEquipment(
            1,
            CoopMessage.RearrangeEquipment(StoreSaleSlot.CARGO, 0, StoreSaleSlot.WEAPON, 0),
        )

        assertNull(result)
        assertEquals(laser, kit.player.hardpoints[0].weapon?.type)
        assertNull(kit.player.cargoBlueprints[0])
    }

    @Test
    fun swapsTwoEquippedWeaponsToReorderThem() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val laser = kit.weapon("TEST_REARRANGE_LASER")
        val beam = kit.weapon("TEST_REARRANGE_BEAM")
        kit.player.hardpoints[0].weapon = laser.buildInstance(kit.player)
        kit.player.hardpoints[1].weapon = beam.buildInstance(kit.player)

        val result = runtime.applyRearrangeEquipment(
            1,
            CoopMessage.RearrangeEquipment(StoreSaleSlot.WEAPON, 0, StoreSaleSlot.WEAPON, 1),
        )

        assertNull(result)
        assertEquals(beam, kit.player.hardpoints[0].weapon?.type)
        assertEquals(laser, kit.player.hardpoints[1].weapon?.type)
    }

    @Test
    fun unequipsWeaponIntoOccupiedCargoSlotSwappingContents() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val laser = kit.weapon("TEST_REARRANGE_LASER")
        val beam = kit.weapon("TEST_REARRANGE_BEAM")
        kit.player.hardpoints[0].weapon = laser.buildInstance(kit.player)
        kit.player.cargoBlueprints[1] = beam

        val result = runtime.applyRearrangeEquipment(
            1,
            CoopMessage.RearrangeEquipment(StoreSaleSlot.WEAPON, 0, StoreSaleSlot.CARGO, 1),
        )

        assertNull(result)
        assertEquals(beam, kit.player.hardpoints[0].weapon?.type)
        assertEquals(laser, kit.player.cargoBlueprints[1])
    }

    @Test
    fun equipsDroneFromCargoIntoEmptyDroneSlot() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val drone = kit.drone("TEST_REARRANGE_DRONE")
        val system = kit.player.droneSystems.single()
        system.drones[0] = null
        kit.player.cargoBlueprints[0] = drone

        val result = runtime.applyRearrangeEquipment(
            1,
            CoopMessage.RearrangeEquipment(StoreSaleSlot.CARGO, 0, StoreSaleSlot.DRONE, 0),
        )

        assertNull(result)
        assertEquals(drone, system.drones[0]?.type)
        assertNull(kit.player.cargoBlueprints[0])
    }

    @Test
    fun swapsTwoDronesToReorderThem() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val first = kit.drone("TEST_REARRANGE_DRONE")
        val second = kit.drone("TEST_REARRANGE_DRONE_2")
        val system = kit.player.droneSystems.single()
        system.drones[0] = Drones.DroneInfo(first, null)
        system.drones[1] = Drones.DroneInfo(second, null)

        val result = runtime.applyRearrangeEquipment(
            1,
            CoopMessage.RearrangeEquipment(StoreSaleSlot.DRONE, 0, StoreSaleSlot.DRONE, 1),
        )

        assertNull(result)
        assertEquals(second, system.drones[0]?.type)
        assertEquals(first, system.drones[1]?.type)
    }

    @Test
    fun movesAugmentIntoEmptyCargoLikeRearrangementIsRejected() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val augment = kit.state.blueprintManager["TEST_REARRANGE_AUGMENT"] as AugmentBlueprint
        kit.player.augments.add(augment)

        // Augments can't go in cargo, matching the single-player panel
        val result = runtime.applyRearrangeEquipment(
            1,
            CoopMessage.RearrangeEquipment(StoreSaleSlot.AUGMENT, 0, StoreSaleSlot.CARGO, 0),
        )

        assertEquals("INCOMPATIBLE_SLOT", result)
        assertEquals(listOf(augment), kit.player.augments)
    }

    @Test
    fun rearrangesAugmentsBetweenSlots() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val first = kit.state.blueprintManager["TEST_REARRANGE_AUGMENT"] as AugmentBlueprint
        val second = kit.state.blueprintManager["TEST_REARRANGE_AUGMENT_2"] as AugmentBlueprint
        kit.player.augments.add(first)
        kit.player.augments.add(second)

        val result = runtime.applyRearrangeEquipment(
            1,
            CoopMessage.RearrangeEquipment(StoreSaleSlot.AUGMENT, 0, StoreSaleSlot.AUGMENT, 1),
        )

        assertNull(result)
        assertEquals(listOf(second, first), kit.player.augments)
    }

    @Test
    fun rejectsWeaponIncompatibleWithDroneSlot() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val laser = kit.weapon("TEST_REARRANGE_LASER")
        kit.player.cargoBlueprints[0] = laser

        val result = runtime.applyRearrangeEquipment(
            1,
            CoopMessage.RearrangeEquipment(StoreSaleSlot.CARGO, 0, StoreSaleSlot.DRONE, 0),
        )

        assertEquals("INCOMPATIBLE_SLOT", result)
        assertEquals(laser, kit.player.cargoBlueprints[0])
    }

    @Test
    fun rejectsEmptySourceSlot() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        kit.player.cargoBlueprints[0] = null

        val result = runtime.applyRearrangeEquipment(
            1,
            CoopMessage.RearrangeEquipment(StoreSaleSlot.CARGO, 0, StoreSaleSlot.CARGO, 1),
        )

        assertEquals("EMPTY_SLOT", result)
    }

    @Test
    fun rejectsOutOfRangeSlotIndices() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val laser = kit.weapon("TEST_REARRANGE_LASER")
        kit.player.cargoBlueprints[0] = laser

        val result = runtime.applyRearrangeEquipment(
            1,
            CoopMessage.RearrangeEquipment(StoreSaleSlot.CARGO, 0, StoreSaleSlot.WEAPON, 99),
        )

        assertEquals("INVALID_SLOT", result)
        assertEquals(laser, kit.player.cargoBlueprints[0])
    }

    @Test
    fun appendsItemToOverflowBox() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val laser = kit.weapon("TEST_REARRANGE_LASER")
        kit.player.cargoBlueprints[0] = laser

        val result = runtime.applyRearrangeEquipment(
            1,
            CoopMessage.RearrangeEquipment(StoreSaleSlot.CARGO, 0, StoreSaleSlot.OVERFLOW_ITEM, -1),
        )

        assertNull(result)
        assertEquals(listOf(laser), kit.player.overflowItems)
        assertNull(kit.player.cargoBlueprints[0])
    }

    @Test
    fun rearrangementIsReflectedInSnapshot() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val laser = kit.weapon("TEST_REARRANGE_LASER")
        kit.player.hardpoints[0].weapon = null
        kit.player.cargoBlueprints[0] = laser

        runtime.applyRearrangeEquipment(
            1,
            CoopMessage.RearrangeEquipment(StoreSaleSlot.CARGO, 0, StoreSaleSlot.WEAPON, 0),
        )

        val snapshot = runtime.snapshot(1)
        val shipSnapshot = snapshot.ships.single { it.id == runtime.entityId(kit.player) }
        assertEquals("TEST_REARRANGE_LASER", shipSnapshot.weapons.single { it.slot == 0 }.blueprintId)
        assertEquals("", shipSnapshot.cargoBlueprintIds[0])
    }

    @Test
    fun barSwapKeepsWeaponChargeAndPoweredState() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val laser = kit.weapon("TEST_REARRANGE_LASER")
        val beam = kit.weapon("TEST_REARRANGE_BEAM")
        kit.player.hardpoints[0].weapon = laser.buildInstance(kit.player)
        kit.player.hardpoints[1].weapon = beam.buildInstance(kit.player)
        val laserInstance = kit.player.hardpoints[0].weapon!!
        laserInstance.timeCharged = 3.5f
        val weapons = kit.player.weaponsFor(laserInstance)!!
        assertTrue(weapons.setWeaponPower(laserInstance, true))

        val result = runtime.applyRearrangeEquipment(
            1,
            CoopMessage.RearrangeEquipment(
                StoreSaleSlot.WEAPON, 0, StoreSaleSlot.WEAPON, 1,
                preserveState = true,
            ),
        )

        assertNull(result)
        assertEquals(beam, kit.player.hardpoints[0].weapon?.type)
        assertEquals(laser, kit.player.hardpoints[1].weapon?.type)
        assertEquals(3.5f, kit.player.hardpoints[1].weapon!!.timeCharged, 0.0001f)
        assertTrue(kit.player.hardpoints[1].weapon!!.isPowered)
    }

    @Test
    fun barSwapOntoLaterEmptySlotPacksBackLikeSingleplayer() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val laser = kit.weapon("TEST_REARRANGE_LASER")
        kit.player.hardpoints[0].weapon = laser.buildInstance(kit.player)
        kit.player.hardpoints[1].weapon = null

        val result = runtime.applyRearrangeEquipment(
            1,
            CoopMessage.RearrangeEquipment(
                StoreSaleSlot.WEAPON, 0, StoreSaleSlot.WEAPON, 1,
                preserveState = true,
            ),
        )

        // cargoUpdated packs the weapons so the empty slots are at the end,
        // exactly as in the single-player bar: the net effect is no change.
        assertNull(result)
        assertEquals(laser, kit.player.hardpoints[0].weapon?.type)
        assertNull(kit.player.hardpoints[1].weapon)
    }

    @Test
    fun barSwapKeepsDroneInstancesAndPoweredState() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val first = kit.drone("TEST_REARRANGE_DRONE")
        val second = kit.drone("TEST_REARRANGE_DRONE_2")
        val system = kit.player.droneSystems.single()
        system.drones[0] = Drones.DroneInfo(first, null)
        system.drones[1] = Drones.DroneInfo(second, null)
        val infoFirst = system.drones[0]!!
        val infoSecond = system.drones[1]!!
        kit.player.dronesCount = 5
        assertTrue(system.setDronePower(0, true))

        val result = runtime.applyRearrangeEquipment(
            1,
            CoopMessage.RearrangeEquipment(
                StoreSaleSlot.DRONE, 0, StoreSaleSlot.DRONE, 1,
                preserveState = true,
            ),
        )

        assertNull(result)
        // The instances themselves are kept, so a deployed drone would survive
        assertTrue(system.drones[1] === infoFirst)
        assertTrue(system.drones[0] === infoSecond)
        assertTrue(system.drones[1]!!.powered)
    }

    @Test
    fun barSwapRejectsCrossTypeSlots() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val laser = kit.weapon("TEST_REARRANGE_LASER")
        kit.player.hardpoints[0].weapon = laser.buildInstance(kit.player)

        val result = runtime.applyRearrangeEquipment(
            1,
            CoopMessage.RearrangeEquipment(
                StoreSaleSlot.WEAPON, 0, StoreSaleSlot.DRONE, 0,
                preserveState = true,
            ),
        )

        assertEquals("INCOMPATIBLE_SLOT", result)
        assertEquals(laser, kit.player.hardpoints[0].weapon?.type)
    }

    private fun InGameTest.weapon(name: String): AbstractWeaponBlueprint =
        state.blueprintManager[name] as AbstractWeaponBlueprint

    private fun InGameTest.drone(name: String): DroneBlueprint =
        state.blueprintManager[name] as DroneBlueprint

    private fun createKit(): InGameTest {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINT_XML),
            playerShip = "TEST_SHIP_REARRANGE",
        )
        kit.powerUpAll()
        assertNotNull(kit.player.droneSystems.singleOrNull())
        assertTrue(kit.player.hardpoints.size >= 2)
        return kit
    }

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
    <weaponBlueprint name="TEST_REARRANGE_LASER">
        <type>LASER</type>
        <weaponArt>generic_test_weapon</weaponArt>
        <iconImage>dummy_anim</iconImage>
        <image>dummy_anim</image>
    </weaponBlueprint>
    <weaponBlueprint name="TEST_REARRANGE_BEAM">
        <type>BEAM</type>
        <length>1</length>
        <weaponArt>generic_test_weapon</weaponArt>
        <image>dummy_anim</image>
    </weaponBlueprint>
    <droneBlueprint name="TEST_REARRANGE_DRONE">
        <type>SHIP_REPAIR</type>
        <power>1</power>
        <speed>5</speed>
        <droneImage>test_ship_repair</droneImage>
    </droneBlueprint>
    <droneBlueprint name="TEST_REARRANGE_DRONE_2">
        <type>SHIP_REPAIR</type>
        <power>1</power>
        <speed>5</speed>
        <droneImage>test_ship_repair</droneImage>
    </droneBlueprint>
    <augBlueprint name="TEST_REARRANGE_AUGMENT">
        <cost>10</cost>
        <stackable>false</stackable>
    </augBlueprint>
    <augBlueprint name="TEST_REARRANGE_AUGMENT_2">
        <cost>10</cost>
        <stackable>false</stackable>
    </augBlueprint>
    <shipBlueprint name="TEST_SHIP_REARRANGE" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <weaponSlots>2</weaponSlots>
        <droneSlots>2</droneSlots>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="1" room="1"/>
            <engines power="1" max="1" room="2"/>
            <weapons power="3" max="3" room="3"/>
            <drones power="1" max="1" room="4"/>
        </systemList>
    </shipBlueprint>
</FTL>
"""
    }
}
