package xyz.znix.xftl.coop.server

import org.intellij.lang.annotations.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import xyz.znix.xftl.Ship
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.Resource
import xyz.znix.xftl.game.StoreData
import xyz.znix.xftl.coop.protocol.StoreOfferKind
import xyz.znix.xftl.coop.protocol.StoreSaleSlot
import xyz.znix.xftl.systems.SystemBlueprint
import xyz.znix.xftl.testkit.InGameTest
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint
import java.nio.file.Path
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.random.Random

class CoopStoreTransactionsTest {
    @Test
    fun competingBuyersCannotBothPurchaseTheLastResource() {
        val archive = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", archive.toFile().isFile)

        HeadlessGameContent.load(archive, enableAdvancedEdition = true).use { loaded ->
            val game = InGameState(
                null,
                loaded.content,
                loaded.content.blueprintManager.defaultPlayerShip,
                Difficulty.NORMAL,
                null,
            )
            val store = StoreData()
            val fuelCost = Resource.FUEL.getBlueprint(game)!!.cost
            store.availableResources[Resource.FUEL] = 1
            game.player.scrap = fuelCost
            val initialFuel = game.player.fuelCount
            val transactions = CoopStoreTransactions(game)
            val ready = CountDownLatch(1)
            val workers = Executors.newFixedThreadPool(2)

            try {
                val purchases = (1..2).map {
                    workers.submit<StorePurchaseResult> {
                        ready.await()
                        transactions.buyResource(store, game.player, Resource.FUEL, 1)
                    }
                }
                ready.countDown()
                val results = purchases.map { it.get(5, TimeUnit.SECONDS) }

                assertEquals(1, results.count { it.accepted })
                assertTrue(results.any { it.reason == "OUT_OF_STOCK" })
                assertEquals(0, store.availableResources[Resource.FUEL] ?: 0)
                assertEquals(0, game.player.scrap)
                assertEquals(initialFuel + 1, game.player.fuelCount)
            } finally {
                workers.shutdownNow()
            }
        }
    }

    @Test
    fun purchaseRemovesTheSelectedBlueprintOnlyAfterCapacityAndFundsAreValidated() {
        val archive = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", archive.toFile().isFile)

        HeadlessGameContent.load(archive, enableAdvancedEdition = true).use { loaded ->
            val game = InGameState(
                null,
                loaded.content,
                loaded.content.blueprintManager.defaultPlayerShip,
                Difficulty.NORMAL,
                null,
            )
            val weapon = loaded.content.blueprintManager.blueprints.values
                .filterIsInstance<AbstractWeaponBlueprint>()
                .first(game.player::hasRoomFor)
            val store = StoreData().apply {
                sections += StoreData.Section.WEAPONS
                weapons += weapon
            }
            game.player.scrap = weapon.cost

            val result = CoopStoreTransactions(game).purchase(
                store,
                game.player,
                StoreOfferKind.WEAPON,
                0,
                weapon.name,
                1,
            )

            assertTrue(result.accepted)
            assertEquals("PURCHASED", result.reason)
            assertEquals(0, game.player.scrap)
            assertEquals(null, store.weapons[0])
            assertTrue(game.player.cargoBlueprints.any { it === weapon } ||
                game.player.hardpoints.any { it.weapon?.type === weapon })
        }
    }

    @Test
    fun coOpStoreStockIsTheSumOfIndependentRetailStores() {
        val archive = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", archive.toFile().isFile)

        HeadlessGameContent.load(archive, enableAdvancedEdition = true).use { loaded ->
            val game = InGameState(
                null,
                loaded.content,
                loaded.content.blueprintManager.defaultPlayerShip,
                Difficulty.NORMAL,
                null,
            )
            game.addHeadlessCoopAlly(2, loaded.defaultPlayerShipBlueprintId)
            game.addHeadlessCoopAlly(3, loaded.defaultPlayerShipBlueprintId)
            val ships = game.headlessCoopPlayerShips
            val fuelTotals = HashSet<Int>()

            for (seed in 0 until 20) {
                val fleet = StoreData().apply {
                    generateCoopRandomContents(game, ships, Random(seed))
                }

                val fuel = fleet.availableResources[Resource.FUEL]!!
                fuelTotals += fuel
                assertTrue(fuel in 9..21)
                assertTrue(fleet.availableResources[Resource.MISSILES]!! in 6..18)
                assertTrue(fleet.availableResources[Resource.DRONES]!! in 6..12)
                assertEquals(fleet.sections.distinct().size, fleet.sections.size)

                val stock = mapOf(
                    StoreData.Section.WEAPONS to fleet.weapons,
                    StoreData.Section.DRONES to fleet.drones,
                    StoreData.Section.AUGMENTS to fleet.augments,
                    StoreData.Section.CREW to fleet.crew,
                )
                for ((section, items) in stock) {
                    if (section !in fleet.sections) {
                        assertTrue(items.isEmpty())
                        continue
                    }
                    assertTrue(items.size in 3..9)
                    assertEquals(0, items.size % StoreData.VANILLA_ITEMS_PER_SECTION)
                }
                assertTrue(fleet.systems.size <= StoreData.VANILLA_ITEMS_PER_SECTION * ships.size)
            }
            assertTrue(fuelTotals.any { it % 2 == 1 })

            val solo = StoreData().apply {
                generateRandomContents(game, Random(11))
            }
            assertTrue(solo.weapons.size <= StoreData.ITEMS_PER_SECTION)
            assertTrue(solo.drones.size <= StoreData.ITEMS_PER_SECTION)
            assertTrue(solo.augments.size <= StoreData.ITEMS_PER_SECTION)
            assertTrue(solo.crew.size <= StoreData.ITEMS_PER_SECTION)
            assertTrue(solo.systems.size <= StoreData.ITEMS_PER_SECTION)
        }
    }


    @Test
    fun duplicateSystemOffersAreSeparateStockButCannotBeInstalledTwice() {
        val kit = InGameTest(extraBlueprints = listOf(SYSTEM_STORE_XML), playerShip = "TEST_SYSTEM_STORE_SHIP")
        val ship = kit.player
        val drones = kit.state.blueprintManager["drones"] as SystemBlueprint
        val store = StoreData().apply {
            sections += StoreData.Section.SYSTEMS
            systems += drones
            systems += drones
        }
        ship.scrap = drones.cost * 2
        val transactions = CoopStoreTransactions(kit.state)

        val first = transactions.purchase(store, ship, StoreOfferKind.SYSTEM, 0, drones.name, 1)
        val second = transactions.purchase(store, ship, StoreOfferKind.SYSTEM, 1, drones.name, 1)

        assertTrue(first.accepted)
        assertEquals("NO_CAPACITY", second.reason)
        assertNull(store.systems[0])
        assertEquals(drones, store.systems[1])
        assertEquals(drones.cost, ship.scrap)
        assertEquals(1, ship.systems.count { it.blueprint == drones })
    }

    @Test
    fun duplicateDroneSystemOffersKeepTheirOwnFreeDrones() {
        val kit = InGameTest(extraBlueprints = listOf(SYSTEM_STORE_XML), playerShip = "TEST_SYSTEM_STORE_SHIP")
        val firstShip = kit.player
        val secondShip = Ship(kit.state.blueprintManager.getShip("TEST_SYSTEM_STORE_SHIP"), kit.state, null, null, null)
        secondShip.loadDefaultContents()
        val drones = kit.state.blueprintManager["drones"] as SystemBlueprint
        val firstDrone = kit.state.blueprintManager["TEST_FREE_DRONE_1"] as DroneBlueprint
        val secondDrone = kit.state.blueprintManager["TEST_FREE_DRONE_2"] as DroneBlueprint
        val store = StoreData().apply {
            sections += StoreData.Section.SYSTEMS
            systems += drones
            systems += drones
            freeDrones[0] = firstDrone
            freeDrones[1] = secondDrone
        }
        firstShip.scrap = drones.cost
        secondShip.scrap = drones.cost
        val transactions = CoopStoreTransactions(kit.state)

        val first = transactions.purchase(store, firstShip, StoreOfferKind.SYSTEM, 0, drones.name, 1)
        val second = transactions.purchase(store, secondShip, StoreOfferKind.SYSTEM, 1, drones.name, 1)

        assertTrue(first.accepted)
        assertTrue(second.accepted)
        assertTrue(hasDrone(firstShip, firstDrone))
        assertTrue(hasDrone(secondShip, secondDrone))
        assertTrue(store.freeDrones.isEmpty())
    }

    private fun hasDrone(ship: Ship, blueprint: DroneBlueprint): Boolean {
        return ship.cargoBlueprints.any { it == blueprint } ||
                ship.droneSystems.any { system -> system.drones.any { it?.type == blueprint } }
    }

    @Test
    fun systemPurchaseIsRejectedAtTheShipSystemLimit() {
        val kit = InGameTest(extraBlueprints = listOf(SYSTEM_STORE_XML), playerShip = "TEST_SYSTEM_LIMIT_SHIP")
        val ship = kit.player
        assertEquals(ship.maxMainSystems, ship.mainSystems.size)
        val drones = kit.state.blueprintManager["drones"] as SystemBlueprint
        val store = StoreData().apply {
            sections += StoreData.Section.SYSTEMS
            systems += drones
        }
        ship.scrap = drones.cost

        val result = CoopStoreTransactions(kit.state).purchase(
            store,
            ship,
            StoreOfferKind.SYSTEM,
            0,
            drones.name,
            1,
        )

        assertEquals("NO_CAPACITY", result.reason)
        assertEquals(drones, store.systems[0])
        assertEquals(drones.cost, ship.scrap)
    }

    companion object {
        @Language("XML")
        private const val SYSTEM_STORE_XML = """
<FTL>
    <systemBlueprint name="drones">
        <type>drones</type>
        <startPower>1</startPower>
        <maxPower>1</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>
    <droneBlueprint name="TEST_FREE_DRONE_1">
        <type>REPAIR</type>
        <power>1</power>
        <cost>10</cost>
        <rarity>1</rarity>
    </droneBlueprint>
    <droneBlueprint name="TEST_FREE_DRONE_2">
        <type>REPAIR</type>
        <power>1</power>
        <cost>10</cost>
        <rarity>1</rarity>
    </droneBlueprint>
    <shipBlueprint name="TEST_SYSTEM_STORE_SHIP" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <maxSystems>4</maxSystems>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="1" room="1"/>
            <engines power="1" max="1" room="2"/>
            <drones power="1" max="1" room="3" start="false"/>
        </systemList>
    </shipBlueprint>
    <shipBlueprint name="TEST_SYSTEM_LIMIT_SHIP" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <maxSystems>2</maxSystems>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="1" room="1"/>
            <engines power="1" max="1" room="2"/>
            <drones power="1" max="1" room="3" start="false"/>
        </systemList>
    </shipBlueprint>
</FTL>
"""
    }

    @Test
    fun saleRemovesTheSelectedCargoItemAndPaysHalfItsCost() {
        val archive = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", archive.toFile().isFile)

        HeadlessGameContent.load(archive, enableAdvancedEdition = true).use { loaded ->
            val game = InGameState(
                null,
                loaded.content,
                loaded.content.blueprintManager.defaultPlayerShip,
                Difficulty.NORMAL,
                null,
            )
            val weapon = loaded.content.blueprintManager.blueprints.values
                .filterIsInstance<AbstractWeaponBlueprint>()
                .first()
            game.player.cargoBlueprints[0] = weapon
            game.player.scrap = 17

            val result = CoopStoreTransactions(game).sell(
                game.player,
                StoreSaleSlot.CARGO,
                0,
                weapon.name,
            )

            assertTrue(result.accepted)
            assertEquals("SOLD", result.reason)
            assertEquals(weapon.cost / 2, result.totalCost)
            assertEquals(17 + weapon.cost / 2, game.player.scrap)
            assertNull(game.player.cargoBlueprints[0])
        }
    }

    @Test
    fun repairsChargeTheSectorPriceAndNeverExceedMaximumHull() {
        val archive = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", archive.toFile().isFile)

        HeadlessGameContent.load(archive, enableAdvancedEdition = true).use { loaded ->
            val game = InGameState(
                null,
                loaded.content,
                loaded.content.blueprintManager.defaultPlayerShip,
                Difficulty.NORMAL,
                null,
            )
            val transactions = CoopStoreTransactions(game)
            val price = when (game.currentBeacon.sector.difficultySectorNumber) {
                0, 1, 2 -> 2
                3, 4, 5 -> 3
                else -> 4
            }
            game.player.health = game.player.maxHealth - 3
            game.player.scrap = price * 3

            val one = transactions.repair(game.player, repairAll = false)
            assertTrue(one.accepted)
            assertEquals(price, one.totalCost)
            assertEquals(game.player.maxHealth - 2, game.player.health)

            val all = transactions.repair(game.player, repairAll = true)
            assertTrue(all.accepted)
            assertEquals(price * 2, all.totalCost)
            assertEquals(game.player.maxHealth, game.player.health)
            assertEquals(0, game.player.scrap)
            assertEquals("NO_REPAIR_NEEDED", transactions.repair(game.player, true).reason)
        }
    }
}
