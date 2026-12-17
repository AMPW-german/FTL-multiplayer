package xyz.znix.xftl.coop.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import xyz.znix.xftl.coop.protocol.CAMPAIGN_WAIT_CHOICE_ID
import xyz.znix.xftl.coop.protocol.SnapshotAntiShipBatteryTarget
import xyz.znix.xftl.game.FlagshipBoss
import xyz.znix.xftl.sector.Beacon
import java.nio.file.Path

class CoopFinalSectorTest {
    @Test
    fun headlessFlagshipSpawnsAndAppearsInSnapshots() {
        withRuntime { runtime ->
            dismissHeadlessEvent(runtime)
            val game = runtime.game
            val finalInfo = game.gameMap.sectors.last().single()
            val sector = game.gameMap.generateSector(finalInfo, game)
            val boss = sector.bosses.filterIsInstance<FlagshipBoss>().single()

            game.currentBeacon = boss.beacon

            val flagship = game.enemy
            assertNotNull(flagship)
            assertSame(boss, flagship!!.boss)
            assertTrue(boss.beacon.isOvertaken)

            val snapshot = runtime.snapshot(1)
            assertNull(snapshot.environment.antiShipBattery)
            val bossSnapshot = snapshot.ships.single { it.hostile && it.blueprintId == flagship.type.name }
            assertTrue(bossSnapshot.usesBossUi)
            assertEquals(
                sector.beacons.indexOf(boss.beacon),
                snapshot.campaignMap.bosses.single().beaconIndex,
            )
            assertEquals(
                sector.beacons.indexOf(boss.nextBeacon),
                snapshot.campaignMap.bosses.single().nextBeaconIndex,
            )
        }
    }

    @Test
    fun overtakenBeaconBatteryIsVisibleOnTheMapAndInBattle() {
        withRuntime { runtime ->
            dismissHeadlessEvent(runtime)
            val game = runtime.game
            val finalInfo = game.gameMap.sectors.last().single()
            val sector = game.gameMap.generateSector(finalInfo, game)
            game.currentBeacon = sector.startBeacon
            dismissHeadlessEvent(runtime)

            val targetIndices = sector.beacons.mapIndexedNotNull { index, beacon ->
                if (beacon.isOvertakeTargeted) index else null
            }
            val initialMap = runtime.snapshot(1).campaignMap
            assertEquals(targetIndices, initialMap.beacons.filter { it.willBeOvertaken }.map { it.index })

            var captured: Beacon? = null
            repeat(12) {
                if (captured != null)
                    return@repeat
                val alreadyOvertaken = sector.beacons.filter { it.isOvertaken }.toSet()
                game.advanceFleet()
                captured = sector.beacons.firstOrNull {
                    it.isOvertaken && it !in alreadyOvertaken && !it.isNebula && it.fleetBatteryTarget != null
                }
            }
            assertNotNull(captured)
            val beacon = captured!!

            val mapBeforeArrival = runtime.snapshot(1).campaignMap
            val beaconIndex = sector.beacons.indexOf(beacon)
            assertTrue(mapBeforeArrival.beacons.single { it.index == beaconIndex }.hasAntiShipBattery)

            game.currentBeacon = beacon
            val snapshot = runtime.snapshot(1)
            assertEquals(SnapshotAntiShipBatteryTarget.PLAYER, snapshot.environment.antiShipBattery?.target)
            assertTrue(snapshot.campaignMap.beacons.single { it.index == beaconIndex }.hasAntiShipBattery)
            assertTrue(snapshot.environment.fleetShips.isNotEmpty())
        }
    }

    @Test
    fun waitingAtTheFlagshipsDestinationStartsItsFight() {
        withRuntime { runtime ->
            dismissHeadlessEvent(runtime)
            val game = runtime.game
            val finalInfo = game.gameMap.sectors.last().single()
            val sector = game.gameMap.generateSector(finalInfo, game)
            val boss = sector.bosses.filterIsInstance<FlagshipBoss>().single()
            // Put the flagship in its prepare-to-jump state without the
            // wait, which could start an unrelated random encounter.
            boss.advanceFleet()
            assertTrue(boss.jumping)

            val currentBeacon = game.javaClass.getDeclaredField("currentBeacon")
            currentBeacon.isAccessible = true
            currentBeacon.set(game, boss.nextBeacon!!)

            game.headlessCoopPlayerShips.forEach { it.ftlChargeProgress = 1f }
            assertTrue(runtime.campaignChoices().any { it.choiceId == CAMPAIGN_WAIT_CHOICE_ID })
            assertTrue(runtime.commitCampaignChoice(CAMPAIGN_WAIT_CHOICE_ID))
            dismissHeadlessEvent(runtime)

            assertSame(boss, game.enemy?.boss)
            assertTrue(game.headlessCoopPlayerShips.all { it.ftlChargeProgress == 1f })
        }
    }

    @Test
    fun flagshipDestroyingTheBaseEndsTheHeadlessGame() {
        withRuntime { runtime ->
            dismissHeadlessEvent(runtime)
            val game = runtime.game
            val finalInfo = game.gameMap.sectors.last().single()
            val sector = game.gameMap.generateSector(finalInfo, game)
            val boss = sector.bosses.filterIsInstance<FlagshipBoss>().single()
            game.currentBeacon = sector.startBeacon
            dismissHeadlessEvent(runtime)

            while (boss.beacon != sector.finishBeacon)
                game.advanceFleet()
            repeat(2) {
                game.advanceFleet()
                assertTrue(!game.isFinished)
            }
            game.advanceFleet()

            assertTrue(game.isFinished)
            assertEquals("ENDED", runtime.snapshot(1).phase)
        }
    }

    private fun withRuntime(test: (HeadlessBattleRuntime) -> Unit) {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)
        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val runtime = loaded.createBattleRuntime("final-sector-test", 2, finalRun = true)
            test(runtime)
        }
    }

    private fun dismissHeadlessEvent(runtime: HeadlessBattleRuntime) {
        repeat(32) {
            val event = runtime.headlessEventState()?.second ?: return
            val choice = event.choices.firstOrNull { it.choiceId == "continue" && it.enabled }
                ?: event.choices.firstOrNull { it.enabled }
                ?: error("Stock event has no legal choice")
            check(runtime.chooseHeadlessEventOption(choice.choiceId))
        }
        error("Stock event chain did not close")
    }
}
