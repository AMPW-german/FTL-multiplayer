package xyz.znix.xftl.coop.server

import org.intellij.lang.annotations.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.coop.protocol.CampaignBeaconHazardIcon
import xyz.znix.xftl.coop.protocol.SnapshotEnvironmentType
import xyz.znix.xftl.testkit.InGameTest

class CoopMapScanningTest {
    @Test
    fun longRangeScannersOnAnyFleetHullRevealAdjacentDetailsToTheFleet() {
        val kit = scanTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, SCAN_SHIP)
        val runtime = HeadlessBattleRuntime(
            kit.state,
            seatShips = mapOf(1 to kit.player, 2 to ally),
        )
        val current = kit.state.currentBeacon
        val sector = current.sector
        val adjacent = current.neighbours.first { !it.visited }
        adjacent.event = kit.state.eventManager["TEST_SCANNED_SHIP_EVENT"].resolve()
        adjacent.clearEnvironment()
        val adjacentIndex = sector.beacons.indexOf(adjacent)

        val before = runtime.snapshot(1).campaignMap.beacons[adjacentIndex]
        assertFalse(before.advancedInfoVisible)
        assertFalse(before.shipVisible)
        assertEquals(CampaignBeaconHazardIcon.NONE, before.hazardIcon)

        ally.augments.add(kit.state.blueprintManager[AugmentBlueprint.LONG_RANGE_SCANNERS] as AugmentBlueprint)
        ally.cargoUpdated()

        val after = runtime.snapshot(1).campaignMap.beacons[adjacentIndex]
        assertTrue(after.basicInfoVisible)
        assertTrue(after.advancedInfoVisible)
        assertTrue(after.shipVisible)
        assertEquals(CampaignBeaconHazardIcon.NORMAL, after.hazardIcon)
        assertTrue(SnapshotEnvironmentType.ASTEROID in after.environmentTypes)

        val outside = sector.beacons.firstOrNull { it != current && it !in current.neighbours && !it.visited }
        if (outside != null) {
            val outsideSnapshot = runtime.snapshot(1).campaignMap.beacons[sector.beacons.indexOf(outside)]
            assertFalse(outsideSnapshot.advancedInfoVisible)
        }
    }

    @Test
    fun revealMapEventScansEveryBeaconInCoopSnapshots() {
        val kit = scanTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, SCAN_SHIP)
        val runtime = HeadlessBattleRuntime(
            kit.state,
            seatShips = mapOf(1 to kit.player, 2 to ally),
        )
        val sector = kit.state.currentBeacon.sector
        assertFalse(sector.mapRevealed)

        kit.state.showEventDialogue(kit.state.eventManager["TEST_REVEAL_MAP_EVENT"].resolve(), 19)
        val event = runtime.headlessEventState()?.second ?: error("Reveal-map event did not open")
        assertTrue(runtime.chooseHeadlessEventOption(event.choices.first { it.enabled }.choiceId))

        assertTrue(sector.mapRevealed)
        val beacons = runtime.snapshot(1).campaignMap.beacons
        assertTrue(beacons.isNotEmpty())
        assertTrue(beacons.all { it.basicInfoVisible })
        assertTrue(beacons.all { it.advancedInfoVisible })
    }

    private fun scanTestKit() = InGameTest(
        extraBlueprints = listOf(SCAN_BLUEPRINTS),
        extraEvents = listOf(SCAN_EVENTS),
        playerShip = SCAN_SHIP,
    )

    companion object {
        private const val SCAN_SHIP = "PLAYER_SHIP_SCAN_TEST"

        @Language("XML")
        private const val SCAN_BLUEPRINTS = """
<FTL>
    <augBlueprint name="ADV_SCANNERS">
        <cost>10</cost>
        <rarity>1</rarity>
        <stackable>false</stackable>
    </augBlueprint>
    <shipBlueprint name="PLAYER_SHIP_SCAN_TEST" layout="test_ship" img="test_ship">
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

        @Language("XML")
        private const val SCAN_EVENTS = """
<FTL>
    <event name="TEST_SCANNED_SHIP_EVENT">
        <text>A ship in asteroid field.</text>
        <ship load="TEST_ENEMY" hostile="true"/>
        <environment type="asteroid"/>
    </event>
    <event name="TEST_REVEAL_MAP_EVENT">
        <text>A scout offers to scan the sector.</text>
        <reveal_map/>
        <choice>
            <text>Hire the scout.</text>
            <event>
                <text>The scout reports back.</text>
            </event>
        </choice>
    </event>
    <ship name="TEST_ENEMY" blueprint="PLAYER_SHIP_SCAN_TEST"/>
</FTL>
"""
    }
}
