package xyz.znix.xftl.drones

import xyz.znix.xftl.Ship
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.systems.Drones
import xyz.znix.xftl.weapons.DroneBlueprint

/**
 * The anti-personnel drone: it walks around its own ship, hunting down
 * intruders (boarders, and boarding drones) and fighting them, as vanilla's
 * does. It starts in the drones room, like the system repair drone.
 */
class AntiPersonnelDrone(type: DroneBlueprint) : AbstractIndoorsDrone(type) {
    override val occupancySlotType get() = AbstractCrew.SlotType.CREW

    // Anti-personnel and boarding drones use the same images
    override val pawnCodename: String get() = "battle"

    override fun init(ownerShip: Ship) {
        super.init(ownerShip)
        val dronesRoom = ownerShip.rooms.find { it.system is Drones }
        requireNotNull(dronesRoom) { "Owner ship '${ownerShip.name}' spawned an anti-personnel drone without a drones system" }

        // Don't spawn in a pawn if that's already been done by deserialisation.
        if (pawn == null)
            spawn(dronesRoom)
    }

    override fun updatePawn(dt: Float) {
        val pawn = this.pawn!!

        // Busy getting somewhere, or fighting where it is
        if (pawn.pathingTarget != null)
            return
        if (hasIntruders(pawn.room))
            return

        // Go for the nearest room with intruders in it (the first one it can get to)
        val rooms = ship.rooms.filter { hasIntruders(it) }
            .sortedBy { (it.pixelCentre - pawn.room.pixelCentre).let { d -> d.x * d.x + d.y * d.y } }
        for (room in rooms) {
            if (pawn.setTargetRoom(room))
                return
        }

        returnHome()
    }

    private fun hasIntruders(room: Room): Boolean {
        return room.crew.any { it.mode == AbstractCrew.SlotType.INTRUDER && it.health > 0f }
    }

    override fun drawPawn() {
        // (its glow's drawn by the pawn, see Pawn.drawImage)
    }

    override fun makePawn(room: Room): Pawn = AntiPersonnelPawn(room)

    private inner class AntiPersonnelPawn(room: Room) : AbstractIndoorsDrone.Pawn(room) {
        // Always fight by shooting a laser, as the boarding drone does
        override val canPunch: Boolean get() = false
        override val canFight: Boolean get() = true
        override val maxHealth: Float get() = 150f

        // As slow as a Rockman, rather than walking as fast as a human
        override val droneSpeed: Float get() = BASE_MOVEMENT_SPEED * 0.5f
    }
}
