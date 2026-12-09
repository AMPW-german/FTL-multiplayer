package xyz.znix.xftl.coop.server

import xyz.znix.xftl.Ship
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.coop.protocol.CampaignChoice
import xyz.znix.xftl.coop.protocol.CampaignBeaconState
import xyz.znix.xftl.coop.protocol.CampaignMapBeacon
import xyz.znix.xftl.coop.protocol.CampaignMapSnapshot
import xyz.znix.xftl.coop.protocol.COOP_TARGET_AUTOFIRE_FLAG
import xyz.znix.xftl.coop.protocol.CoopCommandKind
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.SeatResources
import xyz.znix.xftl.coop.protocol.SnapshotBeam
import xyz.znix.xftl.coop.protocol.SnapshotCellEffect
import xyz.znix.xftl.coop.protocol.SnapshotDamageText
import xyz.znix.xftl.coop.protocol.SnapshotDrone
import xyz.znix.xftl.coop.protocol.SnapshotDronePathKind
import xyz.znix.xftl.coop.protocol.SnapshotFloatingAnimation
import xyz.znix.xftl.coop.protocol.SnapshotInteriorDrone
import xyz.znix.xftl.coop.protocol.SnapshotProjectile
import xyz.znix.xftl.coop.protocol.SnapshotProjectileVisual
import xyz.znix.xftl.coop.protocol.StoreOfferKind
import xyz.znix.xftl.game.DialogueWindow
import xyz.znix.xftl.game.HeadlessEventSnapshot
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.Resource
import xyz.znix.xftl.game.StoreData
import xyz.znix.xftl.layout.Door
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.RoomPoint
import xyz.znix.xftl.sector.Beacon
import xyz.znix.xftl.sector.Event
import xyz.znix.xftl.sector.GameMap
import xyz.znix.xftl.sector.Sector
import xyz.znix.xftl.systems.MainSystem
import xyz.znix.xftl.systems.Shields
import xyz.znix.xftl.systems.SelectedTarget
import xyz.znix.xftl.systems.Teleporter
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.crew.AbstractCrew.SlotType
import xyz.znix.xftl.drones.AbstractIndoorsDrone
import xyz.znix.xftl.drones.AntiPersonnelDrone
import xyz.znix.xftl.drones.CombatDrone
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.AbstractProjectile
import xyz.znix.xftl.weapons.BeamBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint
import xyz.znix.xftl.weapons.IRoomTargetingWeapon
import java.util.IdentityHashMap
import kotlin.math.sign

enum class SimulationHold {
    TACTICAL,
    CAMPAIGN,
    EVENT,
    RECONNECT,
}

data class BattleCrewSnapshot(
    val id: Long,
    val ownerShipId: Long?,
    val roomId: Int,
    val name: String,
    val race: String,
    val health: Float,
    val isDead: Boolean,
    val pixelX: Float,
    val pixelY: Float,
    val targetRoomId: Int?,
    val targetX: Int,
    val targetY: Int,
    val skillProgress: List<Float>,
)

data class BattleShipSnapshot(
    val id: Long,
    val blueprintId: String,
    val hull: Float,
    val maxHull: Float,
    val hostile: Boolean,
    val ally: Boolean,
    val rooms: List<BattleRoomSnapshot>,
    val doors: List<BattleDoorSnapshot>,
    val systems: List<BattleSystemSnapshot>,
    val crew: List<BattleCrewSnapshot>,
    val reactorPower: Int,
    val weapons: List<BattleWeaponSnapshot>,
    val ownerSeatId: Int?,
    val ftlChargeProgress: Float = 0f,
    val ftlReady: Boolean = false,
    val canChargeFtl: Boolean = false,
    val projectiles: List<SnapshotProjectile> = emptyList(),
    val drones: List<SnapshotDrone> = emptyList(),
    val interiorDrones: List<SnapshotInteriorDrone> = emptyList(),
    val floatingAnimations: List<SnapshotFloatingAnimation> = emptyList(),
    val damageTexts: List<SnapshotDamageText> = emptyList(),
    val beams: List<SnapshotBeam> = emptyList(),
    val superShield: Int = 0,
    val maxSuperShield: Int = 0,
    val shieldFlash: Float = 0f,
)

data class BattleRoomSnapshot(
    val id: Long,
    val localRoomId: Int,
    val systemId: Long?,
    val oxygen: Float,
    val fires: List<SnapshotCellEffect> = emptyList(),
    val breaches: List<SnapshotCellEffect> = emptyList(),
)

data class BattleDoorSnapshot(
    val id: Long,
    val x: Int,
    val y: Int,
    val vertical: Boolean,
    val leftLocalRoomId: Int?,
    val rightLocalRoomId: Int?,
    val open: Boolean,
)

data class BattleSystemSnapshot(
    val id: Long,
    val name: String,
    val selectedPower: Int,
    val maximumPower: Int,
    val activeShieldLayers: Int?,
    val shieldRechargeTimer: Float?,
)

data class BattleWeaponSnapshot(
    val slot: Int,
    val powered: Boolean,
    val chargeProgress: Float,
    val targetRoomId: Long?,
    val autofire: Boolean,
    val firing: Boolean = false,
    val firingProgress: Float = 0f,
)

data class BattleSnapshot(
    val encounterId: Long,
    val tick: Long,
    val phase: String,
    val ships: List<BattleShipSnapshot>,
    val campaignMap: CampaignMapSnapshot,
)

class HeadlessBattleRuntime(
    val game: InGameState,
    private val maxCatchUpTicks: Int = 4,
    seatShips: Map<Int, Ship> = mapOf(1 to game.player),
) {
    private val seatShips = seatShips.toMutableMap()
    private val stepSeconds = 1.0 / TICKS_PER_SECOND
    private val entityIds = IdentityHashMap<Any, Long>()
    private val transientEntityIds = IdentityHashMap<Any, Long>()
    private val transientEntitiesThisSnapshot = java.util.Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
    private val roomsById = HashMap<Long, Room>()
    private val doorsById = HashMap<Long, Door>()
    private val crewsById = HashMap<Long, LivingCrew>()
    private val systemsById = HashMap<Long, MainSystem>()
    private val holds = mutableSetOf<SimulationHold>()
    private var routeTargets: Map<String, RouteTarget> = emptyMap()
    private var activeEventWindow: DialogueWindow? = null
    private var eventRevision = 0L
    private var accumulator = 0.0
    private var nextEntityId = 1L

    var tick: Long = 0
        private set

    init {
        require(maxCatchUpTicks > 0)
        require(game.shipUI == null) { "Headless runtime cannot own a desktop ship UI" }
        require(seatShips.values.any { it === game.player })
        require(seatShips.keys.all { it in 1..3 } && seatShips.values.distinctBy { System.identityHashCode(it) }.size == seatShips.size)
        game.setHeadlessEventHandler { event, seed -> openHeadlessEvent(event, seed) }
    }

    fun setHold(hold: SimulationHold, enabled: Boolean) {
        if (enabled)
            holds += hold
        else
            holds -= hold
        if (holds.isNotEmpty())
            accumulator = 0.0
    }

    fun removeSeat(seatId: Int) {
        val departingShip = seatShips[seatId] ?: return
        val replacementSeatId = if (departingShip === game.player)
            seatShips.keys.firstOrNull { it != seatId }
        else null
        val replacementShip = replacementSeatId?.let(seatShips::get)
        game.removeHeadlessCoopSeat(seatId, departingShip, replacementShip)
        seatShips.remove(seatId)

        val removedRooms = departingShip.rooms
        val removedDoors = departingShip.doors
        val removedSystems = departingShip.systems
        removedRooms.forEach { room ->
            entityIds.remove(room)?.let(roomsById::remove)
        }
        removedDoors.forEach { door ->
            entityIds.remove(door)?.let(doorsById::remove)
        }
        removedSystems.forEach { system ->
            entityIds.remove(system)?.let(systemsById::remove)
        }
        entityIds.remove(departingShip)

        val orphanedCrew = crewsById.filterValues {
            it.ownerShip === departingShip || it.room.ship === departingShip
        }.keys
        orphanedCrew.forEach { id ->
            crewsById.remove(id)?.let(entityIds::remove)
        }
    }

    fun canOpenCampaignBallot(): Boolean {
        if (activeEventWindow != null || game.isFinished || game.opponents.any { it.hostile })
            return false
        val fleet = seatShips.values.filterNot { it.isGone }
        return fleet.isNotEmpty() && fleet.all { it.isFtlReady && it.fuelCount >= it.fuelPerJump }
    }

    fun survivingSeatIds(): Set<Int> =
        seatShips.filterValues { !it.isGone }.keys.toSet()

    fun shipForSeat(seatId: Int): Ship? = seatShips[seatId]

    fun checkpointSeatMappings(): Map<Int, Int?> = seatShips.mapValues { (_, ship) ->
        if (ship === game.player)
            null
        else
            game.opponents.indexOfFirst { it.ship === ship }.takeIf { it >= 0 }
                ?: error("Co-op hull is missing from the saved opponent list")
    }

    fun isAtSafeBeacon(): Boolean =
        activeEventWindow == null && !game.isInDanger() && game.opponents.none { it.hostile }

    fun storeAtCurrentBeacon(): StoreData? = game.currentBeacon.getStore(game, seatShips.size)

    fun storeInventory(revision: Long): CoopMessage.StoreInventoryState? {
        val beacon = game.currentBeacon
        val store = storeAtCurrentBeacon() ?: return null
        val sector = beacon.sector
        val info = sector.info
        val beaconId = "${info.columnNumber}:${info.columnIndex}:${sector.beacons.indexOf(beacon)}"
        val offers = buildMap {
            if (StoreData.Section.WEAPONS in store.sections)
                put(StoreOfferKind.WEAPON, store.weapons.map { it?.name.orEmpty() })
            if (StoreData.Section.DRONES in store.sections)
                put(StoreOfferKind.DRONE, store.drones.map { it?.name.orEmpty() })
            if (StoreData.Section.AUGMENTS in store.sections)
                put(StoreOfferKind.AUGMENT, store.augments.map { it?.name.orEmpty() })
            if (StoreData.Section.SYSTEMS in store.sections)
                put(StoreOfferKind.SYSTEM, store.systems.map { it?.name.orEmpty() })
            if (StoreData.Section.CREW in store.sections)
                put(StoreOfferKind.CREW, store.crew.map { it?.race?.name.orEmpty() })
        }
        return CoopMessage.StoreInventoryState(
            beaconId,
            revision,
            Resource.entries.associate { it.name to (store.availableResources[it] ?: 0) },
            offers,
            store.freeDrone?.name,
        )
    }

    fun resourcesState(revision: Long): CoopMessage.FleetResourcesState =
        CoopMessage.FleetResourcesState(
            revision,
            seatShips.toSortedMap().map { (seatId, ship) ->
                SeatResources(seatId, ship.fuelCount, ship.missilesCount, ship.dronesCount, ship.scrap)
            },
        )

    fun applyFleetGift(donorSeatId: Int, request: CoopMessage.FleetGift): String? {
        if (!isAtSafeBeacon())
            return "UNSAFE_BEACON"
        if (request.recipientSeatId !in 1..3 || donorSeatId == request.recipientSeatId)
            return "INVALID_RECIPIENT"
        val donor = seatShips[donorSeatId] ?: return "INVALID_DONOR"
        val recipient = seatShips[request.recipientSeatId] ?: return "INVALID_RECIPIENT"
        if (donor.isGone || recipient.isGone)
            return "HULL_DESTROYED"
        val amounts = listOf(request.fuel, request.missiles, request.droneParts, request.scrap)
        if (amounts.any { it < 0 } || amounts.all { it == 0 } &&
            request.blueprints.isEmpty() && request.crewEntityIds.isEmpty())
            return "INVALID_GIFT"
        if (donor.fuelCount < request.fuel || donor.missilesCount < request.missiles ||
            donor.dronesCount < request.droneParts || donor.scrap < request.scrap)
            return "INSUFFICIENT_FUNDS"
        try {
            Math.addExact(recipient.fuelCount, request.fuel)
            Math.addExact(recipient.missilesCount, request.missiles)
            Math.addExact(recipient.dronesCount, request.droneParts)
            Math.addExact(recipient.scrap, request.scrap)
        } catch (_: ArithmeticException) {
            return "RESOURCE_OVERFLOW"
        }

        if (request.blueprints.map { it.slot }.distinct().size != request.blueprints.size)
            return "DUPLICATE_BLUEPRINT_SLOT"
        val items = request.blueprints.map { gift ->
            if (gift.slot !in donor.cargoBlueprints.indices)
                return "INVALID_BLUEPRINT_SLOT"
            val item = donor.cargoBlueprints[gift.slot]
                ?: return "BLUEPRINT_NOT_OWNED"
            if (item.name != gift.blueprintId)
                return "STALE_BLUEPRINT"
            item
        }

        var freeCargo = recipient.cargoBlueprints.count { it == null }
        var freeWeapons = (recipient.weaponSlots ?: recipient.hardpoints.size) -
            recipient.hardpoints.take(recipient.weaponSlots ?: recipient.hardpoints.size).count { it.weapon != null }
        var freeDrones = recipient.droneSystems.sumOf { system -> system.drones.count { it == null } }
        var freeAugments = recipient.maxAugments - recipient.augments.size
        val augmentNames = recipient.augments.map { it.name }.toMutableSet()
        for (item in items) {
            when (item) {
                is AbstractWeaponBlueprint -> if (freeWeapons > 0) freeWeapons-- else freeCargo--
                is DroneBlueprint -> if (freeDrones > 0) freeDrones-- else freeCargo--
                is AugmentBlueprint -> {
                    if (!item.stackable && !augmentNames.add(item.name))
                        return "NO_CAPACITY"
                    if (freeAugments <= 0)
                        return "NO_CAPACITY"
                    freeAugments--
                }
                else -> freeCargo--
            }
            if (freeCargo < 0)
                return "NO_CAPACITY"
        }

        if (request.crewEntityIds.distinct().size != request.crewEntityIds.size)
            return "DUPLICATE_CREW"
        val crew = request.crewEntityIds.map { id ->
            val member = crewsById[id] as? LivingCrew ?: return "INVALID_CREW"
            if (member.ownerShip !== donor || member.room.ship !== donor ||
                member.mode != AbstractCrew.SlotType.CREW || member.health <= 0f ||
                member.isTeleporting || member.mindControlledBy != null)
                return "CREW_NOT_GIFTABLE"
            member
        }
        val recipientOwnedCrew = recipient.crew.filterIsInstance<LivingCrew>().count {
            it.ownerShip === recipient && it.health > 0f
        }
        if (recipientOwnedCrew + crew.size > recipient.maxCrew)
            return "NO_CREW_CAPACITY"
        val freeCrewPoints = recipient.rooms.flatMap { room ->
            (0 until room.cellCount).mapNotNull { slot ->
                val point = room.slotToPoint(slot)
                if (room.isSlotFree(point, AbstractCrew.SlotType.CREW)) RoomPoint(room, point.x, point.y) else null
            }
        }
        if (crew.size > freeCrewPoints.size)
            return "NO_CREW_CAPACITY"

        donor.fuelCount -= request.fuel
        donor.missilesCount -= request.missiles
        donor.dronesCount -= request.droneParts
        donor.scrap -= request.scrap
        recipient.fuelCount += request.fuel
        recipient.missilesCount += request.missiles
        recipient.dronesCount += request.droneParts
        recipient.scrap += request.scrap

        items.forEach { item ->
            check(donor.removeBlueprint(item))
            check(recipient.addBlueprint(item, false))
        }
        crew.zip(freeCrewPoints).forEach { (member, destination) ->
            member.removeFromShip()
            member.ownerShip = recipient
            recipient.crew.add(member)
            member.jumpTo(destination)
        }
        donor.updateCrewReservedSlots()
        recipient.updateCrewReservedSlots()
        game.updatePlayerCrew()
        return null
    }

    fun headlessEventState(): Pair<Long, HeadlessEventSnapshot>? =
        activeEventWindow?.headlessSnapshot()?.let { eventRevision to it }

    fun currentEventRevision(): Long = eventRevision

    fun restoreEventRevision(revision: Long) {
        require(revision >= 0)
        eventRevision = revision
    }

    fun chooseHeadlessEventOption(choiceId: String): Boolean {
        val window = activeEventWindow ?: return false
        if (!window.headlessChoose(choiceId))
            return false
        eventRevision++
        if (window.headlessSnapshot() == null) {
            activeEventWindow = null
            setHold(SimulationHold.EVENT, false)
        }
        return true
    }

    private fun openHeadlessEvent(event: Event, seed: Int) {
        if (activeEventWindow != null)
            return
        val window = DialogueWindow.forHeadless(game, game.player, event, seed) {}
        eventRevision++
        activeEventWindow = window.takeIf { it.headlessSnapshot() != null }
        setHold(SimulationHold.EVENT, activeEventWindow != null)
    }

    fun campaignChoices(): List<CampaignChoice> {
        if (!canOpenCampaignBallot())
            return emptyList()

        val current = game.currentBeacon
        val targets = linkedMapOf<String, RouteTarget>()
        val choices = if (current.isExit) {
            current.sector.info.nextSectors.sortedWith(compareBy({ it.columnNumber }, { it.columnIndex }))
                .map { next ->
                    val id = "sector:${next.columnNumber}:${next.columnIndex}"
                    targets[id] = RouteTarget.SectorTarget(next)
                    CampaignChoice(id, next.type.name, next.columnNumber, next.columnIndex)
                }
        } else {
            current.neighbours.sortedWith(compareBy({ it.pos.x }, { it.pos.y })).mapNotNull { beacon ->
                if (!game.canJumpTo(beacon))
                    return@mapNotNull null
                val index = beacon.sector.beacons.indexOf(beacon)
                val info = beacon.sector.info
                val id = "beacon:${info.columnNumber}:${info.columnIndex}:$index"
                targets[id] = RouteTarget.BeaconTarget(beacon)
                CampaignChoice(id, beacon.event.debugId, beacon.pos.x.toInt(), beacon.pos.y.toInt())
            }
        }
        routeTargets = targets
        return choices
    }

    fun commitCampaignChoice(choiceId: String): Boolean {
        val target = routeTargets[choiceId] ?: return false
        if (!canOpenCampaignBallot())
            return false

        val current = game.currentBeacon
        val destination = when (target) {
            is RouteTarget.BeaconTarget -> {
                if (current.isExit || !game.canJumpTo(target.beacon))
                    return false
                target.beacon
            }
            is RouteTarget.SectorTarget -> {
                if (!current.isExit || target.sector !in current.sector.info.nextSectors)
                    return false
                game.gameMap.generateSector(target.sector, game).startBeacon
            }
        }

        val fleet = seatShips.values.filterNot { it.isGone }
        val fuelCosts = fleet.map { ship -> ship to ship.fuelPerJump }
        if (fuelCosts.any { (ship, cost) -> cost < 0 || ship.fuelCount < cost || !ship.isFtlReady })
            return false

        fuelCosts.forEach { (ship, cost) -> ship.fuelCount -= cost }
        game.advanceFleet()
        game.currentBeacon = destination
        fleet.filter { it !== game.player }.forEach { it.resetAfterJump() }
        routeTargets = emptyMap()
        return true
    }

    fun advance(elapsedSeconds: Double): Int {
        require(elapsedSeconds.isFinite() && elapsedSeconds >= 0.0)
        if (holds.isNotEmpty()) {
            accumulator = 0.0
            return 0
        }

        accumulator = (accumulator + elapsedSeconds).coerceAtMost(maxCatchUpTicks * stepSeconds)
        var steps = 0
        while (accumulator >= stepSeconds && steps < maxCatchUpTicks) {
            fireSeatWeapons()
            game.updateGameState(stepSeconds.toFloat())
            // Ships normally prune these while rendering, which a headless server never does.
            (listOf(game.player) + game.opponents.map { it.ship }).forEach { ship ->
                ship.animations.removeIf { it.isFinished }
            }
            if (!game.isInDanger && seatShips.values.none { it.intruders.isNotEmpty() }) {
                seatShips.values.forEach { it.ftlChargeProgress = 1f }
            }
            accumulator -= stepSeconds
            tick++
            steps++
        }
        return steps
    }

    private fun fireSeatWeapons() {
        for (ship in seatShips.values) {
            for (system in ship.weaponSystems) {
                system.selectedTargets.fireChargedWeapons()
            }
        }
    }

    fun snapshot(encounterId: Long): BattleSnapshot {
        transientEntitiesThisSnapshot.clear()
        val ships = buildList {
            add(shipSnapshot(game.player, hostile = false, ally = true, ownerSeatId = seatFor(game.player)))
            game.opponents.forEach { opponent ->
                add(shipSnapshot(opponent.ship, opponent.hostile, opponent.ally, seatFor(opponent.ship)))
            }
        }
        val active = game.opponents.any { it.hostile }
        val phase = when {
            game.isFinished -> "ENDED"
            activeEventWindow != null -> "EVENT"
            active -> "BATTLE"
            else -> "CAMPAIGN"
        }
        transientEntityIds.entries.removeIf { it.key !in transientEntitiesThisSnapshot }
        return BattleSnapshot(encounterId, tick, phase, ships, campaignMapSnapshot())
    }

    private fun campaignMapSnapshot(): CampaignMapSnapshot {
        val current = game.currentBeacon
        val sector = current.sector
        val currentIndex = sector.beacons.indexOf(current)
        val choicesByBeacon = if (current.isExit) emptyMap() else current.neighbours.mapNotNull { beacon ->
            val index = sector.beacons.indexOf(beacon)
            if (index < 0 || !game.canJumpTo(beacon))
                return@mapNotNull null
            val choiceId = "beacon:${sector.info.columnNumber}:${sector.info.columnIndex}:$index"
            index to choiceId
        }.toMap()
        val hasFleet = !sector.isLastStand && sector.hasFleet
        val nextAdvance = sector.getFleetAdvanceFor(current, game.player.type.shipSize, sector.isFleetExtraStep(game.difficulty))
        val nextFleetZoneX = if (hasFleet) {
            sector.dangerZoneCentre.x + Sector.DANGER_ZONE_RADIUS + nextAdvance
        } else null
        val futureFleetCenters = ArrayList<Int>()
        if (hasFleet) {
            var centreX = sector.dangerZoneCentre.x + nextAdvance
            var modifier = sector.fleetAdvanceModifier
            var fleetJumps = sector.fleetJumps
            var remaining = 59
            while (remaining-- > 0) {
                val step = sector.getFleetAdvance(false, game.player.type.shipSize, modifier)
                val every = game.difficulty.fleetExtraStepEvery
                centreX += if (every > 0 && (fleetJumps + 1) % every == 0) step * 2 else step
                fleetJumps++
                modifier -= modifier.sign
                futureFleetCenters += centreX
                val centre = xyz.znix.xftl.math.Point(centreX, sector.dangerZoneCentre.y)
                if (sector.beacons.all { it.pos.distToSq(centre) < Sector.DANGER_ZONE_RADIUS_SQUARED })
                    break
            }
        }
        return CampaignMapSnapshot(
            sector.sectorNumber,
            sector.type.name,
            currentIndex,
            sector.beacons.mapIndexed { index, beacon ->
                CampaignMapBeacon(
                    index,
                    beacon.pos.x,
                    beacon.pos.y,
                    CampaignBeaconState.valueOf(beacon.state.name),
                    beacon.isExit,
                    beacon.neighbours.mapNotNull { neighbour ->
                        sector.beacons.indexOf(neighbour).takeIf { it >= 0 }
                    },
                    choicesByBeacon[index],
                )
            },
            nextFleetZoneX,
            sector.dangerZoneCentre.y,
            futureFleetCenters,
        )
    }

    fun handleCommand(seatId: Int, command: CoopMessage.Command): CoopMessage.CommandResult {
        if (seatId !in 1..3)
            return rejected(command, "INVALID_SEAT")
        val player = seatShips[seatId] ?: return rejected(command, "INVALID_SEAT")
        val accepted = when (command.kind) {
            CoopCommandKind.TARGET_ENEMY -> targetEnemy(player, command)
            CoopCommandKind.SET_WEAPON_AUTO_FIRE -> setAutofire(player, command)
            CoopCommandKind.MOVE_CREW -> moveCrew(player, command)
            CoopCommandKind.SET_SYSTEM_POWER -> setSystemPower(player, command)
            CoopCommandKind.CANCEL_ORDER -> cancelOrder(player, command)
            CoopCommandKind.TELEPORT_GUEST -> teleportGuest(player, command)
            CoopCommandKind.SET_WEAPON_POWER -> setWeaponPower(player, command)
            CoopCommandKind.UPGRADE_SYSTEM -> upgradeSystem(player, command)
            CoopCommandKind.UPGRADE_REACTOR -> upgradeReactor(player, command)
            CoopCommandKind.RECALL_GUEST -> recallGuest(player, command)
            CoopCommandKind.SET_DOOR_OPEN -> setDoorOpen(player, command)
            CoopCommandKind.SAVE_CREW_POSITIONS -> updateCrewPositions(player, command, true)
            CoopCommandKind.RETURN_CREW_POSITIONS -> updateCrewPositions(player, command, false)
        }
        if (!accepted)
            return rejected(command, "INVALID_OR_UNSUPPORTED_ORDER")
        return CoopMessage.CommandResult(
            command.commandId, true, tick, command.expectedRevision + 1, "ACCEPTED"
        )
    }

    private fun shipSnapshot(ship: Ship, hostile: Boolean, ally: Boolean, ownerSeatId: Int?): BattleShipSnapshot =
        BattleShipSnapshot(
            entityId(ship),
            ship.type.name,
            ship.health.toFloat(),
            ship.maxHealth.toFloat(),
            hostile,
            ally,
            ship.rooms.map { room ->
                val systemId = (room.system as? MainSystem)?.let { system ->
                    entityId(system).also { systemsById[it] = system }
                }
                roomsById[entityId(room)] = room
                BattleRoomSnapshot(
                    entityId(room),
                    room.id,
                    systemId,
                    room.oxygen,
                    room.fires.mapIndexedNotNull { slot, fire ->
                        fire?.let { SnapshotCellEffect(slot, it.health) }
                    },
                    room.breaches.mapIndexedNotNull { slot, breach ->
                        breach?.let { SnapshotCellEffect(slot, it.health) }
                    },
                )
            },
            ship.doors.map { door ->
                val id = entityId(door)
                doorsById[id] = door
                BattleDoorSnapshot(
                    id,
                    door.position.x,
                    door.position.y,
                    door.isVertical,
                    door.left?.id,
                    door.right?.id,
                    door.isSetOpen,
                )
            },
            ship.systems.filterIsInstance<MainSystem>().map { system ->
                val id = entityId(system)
                systemsById[id] = system
                BattleSystemSnapshot(
                    id,
                    system.codename,
                    system.powerSelected,
                    system.energyLevels,
                    (system as? Shields)?.activeShields,
                    (system as? Shields)?.rechargeTimer,
                )
            },
            ship.crew.filterIsInstance<LivingCrew>().map { crew ->
                val id = entityId(crew)
                crewsById[id] = crew
                BattleCrewSnapshot(
                    id,
                    crew.ownerShip?.let(::entityId),
                    crew.room.id,
                    crew.info.name,
                    crew.codename,
                    crew.health,
                    crew.health <= 0f,
                    crew.shipPixelX,
                    crew.shipPixelY,
                    crew.pathingTarget?.room?.id,
                    crew.pathingTarget?.x ?: 0,
                    crew.pathingTarget?.y ?: 0,
                    Skill.entries.map { crew.info.skills.getValue(it) },
                )
            },
            ship.purchasedReactorPower,
            ship.hardpoints.mapIndexedNotNull { slot, hardpoint ->
                val weapon = hardpoint.weapon ?: return@mapIndexedNotNull null
                val target = ship.weaponsFor(weapon)?.selectedTargets?.getTarget(slot)
                val targetRoom = (target as? SelectedTarget.RoomAim)?.room
                BattleWeaponSnapshot(
                    slot,
                    weapon.isPowered,
                    weapon.chargeProgress.coerceIn(0f, 1f),
                    targetRoom?.let { room ->
                        entityId(room).also { roomsById[it] = room }
                    },
                    target?.autofire == true,
                    weapon.isFiring,
                    weapon.coopFiringProgress,
                )
            },
            ownerSeatId,
            ship.ftlChargeProgress,
            ship.isFtlReady,
            ship.canChargeFTL && SimulationHold.EVENT !in holds,
            ship.projectiles.mapNotNull(::projectileSnapshot),
            ship.externalDrones.map(::externalDroneSnapshot),
            interiorDroneSnapshots(ship),
            ship.animations.map { animation ->
                SnapshotFloatingAnimation(
                    transientEntityId(animation),
                    animation.spec.name,
                    animation.pos.x,
                    animation.pos.y,
                    animation.coopTimer,
                    animation.scaling,
                )
            },
            ship.coopDamageNumbers().map { number ->
                SnapshotDamageText(
                    transientEntityId(number),
                    number.imageName,
                    number.x,
                    number.y,
                    number.timer,
                    (number.colour.r * 255).toInt(),
                    (number.colour.g * 255).toInt(),
                    (number.colour.b * 255).toInt(),
                )
            },
            beamSnapshots(ship),
            ship.superShield,
            ship.maxSuperShield,
            ship.coopShieldFlash,
        )

    private fun projectileSnapshot(projectile: xyz.znix.xftl.weapons.IProjectile): SnapshotProjectile? {
        val visual = projectile.coopVisual ?: return null
        val abstract = projectile as? AbstractProjectile
        return SnapshotProjectile(
            transientEntityId(projectile),
            SnapshotProjectileVisual.valueOf(visual.kind.name),
            visual.animationId,
            visual.imagePath,
            projectile.position.xf,
            projectile.position.yf,
            projectile.velocity.xf,
            projectile.velocity.yf,
            abstract?.targetPos?.x?.toFloat() ?: projectile.position.xf,
            abstract?.targetPos?.y?.toFloat() ?: projectile.position.yf,
            abstract?.rotation ?: 0f,
            abstract?.drawScale ?: 1f,
            projectile.drawUnderShip,
            visual.animationTime,
            visual.state,
        )
    }

    private fun externalDroneSnapshot(drone: xyz.znix.xftl.drones.AbstractExternalDrone): SnapshotDrone {
        val controller = drone.flightController
        val path = controller.coopPath
        return SnapshotDrone(
            transientEntityId(drone),
            entityId(drone.ownerShip),
            drone.type.name,
            controller.position.xf,
            controller.position.yf,
            controller.velocity.xf,
            controller.velocity.yf,
            controller.rotation,
            drone.isPowered,
            drone.isRunning,
            drone.isStunned,
            drone.coopPaused,
            drone.coopChargeProgress,
            drone.coopAnimationProgress,
            drone.coopAimAngle,
            drone.copyIndex,
            path?.kind?.let { SnapshotDronePathKind.valueOf(it.name) } ?: SnapshotDronePathKind.NONE,
            path?.targetX ?: 0f,
            path?.targetY ?: 0f,
            path?.speed ?: 0f,
            path?.state ?: 0f,
            path?.stopX ?: 0f,
            path?.stopY ?: 0f,
            path?.pauseTime ?: 0f,
        )
    }

    private fun interiorDroneSnapshots(ship: Ship): List<SnapshotInteriorDrone> {
        return ship.crew.mapNotNull { crew ->
            val pawn = crew as? AbstractIndoorsDrone.Pawn ?: return@mapNotNull null
            val drone = pawn.drone
            SnapshotInteriorDrone(
                transientEntityId(pawn),
                drone.ownerShip.let(::entityId),
                drone.type.name,
                pawn.codename,
                pawn.room.id,
                pawn.health,
                pawn.health <= 0f,
                pawn.shipPixelX,
                pawn.shipPixelY,
                pawn.pathingTarget?.room?.id,
                pawn.pathingTarget?.x ?: 0,
                pawn.pathingTarget?.y ?: 0,
                drone.isRunning,
                drone.occupancySlotType == SlotType.INTRUDER,
                (drone as? AntiPersonnelDrone)?.scale ?: 1,
                drone.copyIndex,
                pawn.movementSpeed,
            )
        }
    }

    private fun beamSnapshots(ship: Ship): List<SnapshotBeam> {
        val beams = ArrayList<SnapshotBeam>()
        for (beam in ship.inboundBeams) {
            if (!beam.isOnDrone)
                beamSnapshot(beam, 0L)?.let(beams::add)
        }
        for (drone in ship.externalDrones.filterIsInstance<CombatDrone>()) {
            val beam = drone.coopBeam ?: continue
            beamSnapshot(beam, transientEntityId(drone))?.let(beams::add)
        }
        return beams
    }

    private fun beamSnapshot(beam: BeamBlueprint.BeamInstance, droneId: Long): SnapshotBeam? {
        val aim = beam.coopTargetAim ?: return null
        val slot = beam.ship.hardpoints.indexOfFirst { it.weapon == beam }
        return SnapshotBeam(
            transientEntityId(beam),
            beam.type.name,
            slot,
            droneId,
            aim.startShipPoint.x,
            aim.startShipPoint.y,
            beam.coopOriginPos.x,
            beam.coopOriginPos.y,
            aim.angle,
            aim.length,
            beam.coopAttackTimer,
            beam.coopPreFireDuration,
            beam.coopFireDuration,
            beam.coopContactTimer,
            beam.isBeamOn,
        )
    }

    private fun targetEnemy(ship: Ship, command: CoopMessage.Command): Boolean {
        val weaponIndex = command.entityId.toIntOrNull() ?: return false
        val weapon = ship.hardpoints.getOrNull(weaponIndex)?.weapon ?: return false
        if (weapon !is IRoomTargetingWeapon)
            return false
        val autofire = (command.value and COOP_TARGET_AUTOFIRE_FLAG) != 0L
        val roomId = command.value and COOP_TARGET_AUTOFIRE_FLAG.inv()
        val room = roomsById[roomId] ?: return false
        if (!game.isEnemyOf(ship, room.ship))
            return false
        val system = ship.weaponsFor(weapon) ?: return false
        system.selectedTargets.targetRoom(weaponIndex, room, autofire)
        return true
    }

    private fun upgradeSystem(ship: Ship, command: CoopMessage.Command): Boolean {
        val system = systemsById[command.entityId] ?: return false
        if (system !in ship.systems || system.energyLevels >= system.blueprint.maxPower ||
            command.value != (system.energyLevels + 1).toLong()
        )
            return false
        val cost = system.blueprint.upgradeCost.getOrNull(system.energyLevels - 1) ?: return false
        if (ship.scrap < cost)
            return false
        ship.scrap -= cost
        system.energyLevels++
        return true
    }

    private fun upgradeReactor(ship: Ship, command: CoopMessage.Command): Boolean {
        if (command.value != 1L || ship.purchasedReactorPower >= ship.maxReactorPower)
            return false
        val cost = if (ship.purchasedReactorPower < 5) 30 else (ship.purchasedReactorPower / 5) * 5 + 15
        if (ship.scrap < cost)
            return false
        ship.scrap -= cost
        ship.purchasedReactorPower++
        return true
    }

    private fun setWeaponPower(ship: Ship, command: CoopMessage.Command): Boolean {
        val weaponIndex = command.entityId.toIntOrNull() ?: return false
        if (command.value !in 0L..1L)
            return false
        val weapon = ship.hardpoints.getOrNull(weaponIndex)?.weapon ?: return false
        val system = ship.weaponsFor(weapon) ?: return false
        return system.setWeaponPower(weapon, command.value == 1L)
    }

    private fun setAutofire(ship: Ship, command: CoopMessage.Command): Boolean {
        val weaponIndex = command.entityId.toIntOrNull() ?: return false
        if (command.value !in 0L..1L)
            return false
        val weapon = ship.hardpoints.getOrNull(weaponIndex)?.weapon ?: return false
        val target = ship.weaponsFor(weapon)?.selectedTargets?.getTarget(weaponIndex) ?: return false
        target.autofire = command.value == 1L
        return true
    }

    private fun moveCrew(ship: Ship, command: CoopMessage.Command): Boolean {
        val crew = crewsById[command.entityId] ?: return false
        val destination = roomsById[command.value] ?: return false
        return crew.ownerShip === ship && destination.ship === ship && crew.setTargetRoom(destination)
    }

    private fun updateCrewPositions(ship: Ship, command: CoopMessage.Command, save: Boolean): Boolean {
        if (command.entityId != 0L || command.value != 0L)
            return false
        if (save)
            ship.saveCrewPositions()
        else
            ship.loadCrewPositions()
        return true
    }

    private fun teleportGuest(ship: Ship, command: CoopMessage.Command): Boolean {
        val crew = crewsById[command.entityId] ?: return false
        val targetSeat = command.value.toIntOrNull() ?: return false
        val target = seatShips[targetSeat] ?: return false
        if (target === ship || crew.ownerShip !== ship || crew.room.ship !== ship)
            return false
        return ship.teleporterSystems.firstOrNull()?.sendCoopGuest(crew, target) ?: false
    }

    private fun recallGuest(ship: Ship, command: CoopMessage.Command): Boolean {
        if (game.isInDanger())
            return false
        val crew = crewsById[command.entityId] ?: return false
        val currentShip = crew.room.ship
        if (crew.ownerShip !== ship || currentShip === ship ||
            seatShips.values.none { it === currentShip } || crew.isTeleporting || crew.health <= 0f
        )
            return false
        val destination = try {
            ship.findSpaceForCrew(null, AbstractCrew.SlotType.CREW).room
        } catch (_: IllegalStateException) {
            return false
        }
        crew.teleportInstantlyTo(destination, updateVisuals = false)
        return true
    }

    private fun setDoorOpen(ship: Ship, command: CoopMessage.Command): Boolean {
        val door = doorsById[command.entityId] ?: return false
        if (door.ship !== ship || command.value !in 0L..1L)
            return false
        if (!door.isControllable)
            return false
        door.open = command.value == 1L
        return true
    }

    private fun setSystemPower(ship: Ship, command: CoopMessage.Command): Boolean {
        val system = systemsById[command.entityId] ?: return false
        val level = command.value.toIntOrNull() ?: return false
        return system in ship.systems && level in 0..system.energyLevels &&
            system.setPowerLevelForCommand(level)
    }

    private fun cancelOrder(ship: Ship, command: CoopMessage.Command): Boolean {
        crewsById[command.entityId]?.let { crew ->
            if (crew.ownerShip === ship)
                return crew.setTargetRoom(crew.room)
        }
        val weaponIndex = command.entityId.toIntOrNull() ?: return false
        val weapon = ship.hardpoints.getOrNull(weaponIndex)?.weapon ?: return false
        ship.weaponsFor(weapon)?.selectedTargets?.unTarget(weaponIndex) ?: return false
        return true
    }

    private fun rejected(command: CoopMessage.Command, reason: String) =
        CoopMessage.CommandResult(command.commandId, false, tick, command.expectedRevision, reason)

    private fun entityId(entity: Any): Long =
        entityIds[entity] ?: nextEntityId++.also { entityIds[entity] = it }

    private fun transientEntityId(entity: Any): Long {
        transientEntitiesThisSnapshot += entity
        return transientEntityIds[entity] ?: nextEntityId++.also { transientEntityIds[entity] = it }
    }

    private fun seatFor(ship: Ship): Int? = seatShips.entries.firstOrNull { it.value === ship }?.key

    private sealed interface RouteTarget {
        data class BeaconTarget(val beacon: Beacon) : RouteTarget
        data class SectorTarget(val sector: GameMap.SectorInfo) : RouteTarget
    }

    private fun Long.toIntOrNull(): Int? =
        takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()

    companion object {
        const val TICKS_PER_SECOND = 60
    }
}
