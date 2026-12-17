package xyz.znix.xftl.systems

import org.jdom2.Element
import xyz.znix.xftl.Ship
import xyz.znix.xftl.SystemInfo
import xyz.znix.xftl.Translator
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.crew.DroneBayRepair
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.drones.AbstractDrone
import xyz.znix.xftl.drones.AbstractExternalDrone
import xyz.znix.xftl.drones.AbstractIndoorsDrone
import xyz.znix.xftl.drones.BoardingDrone
import xyz.znix.xftl.drones.HullRepairDrone
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.savegame.SaveUtil
import xyz.znix.xftl.utils.WeaponPowerManager
import xyz.znix.xftl.weapons.DroneBlueprint
import kotlin.math.max

class Drones(blueprint: SystemBlueprint) : MainSystem(blueprint) {
    override val sortingType: SortingType get() = SortingType.DRONES

    val drones = ArrayList<DroneInfo?>()

    private val droneLaunchSound by onInit { it.sounds.getSample("droneLaunch") }

    private var playDroneLaunchSound = false

    private lateinit var powerManager: WeaponPowerManager

    // This is kinda horrible, but it's a convenient way to prevent
    // zoltan power from deploying drones automatically.
    private var allowDroneDeploy: DroneInfo? = null
    private var deferDroneDeploymentFor: DroneInfo? = null

    internal var deferDroneDeployment = false

    override fun initialise(ship: Ship) {
        super.initialise(ship)

        // Resize the blueprints list to match the ship
        // On some enemy ships (eg REBEL_FAT) there's a drone system but
        // no number of drone slots - in that case assume it's three, though
        // maybe there's no limit on it? TODO find out.
        val droneSlots = ship.droneSlots ?: 3
        while (drones.size < droneSlots)
            drones.add(null)

        powerManager = WeaponPowerManager(this, DronePowerAccess())
    }

    override fun powerStateChanged() {
        super.powerStateChanged()

        // Don't adjust the power if the drones haven't yet been loaded.
        if (ship.sys.isCurrentlyLoadingSave)
            return

        powerManager.powerStateChanged()
    }

    // The items it had on come back after a repair, rather than a level
    override val restoresByLevel: Boolean get() = false

    override fun powerLimitChanged() {
        super.powerLimitChanged()
        // (not before the items are set up)
        if (this::powerManager.isInitialized)
            powerManager.restorePower()
    }

    override fun increasePower() {
        powerManager.increasePower()
    }

    override fun decreasePower() {
        powerManager.decreasePower()
    }

    /**
     * How much faster its drones charge, and come back after being shot
     * down, while it's manned (an XFTL extension; vanilla's drones can't
     * be): by the crewmember's Drones skill (an XFTL one too), as a weapons
     * system's weapons charge by the Weapons skill, 10% at the least and
     * 25% at the most (see [SKILL_BONUSES]). Their shots train the skill.
     */
    val manningSpeed: Float
        get() {
            val level = getSkillLevel(Skill.DRONES) ?: return 1f
            return 1f / (1f - SKILL_BONUSES[level.level] / 100f)
        }

    override fun drawManningIcon(g: Graphics, x: Int, y: Int) {
        drawManningSkillIcon(x, y, getSkillLevel(Skill.DRONES))
    }

    override fun update(dt: Float) {
        super.update(dt)

        for (info in drones) {
            if (info?.deploymentPending != true)
                continue
            info.deploymentPending = false
            if (!info.powered)
                continue
            launchCopies(info)
            if (info.liveCopies.isEmpty()) {
                info.powered = false
            } else {
                for (copy in info.liveCopies)
                    copy.isPowered = true
            }
        }

        for (info in drones) {
            if (info == null)
                continue

            for (copy in info.liveCopies)
                copy.update(dt)

            val oldCooldown = info.cooldown
            if (oldCooldown != null) {
                val newCooldown = oldCooldown - dt * manningSpeed
                if (newCooldown <= 0) {
                    info.cooldown = null
                } else {
                    info.cooldown = newCooldown
                }
            }
        }

        repairDockedDrones(dt)

        // If a drone has turned itself on or off, find out why and fix it.
        if (powerSelected != powerManager.currentPower) {
            powerStateChanged()
        }

        if (playDroneLaunchSound) {
            droneLaunchSound.play()
            playDroneLaunchSound = false
        }
    }

    /**
     * As in vanilla, this ship's own crew drones (repair and anti-personnel
     * drones) slowly mend while they're in the drones room, as long as the
     * system has any power, whether or not they're the ones using it.
     */
    private fun repairDockedDrones(dt: Float) {
        if (powerSelected == 0 || isHackActive)
            return
        val repair = DroneBayRepair(-DRONE_REPAIR_PER_SEC * dt)
        for (crew in room?.crew ?: return) {
            if (crew !is AbstractIndoorsDrone.Pawn || crew.drone.ownerShip != ship)
                continue
            if (crew.currentAction == AbstractCrew.Action.DYING || crew.health >= crew.maxHealth)
                continue
            crew.dealDamage(repair)
        }
    }

    /**
     * Attempt to set the power status of the drone in the nth slot,
     * considering the system and reactor power limits.
     *
     * @return True if the given change was made.
     */
    fun setDronePower(
        slot: Int,
        power: Boolean,
        deferDeployment: Boolean = false,
        hullRepairTarget: Ship? = null,
    ): Boolean {
        val info = drones[slot]
        val updateTarget = power && info?.type?.type == DroneBlueprint.DroneType.SHIP_REPAIR && info.instance == null
        if (updateTarget)
            info?.hullRepairLaunchTarget = hullRepairTarget
        allowDroneDeploy = info
        deferDroneDeploymentFor = if (deferDeployment) info else null
        val result = try {
            powerManager.setItemPower(slot, power)
        } finally {
            deferDroneDeploymentFor = null
        }
        if (!result && updateTarget)
            info?.hullRepairLaunchTarget = null
        return result
    }

    /**
     * [info]'s drone has been destroyed (see AbstractDrone.destroy): its
     * slot's turned off, giving its power back, whatever the ions. The
     * player turns it on again, once its cooldown's over, to send it out
     * again.
     */
    fun droneLost(info: DroneInfo) {
        val slot = drones.indexOf(info)
        if (slot != -1)
            setDronePowerInternal(slot, false)
    }

    private fun setDronePowerInternal(slot: Int, power: Boolean) {
        val info = drones[slot] ?: return

        // If we're allowed to deploy a drone, it only counts once
        val allowDeploy = allowDroneDeploy == info
        allowDroneDeploy = null

        if (!power) {
            info.powered = false
            info.deploymentPending = false
            info.hullRepairLaunchTarget = null
            for (copy in info.liveCopies)
                copy.isPowered = false
            return
        }

        // If the drone is already powered and out, nothing needs to be done.
        if (info.instance?.isPowered == true)
            return

        // If this drone attacks hostile ships but there isn't
        // one present, we can't turn it on.
        val hostileShip = ship.sys.getEnemyOf(ship)
        if (info.type.type.needsHostileShip && hostileShip == null) {
            return
        }

        // Check the drone isn't on it's destroy cooldown
        if (info.cooldown != null) {
            return
        }

        // Boarding drones aren't launched while every ship they could board
        // has a super shield up, which would destroy them: the slot stays
        // off (unless some are out already) until one's down
        val boardingBlocked = info.type.type == DroneBlueprint.DroneType.BOARDER &&
                BoardingDrone.boardableShips(ship).isEmpty()
        // Launch it only if we're allowed to: zoltan power doesn't deploy drones.
        if (allowDeploy && info.instance == null && !boardingBlocked) {
            if (deferDroneDeployment || deferDroneDeploymentFor == info) {
                if (ship.sys.debugFlags.infiniteDrones.set || ship.dronesCount >= 1)
                    info.deploymentPending = true
            } else {
                launchCopies(info)
            }
        }

        if (info.liveCopies.isEmpty() && !info.deploymentPending)
            return

        info.powered = true
        for (copy in info.liveCopies)
            copy.isPowered = true
    }

    private fun launchCopies(info: DroneInfo) {
        val hullRepairTarget = info.hullRepairLaunchTarget
        info.hullRepairLaunchTarget = null

        // Launch it if it isn't out, for a drone part.
        if (info.type.type == DroneBlueprint.DroneType.BOARDER && BoardingDrone.boardableShips(ship).isEmpty())
            return
        if (info.instance != null)
            return

        // Consume a drone part.
        if (!ship.sys.debugFlags.infiniteDrones.set) {
            if (ship.dronesCount < 1)
                return
            ship.dronesCount--
        }

        val drone = info.type.makeInstance()
        if (drone is HullRepairDrone)
            drone.launchTarget = hullRepairTarget
        info.instance = drone
        drone.init(ship)
        drone.onLaunched()

        // We should only play the launch sound when unpaused, both
        // to match vanilla and to only play the sound once if multiple
        // drones are selected in the same update.
        playDroneLaunchSound = true
    }

    override fun onJump() {
        super.onJump()

        // The drones flying outside, and boarding drones, are left behind
        // by the jump. The Drone Recovery Arm gets back the parts of those
        // that weren't destroyed.
        if (!ship.hasAugment(AugmentBlueprint.DRONE_RECOVERY_ARM))
            return
        for (info in drones) {
            for (copy in info?.liveCopies ?: continue) {
                if (copy is AbstractExternalDrone || copy is BoardingDrone)
                    ship.dronesCount++
            }
        }
    }

    fun enemyShipUpdated() {
        for (drone in drones) {
            for (copy in drone?.liveCopies ?: continue)
                copy.onEnemyShipUpdated()
        }
    }

    fun getDroneForcedPower(slot: Int): Int {
        return powerManager.getForcedPower(slot)
    }

    fun setCoopProjectionDronePower(slot: Int, powered: Boolean) {
        val info = drones.getOrNull(slot) ?: return
        info.powered = powered
        if (!powered)
            info.deploymentPending = false
    }

    // The drone instances are all serialised separate, but we store the blueprints here.
    override fun saveSystem(elem: Element, refs: ObjectRefs) {
        for (drone in drones) {
            if (drone == null)
                continue

            val droneElem = Element("drone")
            SaveUtil.addAttr(droneElem, "type", drone.type.name)
            elem.addContent(droneElem)
        }
    }

    override fun loadSystem(elem: Element, refs: RefLoader) {
        for (droneElem in elem.getChildren("drone")) {
            val type = SaveUtil.getAttr(droneElem, "type")
            val blueprint = ship.sys.blueprintManager[type] as DroneBlueprint

            // If there aren't enough slots, make a new one
            // This is required for the flagship at least, and any modded ships
            // which have more drones than drone slots.
            // Note that loadDefaultContents does the same thing, adding slots if required.
            var firstSlot = drones.indexOf(null)
            if (firstSlot == -1) {
                firstSlot = drones.size
                drones.add(null)
            }
            drones[firstSlot] = DroneInfo(blueprint, null)
        }
    }

    class DroneInfo(val type: DroneBlueprint, instance: AbstractDrone? = null) {
        var powered = instance?.isPowered == true
        var deploymentPending = false
        var hullRepairLaunchTarget: Ship? = null

        /** Its drone, or null if it isn't out. */
        var instance: AbstractDrone? = instance

        /** Its drone as a list, for the places that treat drones uniformly. */
        val liveCopies: List<AbstractDrone> get() = listOfNotNull(instance)

        /** Whether [drone] is its drone. */
        fun holds(drone: AbstractDrone): Boolean = instance === drone

        /** Take [drone] out, when it's lost or removed. */
        fun remove(drone: AbstractDrone) {
            if (instance === drone)
                instance = null
            if (instance == null && !deploymentPending)
                powered = false
        }

        /** Put [drone] in, as it's loaded. */
        fun place(drone: AbstractDrone) {
            require(instance == null)
            instance = drone
            powered = powered || drone.isPowered
        }

        /** Remove all its drones (see [AbstractDrone.removeInstance]). */
        fun removeAll() {
            for (copy in liveCopies)
                copy.removeInstance()
        }

        /**
         * The cooldown (counting down) for how long until the player can
         * deploy this drone again, after it was destroyed.
         */
        var cooldown: Float? = null
    }

    private inner class DronePowerAccess : WeaponPowerManager.ItemAccess {
        // The flagship has more drones than slots, so slots are added either
        // during deserialisation or in loadDefaultContents, and it's critical that this
        // field doesn't change. Thus we lie and say there's more drones than
        // there actually are, so it's OK to add them later.
        override val count: Int = max(drones.size, 8)

        override fun hasItem(slot: Int): Boolean {
            return drones.getOrNull(slot) != null
        }

        override fun getItemPowerDraw(slot: Int): Int {
            return drones.getOrNull(slot)?.type?.power ?: 0
        }

        override fun isItemPowered(slot: Int): Boolean {
            return drones.getOrNull(slot)?.powered ?: false
        }

        override fun setItemPowered(slot: Int, powered: Boolean) {
            setDronePowerInternal(slot, powered)
        }

        override fun setSystemPower(level: Int): Boolean {
            return this@Drones.setSystemPower(level)
        }
    }

    companion object {
        val INFO: SystemInfo = DronesInfo

        /** How fast crew drones are mended in the drones room. */
        const val DRONE_REPAIR_PER_SEC: Float = 6.4f

        // For each level of the Drones skill (see SkillLevel and
        // manningSpeed): as the weapons' (Weapons.SKILL_BONUSES)
        val SKILL_BONUSES = listOf(10, 13, 16, 19, 22, 25)
    }
}

private object DronesInfo : SystemInfo("drones") {
    // (an XFTL extension, see Drones.manningSpeed)
    override val canBeManned: Boolean get() = true

    override fun create(blueprint: SystemBlueprint) = Drones(blueprint)

    override fun getLevelName(level: Int, translator: Translator): String {
        return translator["system_power"]
    }
}
