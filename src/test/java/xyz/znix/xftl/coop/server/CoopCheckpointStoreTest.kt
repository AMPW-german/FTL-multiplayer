package xyz.znix.xftl.coop.server

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.crew.LivingCrew
import java.nio.file.Files
import java.nio.file.Path

class CoopCheckpointStoreTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun checkpointRoundTripsWithoutTouchingTheSinglePlayerContinueSave() {
        val archive = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", archive.toFile().isFile)

        HeadlessGameContent.load(archive, enableAdvancedEdition = true).use { loaded ->
            val runtime = loaded.createFleetRuntime(
                "checkpoint-game",
                listOf(
                    CoopSeatLoadout(1, loaded.defaultPlayerShipBlueprintId),
                    CoopSeatLoadout(2, loaded.defaultPlayerShipBlueprintId),
                ),
            )
            runtime.headlessEventState()?.second?.let { event ->
                check(runtime.chooseHeadlessEventOption(event.choices.first { it.enabled }.choiceId))
            }
            val donatedCrew = runtime.shipForSeat(1)!!.crew.filterIsInstance<LivingCrew>()
                .first { it.ownerShip === runtime.shipForSeat(1) }
            val donatedCrewName = donatedCrew.info.name
            val donatedCrewId = runtime.snapshot(1).ships.first { it.ownerSeatId == 1 }
                .crew.first { it.name == donatedCrewName }.id
            assertNull(
                runtime.applyFleetGift(
                    1,
                    CoopMessage.FleetGift(1, 0, 2, 1, 0, 0, 0, emptyList(), listOf(donatedCrewId)),
                ),
            )
            runtime.shipForSeat(1)!!.coopScrapCollected = 320
            runtime.shipForSeat(1)!!.coopCrewLost = 1
            runtime.shipForSeat(2)!!.coopScrapCollected = 210
            runtime.shipForSeat(2)!!.coopCrewLost = 2
            val path = temporary.root.toPath().resolve("campaign.coop.xml")
            val store = CoopCheckpointStore(path, loaded.gameplayFingerprint)
            val seats = listOf(CheckpointSeat(1, "captain"), CheckpointSeat(2, "guest", pingColourRgb = 0x35C7FF))

            store.save(runtime, "checkpoint-game", seats, committedRevision = 17)
            val bytes = Files.readAllBytes(path)
            val restored = store.load(loaded.content)
            val restoredRuntime = restored.createRuntime()

            assertEquals("checkpoint-game", restored.gameId)
            assertEquals(17, restored.committedRevision)
            assertEquals(listOf("captain", "guest"), restored.seats.map { it.playerName })
            assertEquals(0x35C7FF, restored.seats.single { it.seatId == 2 }.pingColourRgb)
            assertEquals(0, restored.seats.single { it.seatId == 2 }.opponentIndex)
            assertEquals(runtime.game.player.type.name, restored.game.player.type.name)
            assertEquals(loaded.defaultPlayerShipBlueprintId, restoredRuntime.shipForSeat(2)!!.type.name)
            assertEquals(2, restored.game.opponents.single().coopSeatId)
            assertEquals(320, restoredRuntime.shipForSeat(1)!!.coopScrapCollected)
            assertEquals(1, restoredRuntime.shipForSeat(1)!!.coopCrewLost)
            assertEquals(210, restoredRuntime.shipForSeat(2)!!.coopScrapCollected)
            assertEquals(2, restoredRuntime.shipForSeat(2)!!.coopCrewLost)
            val restoredGuest = restoredRuntime.shipForSeat(2)!!
            val restoredCrew = restoredGuest.crew.filterIsInstance<LivingCrew>()
                .first { it.info.name == donatedCrewName }
            assertSame(restoredGuest, restoredCrew.ownerShip)
            assertSame(restoredGuest, restoredCrew.room.ship)
            assertTrue(restored.rollbackNotice.contains("revision 17"))
            assertFalse(Files.exists(temporary.root.toPath().resolve("continue.xml")))

            try {
                CoopCheckpointStore(path, "incompatible-content").load(loaded.content)
                throw AssertionError("Expected an incompatible checkpoint to be rejected")
            } catch (_: CheckpointCompatibilityException) {
                assertArrayEquals(bytes, Files.readAllBytes(path))
            }
        }
    }

    @Test
    fun corruptCheckpointIsRejectedWithoutChangingTheFile() {
        val archive = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", archive.toFile().isFile)

        HeadlessGameContent.load(archive, enableAdvancedEdition = true).use { loaded ->
            val path = temporary.root.toPath().resolve("corrupt.coop.xml")
            val original = "<coopCheckpoint><xftlSaveGame".toByteArray(Charsets.UTF_8)
            Files.write(path, original)

            try {
                CoopCheckpointStore(path, loaded.gameplayFingerprint).load(loaded.content)
                fail("Expected corrupt checkpoint XML to be rejected")
            } catch (_: CheckpointCompatibilityException) {
                assertArrayEquals(original, Files.readAllBytes(path))
            }
        }
    }

    @Test
    fun checkpointKeepsPrimaryHullMappingWhenTheOriginalHostWasRemoved() {
        val archive = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", archive.toFile().isFile)

        HeadlessGameContent.load(archive, enableAdvancedEdition = true).use { loaded ->
            val runtime = loaded.createFleetRuntime(
                "promoted-host",
                (1..3).map { CoopSeatLoadout(it, loaded.defaultPlayerShipBlueprintId) },
            )
            runtime.headlessEventState()?.second?.let { event ->
                check(runtime.chooseHeadlessEventOption(event.choices.first { it.enabled }.choiceId))
            }
            runtime.removeSeat(1)
            val path = temporary.root.toPath().resolve("promoted.coop.xml")
            val store = CoopCheckpointStore(path, loaded.gameplayFingerprint)

            store.save(
                runtime,
                "promoted-host",
                listOf(CheckpointSeat(2, "second"), CheckpointSeat(3, "third")),
                committedRevision = 9,
                ownerSeatId = 2,
            )
            val restored = store.load(loaded.content)
            val restoredRuntime = restored.createRuntime()

            assertEquals(2, restored.ownerSeatId)
            assertSame(restored.game.player, restoredRuntime.shipForSeat(2))
            assertEquals(setOf(2, 3), restoredRuntime.survivingSeatIds())
            assertEquals(3, restored.game.opponents.single().coopSeatId)
        }
    }
}
