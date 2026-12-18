package xyz.znix.xftl.coop.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.coop.protocol.CAMPAIGN_WAIT_CHOICE_ID
import xyz.znix.xftl.testkit.InGameTest

internal const val DISTRESS_PLAYER_SHIP = "PLAYER_SHIP_DISTRESS_TEST"

internal const val DISTRESS_SHIP_XML = """
<FTL>
    <shipBlueprint name="PLAYER_SHIP_DISTRESS_TEST" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="1" room="1"/>
            <engines power="1" max="1" room="2"/>
            <weapons power="1" max="1" room="3"/>
        </systemList>
    </shipBlueprint>
</FTL>
"""

internal const val DISTRESS_EVENT_XML = """
<FTL>
    <event name="NO_FUEL"><text>Waiting.</text></event>
    <event name="NO_FUEL_DISTRESS"><text>Waiting with the beacon on.</text></event>
    <event name="NO_FUEL_FLEET"><text>The fleet.</text></event>
    <event name="NO_FUEL_FLEET_DLC"><text>The fleet.</text></event>
</FTL>
"""

class CoopDistressBeaconTest {
    @Test
    fun fleetOutOfFuelIsFleetWideAndReplicated() {
        val (kit, fleetRuntime) = createRuntime(playerFuel = 10, outOfFuelAlly = true)

        assertTrue(fleetRuntime.fleetOutOfFuel())
        assertTrue(fleetRuntime.snapshot(1).campaignMap.fleetOutOfFuel)
        assertFalse(fleetRuntime.snapshot(1).campaignMap.distressBeaconOn)

        kit.state.fuelDistressOn = true
        assertTrue(fleetRuntime.snapshot(1).campaignMap.distressBeaconOn)

        val (_, fueledRuntime) = createRuntime(playerFuel = 10)
        assertFalse(fueledRuntime.fleetOutOfFuel())
    }

    @Test
    fun waitingOutOfFuelUsesOrdinaryEventWhenDistressIsOff() {
        val (_, runtime) = createRuntime(playerFuel = 0, distress = false)

        commitWait(runtime)

        assertEquals("rootEvent::NO_FUEL", runtime.headlessEventState()?.second?.eventId)
    }

    @Test
    fun waitingOutOfFuelUsesDistressEventOnlyWhenDistressIsOn() {
        val (_, outOfFuelRuntime) = createRuntime(playerFuel = 0, distress = true)
        commitWait(outOfFuelRuntime)
        assertEquals("rootEvent::NO_FUEL_DISTRESS", outOfFuelRuntime.headlessEventState()?.second?.eventId)

        val (_, fueledRuntime) = createRuntime(playerFuel = 10, distress = true)
        commitWait(fueledRuntime)
        assertEquals("rootEvent::NO_FUEL", fueledRuntime.headlessEventState()?.second?.eventId)
    }

    private fun createRuntime(
        playerFuel: Int,
        distress: Boolean = false,
        outOfFuelAlly: Boolean = false,
    ): Pair<InGameTest, HeadlessBattleRuntime> {
        val kit = InGameTest(
            extraBlueprints = listOf(DISTRESS_SHIP_XML),
            extraEvents = listOf(DISTRESS_EVENT_XML),
            playerShip = DISTRESS_PLAYER_SHIP,
        )
        kit.player.coopFtlReadyOverride = true
        kit.player.fuelCount = playerFuel
        kit.state.fuelDistressOn = distress
        kit.state.opponents.forEach { it.hostile = false }
        val seatShips = mutableMapOf(1 to kit.player)
        if (outOfFuelAlly) {
            val ally = kit.state.addHeadlessCoopAlly(2, DISTRESS_PLAYER_SHIP)
            ally.coopFtlReadyOverride = true
            ally.fuelCount = 0
            seatShips[2] = ally
        }
        return kit to HeadlessBattleRuntime(kit.state, seatShips = seatShips)
    }

    private fun commitWait(runtime: HeadlessBattleRuntime) {
        assertTrue(runtime.campaignChoices().any { it.choiceId == CAMPAIGN_WAIT_CHOICE_ID })
        assertTrue(runtime.commitCampaignChoice(CAMPAIGN_WAIT_CHOICE_ID))
    }
}
