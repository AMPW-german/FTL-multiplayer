package xyz.znix.xftl.ai

import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.Ship
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.systems.Artillery
import xyz.znix.xftl.systems.Drones
import xyz.znix.xftl.systems.Hacking
import xyz.znix.xftl.systems.MindControl
import xyz.znix.xftl.systems.Piloting
import xyz.znix.xftl.systems.Weapons
import xyz.znix.xftl.systems.Shields
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.AbstractWeaponInstance
import xyz.znix.xftl.weapons.BeamBlueprint
import xyz.znix.xftl.weapons.BombBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint
import xyz.znix.xftl.weapons.IRoomTargetingWeapon
import xyz.znix.xftl.weapons.WeaponSizes
import kotlin.random.Random

internal class RandomizedTargetCycle<T : Any>(private val random: Random) {
    private var currentTarget: T? = null
    private var timeToRetarget = 0f

    fun update(dt: Float, candidates: List<T>): T? {
        if (candidates.isEmpty()) {
            currentTarget = null
            timeToRetarget = 0f
            return null
        }

        timeToRetarget -= dt
        if (currentTarget == null || currentTarget !in candidates || timeToRetarget <= 0f) {
            val alternatives = candidates.filterNot { it == currentTarget }
            currentTarget = (alternatives.ifEmpty { candidates }).random(random)
            timeToRetarget = MIN_RETARGET_SECONDS +
                    random.nextFloat() * (MAX_RETARGET_SECONDS - MIN_RETARGET_SECONDS)
        }
        return currentTarget
    }

    internal fun timeToRetargetSeconds(): Float = timeToRetarget

    companion object {
        const val MIN_RETARGET_SECONDS = 5f
        const val MAX_RETARGET_SECONDS = 20f
    }
}

/**
 * The overall enemy ship AI.
 *
 * This controls stuff like firing the weapons, activating systems/drones,
 * and other stuff like that.
 *
 * It specifically does not handle crew - see [FriendlyCrewAI] for that.
 */
class ShipAI(val ship: Ship, private val playerShip: Ship) {
    private val fireAtChargeLevel = HashMap<AbstractWeaponInstance, Int>()
    private val coopTargetCycle = RandomizedTargetCycle<Ship>(Random.Default)

    /**
     * The ship it's fighting, which its weapons, drones, hacking and mind
     * control go for (named for the player, which an enemy ship fights
     * most of the time): an ally's is the player's enemy; an enemy ship's,
     * the player, or now and then one of its allies (see [chooseTarget]).
     */
    val player: Ship get() = target

    private var target: Ship = playerShip
    private var retargetTime = 0f

    // Pick [target] for this update; false if there's nobody to fight
    private fun chooseTarget(dt: Float): Boolean {
        val game = ship.sys
        if (game.isAlly(ship)) {
            target = game.getEnemyOf(ship) ?: return false
            return true
        }
        val coopShips = game.getHeadlessCoopPlayerShips()
        if (coopShips.size > 1) {
            val candidates = coopShips.filter { !it.isDead && game.isEnemyOf(ship, it) }
            target = coopTargetCycle.update(dt, candidates) ?: return false
            return true
        }
        // An enemy ship sticks with its choice a while, so its volleys
        // aren't split every frame
        retargetTime -= dt
        val allies = game.getOpponentShips(ship).filter { it != playerShip && !it.isDead }
        if (retargetTime > 0f && (target == playerShip || target in allies))
            return true
        retargetTime = RETARGET_TIME
        target = if (allies.isNotEmpty() && Random.nextFloat() < ALLY_TARGET_CHANCE) allies.random() else playerShip
        return true
    }

    // A ship loaded from a save already has its shields in the state they
    // were saved in, so only a new ship gets them charged up
    private var hadFirstUpdate = ship.sys.isCurrentlyLoadingSave

    fun update(dt: Float) {
        // If the ship is dying, don't do anything.
        if (ship.isDead)
            return

        // (an ally with no enemy left has nothing to do)
        if (!chooseTarget(dt))
            return

        if (!hadFirstUpdate) {
            hadFirstUpdate = true

            // Immediately turn the ship's shields on, so the player can't get a sneaky shot in
            // FIXME do this properly
            for (shields in ship.shieldSystems) {
                for (i in 1..shields.energyLevels) {
                    shields.increasePower()
                    shields.update(10f) // Horrible hack
                }
            }
        }

        // Power up all the systems: the shields, then the weapons, then the
        // rest, so when it's short of power (such as in an ion storm, which
        // halves the reactor), the weapons get it first
        for (shields in ship.shieldSystems) {
            for (i in 1..shields.energyLevels) shields.increasePower()
        }
        powerWeapons()
        for (sys in ship.mainSystems) {
            for (i in 1..sys.energyLevels) sys.increasePower()
        }

        updateWeapons()
        updateDrones()

        // Constantly try to trigger cloaking, it'll be ignored
        // whenever it's unavailable.
        ship.cloaking?.activateCloak()

        // Same for the backup battery.
        for (battery in ship.batterySystems) {
            battery.startBattery()
        }

        updateHacking()

        updateMindControl()

        // Check if we need to escape or surrender
        if (ship.health <= ship.surrenderHealth) {
            // Don't surrender repeatedly
            ship.surrenderHealth = 0

            // The surrender event must exist, it's XML tag did
            // for surrenderHealth to be set. A wingman's is for itself, and
            // the main ship's sometimes for them all (see surrenderOffered).
            ship.sys.surrenderOffered(ship)

            // Use an else-if so we don't try and surrender and escape in
            // the same update cycle.
        } else if (ship.health <= ship.escapeHealth) {
            // Show the event and start the timer running
            ship.escapeHealth = 0
            // A wingman just starts its FTL drive, without the escape
            // event, which is about "the enemy" (the main ship)
            if (ship.sys.enemy == ship)
                ship.sys.showEventDialogue(ship.spec!!.escape!!.resolve(), Random.nextInt())
            ship.escapeTimer = ship.spec!!.escapeTimer
        }

        val escapeTimer = ship.escapeTimer
        if (escapeTimer != null) {
            if (ship.canChargeFTL) {
                // Thick nebulas slow the FTL drive down, as for the player
                var multiplier = ship.sys.currentBeacon.getEnvironment(ship.sys).ftlChargeMultiplier
                // The player's FTL Jammer makes it take twice as long
                val jammer = ship.sys.player.getAugmentValue(AugmentBlueprint.FTL_JAMMER)
                if (jammer > 0f)
                    multiplier /= jammer
                ship.escapeTimer = escapeTimer - dt * multiplier
            }

            // SlickGame will check the escape timer, and remove
            // the ship if it runs out.
        }
    }

    /**
     * Try powering up all the weapons. Do it this way rather than by using
     * weapons.increasePower, since if there's an out-of-ammo missile that'd
     * block any later weapons from turning on. A weapon the reactor's too
     * short for takes power from the other systems (not the shields), the
     * least important first.
     */
    private fun powerWeapons() {
        for ((slot, hp) in ship.hardpoints.withIndex()) {
            val weapon = hp.weapon ?: continue
            val weapons = ship.weaponsFor(slot) ?: continue
            if (weapon.isPowered || !weapon.hasEnoughMissiles)
                continue

            while (!weapons.setWeaponPower(weapon, true)) {
                // Only for want of reactor power, rather than the weapons
                // system being ionised or damaged
                val needed = weapon.type.power
                if (weapons.isPowerLocked || weapons.undamagedEnergy - weapons.powerSelected < needed)
                    break
                val donor = ship.mainSystems.lastOrNull {
                    it !is Shields && it !is Weapons && it.powerSelected > it.forcedPower && !it.isPowerLocked
                } ?: break
                val before = donor.powerSelected
                donor.decreasePower()
                // (Zoltan power, say, can't be taken away)
                if (donor.powerSelected == before)
                    break
            }
        }
    }

    private fun updateWeapons() {
        for (hp in ship.hardpoints) {
            val weapon = hp.weapon ?: continue
            if (!weapon.isPowered)
                continue

            if (!weapon.isCharged)
                continue

            // No firing at the player while they're cloaked (what's already
            // on its way still flies on)
            if (player.isCloakActive)
                continue

            if (weapon.maxTotalCharges > 1) {
                // Pick a random level to charge up to
                var fireAt = fireAtChargeLevel[weapon]
                if (fireAt == null) {
                    fireAt = (1..weapon.maxTotalCharges).random()
                    fireAtChargeLevel[weapon] = fireAt
                }

                if (weapon.totalReadyCharges < fireAt)
                    continue

                // Pick a new number of shots next time
                fireAtChargeLevel.remove(weapon)
            }

            if (ship.sys.debugFlags.noEnemyFire.set)
                continue

            // A weapon that helps its own side (a Healing Burst, say) goes
            // where it can, or waits until it can: never at the player's crew
            if (weapon is IRoomTargetingWeapon && isSupportWeapon(weapon.type)) {
                val target = supportTarget(weapon.type) ?: continue
                weapon.fire { target }
                continue
            }

            when (weapon) {
                is IRoomTargetingWeapon -> {
                    val remainingRooms = ArrayList(player.rooms)
                    // On insane, a weapon that can go anywhere goes for the
                    // player's key systems (see keySystemTarget)
                    val keySystems = ship.sys.difficulty.enemiesTargetKeySystems && aimsAtSystems(weapon)
                    weapon.fire {
                        (if (keySystems) keySystemTarget(player) else null) ?: pickTarget(remainingRooms)
                    }
                }

                is BeamBlueprint.BeamInstance -> {
                    // A beam that only hurts crew (the anti-bio beam) is
                    // swept through the rooms the crew are in, rather than
                    // between two random rooms
                    val crewOnly = weapon.type.damage <= 0 && weapon.type.personnelDamage > 0
                    val crewRooms = player.rooms.filter { room -> room.crew.any { it.mode == AbstractCrew.SlotType.CREW } }
                    val remainingRooms = ArrayList(if (crewOnly && crewRooms.isNotEmpty()) crewRooms else player.rooms)
                    val startRoom = pickTarget(remainingRooms)
                    val endRoom = pickTarget(remainingRooms)
                    val aim = weapon.buildAim(startRoom, endRoom, false)
                    // A combined beam is that many beams long, as the
                    // player's the only ship to fire at (see WeaponSizes)
                    if (weapon.type.isCombined) {
                        aim.length = WeaponSizes.beamLength(aim.length, weapon.type.combinedCount)
                        aim.updateHitRooms()
                    }

                    // Set the weapon to start firing
                    weapon.fire(aim)

                    // Play the beam sound effect
                    weapon.type.launchSounds?.get()?.play()
                }
            }
        }
    }

    private fun updateDrones() {
        // Ships can have several drones systems (such as the bigger
        // versions of the vanilla ships), so use them all
        for (drones in ship.droneSystems) {
            updateDrones(drones)
        }
    }

    private fun updateDrones(drones: Drones) {
        // Try and deploy all the drones we can, except for boarders
        // when there's an enemy super-shield, as they just explode when
        // they fly into it.
        for ((i, drone) in drones.drones.withIndex()) {
            if (drone == null)
                continue

            if (drone.type.type == DroneBlueprint.DroneType.BOARDER && player.superShield > 0) {
                continue
            }

            drones.setDronePower(i, true)
        }
    }

    /**
     * Whether a weapon's worth aiming at the player's key systems, on
     * insane: not a bomb (whose vanilla behaviour stays as it is), or one
     * that only hurts the crew. (A beam's swept between two rooms, and
     * isn't an [IRoomTargetingWeapon].)
     */
    private fun aimsAtSystems(weapon: IRoomTargetingWeapon): Boolean {
        if (weapon is BombBlueprint.BombInstance)
            return false
        val type = weapon.asWeaponInstance().type
        val crewOnly = type.damage <= 0 && type.sysDamage <= 0 && type.ionDamage <= 0 && type.personnelDamage > 0
        return !crewOnly
    }

    // A weapon that does no damage, only heals crew or repairs systems
    private fun isSupportWeapon(type: AbstractWeaponBlueprint): Boolean =
        type.damage <= 0 && (type.personnelDamage < 0 || type.sysDamage < 0) &&
                type.personnelDamage <= 0 && type.sysDamage <= 0

    /**
     * Where a weapon that helps this ship's side should go: for one that
     * heals, the room with the most hurt of its side (its own crew aboard
     * it, or its boarders on the player's ship); for one that repairs, its
     * most damaged system's room. Null if there's nothing for it to do.
     */
    private fun supportTarget(type: AbstractWeaponBlueprint): Room? {
        if (type.personnelDamage < 0) {
            fun hurt(room: Room, mode: AbstractCrew.SlotType) = room.crew.count {
                it.mode == mode && it.currentAction != AbstractCrew.Action.DYING && it.health < it.maxHealth
            }
            val rooms = ship.rooms.map { it to hurt(it, AbstractCrew.SlotType.CREW) } +
                    player.rooms.map { it to hurt(it, AbstractCrew.SlotType.INTRUDER) }
            return rooms.filter { it.second > 0 }.maxByOrNull { it.second }?.first
        }
        return ship.rooms.filter { it.system?.damaged == true }.maxByOrNull { it.system!!.damagedEnergyLevels }
    }

    private fun pickTarget(remainingRooms: ArrayList<Room>): Room {
        // If we run out of rooms, start over
        if (remainingRooms.isEmpty()) {
            remainingRooms.addAll(player.rooms)
        }

        // Enemies shoot at different targets with each shot (but on insane,
        // see keySystemTarget)
        val room = remainingRooms.random()
        remainingRooms.remove(room)
        return room
    }

    private fun updateHacking() {
        for (hacking in ship.hackingSystems) {
            updateHacking(hacking)
        }
    }

    private fun updateHacking(hacking: Hacking) {
        // Fire the probe at a random system, if it's not already launched.
        // With several hacking systems, they go for different systems, as
        // they can't hack the same one.
        if (!hacking.droneLaunched) {
            val targets = player.systems.filter { it.hackingAttackers.isEmpty() }.ifEmpty { return }
            hacking.selectTarget(targets.random().room!!)
            return
        }

        // Run this all the time and it'll only start one
        // when it's ready.
        hacking.startHackingPulse()
    }

    private fun updateMindControl() {
        for (mindControl in ship.mindControlSystems) {
            updateMindControl(mindControl)
        }
    }

    private fun updateMindControl(mindControl: MindControl) {
        if (!mindControl.ready)
            return

        // Go through all the rooms, and try triggering on them all.
        // The system will ignore calls once it starts, so it won't
        // control multiple crew.
        val shuffled = player.rooms.shuffled()
        for (room in shuffled) {
            mindControl.selectRoom(room)
        }
    }

    companion object {
        // How long an enemy ship keeps to the target it picked, and the
        // chance it picks one of the player's allies rather than the player
        private const val RETARGET_TIME = 10f
        private const val ALLY_TARGET_CHANCE = 0.35f

        /**
         * The player's systems the enemies aim for first on insane (see
         * [keySystemTarget]), most valuable first: the shields, the weapons
         * (and the artillery), then the piloting. The rest come after them.
         */
        private val KEY_SYSTEMS: List<(AbstractSystem) -> Boolean> = listOf(
            { it is Shields },
            { it is Weapons || it is Artillery },
            { it is Piloting },
        )

        /**
         * Where an enemy aims a shot at [target] on insane
         * ([xyz.znix.xftl.game.Difficulty.enemiesTargetKeySystems]): the room
         * of its most valuable system that isn't destroyed yet (see
         * [KEY_SYSTEMS]), picking among several of a kind (such as a big
         * ship's two shields) at random. Once they're all destroyed, they're
         * all fair game again. Null if it has no systems at all, for the
         * vanilla random target.
         *
         * This is BUGS.md's "Нацеливание врага на Hard" (the enemies on hard
         * aiming at random rather than at the key systems), done for insane
         * only: hard stays as vanilla.
         */
        @JvmStatic
        fun keySystemTarget(target: Ship, random: Random = Random.Default): Room? {
            val systemRooms = target.rooms.filter { it.system != null }
            val candidates = systemRooms.filter { !it.system!!.broken }.ifEmpty { systemRooms }
            if (candidates.isEmpty())
                return null

            fun rank(room: Room): Int {
                val index = KEY_SYSTEMS.indexOfFirst { it(room.system!!) }
                return if (index == -1) KEY_SYSTEMS.size else index
            }

            val best = candidates.minOf { rank(it) }
            return candidates.filter { rank(it) == best }.random(random)
        }
    }
}
