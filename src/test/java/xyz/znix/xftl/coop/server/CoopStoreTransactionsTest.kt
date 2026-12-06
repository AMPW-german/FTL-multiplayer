package xyz.znix.xftl.coop.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.Resource
import xyz.znix.xftl.game.StoreData
import xyz.znix.xftl.coop.protocol.StoreOfferKind
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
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
    fun coOpStoreStockScalesByFleetSizeWithoutChangingSoloGeneration() {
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
            val solo = StoreData().apply {
                generateRandomContents(game, Random(11), fleetSize = 1)
            }
            val fleet = StoreData().apply {
                generateRandomContents(game, Random(11), fleetSize = 3)
            }

            assertEquals((solo.availableResources[Resource.FUEL] ?: 0) * 3, fleet.availableResources[Resource.FUEL])
            assertEquals((solo.availableResources[Resource.MISSILES] ?: 0) * 3, fleet.availableResources[Resource.MISSILES])
            assertEquals((solo.availableResources[Resource.DRONES] ?: 0) * 3, fleet.availableResources[Resource.DRONES])
            assertTrue(fleet.weapons.size >= solo.weapons.size)
            assertTrue(fleet.drones.size >= solo.drones.size)
            assertTrue(fleet.augments.size >= solo.augments.size)
            assertTrue(fleet.crew.size >= solo.crew.size)
            assertTrue(fleet.systems.size >= solo.systems.size)
            assertTrue(
                listOf(
                    fleet.weapons.size - solo.weapons.size,
                    fleet.drones.size - solo.drones.size,
                    fleet.augments.size - solo.augments.size,
                    fleet.crew.size - solo.crew.size,
                    fleet.systems.size - solo.systems.size,
                ).any { it > 0 },
            )
        }
    }
}
