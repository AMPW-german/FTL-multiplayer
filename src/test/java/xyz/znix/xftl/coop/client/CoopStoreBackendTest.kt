package xyz.znix.xftl.coop.client

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.StoreCrewOffer
import xyz.znix.xftl.coop.protocol.StoreOfferKind
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.game.Resource
import xyz.znix.xftl.testkit.InGameTest
import java.util.concurrent.LinkedBlockingQueue

class CoopStoreBackendTest {
    @Test
    fun inventoryMirrorPreservesDuplicateCrewOffersBySlot() {
        val kit = InGameTest(
            extraBlueprints = listOf(
                """<FTL><droneBlueprint name="TEST_STORE_FREE_DRONE"><type>REPAIR</type><power>1</power><cost>10</cost></droneBlueprint></FTL>"""
            )
        )
        val session = CoopClientSession(CoopClient("127.0.0.1", 1, "test-build", "test-fingerprint"))
        val skillsA = Skill.entries.mapIndexed { index, _ -> if (index == 0) 1f else 0f }
        val skillsB = Skill.entries.mapIndexed { index, _ -> if (index == 1) 1f else 0f }
        session.store = CoopMessage.StoreInventoryState(
            beaconId = "1:0:0",
            revision = 7,
            resources = emptyMap(),
            offers = mapOf(StoreOfferKind.CREW to listOf("test_crew", "test_crew")),
            freeDroneIds = mapOf(0 to "TEST_STORE_FREE_DRONE"),
            crewOffers = listOf(
                StoreCrewOffer("test_crew", "First", 1, skillsA),
                StoreCrewOffer("test_crew", "Second", 2, skillsB),
            ),
            sections = listOf(StoreOfferKind.CREW),
            repairPrice = 3,
        )
        val backend = CoopStoreBackend(kit.state, session, "1:0:0", { kit.player }) {}

        backend.update()

        assertEquals(2, backend.store.crew.size)
        assertEquals("TEST_STORE_FREE_DRONE", backend.store.freeDrones[0]?.name)
        assertEquals("First", backend.store.crew[0]?.name)
        assertEquals(1, backend.store.crew[0]?.colour)
        assertEquals(1f, backend.store.crew[0]?.skills?.get(Skill.entries[0]))
        assertEquals("Second", backend.store.crew[1]?.name)
        assertEquals(2, backend.store.crew[1]?.colour)
        assertEquals(1f, backend.store.crew[1]?.skills?.get(Skill.entries[1]))
        assertEquals(3, backend.repairPrice)
    }

    @Test
    fun purchaseSendsServerMessageWithTheInventoryRevision() {
        val kit = InGameTest()
        val client = CoopClient("127.0.0.1", 1, "test-build", "test-fingerprint")
        val session = CoopClientSession(client)
        session.store = CoopMessage.StoreInventoryState(
            beaconId = "1:0:0",
            revision = 7,
            resources = mapOf(Resource.FUEL.name to 3),
            offers = emptyMap(),
            freeDroneIds = emptyMap(),
        )
        val backend = CoopStoreBackend(kit.state, session, "1:0:0", { kit.player }) {}
        val outgoing = outgoingMessages(client)
        outgoing.clear()

        backend.buyResource(Resource.FUEL)

        val purchase = outgoing.poll() as CoopMessage.StorePurchase
        assertEquals(7, purchase.expectedRevision)
        assertEquals(StoreOfferKind.RESOURCE, purchase.kind)
        assertEquals(0, purchase.slot)
        assertEquals(Resource.FUEL.name, purchase.itemId)
        assertEquals(1, purchase.units)
    }

    @Suppress("UNCHECKED_CAST")
    private fun outgoingMessages(client: CoopClient): LinkedBlockingQueue<CoopMessage> {
        val field = CoopClient::class.java.getDeclaredField("outgoing")
        field.isAccessible = true
        return field.get(client) as LinkedBlockingQueue<CoopMessage>
    }
}
