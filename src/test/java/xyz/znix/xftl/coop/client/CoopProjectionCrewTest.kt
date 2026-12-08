package xyz.znix.xftl.coop.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.math.RoomPoint
import xyz.znix.xftl.testkit.InGameTest
import xyz.znix.xftl.testkit.addCrew

class CoopProjectionCrewTest {
    @Test
    fun projectionCrewSideListsFollowOwnership() {
        val kit = InGameTest()
        val ship = kit.player
        val crew = kit.addCrew(ship, ship.rooms.first())

        crew.ownerShip = null
        ship.updateCoopProjectionCrewSides()
        assertTrue(crew in ship.intruders)
        assertFalse(crew in ship.friendlyCrew)

        crew.ownerShip = ship
        ship.updateCoopProjectionCrewSides()
        assertTrue(crew in ship.friendlyCrew)
        assertFalse(crew in ship.intruders)
    }

    @Test
    fun projectionTargetRefreshesPresentationSlots() {
        val kit = InGameTest()
        val ship = kit.player
        val source = ship.rooms[0]
        val targetRoom = ship.rooms[1]
        val crew = kit.addCrew(ship, source)
        crew.isCoopProjection = true

        ship.updateCoopProjectionCrewSlots()
        assertTrue(source.isCrewAssigned(crew))

        crew.setCoopProjectionState(
            source, crew.shipPixelX, crew.shipPixelY, RoomPoint(targetRoom, 0, 0),
        )
        ship.updateCoopProjectionCrewSlots()

        assertFalse(source.isCrewAssigned(crew))
        assertTrue(targetRoom.isCrewAssigned(crew))
    }

    @Test
    fun projectionCrewUsesStockPathingMovement() {
        val kit = InGameTest()
        val ship = kit.player
        val source = ship.rooms[0]
        val targetRoom = ship.rooms[1]
        val crew = kit.addCrew(ship, source)
        crew.isCoopProjection = true

        val startX = crew.shipPixelX
        val startY = crew.shipPixelY
        crew.setCoopProjectionState(source, startX, startY, RoomPoint(targetRoom, 0, 0))
        repeat(10) { crew.updateCoopProjection(1f / 60f) }

        assertEquals(AbstractCrew.Action.MOVING, crew.currentAction)
        assertTrue(crew.shipPixelY > startY)
    }
}
