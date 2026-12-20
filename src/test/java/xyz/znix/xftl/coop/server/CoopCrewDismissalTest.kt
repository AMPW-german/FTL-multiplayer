package xyz.znix.xftl.coop.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.coop.protocol.CoopCommandKind
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.StoreOfferKind
import xyz.znix.xftl.crew.CrewBlueprint
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.game.StoreData
import xyz.znix.xftl.testkit.InGameTest

class CoopCrewDismissalTest {
    @Test
    fun onlyTheOwnerCanDismissCrewAndFreeAStoreHiringSlot() {
        val kit = createKit()
        val ally = kit.state.addHeadlessCoopAlly(2, kit.player.type.name)
        val runtime = HeadlessBattleRuntime(kit.state, seatShips = mapOf(1 to kit.player, 2 to ally))
        val race = kit.state.blueprintManager["human"] as CrewBlueprint
        repeat(kit.player.maxCrew) { index ->
            kit.player.addCrewMember(LivingCrewInfo(kit.state, race, "Crew $index", 0), false)
        }
        val before = runtime.snapshot(1).ships.first { it.ownerSeatId == 1 }
        val dismissedId = before.crew.first().id
        val command = CoopMessage.Command(1, 1, dismissedId, 0, CoopCommandKind.DISMISS_CREW, 0)

        val store = StoreData().apply {
            sections += StoreData.Section.CREW
            crew += LivingCrewInfo(kit.state, race, "Replacement", 0)
        }
        kit.player.scrap = race.cost
        val transactions = CoopStoreTransactions(kit.state)
        fun hire() = transactions.purchase(store, kit.player, StoreOfferKind.CREW, 0, race.name, 1)

        assertEquals("NO_CAPACITY", hire().reason)
        assertFalse(runtime.handleCommand(2, command).accepted)
        assertTrue(runtime.handleCommand(1, command).accepted)
        assertFalse(runtime.handleCommand(1, command.copy(commandId = 2)).accepted)
        assertTrue(hire().accepted)

        val after = runtime.snapshot(1).ships.first { it.ownerSeatId == 1 }
        assertEquals(kit.player.maxCrew, after.crew.size)
        assertFalse(after.crew.any { it.id == dismissedId })
        assertTrue(after.crew.any { it.name == "Replacement" })
    }

    @Test
    fun ownerCanDismissCrewWaitingInTheClonebay() {
        val kit = createKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val race = kit.state.blueprintManager["human"] as CrewBlueprint
        val member = kit.player.addCrewMember(LivingCrewInfo(kit.state, race, "Queued", 0), false)
        member.health = 0f
        member.onFinishedDying()
        kit.state.updatePlayerCrew()
        assertTrue(member in kit.state.playerCrew)
        val before = runtime.snapshot(1).ships.single()
        val crewId = before.clonebayQueue.single().id

        val command = CoopMessage.Command(1, 1, crewId, 0, CoopCommandKind.DISMISS_CREW, 0)
        assertTrue(runtime.handleCommand(1, command).accepted)
        assertTrue(runtime.snapshot(1).ships.single().clonebayQueue.isEmpty())
        assertFalse(member in kit.state.playerCrew)
    }

    private fun createKit() = InGameTest(
        extraBlueprints = listOf(
            """
                <FTL>
                    <systemBlueprint name="clonebay">
                        <type>clonebay</type>
                        <startPower>1</startPower>
                        <maxPower>3</maxPower>
                        <cost>1</cost>
                        <upgradeCost/>
                    </systemBlueprint>
                    <shipBlueprint name="PLAYER_SHIP_DISMISS_TEST" layout="test_ship" img="test_ship">
                        <health amount="30"/>
                        <maxPower amount="30"/>
                        <systemList>
                            <oxygen power="1" max="1" room="0"/>
                            <pilot power="1" max="1" room="1"/>
                            <clonebay power="1" max="1" room="4"/>
                        </systemList>
                    </shipBlueprint>
                </FTL>
            """.trimIndent(),
        ),
        playerShip = "PLAYER_SHIP_DISMISS_TEST",
    )
}
