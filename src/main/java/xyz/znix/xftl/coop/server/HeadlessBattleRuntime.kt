package xyz.znix.xftl.coop.server

import org.jdom2.Element
import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.Blueprint
import xyz.znix.xftl.Ship
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.crew.CrewCrystal
import xyz.znix.xftl.crew.CrewSlug
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.coop.protocol.CampaignChoice
import xyz.znix.xftl.coop.protocol.CampaignBeaconHazardIcon
import xyz.znix.xftl.coop.protocol.CampaignBeaconState
import xyz.znix.xftl.coop.protocol.CampaignMapBeacon
import xyz.znix.xftl.coop.protocol.CampaignMapBoss
import xyz.znix.xftl.coop.protocol.CampaignMapSector
import xyz.znix.xftl.coop.protocol.CampaignMapSnapshot
import xyz.znix.xftl.coop.protocol.CampaignSectorClass
import xyz.znix.xftl.coop.protocol.CAMPAIGN_WAIT_CHOICE_ID
import xyz.znix.xftl.coop.protocol.COOP_TARGET_AUTOFIRE_FLAG
import xyz.znix.xftl.coop.protocol.CoopCommandKind
import xyz.znix.xftl.coop.protocol.CoopGameOutcome
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.CoopPlayerScore
import xyz.znix.xftl.coop.protocol.SeatResources
import xyz.znix.xftl.coop.protocol.SnapshotAntiShipBattery
import xyz.znix.xftl.coop.protocol.SnapshotAntiShipBatteryTarget
import xyz.znix.xftl.coop.protocol.SnapshotAsteroidEnvironment
import xyz.znix.xftl.coop.protocol.SnapshotBackupBattery
import xyz.znix.xftl.coop.protocol.SnapshotBeam
import xyz.znix.xftl.coop.protocol.SnapshotCellEffect
import xyz.znix.xftl.coop.protocol.SnapshotCloningCrew
import xyz.znix.xftl.coop.protocol.SnapshotCrewAction
import xyz.znix.xftl.coop.protocol.SnapshotCrewAnimation
import xyz.znix.xftl.coop.protocol.SnapshotDamageText
import xyz.znix.xftl.coop.protocol.SnapshotDrone
import xyz.znix.xftl.coop.protocol.SnapshotDronePathKind
import xyz.znix.xftl.coop.protocol.SnapshotEnvironment
import xyz.znix.xftl.coop.protocol.SnapshotEnvironmentCloud
import xyz.znix.xftl.coop.protocol.SnapshotEnvironmentShip
import xyz.znix.xftl.coop.protocol.SnapshotEnvironmentType
import xyz.znix.xftl.coop.protocol.SnapshotFloatingAnimation
import xyz.znix.xftl.coop.protocol.SnapshotInteriorDrone
import xyz.znix.xftl.coop.protocol.SnapshotProjectile
import xyz.znix.xftl.coop.protocol.SnapshotProjectileVisual
import xyz.znix.xftl.coop.protocol.SnapshotPowerSource
import xyz.znix.xftl.coop.protocol.SnapshotPulsarEnvironment
import xyz.znix.xftl.coop.protocol.SnapshotSunEnvironment
import xyz.znix.xftl.coop.protocol.SnapshotSubSystem
import xyz.znix.xftl.coop.protocol.SnapshotSystemDamage
import xyz.znix.xftl.coop.protocol.SnapshotUpgradeUndo
import xyz.znix.xftl.coop.protocol.StoreCrewOffer
import xyz.znix.xftl.coop.protocol.StoreOfferKind
import xyz.znix.xftl.coop.protocol.StoreSaleSlot
import xyz.znix.xftl.game.DialogueWindow
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.GameRecord
import xyz.znix.xftl.game.GameStats
import xyz.znix.xftl.game.HeadlessEventShipLoadGate
import xyz.znix.xftl.game.EnergySource
import xyz.znix.xftl.game.HeadlessEventSnapshot
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.game.Resource
import xyz.znix.xftl.game.StoreData
import xyz.znix.xftl.game.loadMusicSpecs
import xyz.znix.xftl.game.measureMusicDurationSeconds
import xyz.znix.xftl.layout.Door
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.Point
import xyz.znix.xftl.math.RoomPoint
import xyz.znix.xftl.sector.Beacon
import xyz.znix.xftl.sector.BeaconMapScanner
import xyz.znix.xftl.sector.Event
import xyz.znix.xftl.sector.GameMap
import xyz.znix.xftl.sector.Mirage
import xyz.znix.xftl.sector.Sector
import xyz.znix.xftl.systems.Artillery
import xyz.znix.xftl.systems.BackupBattery
import xyz.znix.xftl.systems.Cloaking
import xyz.znix.xftl.systems.Drones
import xyz.znix.xftl.systems.Hacking
import xyz.znix.xftl.systems.MainSystem
import xyz.znix.xftl.systems.MindControl
import xyz.znix.xftl.systems.Shields
import xyz.znix.xftl.systems.SelectedTarget
import xyz.znix.xftl.systems.Teleporter
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.crew.AbstractCrew.SlotType
import xyz.znix.xftl.drones.AbstractIndoorsDrone
import xyz.znix.xftl.drones.CombatDrone
import xyz.znix.xftl.environment.AsteroidEnvironment
import xyz.znix.xftl.environment.NebulaEnvironment
import xyz.znix.xftl.environment.PulsarEnvironment
import xyz.znix.xftl.environment.SunEnvironment
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.AbstractProjectile
import xyz.znix.xftl.weapons.BeamBlueprint
import xyz.znix.xftl.weapons.BombBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint
import xyz.znix.xftl.weapons.IRoomTargetingWeapon
import java.util.IdentityHashMap
import kotlin.math.sign
import kotlin.random.Random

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
    val animation: SnapshotCrewAnimation,
    val mindControlledBySystemId: Long?,
    val lockdownCooldown: Float? = null,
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
    val powerReserve: List<SnapshotPowerSource>,
    val blockedReactorPower: Int,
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
    val dronePower: List<BattleDronePowerSnapshot> = emptyList(),
    val escapeTimer: Float? = null,
    val sensorPower: Int = 0,
    val lifeformScanned: Boolean = false,
    val systemUpgradeUndo: List<SnapshotUpgradeUndo> = emptyList(),
    val reactorUpgradeUndo: Int = 0,
    val clonebayQueue: List<SnapshotCloningCrew> = emptyList(),
    val clonebayProgress: Float = 0f,
    val clonebayDyingProgress: Float = 0f,
    val augmentBlueprintIds: List<String> = emptyList(),
    val overflowAugmentBlueprintIds: List<String> = emptyList(),
    val cargoBlueprintIds: List<String> = emptyList(),
    val droneBlueprintIds: List<String> = emptyList(),
    val overflowItemBlueprintIds: List<String> = emptyList(),
    val jumpAnimationProgress: Float? = null,
    val jumpAnimationArriving: Boolean = false,
    val backupBatteries: List<SnapshotBackupBattery> = emptyList(),
    val usesBossUi: Boolean = false,
    val subsystems: List<SnapshotSubSystem> = emptyList(),
)

data class BattleRoomSnapshot(
    val id: Long,
    val localRoomId: Int,
    val systemId: Long?,
    val oxygen: Float,
    val fires: List<SnapshotCellEffect> = emptyList(),
    val breaches: List<SnapshotCellEffect> = emptyList(),
    val systemDamage: SnapshotSystemDamage? = null,
    val visible: Boolean = false,
    val lockdownTime: Float = 0f,
    val lockdownDuration: Float = 0f,
)

data class BattleDoorSnapshot(
    val id: Long,
    val x: Int,
    val y: Int,
    val vertical: Boolean,
    val leftLocalRoomId: Int?,
    val rightLocalRoomId: Int?,
    val open: Boolean,
    val crewOpenDemand: Boolean,
)

data class BattleSystemSnapshot(
    val id: Long,
    val name: String,
    val selectedPower: Int,
    val maximumPower: Int,
    val usablePower: Int,
    val activeShieldLayers: Int?,
    val shieldRechargeTimer: Float?,
    val artilleryChargeProgress: Float?,
    val mindControlTimeRemaining: Float?,
    val mindControlPendingRoomId: Long?,
    val hackingProbeLaunched: Boolean?,
    val hackingProbeLanded: Boolean?,
    val hackingPendingRoomId: Long?,
    val hackingPulseTimeRemaining: Float?,
    val hackedPoweredUp: Boolean,
    val hackedActive: Boolean,
    val cloakTimeRemaining: Float?,
    val cloakAnimationTimer: Float?,
)

data class BattleWeaponSnapshot(
    val slot: Int,
    val blueprintId: String,
    val powered: Boolean,
    val chargeProgress: Float,
    val chainCount: Int,
    val targetRoomId: Long?,
    val autofire: Boolean,
    val firing: Boolean = false,
    val firingProgress: Float = 0f,
    val extraCharges: Int = 0,
)

data class BattleDronePowerSnapshot(val slot: Int, val powered: Boolean)

data class BattleSnapshot(
    val encounterId: Long,
    val tick: Long,
    val phase: String,
    val ships: List<BattleShipSnapshot>,
    val campaignMap: CampaignMapSnapshot,
    val environment: SnapshotEnvironment,
    val musicTrackTitle: String?,
    val musicDanger: Boolean,
)

/**
 * The standard score for one co-op captain: fleet progress and defeated ships
 * are shared, while scrap rewards and permanent crew losses belong to their hull.
 */
internal fun cooperativeSeatScore(
    sharedStats: GameStats,
    sector: Int,
    win: Boolean,
    difficulty: Difficulty,
    scrapCollected: Int,
    crewLost: Int,
): Int {
    val seatStats = GameStats()
    seatStats.beaconsExplored = sharedStats.beaconsExplored
    seatStats.shipsDestroyed = sharedStats.shipsDestroyed
    seatStats.shipsCrewKilled = sharedStats.shipsCrewKilled
    seatStats.scrapCollected = scrapCollected
    seatStats.crewLost = crewLost
    return GameRecord.score(seatStats, sector, win, difficulty)
}

class HeadlessBattleRuntime(
    val game: InGameState,
    private val maxCatchUpTicks: Int = 4,
    seatShips: Map<Int, Ship> = mapOf(1 to game.player),
) {
    private val seatShips = seatShips.toMutableMap()
    private val stepSeconds = 1.0 / TICKS_PER_SECOND
    private var musicSector: Sector? = null
    private var musicElapsedSeconds = 0f
    private var musicTracks = emptyList<CoopMusicTimeline.Track>()
    private var musicSpecCache: Map<String, xyz.znix.xftl.game.MusicSpec>? = null
    private val musicDurationCache = HashMap<String, Float>()
    private var musicTrackChanged = false

    /** The current deterministic playlist position, for replication to clients. */
    var musicTrackTitle: String? = null
        private set

    private val entityIds = IdentityHashMap<Any, Long>()
    private val transientEntityIds = IdentityHashMap<Any, Long>()
    private val transientEntitiesThisSnapshot = java.util.Collections.newSetFromMap(IdentityHashMap<Any, Boolean>())
    private val roomsById = HashMap<Long, Room>()
    private val doorsById = HashMap<Long, Door>()
    private val crewsById = HashMap<Long, LivingCrew>()
    private val systemsById = HashMap<Long, AbstractSystem>()
    private val shipsById = HashMap<Long, Ship>()
    private val systemUpgradeRefunds = IdentityHashMap<Ship, IdentityHashMap<AbstractSystem, MutableList<Int>>>()
    private val reactorUpgradeRefunds = IdentityHashMap<Ship, MutableList<Int>>()
    private val holds = mutableSetOf<SimulationHold>()
    private val jumpedShipIds = ArrayList<Long>()
    private var routeTargets: Map<String, RouteTarget> = emptyMap()
    private var pendingNavigationJump: PendingNavigationJump? = null
    private var navigationJumpCompleted = false
    private var jumpArrivalCompleted = false
    private var activeEventWindow: DialogueWindow? = null
    private val personalEventWindows = LinkedHashMap<Int, PersonalEventSession>()
    private var personalEventShipLoadGate: HeadlessEventShipLoadGate? = null
    private var eventRevision = 0L
    private var accumulator = 0.0
    private var nextEntityId = 1L

    var tick: Long = 0
        private set

    val navigationJumpVisualActive: Boolean get() = pendingNavigationJump != null
    private val fleetJumpAnimationActive: Boolean
        get() = seatShips.values.any { it.jumpAnimationProgress != null }

    fun consumeJumpArrivalCompleted(): Boolean {
        val completed = jumpArrivalCompleted
        jumpArrivalCompleted = false
        return completed
    }

    fun consumeNavigationJumpCompleted(): Boolean {
        val completed = navigationJumpCompleted
        navigationJumpCompleted = false
        return completed
    }

    init {
        require(maxCatchUpTicks > 0)
        require(game.shipUI == null) { "Headless runtime cannot own a desktop ship UI" }
        require(seatShips.values.any { it === game.player })
        require(seatShips.keys.all { it in 1..3 } && seatShips.values.distinctBy { System.identityHashCode(it) }.size == seatShips.size)
        game.setCoopMultiplayer(true)
        seatShips.values.forEach { ship ->
            ship.coopFleetMember = true
            ship.teleporterSystems.forEach { it.allowCoopFriendlyTargets = true }
        }
        game.setHeadlessEventHandler { event, seed -> openHeadlessEvent(event, seed) }
        updateFleetSensorVision()
    }

    fun setHold(hold: SimulationHold, enabled: Boolean) {
        if (enabled)
            holds += hold
        else
            holds -= hold
        if (holds.isNotEmpty())
            accumulator = 0.0
    }

    fun drainJumpedShipIds(): List<Long> {
        val jumped = jumpedShipIds.toList()
        jumpedShipIds.clear()
        return jumped
    }

    fun removeSeat(seatId: Int) {
        val departingShip = seatShips[seatId] ?: return
        val replacementSeatId = if (departingShip === game.player)
            seatShips.keys.firstOrNull { it != seatId }
        else null
        val replacementShip = replacementSeatId?.let(seatShips::get)
        game.removeHeadlessCoopSeat(seatId, departingShip, replacementShip)
        seatShips.remove(seatId)
        personalEventWindows.remove(seatId)
        if (personalEventWindows.isEmpty())
            personalEventShipLoadGate = null
        if (activeEventWindow == null && personalEventWindows.isEmpty())
            setHold(SimulationHold.EVENT, false)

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
        entityIds.remove(departingShip)?.let(shipsById::remove)
        systemUpgradeRefunds.remove(departingShip)
        reactorUpgradeRefunds.remove(departingShip)

        val orphanedCrew = crewsById.filterValues {
            it.ownerShip === departingShip || it.room.ship === departingShip
        }.keys
        orphanedCrew.forEach { id ->
            crewsById.remove(id)?.let(entityIds::remove)
        }
    }

    fun hasHostileBattle(): Boolean = game.opponents.any { it.hostile }

    fun canOpenCampaignBallot(): Boolean {
        if (hasActiveHeadlessEvent() || game.isFinished || hasHostileBattle() || fleetJumpAnimationActive)
            return false
        val fleet = seatShips.values.filterNot { it.isGone }
        return fleet.isNotEmpty() && fleet.all { it.isFtlReady }
    }

    fun canOpenRetreatBallot(): Boolean {
        if (hasActiveHeadlessEvent() || game.isFinished || !hasHostileBattle() || fleetJumpAnimationActive)
            return false
        val fleet = seatShips.values.filterNot { it.isGone }
        return fleet.isNotEmpty() && fleet.all { it.isFtlReady && it.canChargeFTL }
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
        pendingNavigationJump == null && !hasActiveHeadlessEvent() && !game.isInDanger() && game.opponents.none { it.hostile }

    fun storeAtCurrentBeacon(): StoreData? = game.currentBeacon.getStore(game)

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
            store.freeDrones.mapValues { it.value.name },
            store.crew.map { crew ->
                crew?.let {
                    StoreCrewOffer(
                        it.race.name,
                        it.name,
                        it.colour,
                        Skill.entries.map { skill -> it.skills.getValue(skill) },
                    )
                }
            },
            store.sections.map {
                when (it) {
                    StoreData.Section.WEAPONS -> StoreOfferKind.WEAPON
                    StoreData.Section.DRONES -> StoreOfferKind.DRONE
                    StoreData.Section.AUGMENTS -> StoreOfferKind.AUGMENT
                    StoreData.Section.SYSTEMS -> StoreOfferKind.SYSTEM
                    StoreData.Section.CREW -> StoreOfferKind.CREW
                }
            },
            when (beacon.sector.difficultySectorNumber) {
                0, 1, 2 -> 2
                3, 4, 5 -> 3
                else -> 4
            },
        )
    }

    fun resourceCounts(): Map<Int, SeatResources> = seatShips.toSortedMap().mapValues { (seatId, ship) ->
        SeatResources(seatId, ship.fuelCount, ship.missilesCount, ship.dronesCount, ship.scrap)
    }

    fun playerScores(outcome: CoopGameOutcome): List<CoopPlayerScore> {
        val sector = game.currentBeacon.sector.sectorNumber + 1
        val win = outcome == CoopGameOutcome.VICTORY
        return seatShips.toSortedMap().map { (seatId, ship) ->
            CoopPlayerScore(
                seatId,
                "",
                cooperativeSeatScore(
                    game.stats,
                    sector,
                    win,
                    game.difficulty,
                    ship.coopScrapCollected,
                    ship.coopCrewLost,
                ),
                ship.coopScrapCollected,
                ship.coopCrewLost,
            )
        }
    }

    fun resourcesState(revision: Long): CoopMessage.FleetResourcesState =
        CoopMessage.FleetResourcesState(revision, resourceCounts().values.toList())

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

        data class GiftItem(val saleSlot: StoreSaleSlot, val slot: Int, val blueprint: Blueprint)

        if (request.blueprints.map { it.saleSlot to it.slot }.distinct().size != request.blueprints.size)
            return "DUPLICATE_BLUEPRINT_SLOT"
        val items = request.blueprints.map { gift ->
            val item: Blueprint = when (gift.saleSlot) {
                StoreSaleSlot.WEAPON -> {
                    val weaponSlots = donor.weaponSlots ?: donor.hardpoints.size
                    if (gift.slot >= weaponSlots)
                        return "INVALID_BLUEPRINT_SLOT"
                    donor.hardpoints.getOrNull(gift.slot)?.weapon?.type
                        ?: return "BLUEPRINT_NOT_OWNED"
                }
                StoreSaleSlot.DRONE -> {
                    var flatSlot = 0
                    var found = false
                    var blueprint: Blueprint? = null
                    for (system in donor.droneSystems) {
                        for (drone in system.drones) {
                            if (flatSlot++ == gift.slot) {
                                found = true
                                blueprint = drone?.type
                            }
                        }
                    }
                    if (!found)
                        return "INVALID_BLUEPRINT_SLOT"
                    blueprint ?: return "BLUEPRINT_NOT_OWNED"
                }
                StoreSaleSlot.CARGO -> {
                    if (gift.slot !in donor.cargoBlueprints.indices)
                        return "INVALID_BLUEPRINT_SLOT"
                    donor.cargoBlueprints[gift.slot]
                        ?: return "BLUEPRINT_NOT_OWNED"
                }
                StoreSaleSlot.AUGMENT -> {
                    if (gift.slot !in donor.augments.indices)
                        return "INVALID_BLUEPRINT_SLOT"
                    donor.augments[gift.slot]
                }
                StoreSaleSlot.OVERFLOW_ITEM -> {
                    if (gift.slot !in donor.overflowItems.indices)
                        return "INVALID_BLUEPRINT_SLOT"
                    donor.overflowItems[gift.slot]
                }
                StoreSaleSlot.OVERFLOW_AUGMENT -> {
                    if (gift.slot !in donor.overflowAugments.indices)
                        return "INVALID_BLUEPRINT_SLOT"
                    donor.overflowAugments[gift.slot]
                }
            }
            if (item.name != gift.blueprintId)
                return "STALE_BLUEPRINT"
            GiftItem(gift.saleSlot, gift.slot, item)
        }

        var freeCargo = recipient.cargoBlueprints.count { it == null }
        var freeWeapons = (recipient.weaponSlots ?: recipient.hardpoints.size) -
            recipient.hardpoints.take(recipient.weaponSlots ?: recipient.hardpoints.size).count { it.weapon != null }
        var freeDrones = recipient.droneSystems.sumOf { system -> system.drones.count { it == null } }
        var freeAugments = recipient.maxAugments - recipient.augments.size
        val augmentNames = recipient.augments.map { it.name }.toMutableSet()
        for (gift in items) {
            when (val item = gift.blueprint) {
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

        fun removeGiftedDrone(slot: Int) {
            var remaining = slot
            for (system in donor.droneSystems) {
                if (remaining < system.drones.size) {
                    system.drones[remaining]?.removeAll()
                    system.drones[remaining] = null
                    return
                }
                remaining -= system.drones.size
            }
        }

        items.groupBy { it.saleSlot }.forEach { (saleSlot, slotItems) ->
            slotItems.sortedByDescending { it.slot }.forEach { gift ->
                when (saleSlot) {
                    StoreSaleSlot.WEAPON -> {
                        check(donor.hardpoints[gift.slot].weapon?.type == gift.blueprint)
                        donor.hardpoints[gift.slot].weapon = null
                    }
                    StoreSaleSlot.DRONE -> removeGiftedDrone(gift.slot)
                    StoreSaleSlot.CARGO -> {
                        check(donor.cargoBlueprints[gift.slot] == gift.blueprint)
                        donor.cargoBlueprints[gift.slot] = null
                    }
                    StoreSaleSlot.AUGMENT -> check(donor.augments.removeAt(gift.slot) == gift.blueprint)
                    StoreSaleSlot.OVERFLOW_ITEM -> check(donor.overflowItems.removeAt(gift.slot) == gift.blueprint)
                    StoreSaleSlot.OVERFLOW_AUGMENT -> check(donor.overflowAugments.removeAt(gift.slot) == gift.blueprint)
                }
            }
        }
        donor.cargoUpdated()
        items.forEach { gift ->
            check(recipient.addBlueprint(gift.blueprint, false))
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

    private fun droneSlotAt(ship: Ship, flatIndex: Int): Pair<Drones, Int>? {
        var remaining = flatIndex
        for (system in ship.droneSystems) {
            if (remaining in system.drones.indices)
                return system to remaining
            remaining -= system.drones.size
        }
        return null
    }

    /**
     * The weapons/drones bar swap of a [CoopMessage.RearrangeEquipment] with
     * preserveState set: valid only within the weapon or drone slots, keeping
     * the weapons' charge and both kinds' powered state, as in single-player.
     */
    private fun applyBarSwap(ship: Ship, request: CoopMessage.RearrangeEquipment): String? {
        when {
            request.srcSlot == StoreSaleSlot.WEAPON && request.dstSlot == StoreSaleSlot.WEAPON -> {
                val weaponSlots = ship.weaponSlots ?: ship.hardpoints.size
                if (request.srcIndex !in 0 until weaponSlots || request.dstIndex !in 0 until weaponSlots)
                    return "INVALID_SLOT"
                if (ship.hardpoints.getOrNull(request.srcIndex)?.weapon == null)
                    return "EMPTY_SLOT"
                return if (ship.swapWeaponsInBar(request.srcIndex, request.dstIndex)) null else "WEAPON_FIRING"
            }
            request.srcSlot == StoreSaleSlot.DRONE && request.dstSlot == StoreSaleSlot.DRONE -> {
                val (systemA, slotA) = droneSlotAt(ship, request.srcIndex) ?: return "INVALID_SLOT"
                val (systemB, slotB) = droneSlotAt(ship, request.dstIndex) ?: return "INVALID_SLOT"
                if (systemA.drones[slotA] == null)
                    return "EMPTY_SLOT"
                ship.swapDronesInBar(systemA, slotA, systemB, slotB)
                return null
            }
            else -> return "INCOMPATIBLE_SLOT"
        }
    }

    /**
     * Apply a drag-and-drop equipment rearrangement on the seat's own ship,
     * mirroring the single-player equipment panel's swap semantics (see
     * ShipEquipmentPanel): the source and destination contents are exchanged.
     * A destination index of -1 appends to the overflow list. Returns a
     * rejection reason, or null if the rearrangement was applied.
     */
    fun applyRearrangeEquipment(seatId: Int, request: CoopMessage.RearrangeEquipment): String? {
        val ship = seatShips[seatId] ?: return "INVALID_SEAT"
        if (request.srcSlot == request.dstSlot && request.srcIndex == request.dstIndex)
            return null
        if (request.preserveState)
            return applyBarSwap(ship, request)

        data class SlotAccess(
            val get: () -> Blueprint?,
            val set: (Blueprint?) -> Unit,
            val accepts: (Blueprint) -> Boolean,
        )

        fun access(slotType: StoreSaleSlot, index: Int): SlotAccess? {
            return when (slotType) {
            StoreSaleSlot.WEAPON -> {
                val weaponSlots = ship.weaponSlots ?: ship.hardpoints.size
                if (index !in 0 until weaponSlots)
                    return null
                val hardpoint = ship.hardpoints.getOrNull(index) ?: return null
                SlotAccess(
                    get = { hardpoint.weapon?.type },
                    set = { hardpoint.weapon = (it as? AbstractWeaponBlueprint)?.buildInstance(ship) },
                    accepts = { it is AbstractWeaponBlueprint },
                )
            }
            StoreSaleSlot.DRONE -> {
                val (system, slot) = droneSlotAt(ship, index) ?: return null
                SlotAccess(
                    get = { system.drones[slot]?.type },
                    set = { blueprint ->
                        system.drones[slot]?.removeAll()
                        system.drones[slot] = blueprint?.let { Drones.DroneInfo(it as DroneBlueprint, null) }
                    },
                    accepts = { it is DroneBlueprint },
                )
            }
            StoreSaleSlot.CARGO -> {
                if (index !in ship.cargoBlueprints.indices)
                    return null
                SlotAccess(
                    get = { ship.cargoBlueprints[index] },
                    set = { ship.cargoBlueprints[index] = it },
                    accepts = { it !is AugmentBlueprint },
                )
            }
            StoreSaleSlot.AUGMENT -> {
                if (index !in 0 until ship.maxAugments)
                    return null
                SlotAccess(
                    get = { ship.augments.getOrNull(index) },
                    set = {
                        when {
                            it == null -> if (index < ship.augments.size) ship.augments.removeAt(index)
                            it !is AugmentBlueprint -> Unit
                            index < ship.augments.size -> ship.augments[index] = it
                            else -> ship.augments.add(it)
                        }
                    },
                    accepts = { it is AugmentBlueprint },
                )
            }
            StoreSaleSlot.OVERFLOW_ITEM -> {
                if (index == -1) {
                    SlotAccess(
                        get = { null },
                        set = { if (it != null && it !is AugmentBlueprint) ship.overflowItems += it },
                        accepts = { it !is AugmentBlueprint },
                    )
                } else {
                    if (index !in ship.overflowItems.indices)
                        return null
                    SlotAccess(
                        get = { ship.overflowItems.getOrNull(index) },
                        set = {
                            if (it == null) ship.overflowItems.removeAt(index)
                            else if (it !is AugmentBlueprint) ship.overflowItems[index] = it
                        },
                        accepts = { it !is AugmentBlueprint },
                    )
                }
            }
            StoreSaleSlot.OVERFLOW_AUGMENT -> {
                if (index == -1) {
                    SlotAccess(
                        get = { null },
                        set = { if (it is AugmentBlueprint) ship.overflowAugments += it },
                        accepts = { it is AugmentBlueprint },
                    )
                } else {
                    if (index !in ship.overflowAugments.indices)
                        return null
                    SlotAccess(
                        get = { ship.overflowAugments.getOrNull(index) },
                        set = {
                            if (it == null) ship.overflowAugments.removeAt(index)
                            else if (it is AugmentBlueprint) ship.overflowAugments[index] = it
                        },
                        accepts = { it is AugmentBlueprint },
                    )
                }
            }
            }
        }

        val src = access(request.srcSlot, request.srcIndex) ?: return "INVALID_SLOT"
        val dst = access(request.dstSlot, request.dstIndex) ?: return "INVALID_SLOT"
        val moving = src.get() ?: return "EMPTY_SLOT"
        if (!dst.accepts(moving))
            return "INCOMPATIBLE_SLOT"
        val replacing = dst.get()
        if (replacing != null && !src.accepts(replacing))
            return "INCOMPATIBLE_SLOT"

        dst.set(moving)
        src.set(replacing)
        ship.cargoUpdated()
        return null
    }

    fun headlessEventState(): Pair<Long, HeadlessEventSnapshot>? =
        activeEventWindow?.headlessSnapshot()?.let { eventRevision to it }

    fun headlessEventState(seatId: Int): Pair<Long, HeadlessEventSnapshot>? {
        personalEventWindows[seatId]?.let { session ->
            return session.window.headlessSnapshot()?.let { session.revision to it }
        }
        return headlessEventState()
    }

    fun hasActiveHeadlessEvent(): Boolean =
        activeEventWindow != null || personalEventWindows.isNotEmpty()

    fun isPersonalHeadlessEventActive(): Boolean = personalEventWindows.isNotEmpty()

    fun currentEventRevision(): Long = eventRevision

    fun restoreEventRevision(revision: Long) {
        require(revision >= 0)
        eventRevision = revision
    }

    internal fun saveEventWindows(root: Element, refs: ObjectRefs) {
        if (!hasActiveHeadlessEvent())
            return
        val events = Element("coopEvents")
        activeEventWindow?.let { window ->
            events.addContent(Element("shared").also { window.saveToXML(it, refs) })
        }
        personalEventShipLoadGate?.save(events)
        for ((seatId, session) in personalEventWindows) {
            val element = Element("personal")
                .setAttribute("seat", seatId.toString())
                .setAttribute("revision", session.revision.toString())
            session.window.saveToXML(element, refs)
            events.addContent(element)
        }
        root.addContent(events)
    }

    internal fun restoreEventWindows(events: Element, refs: RefLoader) {
        activeEventWindow = events.getChild("shared")?.let {
            DialogueWindow.restoreHeadless(game, game.player, it, refs)
        }
        val personalEvents = events.getChildren("personal")
        if (personalEvents.isNotEmpty()) {
            val gate = HeadlessEventShipLoadGate().also { it.restore(events, game) }
            personalEventShipLoadGate = gate
            for (element in personalEvents) {
                val seatId = element.getAttributeValue("seat").toInt()
                val ship = seatShips.getValue(seatId)
                val revision = element.getAttributeValue("revision").toLong()
                val window = DialogueWindow.restoreHeadless(game, ship, element, refs, gate)
                personalEventWindows[seatId] = PersonalEventSession(window, revision)
            }
        }
        setHold(SimulationHold.EVENT, hasActiveHeadlessEvent())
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

    fun choosePersonalHeadlessEventOption(seatId: Int, choiceId: String): Boolean {
        val session = personalEventWindows[seatId] ?: return false
        if (!session.window.headlessChoose(choiceId))
            return false
        session.revision = ++eventRevision
        if (session.window.headlessSnapshot() == null) {
            personalEventWindows.remove(seatId)
            if (personalEventWindows.isEmpty()) {
                personalEventShipLoadGate = null
                setHold(SimulationHold.EVENT, false)
            }
        }
        return true
    }

    private fun openHeadlessEvent(event: Event, seed: Int) {
        if (hasActiveHeadlessEvent())
            return
        if (event.debugId in PERSONAL_EVENT_IDS) {
            openPersonalHeadlessEvent(event, seed)
            return
        }
        val window = DialogueWindow.forHeadless(game, game.player, event, seed) {}
        eventRevision++
        activeEventWindow = window.takeIf { it.headlessSnapshot() != null }
        setHold(SimulationHold.EVENT, activeEventWindow != null)
    }

    private fun openPersonalHeadlessEvent(event: Event, seed: Int) {
        val shipLoadGate = HeadlessEventShipLoadGate()
        for ((seatId, ship) in seatShips) {
            if (ship.isGone)
                continue
            val window = DialogueWindow.forHeadless(
                game,
                ship,
                event,
                seed + seatId,
                personalCoop = true,
                shipLoadGate = shipLoadGate,
            ) {}
            if (window.headlessSnapshot() != null)
                personalEventWindows[seatId] = PersonalEventSession(window, ++eventRevision)
        }
        personalEventShipLoadGate = shipLoadGate.takeIf { personalEventWindows.isNotEmpty() }
        setHold(SimulationHold.EVENT, personalEventWindows.isNotEmpty())
    }

    private fun jumpableBeacons(): List<Beacon> {
        val current = game.currentBeacon
        return current.sector.beacons
            .filter { it != current && game.canJumpTo(it) }
            .sortedWith(compareBy({ it.pos.x }, { it.pos.y }))
    }

    fun campaignChoices(): List<CampaignChoice> {
        if (!canOpenCampaignBallot())
            return emptyList()
        return navigationChoices(includeWait = true)
    }

    fun retreatChoices(): List<CampaignChoice> {
        if (!canOpenRetreatBallot())
            return emptyList()
        return navigationChoices(includeWait = false)
    }

    fun fleetOutOfFuel(): Boolean {
        return seatShips.values.filterNot { it.isGone }.any { ship ->
            ship.fuelCount < ship.fuelPerJump
        }
    }

    private fun navigationChoices(includeWait: Boolean): List<CampaignChoice> {
        val current = game.currentBeacon
        val targets = linkedMapOf<String, RouteTarget>()
        val choices = ArrayList<CampaignChoice>()
        val fleetCanJump = !fleetOutOfFuel()
        if (fleetCanJump) {
            jumpableBeacons().forEach { beacon ->
                val index = beacon.sector.beacons.indexOf(beacon)
                val info = beacon.sector.info
                val id = "beacon:${info.columnNumber}:${info.columnIndex}:$index"
                targets[id] = RouteTarget.BeaconTarget(beacon)
                choices += CampaignChoice(id, beacon.event.debugId, beacon.pos.x.toInt(), beacon.pos.y.toInt())
            }
            if (current.isExit) {
                current.sector.info.nextSectors.sortedWith(compareBy({ it.columnNumber }, { it.columnIndex }))
                    .forEach { next ->
                        val id = "sector:${next.columnNumber}:${next.columnIndex}"
                        targets[id] = RouteTarget.SectorTarget(next)
                        choices += CampaignChoice(id, next.type.name, next.columnNumber, next.columnIndex)
                    }
            }
        }
        if (includeWait) {
            targets[CAMPAIGN_WAIT_CHOICE_ID] = RouteTarget.WaitTarget
            choices += CampaignChoice(
                CAMPAIGN_WAIT_CHOICE_ID,
                CAMPAIGN_WAIT_CHOICE_ID,
                current.pos.x.toInt(),
                current.pos.y.toInt(),
            )
        }
        routeTargets = targets
        return choices
    }

    fun commitCampaignChoice(choiceId: String): Boolean = commitNavigationChoice(choiceId, retreat = false)

    fun commitRetreatChoice(choiceId: String): Boolean = commitNavigationChoice(choiceId, retreat = true)

    private fun commitNavigationChoice(choiceId: String, retreat: Boolean): Boolean {
        val target = routeTargets[choiceId] ?: return false
        if (fleetJumpAnimationActive)
            return false
        if (retreat) {
            if (activeEventWindow != null || game.isFinished || target == RouteTarget.WaitTarget)
                return false
        } else if (!canOpenCampaignBallot()) {
            return false
        }

        if (target == RouteTarget.WaitTarget) {
            commitWaitAtBeacon()
            routeTargets = emptyMap()
            return true
        }

        val current = game.currentBeacon
        when (target) {
            is RouteTarget.BeaconTarget -> if (!game.canJumpTo(target.beacon))
                return false
            is RouteTarget.SectorTarget ->
                if (!current.isExit || target.sector !in current.sector.info.nextSectors)
                    return false
            RouteTarget.WaitTarget -> error("Handled above")
        }

        val fleet = seatShips.values.filterNot { it.isGone }
        val fuelCosts = fleet.map { ship -> ship to ship.fuelPerJump }
        if (fuelCosts.any { (ship, cost) ->
                cost < 0 || ship.fuelCount < cost || !ship.isFtlReady || (retreat && !ship.canChargeFTL)
            })
            return false

        fuelCosts.forEach { (ship, cost) -> ship.fuelCount -= cost }
        fleet.forEach {
            it.jumpAnimationProgress = 0f
            it.jumpAnimationArriving = false
        }
        pendingNavigationJump = PendingNavigationJump(target, fleet)
        routeTargets = emptyMap()
        return true
    }

    private fun advancePendingNavigationJump(elapsedSeconds: Float) {
        val pending = pendingNavigationJump ?: return
        pending.elapsedSeconds += elapsedSeconds
        val progress = (pending.elapsedSeconds / Ship.JUMP_ANIMATION_DURATION).coerceAtMost(1f)
        pending.fleet.forEach { it.jumpAnimationProgress = progress }
        if (progress < 1f)
            return

        finishPendingNavigationJump()
    }

    internal fun finishPendingNavigationJump() {
        val pending = pendingNavigationJump ?: return
        pendingNavigationJump = null
        val destination = when (val target = pending.target) {
            is RouteTarget.BeaconTarget -> target.beacon
            is RouteTarget.SectorTarget -> game.gameMap.generateSector(target.sector, game).startBeacon
            RouteTarget.WaitTarget -> error("Waiting doesn't start a jump animation")
        }
        game.advanceFleet()
        game.currentBeacon = destination
        pending.fleet.forEach {
            it.jumpAnimationProgress = null
            it.jumpAnimationArriving = false
        }
        pending.fleet.filter { it !== game.player && !it.isGone }.forEach { it.resetAfterJump() }
        pending.fleet.filterNot { it.isDead }.forEach { it.startJumpArrival() }
        navigationJumpCompleted = true
    }

    private fun commitWaitAtBeacon() {
        val fleet = seatShips.values.filterNot { it.isGone }
        fleet.forEach { it.resetAfterJump() }
        game.advanceFleet()

        if (game.spawnMobileBossAtCurrentBeacon()) {
            fleet.forEach { it.ftlChargeProgress = 1f }
            return
        }

        val current = game.currentBeacon
        if (!current.isOvertaken) {
            val escape = game.escapeFromHazardEvent()
            if (escape != null) {
                game.showEventDialogue(escape, Random.nextInt())
                current.clearEnvironment()
                return
            }
        }

        val eventName = when {
            current.isOvertaken -> when (game.content.enableAdvancedEdition) {
                true -> "NO_FUEL_FLEET_DLC"
                false -> "NO_FUEL_FLEET"
            }
            game.fuelDistressOn && fleetOutOfFuel() -> "NO_FUEL_DISTRESS"
            else -> "NO_FUEL"
        }
        val event = game.eventManager[eventName].resolve()
        game.showEventDialogue(event, Random.nextInt())

        if (current.isOvertaken && event.fleetBackground != null)
            current.event = event
        current.clearEnvironment()
    }

    fun advance(elapsedSeconds: Double): Int {
        require(elapsedSeconds.isFinite() && elapsedSeconds >= 0.0)
        updateMusic(elapsedSeconds.toFloat())
        if (advanceJumpArrivals(elapsedSeconds.toFloat()))
            jumpArrivalCompleted = true
        if (holds.isNotEmpty()) {
            accumulator = 0.0
            return 0
        }

        accumulator = (accumulator + elapsedSeconds).coerceAtMost(maxCatchUpTicks * stepSeconds)
        var steps = 0
        while (accumulator >= stepSeconds && steps < maxCatchUpTicks) {
            val opponentsBefore = game.opponents.map { it.ship }
            updateFleetSensorVision()
            fireSeatWeapons()
            game.updateGameState(stepSeconds.toFloat())
            advancePendingNavigationJump(stepSeconds.toFloat())
            opponentsBefore.forEach { ship ->
                if (!ship.isGone && game.opponentFor(ship) == null)
                    jumpedShipIds += entityId(ship)
            }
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

    private fun advanceJumpArrivals(elapsedSeconds: Float): Boolean {
        var completed = false
        for (ship in seatShips.values) {
            val wasArriving = ship.jumpAnimationArriving
            ship.updateJumpArrival(elapsedSeconds)
            completed = completed || (wasArriving && !ship.jumpAnimationArriving)
        }
        return completed
    }

    private fun fireSeatWeapons() {
        for (ship in seatShips.values) {
            for (system in ship.weaponSystems) {
                system.selectedTargets.fireChargedWeapons()
            }
        }
    }

    private fun updateFleetSensorVision() {
        val targets = fleetSensorTargets()
        val powers = seatShips.toSortedMap().values.flatMap { ship ->
            if (ship.isGone) {
                emptyList()
            } else {
                ship.sensorSystems.map { sensor ->
                    if (sensor.providesPlayerVision) sensor.effectivePower else 0
                }
            }
        }.sortedDescending()
        val powerByShip = targets.mapIndexedNotNull { index, ship ->
            powers.getOrNull(index)?.let { ship to it }
        }.toMap()
        for (opponent in game.opponents) {
            if (!opponent.ally)
                opponent.ship.coopObservedBySensorPower = powerByShip[opponent.ship] ?: 0
        }
    }

    private fun fleetSensorTargets(): List<Ship> {
        val ordered = game.opponents.asReversed()
        val hostile = ordered.mapNotNull { opponent ->
            opponent.ship.takeIf { opponent.hostile && !opponent.ally && !it.isGone }
        }
        val fleet = seatShips.values
        val passive = ordered.mapNotNull { opponent ->
            val ship = opponent.ship
            val hasFleetCrew = ship.crew.any { crew ->
                crew is LivingCrew && fleet.any { it === crew.ownerShip }
            }
            ship.takeIf {
                !opponent.hostile && !opponent.ally && !ship.isGone && ship !in hostile && hasFleetCrew
            }
        }
        return hostile + passive
    }

    private fun fleetSensesLifeforms(): Boolean {
        val fleet = seatShips.values.toList()
        if (fleet.any { !it.isGone && it.hasAugment(AugmentBlueprint.LIFEFORM_SCANNER) })
            return true
        val ships = fleet + game.opponents.map { it.ship }
        return ships.any { ship ->
            ship.crew.any { crew ->
                crew is CrewSlug && crew.mindControlledBy == null &&
                        crew.currentAction != AbstractCrew.Action.DYING &&
                        fleet.any { it === crew.ownerShip }
            }
        }
    }

    /** True once after the replicated music title changes. */
    fun consumeMusicTrackChanged(): Boolean {
        val result = musicTrackChanged
        musicTrackChanged = false
        return result
    }

    private fun updateMusic(elapsedSeconds: Float) {
        val sector = game.currentBeacon?.sector ?: return
        if (musicSector !== sector) {
            musicSector = sector
            musicElapsedSeconds = 0f
            musicTracks = loadMusicTracks(sector)
        } else {
            musicElapsedSeconds += elapsedSeconds
        }

        val title = CoopMusicTimeline.trackAt(musicTracks, musicElapsedSeconds)
        if (musicTrackTitle != title) {
            musicTrackTitle = title
            musicTrackChanged = true
        }
    }

    private fun loadMusicTracks(sector: Sector): List<CoopMusicTimeline.Track> {
        val specs = musicSpecCache ?: try {
            loadMusicSpecs(game.content.datafile).also { musicSpecCache = it }
        } catch (e: Exception) {
            println("[WARN] Cannot load co-op music definitions: ${e.message}")
            musicSpecCache = emptyMap()
            emptyMap()
        }

        return sector.type.soundtracks.mapNotNull { title ->
            val spec = specs[title] ?: return@mapNotNull null
            val duration = musicDurationCache.getOrPut(spec.explore) {
                try {
                    measureMusicDurationSeconds(game.content.datafile, spec.explore)
                } catch (e: Exception) {
                    println("[WARN] Cannot measure co-op music track '$title': ${e.message}")
                    FALLBACK_MUSIC_DURATION_SECONDS
                }
            }
            CoopMusicTimeline.Track(title, duration)
        }
    }

    fun snapshot(encounterId: Long): BattleSnapshot {
        transientEntitiesThisSnapshot.clear()
        updateFleetSensorVision()
        val lifeformScanned = fleetSensesLifeforms()
        val ships = buildList {
            add(shipSnapshot(game.player, hostile = false, ally = true, ownerSeatId = seatFor(game.player), lifeformScanned))
            game.opponents.forEach { opponent ->
                add(shipSnapshot(opponent.ship, opponent.hostile, opponent.ally, seatFor(opponent.ship), lifeformScanned))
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
        updateMusic(0f)
        return BattleSnapshot(
            encounterId,
            tick,
            phase,
            ships,
            campaignMapSnapshot(),
            environmentSnapshot(),
            musicTrackTitle,
            game.isInDanger || seatShips.values.any { it.intruders.isNotEmpty() },
        )
    }

    private fun environmentSnapshot(): SnapshotEnvironment {
        val beacon = game.currentBeacon
        val environment = beacon.getEnvironment(game)
        val parts = environment.parts
        val backdrop = parts.sortedBy {
            when (it.type) {
                Beacon.EnvironmentType.ASTEROID -> 2
                Beacon.EnvironmentType.SUN, Beacon.EnvironmentType.PULSAR -> 1
                else -> 0
            }
        }.firstOrNull { !it.type.isNebula } ?: parts.first()
        val asteroid = parts.filterIsInstance<AsteroidEnvironment>().firstOrNull()
        val sun = parts.filterIsInstance<SunEnvironment>().firstOrNull()
        val pulsar = parts.filterIsInstance<PulsarEnvironment>().firstOrNull()
        val nebula = parts.filterIsInstance<NebulaEnvironment>().firstOrNull()
        val battery = game.currentAntiShipBattery

        return SnapshotEnvironment(
            parts.map { SnapshotEnvironmentType.valueOf(it.type.name) },
            backdrop.visualBackgroundPath,
            backdrop.visualPlanetPath,
            environment.columnBackdrop,
            backdrop.visualFleetShips().map {
                SnapshotEnvironmentShip(it.imagePath, it.gridX, it.gridY, it.offsetX, it.offsetY)
            },
            asteroid?.let { SnapshotAsteroidEnvironment(it.coopVisualAnimationTime) },
            sun?.let { SnapshotSunEnvironment(it.coopTime, it.coopNextFlareTime, it.coopLastFlareTime) },
            pulsar?.let { SnapshotPulsarEnvironment(it.coopAnimationTime, it.coopTimeToPulse, it.coopPulseTimer) },
            nebula?.coopCloudVisualStates().orEmpty().map {
                SnapshotEnvironmentCloud(
                    it.x,
                    it.y,
                    it.alpha,
                    it.scale,
                    it.fadingIn,
                    it.replaced,
                    it.nextLightning,
                    it.lightningTimer,
                    it.lightningRotation,
                    it.replaceThreshold,
                )
            },
            battery?.let {
                SnapshotAntiShipBattery(
                    SnapshotAntiShipBatteryTarget.valueOf(it.target.name),
                    it.coopTimeToShot,
                    it.coopNextAtPlayer,
                )
            },
        )
    }

    private fun campaignMapSnapshot(): CampaignMapSnapshot {
        val current = game.currentBeacon
        val sector = current.sector
        val currentIndex = sector.beacons.indexOf(current)
        val choicesByBeacon = jumpableBeacons().mapNotNull { beacon ->
            val index = sector.beacons.indexOf(beacon)
            if (index < 0)
                return@mapNotNull null
            val choiceId = "beacon:${sector.info.columnNumber}:${sector.info.columnIndex}:$index"
            index to choiceId
        }.toMap()
        val hasFleet = !sector.isLastStand && sector.hasFleet
        val nextAdvance = sector.getFleetAdvanceFor(current, game.player.type.shipSize)
        val currentFleetZoneX = if (hasFleet) {
            sector.dangerZoneCentre.x + Sector.DANGER_ZONE_RADIUS
        } else null
        val nextFleetZoneX = currentFleetZoneX?.plus(nextAdvance)
        val futureFleetCenters = ArrayList<Int>()
        if (hasFleet) {
            var centreX = sector.dangerZoneCentre.x + nextAdvance
            var modifier = sector.fleetAdvanceModifier
            var remaining = 59
            while (remaining-- > 0) {
                centreX += sector.getFleetAdvance(false, game.player.type.shipSize, modifier)
                modifier -= modifier.sign
                futureFleetCenters += centreX
                val centre = xyz.znix.xftl.math.Point(centreX, sector.dangerZoneCentre.y)
                if (sector.beacons.all { it.pos.distToSq(centre) < Sector.DANGER_ZONE_RADIUS_SQUARED })
                    break
            }
        }
        val sectorInfos = game.gameMap.sectors.flatten()
        val sectorIndices = sectorInfos.mapIndexed { index, info -> info to index }.toMap()
        val sectorMap = sectorInfos.map { info ->
            CampaignMapSector(
                info.columnNumber,
                info.columnIndex,
                info.type.name,
                CampaignSectorClass.valueOf(info.sectorClass.name),
                info.nextSectors.map { sectorIndices.getValue(it) },
                game.visitedSectors.contains(info),
            )
        }
        val fleetShips = seatShips.values.filterNot { it.isGone }
        val fleetHasLongRangeScanners = fleetShips.any { it.hasAugment(AugmentBlueprint.LONG_RANGE_SCANNERS) }
        val fleetSeesThroughChorus = fleetShips.any { Mirage.seesThroughChorus(it) }
        val neighbourVisSet = sector.beacons.filter { it.visited }.flatMap { it.neighbours }.toSet()
        val nextFleetPos = Point(sector.dangerZoneCentre)
        nextFleetPos.x += nextAdvance
        fun bossBeaconIndex(beacon: Beacon?): Int? =
            beacon?.let { sector.beacons.indexOf(it).takeIf { index -> index >= 0 } }
        return CampaignMapSnapshot(
            sector.sectorNumber,
            sector.type.name,
            currentIndex,
            sector.beacons.mapIndexed { index, beacon ->
                val scan = BeaconMapScanner.inspect(
                    beacon,
                    current,
                    neighbourVisSet,
                    fleetHasLongRangeScanners,
                    fleetSeesThroughChorus,
                )
                val hazardIcon = when {
                    beacon.isExtremeHazard && !scan.deceptive -> when {
                        beacon.isApocalypticHazard -> CampaignBeaconHazardIcon.APOCALYPTIC
                        beacon.isCatastrophicHazard -> CampaignBeaconHazardIcon.CATASTROPHIC
                        else -> CampaignBeaconHazardIcon.EXTREME
                    }
                    scan.hazardVisible -> CampaignBeaconHazardIcon.NORMAL
                    else -> CampaignBeaconHazardIcon.NONE
                }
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
                    beacon.hasQuest,
                    beacon.hasStore,
                    beacon.nebulaType?.let { SnapshotEnvironmentType.valueOf(it.name) },
                    basicInfoVisible = scan.basicInfoVisible,
                    advancedInfoVisible = scan.advancedInfoVisible,
                    deceptive = scan.deceptive,
                    shipVisible = scan.shipVisible,
                    hazardIcon = hazardIcon,
                    willBeOvertaken = if (sector.isLastStand) {
                        beacon.isOvertakeTargeted
                    } else {
                        beacon.pos.distToSq(nextFleetPos) < Sector.DANGER_ZONE_RADIUS_SQUARED
                    } && beacon.state != Beacon.State.OVERTAKEN,
                    distressBeacon = beacon.event.isDistressBeacon,
                    lastStandRepair = beacon.event.isLastStandRepair,
                    isBase = beacon.isBase,
                    hasAntiShipBattery = beacon.antiShipBatteryTarget != null,
                    environmentTypes = beacon.environmentTypes.map { SnapshotEnvironmentType.valueOf(it.name) },
                    chorusHeld = beacon in sector.chorusHeld,
                )
            },
            nextFleetZoneX,
            sector.dangerZoneCentre.y,
            futureFleetCenters,
            currentFleetZoneX,
            sectorMap,
            sectorIndices.getValue(sector.info),
            bosses = sector.bosses.map { boss ->
                CampaignMapBoss(
                    bossBeaconIndex(boss.beacon),
                    bossBeaconIndex(boss.nextBeacon),
                    boss.jumping,
                )
            },
            fleetOutOfFuel = fleetOutOfFuel(),
            distressBeaconOn = game.fuelDistressOn,
        )
    }

    fun handleCommand(seatId: Int, command: CoopMessage.Command): CoopMessage.CommandResult {
        if (seatId !in 1..3)
            return rejected(command, "INVALID_SEAT")
        val player = seatShips[seatId] ?: return rejected(command, "INVALID_SEAT")
        val accepted = when (command.kind) {
            CoopCommandKind.TARGET_ENEMY -> targetEnemy(player, command)
            CoopCommandKind.TARGET_BEAM -> targetBeam(player, command)
            CoopCommandKind.SET_WEAPON_AUTO_FIRE -> setAutofire(player, command)
            CoopCommandKind.MOVE_CREW -> moveCrew(player, command)
            CoopCommandKind.DISMISS_CREW -> dismissCrew(player, command)
            CoopCommandKind.SET_SYSTEM_POWER -> setSystemPower(player, command)
            CoopCommandKind.CANCEL_ORDER -> cancelOrder(player, command)
            CoopCommandKind.TELEPORT_GUEST -> teleportGuest(player, command)
            CoopCommandKind.SET_WEAPON_POWER -> setWeaponPower(player, command)
            CoopCommandKind.SET_DRONE_POWER -> setDronePower(player, command)
            CoopCommandKind.UPGRADE_SYSTEM -> upgradeSystem(player, command)
            CoopCommandKind.UPGRADE_REACTOR -> upgradeReactor(player, command)
            CoopCommandKind.UNDO_SYSTEM_UPGRADE -> undoSystemUpgrade(player, command)
            CoopCommandKind.UNDO_REACTOR_UPGRADE -> undoReactorUpgrade(player, command)
            CoopCommandKind.COMMIT_UPGRADES -> commitUpgrades(player, command)
            CoopCommandKind.RECALL_GUEST -> recallGuest(player, command)
            CoopCommandKind.SET_DOOR_OPEN -> setDoorOpen(player, command)
            CoopCommandKind.SAVE_CREW_POSITIONS -> updateCrewPositions(player, command, true)
            CoopCommandKind.RETURN_CREW_POSITIONS -> updateCrewPositions(player, command, false)
            CoopCommandKind.TELEPORT_SEND -> teleportUsingSystem(player, command, true)
            CoopCommandKind.TELEPORT_RETRIEVE -> teleportUsingSystem(player, command, false)
            CoopCommandKind.TARGET_MIND_CONTROL -> targetMindControl(player, command)
            CoopCommandKind.TARGET_HACKING -> targetHacking(player, command)
            CoopCommandKind.ACTIVATE_HACKING -> activateHacking(player, command)
            CoopCommandKind.ACTIVATE_LOCKDOWN -> activateLockdown(player, command)
            CoopCommandKind.ACTIVATE_CLOAKING -> activateCloaking(player, command)
            CoopCommandKind.ACTIVATE_BATTERY -> activateBattery(player, command)
        }
        if (!accepted)
            return rejected(command, "INVALID_OR_UNSUPPORTED_ORDER")
        return CoopMessage.CommandResult(
            command.commandId, true, tick, command.expectedRevision + 1, "ACCEPTED"
        )
    }

    private fun crewAnimationSnapshot(crew: AbstractCrew): SnapshotCrewAnimation {
        val state = crew.coopAnimationState
        return SnapshotCrewAnimation(
            SnapshotCrewAction.valueOf(state.action.name),
            state.animationId,
            state.loop,
            state.backwards,
            state.paused,
            state.speed,
            state.duration,
            state.revision,
            state.punching,
            state.sharesHostileCell,
            state.fireSlot,
            state.stunTime,
        )
    }

    private fun shipSnapshot(
        ship: Ship,
        hostile: Boolean,
        ally: Boolean,
        ownerSeatId: Int?,
        lifeformScanned: Boolean,
    ): BattleShipSnapshot =
        BattleShipSnapshot(
            entityId(ship).also { shipsById[it] = ship },
            ship.type.name,
            ship.health.toFloat(),
            ship.maxHealth.toFloat(),
            hostile,
            ally,
            ship.rooms.map { room ->
                val systemId = room.system?.let { system ->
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
                    room.system?.let { system ->
                        SnapshotSystemDamage(
                            system.energyLevels,
                            system.damagedEnergyLevels,
                            system.repairProgress,
                            system.damageProgress,
                            system.ionTimer,
                            system.ionPowerLimit,
                        )
                    },
                    visible = ally || room.playerHasVision || (ship.coopObservedBySensorPower ?: 0) >= 2,
                    lockdownTime = room.lockdownTime,
                    lockdownDuration = room.lockdownDuration,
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
                    door.coopCrewOpenDemand,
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
                    system.undamagedEnergy,
                    (system as? Shields)?.activeShields,
                    (system as? Shields)?.rechargeTimer,
                    (system as? Artillery)?.chargeProgress,
                    (system as? MindControl)?.timeRemaining,
                    (system as? MindControl)?.pendingRoom?.let(::entityId),
                    (system as? Hacking)?.droneLaunched,
                    (system as? Hacking)?.droneLanded,
                    (system as? Hacking)?.pendingRoom?.let(::entityId),
                    (system as? Hacking)?.pulseTimeRemaining,
                    system.isHackedPoweredUp,
                    system.isHackActive,
                    (system as? Cloaking)?.timeRemaining,
                    (system as? Cloaking)?.coopAnimationTimer,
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
                    crewAnimationSnapshot(crew),
                    crew.mindControlledBy?.let(::entityId),
                    (crew as? CrewCrystal)?.lockdownCooldown,
                )
            },
            ship.purchasedReactorPower,
            EnergySource.GLOBAL_TYPES.map { type ->
                SnapshotPowerSource(type.serialisationId, ship.powerAvailableTypes[type] ?: 0)
            },
            ship.blockedReactorPower,
            ship.hardpoints.mapIndexedNotNull { slot, hardpoint ->
                val weapon = hardpoint.weapon ?: return@mapIndexedNotNull null
                val target = ship.weaponsFor(weapon)?.selectedTargets?.getTarget(slot)
                val targetRoom = (target as? SelectedTarget.RoomAim)?.room
                BattleWeaponSnapshot(
                    slot,
                    weapon.type.name,
                    weapon.isPowered,
                    weapon.chargeProgress.coerceIn(0f, 1f),
                    weapon.chainCount,
                    targetRoom?.let { room ->
                        entityId(room).also { roomsById[it] = room }
                    },
                    target?.autofire == true,
                    weapon.isFiring,
                    weapon.coopFiringProgress,
                    weapon.extraCharges,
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
            dronePower = buildList {
                var droneSlot = 0
                for (system in ship.droneSystems) {
                    for (info in system.drones) {
                        add(BattleDronePowerSnapshot(droneSlot++, info?.powered == true))
                    }
                }
            },
            escapeTimer = ship.escapeTimer,
            sensorPower = ship.coopObservedBySensorPower ?: 0,
            lifeformScanned = lifeformScanned,
            systemUpgradeUndo = systemUpgradeRefunds[ship]?.mapNotNull { (system, refunds) ->
                if (system in ship.systems && refunds.isNotEmpty())
                    SnapshotUpgradeUndo(entityId(system), refunds.size)
                else null
            }.orEmpty(),
            reactorUpgradeUndo = reactorUpgradeRefunds[ship]?.size ?: 0,
            clonebayQueue = ship.clonebay?.queue?.map { crew ->
                SnapshotCloningCrew(entityId(crew), crew.info.name, crew.codename, crew.info.colour)
            }.orEmpty(),
            clonebayProgress = ship.clonebay?.cloneProgress ?: 0f,
            clonebayDyingProgress = ship.clonebay?.dyingProgress ?: 0f,
            augmentBlueprintIds = ship.augments.map { it.name },
            overflowAugmentBlueprintIds = ship.overflowAugments.map { it.name },
            cargoBlueprintIds = ship.cargoBlueprints.map { it?.name.orEmpty() },
            droneBlueprintIds = buildList {
                for (system in ship.droneSystems) {
                    for (info in system.drones) {
                        add(info?.type?.name.orEmpty())
                    }
                }
            },
            overflowItemBlueprintIds = ship.overflowItems.map { it.name },
            jumpAnimationProgress = ship.jumpAnimationProgress,
            jumpAnimationArriving = ship.jumpAnimationArriving,
            backupBatteries = ship.batterySystems.map { system ->
                val id = entityId(system)
                systemsById[id] = system
                SnapshotBackupBattery(id, system.timeRemaining)
            },
            usesBossUi = ship.isUsingBossUI,
            subsystems = ship.subSystems.map { system ->
                val id = entityId(system)
                systemsById[id] = system
                SnapshotSubSystem(
                    id,
                    system.codename,
                    system.energyLevels,
                    system.undamagedEnergy,
                    system.isHackedPoweredUp,
                    system.isHackActive,
                )
            },
        )

    private fun projectileSnapshot(projectile: xyz.znix.xftl.weapons.IProjectile): SnapshotProjectile? {
        val visual = projectile.coopVisual ?: return null
        val abstract = projectile as? AbstractProjectile
        val firedBomb = projectile as? BombBlueprint.FiredBomb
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
            (projectile as? xyz.znix.xftl.weapons.AbstractWeaponProjectile)?.type?.name
                ?: firedBomb?.type?.name
                ?: projectile.antiDroneBP?.name,
            (abstract?.sourceShip ?: abstract?.coopSourceShip)?.let(::entityId) ?: firedBomb?.firedFrom?.let(::entityId),
            abstract?.targetShip?.let(::entityId) ?: firedBomb?.target?.ship?.let(::entityId),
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
                pawn.movementSpeed,
                crewAnimationSnapshot(pawn),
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
            entityId(beam.ship),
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

    private fun targetBeam(ship: Ship, command: CoopMessage.Command): Boolean {
        val weaponIndex = command.entityId.toIntOrNull() ?: return false
        val weapon = ship.hardpoints.getOrNull(weaponIndex)?.weapon as? BeamBlueprint.BeamInstance ?: return false
        val beamTarget = command.beamTarget ?: return false
        if (!beamTarget.angle.isFinite())
            return false
        val type = weapon.type as BeamBlueprint
        val maxLength = type.length
        if (beamTarget.length !in 1..maxLength)
            return false
        val autofire = (command.value and COOP_TARGET_AUTOFIRE_FLAG) != 0L
        val targetShipId = command.value and COOP_TARGET_AUTOFIRE_FLAG.inv()
        val targetShip = shipsById[targetShipId] ?: return false
        if (!game.isEnemyOf(ship, targetShip))
            return false
        val system = ship.weaponsFor(weapon) ?: return false
        val aim = SelectedTarget.BeamAim(
            weapon,
            weaponIndex,
            targetShip,
            ConstPoint(beamTarget.startX, beamTarget.startY),
        )
        aim.angle = beamTarget.angle
        aim.length = beamTarget.length
        aim.autofire = autofire
        aim.updateHitRooms()
        system.selectedTargets.targetBeam(weaponIndex, aim)
        return true
    }

    private fun upgradeSystem(ship: Ship, command: CoopMessage.Command): Boolean {
        val system = systemsById[command.entityId] ?: return false
        if (system !in ship.systems || system.energyLevels >= system.blueprint.maxPower || command.value != 1L)
            return false
        val cost = system.blueprint.upgradeCost.getOrNull(system.energyLevels - 1) ?: return false
        if (ship.scrap < cost)
            return false
        ship.scrap -= cost
        system.energyLevels++
        systemUpgradeRefunds.getOrPut(ship) { IdentityHashMap() }
            .getOrPut(system) { ArrayList() }
            .add(cost)
        return true
    }

    private fun upgradeReactor(ship: Ship, command: CoopMessage.Command): Boolean {
        if (command.entityId != 0L || command.value != 1L || ship.purchasedReactorPower >= ship.maxReactorPower)
            return false
        val cost = if (ship.purchasedReactorPower < 5) 30 else (ship.purchasedReactorPower / 5) * 5 + 15
        if (ship.scrap < cost)
            return false
        ship.scrap -= cost
        ship.purchasedReactorPower++
        reactorUpgradeRefunds.getOrPut(ship) { ArrayList() }.add(cost)
        return true
    }

    private fun undoSystemUpgrade(ship: Ship, command: CoopMessage.Command): Boolean {
        val system = systemsById[command.entityId] ?: return false
        if (system !in ship.systems || command.value != 1L || system.energyLevels <= 0)
            return false
        val refundsForShip = systemUpgradeRefunds[ship] ?: return false
        val refunds = refundsForShip[system] ?: return false
        val cost = refunds.lastOrNull() ?: return false
        if (ship.scrap > Int.MAX_VALUE - cost)
            return false
        refunds.removeAt(refunds.lastIndex)
        if (refunds.isEmpty())
            refundsForShip.remove(system)
        if (refundsForShip.isEmpty())
            systemUpgradeRefunds.remove(ship)
        ship.scrap += cost
        system.energyLevels--
        return true
    }

    private fun undoReactorUpgrade(ship: Ship, command: CoopMessage.Command): Boolean {
        if (command.entityId != 0L || command.value != 1L || ship.purchasedReactorPower <= 0)
            return false
        val refunds = reactorUpgradeRefunds[ship] ?: return false
        val cost = refunds.lastOrNull() ?: return false
        if (ship.scrap > Int.MAX_VALUE - cost)
            return false
        refunds.removeAt(refunds.lastIndex)
        if (refunds.isEmpty())
            reactorUpgradeRefunds.remove(ship)
        ship.scrap += cost
        ship.purchasedReactorPower--
        return true
    }

    private fun commitUpgrades(ship: Ship, command: CoopMessage.Command): Boolean {
        if (command.entityId != 0L || command.value != 0L)
            return false
        systemUpgradeRefunds.remove(ship)
        reactorUpgradeRefunds.remove(ship)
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

    private fun setDronePower(ship: Ship, command: CoopMessage.Command): Boolean {
        var slot = command.entityId.toIntOrNull() ?: return false
        if (slot < 0 || command.value !in 0L..1L)
            return false
        val hullRepairTarget = command.droneTargetShipId?.let { targetId ->
            val target = shipsById[targetId] ?: return false
            val playerSide = target === game.player || game.isAlly(target)
            if (!game.isShipPresent(target) || target.isDead || !playerSide)
                return false
            target
        }
        for (system in ship.droneSystems) {
            if (slot < system.drones.size) {
                val info = system.drones[slot] ?: return false
                if (hullRepairTarget != null &&
                    (command.value != 1L || info.type.type != DroneBlueprint.DroneType.SHIP_REPAIR)
                )
                    return false
                return system.setDronePower(
                    slot,
                    command.value == 1L,
                    deferDeployment = holds.isNotEmpty(),
                    hullRepairTarget = hullRepairTarget,
                )
            }
            slot -= system.drones.size
        }
        return false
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
        if (crew.mindControlledBy != null || destination.ship !== crew.room.ship || !game.isShipPresent(crew.room.ship))
            return false
        val ownerControls = crew.ownerShip === ship
        val hostControls = crew.room.ship === ship && crew.ownerShip?.coopFleetMember == true
        if (!ownerControls && !hostControls)
            return false
        return crew.setTargetRoom(destination)
    }

    private fun dismissCrew(ship: Ship, command: CoopMessage.Command): Boolean {
        if (command.value != 0L)
            return false
        val cloneQueue = ship.clonebay?.queue
        // A crew member loaded directly into the clone queue may not be in crewsById yet.
        val crew = crewsById[command.entityId]
            ?: cloneQueue?.firstOrNull { entityIds[it] == command.entityId }
            ?: return false
        if (crew.ownerShip !== ship)
            return false
        val location = crew.room.ship
        if (cloneQueue?.remove(crew) != true && (!game.isShipPresent(location) || crew !in location.crew))
            return false
        crew.removeFromShip()
        crewsById.remove(command.entityId)
        entityIds.remove(crew)
        return true
    }

    private fun activateLockdown(ship: Ship, command: CoopMessage.Command): Boolean {
        if (command.value != 0L)
            return false
        val crew = crewsById[command.entityId] as? CrewCrystal ?: return false
        if (crew.mindControlledBy != null || !game.isShipPresent(crew.room.ship))
            return false
        val ownerControls = crew.ownerShip === ship
        val hostControls = crew.room.ship === ship && crew.ownerShip?.coopFleetMember == true
        if (!ownerControls && !hostControls)
            return false
        return crew.lockDown()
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

    private fun targetMindControl(ship: Ship, command: CoopMessage.Command): Boolean {
        val system = systemsById[command.entityId] as? MindControl ?: return false
        if (system !in ship.mindControlSystems || !system.ready)
            return false
        val room = roomsById[command.value] ?: return false
        val fleetTarget = ship.coopFleetMember && room.ship.coopFleetMember
        if (!game.isShipPresent(room.ship) ||
            (room.ship !== ship && !game.isEnemyOf(ship, room.ship) && !fleetTarget)
        )
            return false
        system.pendingRoom = room
        return true
    }

    private fun targetHacking(ship: Ship, command: CoopMessage.Command): Boolean {
        val system = systemsById[command.entityId] as? Hacking ?: return false
        if (system !in ship.hackingSystems || system.droneLaunched || system.powerSelected == 0 || system.isPowerLocked)
            return false
        val room = roomsById[command.value] ?: return false
        if (!game.isShipPresent(room.ship) || room.ship === ship || !game.isEnemyOf(ship, room.ship))
            return false
        system.selectTarget(room)
        return true
    }

    private fun activateHacking(ship: Ship, command: CoopMessage.Command): Boolean {
        if (command.value != 0L)
            return false
        val system = systemsById[command.entityId] as? Hacking ?: return false
        if (system !in ship.hackingSystems || !system.droneLanded)
            return false
        system.startHackingPulse()
        return system.active
    }

    private fun activateCloaking(ship: Ship, command: CoopMessage.Command): Boolean {
        if (command.value != 0L)
            return false
        val system = systemsById[command.entityId] as? Cloaking ?: return false
        if (system !in ship.cloakingSystems)
            return false
        system.activateCloak()
        return system.active
    }

    private fun activateBattery(ship: Ship, command: CoopMessage.Command): Boolean {
        if (command.value != 0L)
            return false
        val system = systemsById[command.entityId] as? BackupBattery ?: return false
        if (system !in ship.batterySystems)
            return false
        system.startBattery()
        return system.timeRemaining != null
    }

    private fun teleportUsingSystem(ship: Ship, command: CoopMessage.Command, send: Boolean): Boolean {
        if (command.value != 0L)
            return false
        val targetRoom = roomsById[command.entityId] ?: return false
        val targetShip = targetRoom.ship
        if (targetShip === ship || !game.isShipPresent(targetShip))
            return false
        val fleetTarget = seatShips.values.any { it === targetShip }
        if (send && !game.isEnemyOf(ship, targetShip) && !fleetTarget)
            return false
        val teleporter = ship.teleporterSystems.firstOrNull() ?: return false
        teleporter.allowCoopFriendlyTargets = true
        if (if (send) !teleporter.isSendAvailable else !teleporter.isReceiveAvailable)
            return false
        teleporter.selectTeleportAction(send, targetRoom)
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
        val anchor = systemsById[command.entityId] as? MainSystem ?: return false
        val shipSystems = ship.systems.filterIsInstance<MainSystem>()
        if (anchor !in shipSystems || command.powerLevels.size != shipSystems.size)
            return false

        val planned = LinkedHashMap<MainSystem, Int>()
        for (entry in command.powerLevels) {
            val system = systemsById[entry.systemId] as? MainSystem ?: return false
            if (system !in shipSystems || planned.put(system, entry.level) != null)
                return false
            if (entry.level !in 0..system.undamagedEnergy || entry.level < system.forcedPower)
                return false
            if (entry.level != system.powerSelected && system.isPowerLocked)
                return false
        }
        if (planned.size != shipSystems.size)
            return false

        val availableGlobalPower = ship.powerAvailable + shipSystems.sumOf { it.powerSelected - it.forcedPower }
        val requestedGlobalPower = planned.entries.sumOf { (system, level) -> level - system.forcedPower }
        if (requestedGlobalPower > availableGlobalPower)
            return false

        val original = shipSystems.associateWith { it.powerSelected to it.targetPower }
        for ((system, level) in planned) {
            if (system.powerSelected != level)
                system.setPowerDemandForCommand(level)
        }
        ship.updateAvailablePower()
        if (planned.all { (system, level) -> system.powerSelected == level })
            return true

        for ((system, power) in original) {
            if (system.powerSelected != power.first)
                system.setPowerDemandForCommand(power.first)
        }
        ship.updateAvailablePower()
        for ((system, power) in original)
            system.targetPower = power.second
        return false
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

    internal fun entityId(entity: Any): Long =
        entityIds[entity] ?: nextEntityId++.also { entityIds[entity] = it }

    private fun transientEntityId(entity: Any): Long {
        transientEntitiesThisSnapshot += entity
        return transientEntityIds[entity] ?: nextEntityId++.also { transientEntityIds[entity] = it }
    }

    private fun seatFor(ship: Ship): Int? = seatShips.entries.firstOrNull { it.value === ship }?.key

    private data class PersonalEventSession(
        val window: DialogueWindow,
        var revision: Long,
    )

    private data class PendingNavigationJump(
        val target: RouteTarget,
        val fleet: List<Ship>,
        var elapsedSeconds: Float = 0f,
    )

    private sealed interface RouteTarget {
        data class BeaconTarget(val beacon: Beacon) : RouteTarget
        data class SectorTarget(val sector: GameMap.SectorInfo) : RouteTarget
        data object WaitTarget : RouteTarget
    }

    private fun Long.toIntOrNull(): Int? =
        takeIf { it in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong() }?.toInt()

    companion object {
        const val TICKS_PER_SECOND = 60
        private const val FALLBACK_MUSIC_DURATION_SECONDS = 180f

        internal val PERSONAL_EVENT_IDS = setOf(
            "REFUEL_STATION",
            "REPAIR_STATION",
            "SELL_MISSILES_STATION",
            "SELL_DRONES_STATION",
            "FUEL_FOR_DRONE",
            "TRADER_CIV",
            "NEBULA_TRADER",
            "TAVERN_HIRE",
            "TRADER_UPGRADES",
            "TRADER_UPGRADES_EXCHANGE",
            "LANIUS_TRADER",
            "LANIUS_TRADER_TRANSLATOR",
            "LANIUS_RESEARCHER_CRAFT",
            "HELP_MINERS",
            "CRYSTAL_SCRAP_EXCITED",
            "SLUG_DISTRESS_RESCUE",
            "FUEL_TRADER",
            "FUEL_TRADER_DISTRESS",
            "FUEL_ON_SLUG_CHUCKLE",
            "NO_FUEL_REFUGEE_DAMAGED",
        )
    }
}
