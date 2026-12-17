package xyz.znix.xftl.sector

import org.intellij.lang.annotations.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.game.FlagshipBoss
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.testkit.InGameTest

/**
 * The last stand's map: where its own boss holds the base (the Mainframe,
 * see doc/game/mainframe.md) the base is in the last column, so the player
 * crosses the whole sector; and each beacon's picture over its background
 * for its column (SectorType.columnBackdrop), the hangar growing towards it.
 */
class LastStandTest {
    private fun lastStand(withBoss: Boolean): Pair<InGameTest, GameMap.SectorInfo> {
        val kit = InGameTest(sectorData = sectorData(withBoss), extraEvents = listOf(EVENT_XML))
        val map = kit.state.gameMap
        val final = map.sectors.last().single()
        assertEquals("FINAL", final.type.name)
        return kit to map.SectorInfo(final.columnNumber, 0, final.type, final.sectorClass)
    }

    @Test
    fun itsOwnBossIsInTheLastColumn() {
        val (kit, info) = lastStand(true)
        repeat(200) {
            val sector = kit.state.gameMap.generateSector(info, kit.state)
            assertTrue(sector.isLastStand)
            assertEquals(Sector.GRID_SIZE.x - 1, sector.finishBeacon.gridPos.x)
            assertNotNull(sector.findShortestPath(sector.startBeacon, sector.finishBeacon))
        }
    }

    @Test
    fun vanillasBaseIsStillInTheMiddle() {
        val (kit, info) = lastStand(false)
        repeat(50) {
            val sector = kit.state.gameMap.generateSector(info, kit.state)
            assertTrue(sector.finishBeacon.gridPos.x < Sector.GRID_SIZE.x - 1)
        }
    }

    @Test
    fun flagshipIsAtLeastTwoJumpsBehindThePlayer() {
        val (kit, info) = lastStand(false)
        repeat(50) {
            val sector = kit.state.gameMap.generateSector(info, kit.state)
            val boss = sector.bosses.filterIsInstance<FlagshipBoss>().single()
            val playerPath = sector.findShortestPath(sector.startBeacon, sector.finishBeacon)!!
            val flagshipPath = sector.findShortestPath(boss.beacon, sector.finishBeacon)!!
            assertTrue(flagshipPath.size in 3..5)
            assertTrue(flagshipPath.size * 2 - playerPath.size >= 2)
        }
    }

    @Test
    fun flagshipOvertakesBeaconsItVisits() {
        val (kit, info) = lastStand(false)
        val sector = kit.state.gameMap.generateSector(info, kit.state)
        val boss = sector.bosses.filterIsInstance<FlagshipBoss>().single()

        val start = boss.beacon
        assertTrue(start.isOvertaken)

        val next = boss.nextBeacon!!
        assertFalse(next.isOvertaken)
        boss.advanceFleet()
        assertSame(start, boss.beacon)
        assertFalse(next.isOvertaken)

        boss.advanceFleet()
        assertSame(next, boss.beacon)
        assertTrue(next.isOvertaken)
    }

    @Test
    fun jumpingToAnOvertakenBeaconTakesTheFleetBackdrop() {
        val (kit, info) = lastStand(false)
        val sector = kit.state.gameMap.generateSector(info, kit.state)
        val boss = sector.bosses.filterIsInstance<FlagshipBoss>().single()
        val target = sector.beacons.first {
            it != boss.beacon && it != sector.finishBeacon && !it.isOvertaken
        }
        target.isOvertaken = true

        kit.state.currentBeacon = target

        assertEquals(FleetBackground.REBEL, target.event.fleetBackground)
    }

    @Test
    fun flagshipDoesNotOvertakeABeaconThePlayerIsAlreadyAt() {
        val (kit, info) = lastStand(false)
        val sector = kit.state.gameMap.generateSector(info, kit.state)
        val boss = sector.bosses.filterIsInstance<FlagshipBoss>().single()
        val next = boss.nextBeacon!!

        kit.state.currentBeacon = next
        boss.advanceFleet()
        boss.advanceFleet()

        assertSame(next, boss.beacon)
        assertFalse(next.isOvertaken)
    }

    @Test
    fun drivingTheFlagshipOffProtectsABeacon() {
        val (kit, info) = lastStand(false)
        val sector = kit.state.gameMap.generateSector(info, kit.state)
        val boss = sector.bosses.filterIsInstance<FlagshipBoss>().single()
        val next = boss.nextBeacon!!

        kit.state.currentBeacon = next
        boss.advanceFleet()
        boss.advanceFleet()
        boss.bossShipKilled(kit.state.player)
        boss.advanceFleet()

        assertNotEquals(next, boss.beacon)
        assertFalse(next.isOvertaken)
    }

    @Test
    fun jumpingAwayWithoutDrivingTheFlagshipOffLosesTheBeacon() {
        val (kit, info) = lastStand(false)
        val sector = kit.state.gameMap.generateSector(info, kit.state)
        val boss = sector.bosses.filterIsInstance<FlagshipBoss>().single()
        val next = boss.nextBeacon!!

        kit.state.currentBeacon = next
        boss.advanceFleet()
        boss.advanceFleet()
        assertFalse(next.isOvertaken)

        boss.advanceFleet()
        assertTrue(next.isOvertaken)
    }

    @Test
    fun fleetTargetsAreTelegraphedBeforeTheyFall() {
        val (kit, info) = lastStand(false)
        val sector = kit.state.gameMap.generateSector(info, kit.state)
        kit.state.currentBeacon = sector.startBeacon

        val firstTargets = sector.beacons.filter { it.isOvertakeTargeted }
        assertEquals(2, firstTargets.size)
        assertTrue(firstTargets.none { it.isOvertaken || it.isBase })

        kit.state.advanceFleet()

        assertTrue(firstTargets.all { it.isOvertaken && !it.isOvertakeTargeted })
        val nextTargets = sector.beacons.filter { it.isOvertakeTargeted }
        assertEquals(2, nextTargets.size)
        assertTrue(nextTargets.none { it in firstTargets })
    }

    @Test
    fun onlyTheBaseIsSafeFromRandomFleetTargets() {
        val (kit, info) = lastStand(false)
        val sector = kit.state.gameMap.generateSector(info, kit.state)
        val boss = sector.bosses.filterIsInstance<FlagshipBoss>().single()
        val next = boss.nextBeacon!!
        kit.state.currentBeacon = next

        for (beacon in sector.beacons) {
            if (beacon != next && !beacon.isBase)
                beacon.isOvertaken = true
            beacon.isOvertakeTargeted = false
        }

        kit.state.advanceFleet()

        assertTrue(next.isOvertakeTargeted)
        assertFalse(sector.finishBeacon.isOvertakeTargeted)
    }

    @Test
    fun fleetTargetsAreSaved() {
        val (kit, _) = lastStand(false)
        val info = kit.state.gameMap.sectors.last().single()
        val sector = kit.state.gameMap.generateSector(info, kit.state)
        kit.state.currentBeacon = sector.startBeacon
        val targets = sector.beacons.filter { it.isOvertakeTargeted }.toSet()
        assertEquals(2, targets.size)

        val loaded = InGameState(null, kit.state.content, kit.state.saveGameState())
        val loadedTargets = loaded.currentBeacon.sector.beacons.filter { it.isOvertakeTargeted }.toSet()
        assertEquals(targets.map { it.pos }.toSet(), loadedTargets.map { it.pos }.toSet())
    }

    @Test
    fun flagshipDestroysTheBaseAfterThreeConsecutiveTurns() {
        val (kit, info) = lastStand(false)
        val sector = kit.state.gameMap.generateSector(info, kit.state)
        val boss = sector.bosses.filterIsInstance<FlagshipBoss>().single()

        while (boss.beacon != sector.finishBeacon) {
            boss.advanceFleet()
            assertFalse(kit.state.isFinished)
        }
        assertEquals(0, boss.baseTurns)
        assertTrue(sector.finishBeacon.isOvertaken)

        boss.advanceFleet()
        assertEquals(1, boss.baseTurns)
        assertFalse(kit.state.isFinished)
        boss.advanceFleet()
        assertEquals(2, boss.baseTurns)
        assertFalse(kit.state.isFinished)
        boss.advanceFleet()
        assertEquals(3, boss.baseTurns)
        assertTrue(kit.state.isFinished)
        assertTrue(sector.finishBeacon.isOvertaken)
    }

    @Test
    fun defeatingAFlagshipStageResetsTheBaseCountdown() {
        val (kit, info) = lastStand(false)
        val sector = kit.state.gameMap.generateSector(info, kit.state)
        val boss = sector.bosses.filterIsInstance<FlagshipBoss>().single()

        while (boss.beacon != sector.finishBeacon)
            boss.advanceFleet()
        boss.advanceFleet()
        boss.advanceFleet()
        assertEquals(2, boss.baseTurns)
        assertTrue(sector.finishBeacon.isOvertaken)

        boss.bossShipKilled(kit.state.player)
        assertEquals(0, boss.baseTurns)
        assertTrue(boss.jumping)
        assertFalse(sector.finishBeacon.isOvertaken)

        boss.advanceFleet()
        assertNotEquals(sector.finishBeacon, boss.beacon)
        assertEquals(0, boss.baseTurns)
        assertFalse(kit.state.isFinished)
    }

    @Test
    fun theBaseCountdownIsSaved() {
        val (kit, _) = lastStand(false)
        val info = kit.state.gameMap.sectors.last().single()
        val sector = kit.state.gameMap.generateSector(info, kit.state)
        val boss = sector.bosses.filterIsInstance<FlagshipBoss>().single()
        kit.state.currentBeacon = sector.startBeacon

        while (boss.beacon != sector.finishBeacon)
            boss.advanceFleet()
        boss.advanceFleet()
        assertEquals(1, boss.baseTurns)

        val loaded = InGameState(null, kit.state.content, kit.state.saveGameState())
        val loadedBoss = loaded.currentBeacon.sector.bosses.filterIsInstance<FlagshipBoss>().single()
        assertEquals(1, loadedBoss.baseTurns)
    }

    @Test
    fun eachBeaconHasItsColumnsPicture() {
        val (kit, info) = lastStand(true)
        val sector = kit.state.gameMap.generateSector(info, kit.state)
        for (beacon in sector.beacons) {
            val path = beacon.getEnvironment(kit.state).columnBackdrop
            val match = Regex("img/stars/test_hangar_(\\d+)_(\\d+)\\.png").matchEntire(path!!)
            assertNotNull(path, match)
            assertEquals(beacon.gridPos.x, match!!.groupValues[1].toInt())
            assertTrue(match.groupValues[2].toInt() in 0 until 2)
        }

        // and nothing else in it: it's indoors
        for (beacon in sector.beacons) {
            assertEquals(listOf(Beacon.EnvironmentType.NORMAL), beacon.environmentTypes)
            assertFalse(beacon.isNebula)
        }

        // Not in an ordinary sector
        val first = kit.state.gameMap.sectors.first().single()
        val plain = kit.state.gameMap.generateSector(first, kit.state)
        assertNull(plain.beacons.first().getEnvironment(kit.state).columnBackdrop)
    }

    companion object {
        @Language("XML")
        private fun sectorData(withBoss: Boolean) = """
<FTL>
    <sectorDescription name="CIVILIAN_SECTOR" minSector="0" unique="false">
        <nameList><name>Plain</name></nameList>
        <trackList/>
        <event name="PLAIN" min="8" max="8"/>
    </sectorDescription>
    <sectorDescription name="FINAL" minSector="0" unique="false"
            ${if (withBoss) "xftlColumnBackdrop=\"img/stars/test_hangar\" xftlColumnBackdropVariants=\"2\" xftlIndoors=\"true\"" else ""}>
        <nameList><name>Last stand</name></nameList>
        <trackList/>
        ${if (withBoss) "<xftlFinishEvent>TEST_BOSS</xftlFinishEvent>" else ""}
        <event name="PLAIN" min="8" max="8"/>
        <event name="IN_NEBULA" min="6" max="6"/>
        <event name="ASTEROIDS" min="4" max="4"/>
    </sectorDescription>
    ${listOf("CIVILIAN", "HOSTILE", "NEBULA").joinToString("\n") { """
    <sectorType name="$it">
        <sector>CIVILIAN_SECTOR</sector>
    </sectorType>""" }}
</FTL>
"""

        @Language("XML")
        private const val EVENT_XML = """
<FTL>
    <event name="PLAIN"/>
    <event name="IN_NEBULA"><environment type="nebula"/></event>
    <event name="ASTEROIDS"><environment type="asteroid"/></event>
    <event name="TEST_BOSS"/>
    <event name="FLEET_EASY_DLC"><environment type="PDS" target="player"/><fleet>rebel</fleet></event>
    <event name="BOSS_ESCAPED"/>
    <event name="LAST_STAND_START"/>
    <event name="FEDERATION_BASE"/>
</FTL>
"""
    }
}
