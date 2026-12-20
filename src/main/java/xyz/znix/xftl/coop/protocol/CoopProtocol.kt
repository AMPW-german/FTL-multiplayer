package xyz.znix.xftl.coop.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import xyz.znix.xftl.crew.Skill

const val COOP_PROTOCOL_VERSION = 66
const val DEFAULT_COOP_PING_RGB = 0xFF59BF
const val COOP_TARGET_AUTOFIRE_FLAG = 1L shl 62
const val CAMPAIGN_WAIT_CHOICE_ID = "wait"
const val MAX_FRAME_BYTES = 256 * 1024
private const val MAX_STRING_BYTES = 4096
private const val MAX_SEATS = 3
private const val MAX_SNAPSHOT_SHIPS = 6
private const val MAX_SNAPSHOT_ROOMS = 64
private const val MAX_SNAPSHOT_DOORS = 128
private const val MAX_SNAPSHOT_SYSTEMS = 64
private const val MAX_SNAPSHOT_POWER_SOURCES = 8
private const val MAX_SNAPSHOT_CREW = 128
private const val MAX_SNAPSHOT_WEAPONS = 16
private const val MAX_SNAPSHOT_AUGMENTS = 16
private const val MAX_SNAPSHOT_CARGO = 32
private const val MAX_SNAPSHOT_PROJECTILES = 192
private const val MAX_SNAPSHOT_DRONES = 96
private const val MAX_SNAPSHOT_ANIMATIONS = 96
private const val MAX_SNAPSHOT_DAMAGE_TEXTS = 96
private const val MAX_SNAPSHOT_BEAMS = 32
private const val MAX_SNAPSHOT_CELL_EFFECTS = 64
private const val MAX_CAMPAIGN_CHOICES = 64
private const val MAX_CAMPAIGN_MAP_BEACONS = 64
private const val MAX_CAMPAIGN_MAP_SECTORS = 255
private const val MAX_CAMPAIGN_SECTOR_LINKS = 8
private const val MAX_CAMPAIGN_MAP_BOSSES = 4
private const val MAX_EVENT_CHOICES = 32
private const val MAX_EVENT_REWARDS = 128
private const val MAX_STORE_SLOTS = 24
private const val MAX_STORE_SECTIONS = MAX_SEATS * 4
private const val MAX_GIFT_ITEMS = 24
private const val MAX_ENVIRONMENT_TYPES = 4
private const val MAX_ENVIRONMENT_SHIPS = 9
private const val MAX_ENVIRONMENT_CLOUDS = 64

enum class CampaignBallotKind {
    NAVIGATION,
    EVENT,
}

enum class StoreOfferKind {
    RESOURCE,
    WEAPON,
    DRONE,
    AUGMENT,
    SYSTEM,
    CREW,
}

data class StoreCrewOffer(
    val raceBlueprintId: String,
    val name: String,
    val colour: Int,
    val skillProgress: List<Float>,
)

enum class StoreSaleSlot {
    WEAPON,
    DRONE,
    CARGO,
    AUGMENT,
    OVERFLOW_ITEM,
    OVERFLOW_AUGMENT,
}

enum class CoopCommandKind {
    TARGET_ENEMY,
    SET_WEAPON_AUTO_FIRE,
    MOVE_CREW,
    TELEPORT_GUEST,
    RECALL_GUEST,
    SET_SYSTEM_POWER,
    CANCEL_ORDER,
    SET_WEAPON_POWER,
    UPGRADE_SYSTEM,
    UPGRADE_REACTOR,
    UNDO_SYSTEM_UPGRADE,
    UNDO_REACTOR_UPGRADE,
    COMMIT_UPGRADES,
    SET_DOOR_OPEN,
    SAVE_CREW_POSITIONS,
    RETURN_CREW_POSITIONS,
    SET_DRONE_POWER,
    TELEPORT_SEND,
    TELEPORT_RETRIEVE,
    TARGET_BEAM,
    TARGET_MIND_CONTROL,
    TARGET_HACKING,
    ACTIVATE_HACKING,
    ACTIVATE_LOCKDOWN,
    ACTIVATE_CLOAKING,
    ACTIVATE_BATTERY,
    DISMISS_CREW,
}

enum class CoopDifficulty {
    EASY,
    NORMAL,
    HARD,
}

enum class CoopPingSurface {
    SHIP,
    NAVIGATION_MAP,
    SECTOR_MAP,
}

enum class CoopGameOutcome {
    VICTORY,
    HULL_DESTROYED,
    CREW_LOST,
    BASE_DESTROYED,
}

data class CoopPlayerScore(
    val seatId: Int,
    val playerName: String,
    val score: Int,
    val scrapCollected: Int,
    val crewLost: Int,
)

data class LobbySeat(
    val seatId: Int,
    val playerName: String,
    val connected: Boolean,
    val shipBlueprintId: String = "PLAYER_SHIP_HARD",
    val ready: Boolean = false,
    val colourRgb: Int = DEFAULT_COOP_PING_RGB,
)
data class SnapshotCellEffect(val slot: Int, val health: Float)
data class SnapshotSystemDamage(
    val energyLevels: Int,
    val damagedEnergyLevels: Int,
    val repairProgress: Float,
    val damageProgress: Float,
    val ionTimer: Float,
    val ionPowerLimit: Int?,
)
data class SnapshotRoom(
    val id: Long,
    val localRoomId: Int,
    val systemId: Long?,
    val oxygen: Float = 1f,
    val fires: List<SnapshotCellEffect> = emptyList(),
    val breaches: List<SnapshotCellEffect> = emptyList(),
    val systemDamage: SnapshotSystemDamage? = null,
    val visible: Boolean = false,
    val lockdownTime: Float = 0f,
    val lockdownDuration: Float = 0f,
)
data class SnapshotDoor(
    val id: Long,
    val x: Int,
    val y: Int,
    val vertical: Boolean,
    val leftLocalRoomId: Int?,
    val rightLocalRoomId: Int?,
    val open: Boolean,
    val crewOpenDemand: Boolean = false,
)
data class SnapshotPowerSource(val type: String, val amount: Int)
data class SnapshotPowerLevel(val systemId: Long, val level: Int)
data class SnapshotBackupBattery(val systemId: Long, val timeRemaining: Float?)
data class SnapshotUpgradeUndo(val systemId: Long, val count: Int)

data class BeamTarget(
    val startX: Int,
    val startY: Int,
    val angle: Float,
    val length: Int,
)
data class SnapshotSystem(
    val id: Long,
    val name: String,
    val selectedPower: Int,
    val maximumPower: Int,
    val usablePower: Int,
    val activeShieldLayers: Int? = null,
    val shieldRechargeTimer: Float? = null,
    val artilleryChargeProgress: Float? = null,
    val mindControlTimeRemaining: Float? = null,
    val mindControlPendingRoomId: Long? = null,
    val hackingProbeLaunched: Boolean? = null,
    val hackingProbeLanded: Boolean? = null,
    val hackingPendingRoomId: Long? = null,
    val hackingPulseTimeRemaining: Float? = null,
    val hackedPoweredUp: Boolean = false,
    val hackedActive: Boolean = false,
    val cloakTimeRemaining: Float? = null,
    val cloakAnimationTimer: Float? = null,
)
data class SnapshotSubSystem(
    val id: Long,
    val name: String,
    val maximumPower: Int,
    val usablePower: Int,
    val hackedPoweredUp: Boolean = false,
    val hackedActive: Boolean = false,
)
enum class SnapshotCrewAction {
    IDLE,
    MOVING,
    ATTACKING_DOOR,
    MANNING,
    REPAIRING,
    REPAIRING_BREACH,
    FIRE_FIGHTING,
    FIGHTING,
    SABOTAGE,
    TELEPORTING,
    DYING,
    CLONING,
}

data class SnapshotCrewAnimation(
    val action: SnapshotCrewAction,
    val animationId: String,
    val loop: Boolean,
    val backwards: Boolean,
    val paused: Boolean,
    val speed: Float,
    val duration: Float,
    val revision: Int,
    val punching: Boolean,
    val sharesHostileCell: Boolean,
    val fireSlot: Int,
    val stunTime: Float,
)

data class SnapshotCrew(
    val id: Long,
    val ownerShipId: Long?,
    val roomId: Int,
    val name: String,
    val race: String,
    val health: Float,
    val dead: Boolean,
    val pixelX: Float = 0f,
    val pixelY: Float = 0f,
    val targetRoomId: Int? = null,
    val targetX: Int = 0,
    val targetY: Int = 0,
    val skillProgress: List<Float> = List(Skill.entries.size) { 0f },
    val animation: SnapshotCrewAnimation,
    val mindControlledBySystemId: Long? = null,
    val lockdownCooldown: Float? = null,
)

data class SnapshotCloningCrew(
    val id: Long,
    val name: String,
    val race: String,
    val colour: Int,
)

data class SnapshotWeapon(
    val slot: Int,
    val blueprintId: String,
    val powered: Boolean,
    val chargeProgress: Float,
    val chainCount: Int = 0,
    val targetRoomId: Long?,
    val autofire: Boolean,
    val firing: Boolean = false,
    val firingProgress: Float = 0f,
    val extraCharges: Int = 0,
)

data class SnapshotDronePower(val slot: Int, val powered: Boolean)


data class SnapshotInteriorDrone(
    val id: Long,
    val ownerShipId: Long?,
    val blueprintId: String,
    val lookId: String,
    val roomId: Int,
    val health: Float,
    val dead: Boolean,
    val pixelX: Float,
    val pixelY: Float,
    val targetRoomId: Int?,
    val targetX: Int,
    val targetY: Int,
    val running: Boolean,
    val intruder: Boolean,
    val movementSpeed: Float = 80f,
    val animation: SnapshotCrewAnimation,
)

enum class SnapshotProjectileVisual {
    LASER,
    MISSILE,
    FLAK,
    BOMB,
    ASTEROID,
    ASB,
    BOARDING_DRONE,
    HACKING_DRONE,
}

data class SnapshotProjectile(
    val id: Long,
    val visual: SnapshotProjectileVisual,
    val animationId: String,
    val imagePath: String,
    val x: Float,
    val y: Float,
    val velocityX: Float,
    val velocityY: Float,
    val targetX: Float,
    val targetY: Float,
    val rotation: Float,
    val drawScale: Float,
    val drawUnderShip: Boolean,
    val animationTime: Float,
    val state: Int,
    val weaponBlueprintId: String? = null,
    val sourceShipId: Long? = null,
    val targetShipId: Long? = null,
)

enum class SnapshotDronePathKind {
    NONE,
    ORBIT,
    COMBAT,
}

data class SnapshotDrone(
    val id: Long,
    val ownerShipId: Long,
    val blueprintId: String,
    val x: Float,
    val y: Float,
    val velocityX: Float,
    val velocityY: Float,
    val rotation: Float,
    val powered: Boolean,
    val running: Boolean,
    val stunned: Boolean,
    val paused: Boolean,
    val chargeProgress: Float,
    val animationProgress: Float,
    val aimAngle: Float,
    val pathKind: SnapshotDronePathKind = SnapshotDronePathKind.NONE,
    val pathX: Float = 0f,
    val pathY: Float = 0f,
    val pathSpeed: Float = 0f,
    val pathState: Float = 0f,
    val pathStopX: Float = 0f,
    val pathStopY: Float = 0f,
    val pathPauseTime: Float = 0f,
)

data class SnapshotFloatingAnimation(
    val id: Long,
    val animationId: String,
    val x: Int,
    val y: Int,
    val timer: Float,
    val scaling: Float,
)

data class SnapshotDamageText(
    val id: Long,
    val imageName: String,
    val x: Float,
    val y: Float,
    val timer: Float,
    val colourR: Int,
    val colourG: Int,
    val colourB: Int,
)

enum class SnapshotEnvironmentType {
    NORMAL,
    ASTEROID,
    SUN,
    PULSAR,
    NEBULA,
    ION_STORM,
    RADIATION,
    MIRAGE,
    DARK;

    val isNebula: Boolean get() = this == NEBULA || this == ION_STORM || this == RADIATION || this == MIRAGE || this == DARK
}

data class SnapshotEnvironmentShip(
    val imagePath: String,
    val gridX: Int,
    val gridY: Int,
    val offsetX: Float,
    val offsetY: Float,
)

data class SnapshotEnvironmentCloud(
    val x: Int,
    val y: Int,
    val alpha: Float,
    val scale: Float,
    val fadingIn: Boolean,
    val replaced: Boolean,
    val nextLightning: Float,
    val lightningTimer: Float,
    val lightningRotation: Float,
    val replaceThreshold: Float,
)

data class SnapshotAsteroidEnvironment(val animationTime: Float)
data class SnapshotSunEnvironment(val time: Float, val nextFlareTime: Float, val lastFlareTime: Float)
data class SnapshotPulsarEnvironment(val animationTime: Float, val timeToPulse: Float, val pulseTimer: Float?)

enum class SnapshotAntiShipBatteryTarget {
    PLAYER,
    ENEMY,
    ALL,
}

data class SnapshotAntiShipBattery(
    val target: SnapshotAntiShipBatteryTarget,
    val timeToShot: Float,
    val nextAtPlayer: Boolean,
)

data class SnapshotEnvironment(
    val types: List<SnapshotEnvironmentType>,
    val backgroundPath: String?,
    val planetPath: String?,
    val columnBackdropPath: String?,
    val fleetShips: List<SnapshotEnvironmentShip>,
    val asteroid: SnapshotAsteroidEnvironment?,
    val sun: SnapshotSunEnvironment?,
    val pulsar: SnapshotPulsarEnvironment?,
    val nebulaClouds: List<SnapshotEnvironmentCloud>,
    val antiShipBattery: SnapshotAntiShipBattery?,
)

data class SnapshotBeam(
    val id: Long,
    val blueprintId: String,
    val ownerWeaponSlot: Int,
    val droneId: Long,
    val startX: Int,
    val startY: Int,
    val originX: Int,
    val originY: Int,
    val angle: Float,
    val length: Int,
    val attackTimer: Float,
    val preFireDuration: Float,
    val fireDuration: Float,
    val contactTimer: Float,
    val beamOn: Boolean,
    val sourceShipId: Long? = null,
)

data class SnapshotShip(
    val id: Long,
    val blueprintId: String,
    val hull: Float,
    val maxHull: Float,
    val hostile: Boolean,
    val ally: Boolean,
    val rooms: List<SnapshotRoom>,
    val doors: List<SnapshotDoor>,
    val systems: List<SnapshotSystem>,
    val crew: List<SnapshotCrew>,
    val reactorPower: Int,
    val powerReserve: List<SnapshotPowerSource>,
    val blockedReactorPower: Int,
    val weapons: List<SnapshotWeapon>,
    val ownerSeatId: Int? = null,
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
    val dronePower: List<SnapshotDronePower> = emptyList(),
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
data class SeatResources(
    val seatId: Int,
    val fuel: Int,
    val missiles: Int,
    val droneParts: Int,
    val scrap: Int,
)
data class GiftedBlueprint(val saleSlot: StoreSaleSlot, val slot: Int, val blueprintId: String)

data class CampaignChoice(
    val choiceId: String,
    val contentId: String,
    val x: Int,
    val y: Int,
)

enum class CampaignBeaconState {
    UNVISITED,
    VISITED_CLEAR,
    VISITED_DANGER,
    OVERTAKEN,
}

enum class CampaignBeaconHazardIcon {
    NONE,
    NORMAL,
    EXTREME,
    CATASTROPHIC,
    APOCALYPTIC,
}

data class CampaignMapBeacon(
    val index: Int,
    val x: Int,
    val y: Int,
    val state: CampaignBeaconState,
    val isExit: Boolean,
    val neighbours: List<Int>,
    val choiceId: String?,
    val hasQuest: Boolean = false,
    val hasStore: Boolean = false,
    val nebulaType: SnapshotEnvironmentType? = null,
    val basicInfoVisible: Boolean = false,
    val advancedInfoVisible: Boolean = false,
    val deceptive: Boolean = false,
    val shipVisible: Boolean = false,
    val hazardIcon: CampaignBeaconHazardIcon = CampaignBeaconHazardIcon.NONE,
    val willBeOvertaken: Boolean = false,
    val distressBeacon: Boolean = false,
    val lastStandRepair: Boolean = false,
    val isBase: Boolean = false,
    val hasAntiShipBattery: Boolean = false,
    val environmentTypes: List<SnapshotEnvironmentType> = emptyList(),
    val chorusHeld: Boolean = false,
)

enum class CampaignSectorClass {
    CIVILIAN,
    HOSTILE,
    NEBULA,
}

data class CampaignMapSector(
    val columnNumber: Int,
    val columnIndex: Int,
    val typeName: String,
    val sectorClass: CampaignSectorClass,
    val nextSectors: List<Int>,
    val visited: Boolean,
)

data class CampaignMapBoss(
    val beaconIndex: Int?,
    val nextBeaconIndex: Int?,
    val jumping: Boolean,
)

data class CampaignMapSnapshot(
    val sectorNumber: Int,
    val sectorType: String,
    val currentBeaconIndex: Int,
    val beacons: List<CampaignMapBeacon>,
    val nextFleetZoneX: Int? = null,
    val fleetCenterY: Int = 0,
    val futureFleetCentersX: List<Int> = emptyList(),
    val currentFleetZoneX: Int? = null,
    val sectorMap: List<CampaignMapSector> = emptyList(),
    val currentSectorIndex: Int = -1,
    val bosses: List<CampaignMapBoss> = emptyList(),
    val fleetOutOfFuel: Boolean = false,
    val distressBeaconOn: Boolean = false,
)

data class EventCrewReward(val raceBlueprintId: String, val name: String)
data class EventDamageReward(val amount: Int, val system: String?, val fire: Boolean, val breach: Boolean)
data class EventSystemUpgradeReward(val system: String, val amount: Int)

data class EventRewardSummary(
    val fuel: Int,
    val missiles: Int,
    val droneParts: Int,
    val scrap: Int,
    val itemBlueprintIds: List<String>,
    val crew: List<EventCrewReward>,
    val lostCrewNames: List<String>,
    val intruders: List<EventCrewReward>,
    val damage: List<EventDamageReward>,
    val upgrades: List<EventSystemUpgradeReward>,
    val pursuitChange: Int,
)

data class EventChoicePresentation(
    val choiceId: String,
    val text: String,
    val blue: Boolean,
    val enabled: Boolean,
    val rewards: EventRewardSummary,
)

data class CampaignEventPresentation(
    val open: Boolean,
    val revision: Long,
    val eventId: String,
    val text: String,
    val extraText: String,
    val rewards: EventRewardSummary?,
    val choices: List<EventChoicePresentation>,
    val perPlayer: Boolean = false,
)

sealed interface CoopMessage {
    data class Hello(val protocolVersion: Int, val buildVersion: String, val gameplayFingerprint: String) : CoopMessage
    data class CreateLobby(val playerName: String, val colourRgb: Int = DEFAULT_COOP_PING_RGB) : CoopMessage
    data class JoinLobby(val inviteCode: String, val playerName: String, val colourRgb: Int = DEFAULT_COOP_PING_RGB) : CoopMessage
    data class SelectHull(val shipBlueprintId: String) : CoopMessage
    data class SetReady(val ready: Boolean) : CoopMessage
    data class SetDifficulty(val difficulty: CoopDifficulty) : CoopMessage
    data class CampaignVote(val ballotId: Long, val expectedRevision: Long, val choiceId: String) : CoopMessage
    data class PersonalEventChoice(val expectedRevision: Long, val choiceId: String) : CoopMessage
    data object RequestStoreInventory : CoopMessage
    data class StorePurchase(
        val actionId: Long,
        val expectedRevision: Long,
        val kind: StoreOfferKind,
        val slot: Int,
        val itemId: String,
        val units: Int = 1,
    ) : CoopMessage
    data class StoreSell(
        val actionId: Long,
        val expectedRevision: Long,
        val saleSlot: StoreSaleSlot,
        val slot: Int,
        val itemId: String,
    ) : CoopMessage
    data class StoreRepair(
        val actionId: Long,
        val expectedRevision: Long,
        val repairAll: Boolean,
    ) : CoopMessage
    data class FleetGift(
        val actionId: Long,
        val expectedRevision: Long,
        val recipientSeatId: Int,
        val fuel: Int,
        val missiles: Int,
        val droneParts: Int,
        val scrap: Int,
        val blueprints: List<GiftedBlueprint>,
        val crewEntityIds: List<Long>,
    ) : CoopMessage

    /**
     * A drag-and-drop rearrangement of the seat's own ship equipment:
     * the blueprint in [srcSlot]/[srcIndex] is swapped with whatever is in
     * [dstSlot]/[dstIndex]. A [dstIndex] of -1 appends to the overflow list,
     * for the overflow box drop targets.
     */
    data class RearrangeEquipment(
        val srcSlot: StoreSaleSlot,
        val srcIndex: Int,
        val dstSlot: StoreSaleSlot,
        val dstIndex: Int,
        /**
         * Keep the weapons' charge and both kinds' powered state, as when
         * dragging slots in the weapons/drones bar, rather than rebuilding
         * them fresh as the equipment panel does. Only valid for swaps within
         * the weapon or drone slots.
         */
        val preserveState: Boolean = false,
    ) : CoopMessage
    data object StartLobby : CoopMessage
    data class Reconnect(val gameId: String, val seatId: Int, val credential: String) : CoopMessage
    data class RestoreSeatClaim(val gameId: String, val playerName: String, val colourRgb: Int = DEFAULT_COOP_PING_RGB) : CoopMessage
    data object LeaveGame : CoopMessage
    data object RestartGame : CoopMessage
    data object RequestPause : CoopMessage
    data object ReleasePause : CoopMessage
    data class PauseVote(val release: Boolean) : CoopMessage
    data class ReconnectVote(val resume: Boolean) : CoopMessage
    data class Command(
        val commandId: Long,
        val encounterId: Long,
        val entityId: Long,
        val expectedRevision: Long,
        val kind: CoopCommandKind,
        val value: Long,
        val powerLevels: List<SnapshotPowerLevel> = emptyList(),
        val beamTarget: BeamTarget? = null,
        val droneTargetShipId: Long? = null,
    ) : CoopMessage
    data class Ping(val surface: CoopPingSurface, val x: Float, val y: Float) : CoopMessage
    data class SetPingColour(val colourRgb: Int) : CoopMessage
    data class SetDistressBeacon(val on: Boolean) : CoopMessage

    data class HelloAccepted(val serverBuild: String, val gameplayFingerprint: String) : CoopMessage
    data class LobbyCreated(
        val gameId: String,
        val seatId: Int,
        val inviteCode: String,
        val reconnectCredential: String,
    ) : CoopMessage

    data class LobbyJoined(val gameId: String, val seatId: Int, val reconnectCredential: String) : CoopMessage
    data class LobbyState(
        val gameId: String,
        val started: Boolean,
        val ownerSeatId: Int,
        val revision: Long,
        val seats: List<LobbySeat>,
        val difficulty: CoopDifficulty = CoopDifficulty.NORMAL,
    ) : CoopMessage {
        val connectedSeats: List<Int> get() = seats.filter { it.connected }.map { it.seatId }
    }

    data class GameStarted(val gameId: String) : CoopMessage
    data class BattleSnapshot(
        val gameId: String,
        val encounterId: Long,
        val tick: Long,
        val revision: Long,
        val phase: String,
        val ships: List<SnapshotShip>,
        val campaignMap: CampaignMapSnapshot? = null,
        val environment: SnapshotEnvironment? = null,
        val musicTrackTitle: String? = null,
        val musicDanger: Boolean = false,
    ) : CoopMessage
    data class ShipJumpedAway(val encounterId: Long, val shipId: Long) : CoopMessage
    data class PlayerPing(
        val seatId: Int,
        val playerName: String,
        val surface: CoopPingSurface,
        val x: Float,
        val y: Float,
        val colourRgb: Int,
    ) : CoopMessage
    data class PlayerColour(val seatId: Int, val colourRgb: Int) : CoopMessage
    data class CampaignBallotState(
        val ballotId: Long,
        val kind: CampaignBallotKind,
        val revision: Long,
        val eligibleSeatIds: List<Int>,
        val choices: List<CampaignChoice>,
        val votes: Map<Int, String>,
        val resolvedChoiceId: String?,
        val deadlineMillis: Long,
    ) : CoopMessage
    data class CampaignEventState(val presentation: CampaignEventPresentation) : CoopMessage
    data class StoreInventoryState(
        val beaconId: String,
        val revision: Long,
        val resources: Map<String, Int>,
        val offers: Map<StoreOfferKind, List<String>>,
        val freeDroneIds: Map<Int, String>,
        val crewOffers: List<StoreCrewOffer?> = emptyList(),
        val sections: List<StoreOfferKind> = emptyList(),
        val repairPrice: Int = 0,
    ) : CoopMessage
    data class StoreTransactionResult(
        val actionId: Long,
        val accepted: Boolean,
        val reason: String,
        val revision: Long,
        val totalCost: Int,
    ) : CoopMessage
    data class FleetResourcesState(val revision: Long, val seats: List<SeatResources>) : CoopMessage
    data class CampaignVoteResult(
        val ballotId: Long,
        val accepted: Boolean,
        val reason: String,
        val revision: Long,
        val resolvedChoiceId: String?,
    ) : CoopMessage
    data class PersonalEventChoiceResult(
        val accepted: Boolean,
        val reason: String,
        val revision: Long,
    ) : CoopMessage
    // Zero indicates no deadline; keep the field for wire compatibility.
    data class SeatReserved(val seatId: Int, val reconnectDeadlineMillis: Long) : CoopMessage
    data class SeatReclaimed(val gameId: String, val seatId: Int, val reconnectCredential: String) : CoopMessage
    data class CheckpointNotice(val committedRevision: Long, val notice: String) : CoopMessage
    data class LeaveGameResult(
        val accepted: Boolean,
        val hostSaved: Boolean,
        val continuationGameId: String,
        val reason: String,
    ) : CoopMessage
    data class SessionEnded(val reason: String, val continuationGameId: String) : CoopMessage
    data class SeatDeparted(val seatId: Int, val playerName: String) : CoopMessage
    data class GameRestarted(val gameId: String, val encounterId: Long, val revision: Long) : CoopMessage
    data class GameFinished(val outcome: CoopGameOutcome, val scores: List<CoopPlayerScore>) : CoopMessage
    data class PauseState(
        val tacticalPaused: Boolean,
        val ownerSeatId: Int?,
        val reconnectHold: Boolean,
        val revision: Long,
    ) : CoopMessage
    data class ReconnectVoteState(
        val eligibleSeatIds: List<Int>,
        val resumeVotes: Int,
        val endVotes: Int,
        val resolved: Boolean,
        val ended: Boolean,
        val revision: Long,
    ) : CoopMessage
    data class CommandResult(
        val commandId: Long,
        val accepted: Boolean,
        val tick: Long,
        val revision: Long,
        val reason: String,
    ) : CoopMessage

    data class Error(val code: String, val detail: String) : CoopMessage
}

/**
 * Big-endian length-prefixed messages. Both the frame and every string are bounded
 * before allocation, so malformed peers cannot request unbounded buffers.
 */
object CoopFrameCodec {
    fun read(input: DataInputStream): CoopMessage? {
        val firstLengthByte = input.read()
        if (firstLengthByte < 0)
            return null
        val tail = ByteArray(3)
        try {
            input.readFully(tail)
        } catch (_: EOFException) {
            throw IOException("Truncated frame length")
        }
        val size = (firstLengthByte shl 24) or
            ((tail[0].toInt() and 0xff) shl 16) or
            ((tail[1].toInt() and 0xff) shl 8) or
            (tail[2].toInt() and 0xff)
        if (size !in 1..MAX_FRAME_BYTES)
            throw IOException("Invalid frame length: $size")

        val bytes = ByteArray(size)
        input.readFully(bytes)
        return decode(bytes)
    }

    fun write(output: DataOutputStream, message: CoopMessage) {
        val bytes = encode(message)
        if (bytes.size !in 1..MAX_FRAME_BYTES)
            throw IOException("Encoded frame exceeds $MAX_FRAME_BYTES bytes")
        output.writeInt(bytes.size)
        output.write(bytes)
        output.flush()
    }

    fun encode(message: CoopMessage): ByteArray {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { out ->
            when (message) {
                is CoopMessage.Hello -> {
                    out.writeByte(1)
                    out.writeInt(message.protocolVersion)
                    out.writeString(message.buildVersion)
                    out.writeString(message.gameplayFingerprint)
                }
                is CoopMessage.CreateLobby -> {
                    out.writeByte(2)
                    out.writeString(message.playerName)
                    out.writePingColour(message.colourRgb)
                }
                is CoopMessage.JoinLobby -> {
                    out.writeByte(3)
                    out.writeString(message.inviteCode)
                    out.writeString(message.playerName)
                    out.writePingColour(message.colourRgb)
                }
                CoopMessage.StartLobby -> out.writeByte(4)
                is CoopMessage.Reconnect -> {
                    out.writeByte(5)
                    out.writeString(message.gameId)
                    out.writeInt(message.seatId)
                    out.writeString(message.credential)
                }
                CoopMessage.RequestPause -> out.writeByte(6)
                CoopMessage.ReleasePause -> out.writeByte(7)
                is CoopMessage.PauseVote -> {
                    out.writeByte(8)
                    out.writeBoolean(message.release)
                }
                is CoopMessage.ReconnectVote -> {
                    out.writeByte(10)
                    out.writeBoolean(message.resume)
                }
                is CoopMessage.Command -> {
                    out.writeByte(9)
                    out.writeLong(message.commandId)
                    out.writeLong(message.encounterId)
                    out.writeLong(message.entityId)
                    out.writeLong(message.expectedRevision)
                    out.writeByte(message.kind.ordinal)
                    out.writeLong(message.value)
                    require(message.powerLevels.size <= MAX_SNAPSHOT_SYSTEMS)
                    out.writeByte(message.powerLevels.size)
                    message.powerLevels.forEach { powerLevel ->
                        out.writeLong(powerLevel.systemId)
                        out.writeInt(powerLevel.level)
                    }
                    val beamTarget = message.beamTarget
                    out.writeBoolean(beamTarget != null)
                    if (beamTarget != null) {
                        require(beamTarget.angle.isFinite())
                        out.writeInt(beamTarget.startX)
                        out.writeInt(beamTarget.startY)
                        out.writeFloat(beamTarget.angle)
                        out.writeInt(beamTarget.length)
                    }
                    out.writeBoolean(message.droneTargetShipId != null)
                    message.droneTargetShipId?.let(out::writeLong)
                }
                is CoopMessage.Ping -> {
                    out.writeByte(24)
                    out.writeByte(message.surface.ordinal)
                    out.writePingCoordinates(message.x, message.y)
                }
                is CoopMessage.SetPingColour -> {
                    out.writeByte(25)
                    out.writePingColour(message.colourRgb)
                }
                is CoopMessage.SetDistressBeacon -> {
                    out.writeByte(27)
                    out.writeBoolean(message.on)
                }
                is CoopMessage.HelloAccepted -> {
                    out.writeByte(32)
                    out.writeString(message.serverBuild)
                    out.writeString(message.gameplayFingerprint)
                }
                is CoopMessage.LobbyCreated -> {
                    out.writeByte(33)
                    out.writeString(message.gameId)
                    out.writeInt(message.seatId)
                    out.writeString(message.inviteCode)
                    out.writeString(message.reconnectCredential)
                }
                is CoopMessage.LobbyJoined -> {
                    out.writeByte(34)
                    out.writeString(message.gameId)
                    out.writeInt(message.seatId)
                    out.writeString(message.reconnectCredential)
                }
                is CoopMessage.LobbyState -> {
                    require(message.seats.size <= MAX_SEATS)
                    out.writeByte(35)
                    out.writeString(message.gameId)
                    out.writeBoolean(message.started)
                    out.writeInt(message.ownerSeatId)
                    out.writeLong(message.revision)
                    out.writeByte(message.difficulty.ordinal)
                    out.writeByte(message.seats.size)
                    message.seats.forEach {
                        out.writeInt(it.seatId)
                        out.writeString(it.playerName)
                        out.writeBoolean(it.connected)
                        out.writeString(it.shipBlueprintId)
                        out.writeBoolean(it.ready)
                        out.writePingColour(it.colourRgb)
                    }
                }
                is CoopMessage.GameStarted -> {
                    out.writeByte(36)
                    out.writeString(message.gameId)
                }
                is CoopMessage.BattleSnapshot -> {
                    require(message.ships.size <= MAX_SNAPSHOT_SHIPS)
                    out.writeByte(43)
                    out.writeString(message.gameId)
                    out.writeLong(message.encounterId)
                    out.writeLong(message.tick)
                    out.writeLong(message.revision)
                    out.writeString(message.phase)
                    out.writeByte(message.ships.size)
                    message.ships.forEach { ship ->
                        require(ship.rooms.size <= MAX_SNAPSHOT_ROOMS)
                        require(ship.doors.size <= MAX_SNAPSHOT_DOORS)
                        require(ship.systems.size <= MAX_SNAPSHOT_SYSTEMS)
                        require(ship.crew.size <= MAX_SNAPSHOT_CREW)
                        require(ship.weapons.size <= MAX_SNAPSHOT_WEAPONS)
                        require(ship.dronePower.size <= MAX_SNAPSHOT_DRONES)
                        require(ship.projectiles.size <= MAX_SNAPSHOT_PROJECTILES)
                        require(ship.drones.size <= MAX_SNAPSHOT_DRONES)
                        require(ship.interiorDrones.size <= MAX_SNAPSHOT_DRONES)
                        require(ship.floatingAnimations.size <= MAX_SNAPSHOT_ANIMATIONS)
                        require(ship.damageTexts.size <= MAX_SNAPSHOT_DAMAGE_TEXTS)
                        require(ship.beams.size <= MAX_SNAPSHOT_BEAMS)
                        require(ship.clonebayQueue.size <= MAX_SNAPSHOT_CREW)
                        require(ship.clonebayProgress.isFinite() && ship.clonebayProgress in 0f..1f)
                        require(ship.clonebayDyingProgress.isFinite() && ship.clonebayDyingProgress in 0f..1f)
                        out.writeLong(ship.id)
                        out.writeString(ship.blueprintId)
                        out.writeFloat(ship.hull)
                        out.writeFloat(ship.maxHull)
                        out.writeBoolean(ship.hostile)
                        out.writeBoolean(ship.ally)
                        out.writeInt(ship.ownerSeatId ?: 0)
                        out.writeFloat(ship.ftlChargeProgress)
                        out.writeBoolean(ship.ftlReady)
                        out.writeBoolean(ship.canChargeFtl)
                        require(ship.jumpAnimationProgress == null ||
                            ship.jumpAnimationProgress.isFinite() && ship.jumpAnimationProgress in 0f..1f)
                        require(!ship.jumpAnimationArriving || ship.jumpAnimationProgress != null)
                        out.writeBoolean(ship.jumpAnimationProgress != null)
                        ship.jumpAnimationProgress?.let(out::writeFloat)
                        out.writeBoolean(ship.jumpAnimationArriving)
                        out.writeBoolean(ship.escapeTimer != null)
                        ship.escapeTimer?.let(out::writeFloat)
                        out.writeInt(ship.sensorPower)
                        out.writeBoolean(ship.lifeformScanned)
                        require(ship.augmentBlueprintIds.size <= MAX_SNAPSHOT_AUGMENTS)
                        out.writeByte(ship.augmentBlueprintIds.size)
                        ship.augmentBlueprintIds.forEach { out.writeString(it) }
                        require(ship.overflowAugmentBlueprintIds.size <= MAX_SNAPSHOT_AUGMENTS)
                        out.writeByte(ship.overflowAugmentBlueprintIds.size)
                        ship.overflowAugmentBlueprintIds.forEach { out.writeString(it) }
                        require(ship.cargoBlueprintIds.size <= MAX_SNAPSHOT_CARGO)
                        out.writeByte(ship.cargoBlueprintIds.size)
                        ship.cargoBlueprintIds.forEach { out.writeString(it) }
                        require(ship.droneBlueprintIds.size <= MAX_SNAPSHOT_DRONES)
                        out.writeByte(ship.droneBlueprintIds.size)
                        ship.droneBlueprintIds.forEach { out.writeString(it) }
                        require(ship.overflowItemBlueprintIds.size <= MAX_SNAPSHOT_CARGO)
                        out.writeByte(ship.overflowItemBlueprintIds.size)
                        ship.overflowItemBlueprintIds.forEach { out.writeString(it) }
                        require(ship.systemUpgradeUndo.size <= MAX_SNAPSHOT_SYSTEMS)
                        require(ship.systemUpgradeUndo.all { it.count in 0..127 })
                        out.writeByte(ship.systemUpgradeUndo.size)
                        ship.systemUpgradeUndo.forEach {
                            out.writeLong(it.systemId)
                            out.writeByte(it.count)
                        }
                        require(ship.reactorUpgradeUndo in 0..127)
                        out.writeByte(ship.reactorUpgradeUndo)
                        out.writeShort(ship.rooms.size)
                        ship.rooms.forEach { room ->
                            require(room.fires.size <= MAX_SNAPSHOT_CELL_EFFECTS)
                            require(room.breaches.size <= MAX_SNAPSHOT_CELL_EFFECTS)
                            out.writeLong(room.id)
                            out.writeInt(room.localRoomId)
                            out.writeLong(room.systemId ?: 0L)
                            out.writeFloat(room.oxygen)
                            out.writeBoolean(room.visible)
                            require(room.lockdownTime.isFinite() && room.lockdownTime >= 0f)
                            require(room.lockdownDuration.isFinite() && room.lockdownDuration >= room.lockdownTime)
                            out.writeFloat(room.lockdownTime)
                            out.writeFloat(room.lockdownDuration)
                            out.writeBoolean(room.systemDamage != null)
                            room.systemDamage?.let { damage ->
                                out.writeInt(damage.energyLevels)
                                out.writeInt(damage.damagedEnergyLevels)
                                out.writeFloat(damage.repairProgress)
                                out.writeFloat(damage.damageProgress)
                                out.writeFloat(damage.ionTimer)
                                out.writeBoolean(damage.ionPowerLimit != null)
                                damage.ionPowerLimit?.let(out::writeInt)
                            }
                            out.writeByte(room.fires.size)
                            room.fires.forEach {
                                out.writeInt(it.slot)
                                out.writeFloat(it.health)
                            }
                            out.writeByte(room.breaches.size)
                            room.breaches.forEach {
                                out.writeInt(it.slot)
                                out.writeFloat(it.health)
                            }
                        }
                        out.writeShort(ship.doors.size)
                        ship.doors.forEach { door ->
                            out.writeLong(door.id)
                            out.writeInt(door.x)
                            out.writeInt(door.y)
                            out.writeBoolean(door.vertical)
                            out.writeInt(door.leftLocalRoomId ?: -1)
                            out.writeInt(door.rightLocalRoomId ?: -1)
                            out.writeBoolean(door.open)
                            out.writeBoolean(door.crewOpenDemand)
                        }
                        out.writeShort(ship.systems.size)
                        ship.systems.forEach { system ->
                            out.writeLong(system.id)
                            out.writeString(system.name)
                            out.writeInt(system.selectedPower)
                            out.writeInt(system.maximumPower)
                            out.writeInt(system.usablePower)
                            out.writeBoolean(system.activeShieldLayers != null)
                            system.activeShieldLayers?.let(out::writeInt)
                            out.writeBoolean(system.shieldRechargeTimer != null)
                            system.shieldRechargeTimer?.let(out::writeFloat)
                            out.writeBoolean(system.artilleryChargeProgress != null)
                            system.artilleryChargeProgress?.let(out::writeFloat)
                            require(system.mindControlTimeRemaining?.let { it.isFinite() && it >= 0f } != false)
                            out.writeBoolean(system.mindControlTimeRemaining != null)
                            system.mindControlTimeRemaining?.let(out::writeFloat)
                            out.writeLong(system.mindControlPendingRoomId ?: 0L)
                            out.writeBoolean(system.hackingProbeLaunched != null)
                            system.hackingProbeLaunched?.let(out::writeBoolean)
                            out.writeBoolean(system.hackingProbeLanded != null)
                            system.hackingProbeLanded?.let(out::writeBoolean)
                            out.writeLong(system.hackingPendingRoomId ?: 0L)
                            require(system.hackingPulseTimeRemaining?.let { it.isFinite() && it >= 0f } != false)
                            out.writeBoolean(system.hackingPulseTimeRemaining != null)
                            system.hackingPulseTimeRemaining?.let(out::writeFloat)
                            out.writeBoolean(system.hackedPoweredUp)
                            out.writeBoolean(system.hackedActive)
                            require(system.cloakTimeRemaining?.let { it.isFinite() && it >= 0f } != false) {
                                "Invalid cloak time remaining: ${system.cloakTimeRemaining}"
                            }
                            out.writeBoolean(system.cloakTimeRemaining != null)
                            system.cloakTimeRemaining?.let(out::writeFloat)
                            require(system.cloakAnimationTimer?.let { it.isFinite() && it >= 0f } != false)
                            out.writeBoolean(system.cloakAnimationTimer != null)
                            system.cloakAnimationTimer?.let(out::writeFloat)
                        }
                        require(ship.subsystems.size <= MAX_SNAPSHOT_SYSTEMS)
                        require(ship.subsystems.map { it.id }.distinct().size == ship.subsystems.size)
                        out.writeByte(ship.subsystems.size)
                        ship.subsystems.forEach { subsystem ->
                            out.writeLong(subsystem.id)
                            out.writeString(subsystem.name)
                            out.writeInt(subsystem.maximumPower)
                            out.writeInt(subsystem.usablePower)
                            out.writeBoolean(subsystem.hackedPoweredUp)
                            out.writeBoolean(subsystem.hackedActive)
                        }
                        require(ship.backupBatteries.size <= MAX_SNAPSHOT_SYSTEMS)
                        require(ship.backupBatteries.map { it.systemId }.distinct().size == ship.backupBatteries.size)
                        out.writeByte(ship.backupBatteries.size)
                        ship.backupBatteries.forEach { battery ->
                            require(battery.timeRemaining?.let { it.isFinite() && it >= 0f } != false)
                            out.writeLong(battery.systemId)
                            out.writeBoolean(battery.timeRemaining != null)
                            battery.timeRemaining?.let(out::writeFloat)
                        }
                        out.writeInt(ship.reactorPower)
                        require(ship.powerReserve.size <= MAX_SNAPSHOT_POWER_SOURCES)
                        out.writeByte(ship.powerReserve.size)
                        ship.powerReserve.forEach { source ->
                            out.writeString(source.type)
                            out.writeInt(source.amount)
                        }
                        out.writeInt(ship.blockedReactorPower)
                        out.writeByte(ship.weapons.size)
                        ship.weapons.forEach { weapon ->
                            out.writeInt(weapon.slot)
                            out.writeString(weapon.blueprintId)
                            out.writeBoolean(weapon.powered)
                            out.writeFloat(weapon.chargeProgress)
                            out.writeInt(weapon.chainCount)
                            out.writeLong(weapon.targetRoomId ?: 0L)
                            out.writeBoolean(weapon.autofire)
                            out.writeBoolean(weapon.firing)
                            out.writeFloat(weapon.firingProgress)
                            out.writeInt(weapon.extraCharges)
                        }
                        out.writeByte(ship.dronePower.size)
                        ship.dronePower.forEach { drone ->
                            out.writeInt(drone.slot)
                            out.writeBoolean(drone.powered)
                        }
                        out.writeShort(ship.crew.size)
                        ship.crew.forEach { crew ->
                            out.writeLong(crew.id)
                            out.writeLong(crew.ownerShipId ?: 0L)
                            out.writeInt(crew.roomId)
                            out.writeString(crew.name)
                            out.writeString(crew.race)
                            out.writeFloat(crew.health)
                            out.writeBoolean(crew.dead)
                            out.writeFloat(crew.pixelX)
                            out.writeFloat(crew.pixelY)
                            out.writeInt(crew.targetRoomId ?: -1)
                            out.writeInt(crew.targetX)
                            out.writeInt(crew.targetY)
                            require(crew.skillProgress.size == Skill.entries.size)
                            require(crew.skillProgress.all { it.isFinite() && it in 0f..1f })
                            crew.skillProgress.forEach(out::writeFloat)
                            out.writeCrewAnimation(crew.animation)
                            out.writeLong(crew.mindControlledBySystemId ?: 0L)
                            out.writeBoolean(crew.lockdownCooldown != null)
                            crew.lockdownCooldown?.let {
                                require(it.isFinite() && it >= 0f)
                                out.writeFloat(it)
                            }
                        }
                        out.writeShort(ship.projectiles.size)
                        ship.projectiles.forEach { projectile ->
                            out.writeLong(projectile.id)
                            out.writeByte(projectile.visual.ordinal)
                            out.writeString(projectile.animationId)
                            out.writeString(projectile.imagePath)
                            out.writeFloat(projectile.x)
                            out.writeFloat(projectile.y)
                            out.writeFloat(projectile.velocityX)
                            out.writeFloat(projectile.velocityY)
                            out.writeFloat(projectile.targetX)
                            out.writeFloat(projectile.targetY)
                            out.writeFloat(projectile.rotation)
                            out.writeFloat(projectile.drawScale)
                            out.writeBoolean(projectile.drawUnderShip)
                            out.writeFloat(projectile.animationTime)
                            out.writeInt(projectile.state)
                            out.writeString(projectile.weaponBlueprintId ?: "")
                            out.writeLong(projectile.sourceShipId ?: 0L)
                            out.writeLong(projectile.targetShipId ?: 0L)
                        }
                        out.writeByte(ship.drones.size)
                        ship.drones.forEach { drone ->
                            out.writeLong(drone.id)
                            out.writeLong(drone.ownerShipId)
                            out.writeString(drone.blueprintId)
                            out.writeFloat(drone.x)
                            out.writeFloat(drone.y)
                            out.writeFloat(drone.velocityX)
                            out.writeFloat(drone.velocityY)
                            out.writeFloat(drone.rotation)
                            out.writeBoolean(drone.powered)
                            out.writeBoolean(drone.running)
                            out.writeBoolean(drone.stunned)
                            out.writeBoolean(drone.paused)
                            out.writeFloat(drone.chargeProgress)
                            out.writeFloat(drone.animationProgress)
                            out.writeFloat(drone.aimAngle)
                            out.writeByte(drone.pathKind.ordinal)
                            out.writeFloat(drone.pathX)
                            out.writeFloat(drone.pathY)
                            out.writeFloat(drone.pathSpeed)
                            out.writeFloat(drone.pathState)
                            out.writeFloat(drone.pathStopX)
                            out.writeFloat(drone.pathStopY)
                            out.writeFloat(drone.pathPauseTime)
                        }
                        out.writeByte(ship.interiorDrones.size)
                        ship.interiorDrones.forEach { drone ->
                            out.writeLong(drone.id)
                            out.writeLong(drone.ownerShipId ?: 0L)
                            out.writeString(drone.blueprintId)
                            out.writeString(drone.lookId)
                            out.writeInt(drone.roomId)
                            out.writeFloat(drone.health)
                            out.writeBoolean(drone.dead)
                            out.writeFloat(drone.pixelX)
                            out.writeFloat(drone.pixelY)
                            out.writeInt(drone.targetRoomId ?: -1)
                            out.writeInt(drone.targetX)
                            out.writeInt(drone.targetY)
                            out.writeBoolean(drone.running)
                            out.writeBoolean(drone.intruder)
                            out.writeFloat(drone.movementSpeed)
                            out.writeCrewAnimation(drone.animation)
                        }
                        out.writeByte(ship.floatingAnimations.size)
                        ship.floatingAnimations.forEach { animation ->
                            out.writeLong(animation.id)
                            out.writeString(animation.animationId)
                            out.writeInt(animation.x)
                            out.writeInt(animation.y)
                            out.writeFloat(animation.timer)
                            out.writeFloat(animation.scaling)
                        }
                        out.writeByte(ship.damageTexts.size)
                        ship.damageTexts.forEach { text ->
                            out.writeLong(text.id)
                            out.writeString(text.imageName)
                            out.writeFloat(text.x)
                            out.writeFloat(text.y)
                            out.writeFloat(text.timer)
                            out.writeInt(text.colourR)
                            out.writeInt(text.colourG)
                            out.writeInt(text.colourB)
                        }
                        out.writeByte(ship.beams.size)
                        ship.beams.forEach { beam ->
                            out.writeLong(beam.id)
                            out.writeString(beam.blueprintId)
                            out.writeInt(beam.ownerWeaponSlot)
                            out.writeLong(beam.droneId)
                            out.writeInt(beam.startX)
                            out.writeInt(beam.startY)
                            out.writeInt(beam.originX)
                            out.writeInt(beam.originY)
                            out.writeFloat(beam.angle)
                            out.writeInt(beam.length)
                            out.writeFloat(beam.attackTimer)
                            out.writeFloat(beam.preFireDuration)
                            out.writeFloat(beam.fireDuration)
                            out.writeFloat(beam.contactTimer)
                            out.writeBoolean(beam.beamOn)
                            out.writeLong(beam.sourceShipId ?: 0L)
                        }
                        out.writeInt(ship.superShield)
                        out.writeInt(ship.maxSuperShield)
                        out.writeFloat(ship.shieldFlash)
                        out.writeByte(ship.clonebayQueue.size)
                        ship.clonebayQueue.forEach { crew ->
                            out.writeLong(crew.id)
                            out.writeString(crew.name)
                            out.writeString(crew.race)
                            out.writeInt(crew.colour)
                        }
                        out.writeFloat(ship.clonebayProgress)
                        out.writeFloat(ship.clonebayDyingProgress)
                        out.writeBoolean(ship.usesBossUi)
                    }
                    out.writeBoolean(message.campaignMap != null)
                    message.campaignMap?.let { map ->
                        require(map.beacons.size <= MAX_CAMPAIGN_MAP_BEACONS)
                        out.writeInt(map.sectorNumber)
                        out.writeString(map.sectorType)
                        out.writeInt(map.currentBeaconIndex)
                        out.writeBoolean(map.nextFleetZoneX != null)
                        map.nextFleetZoneX?.let(out::writeInt)
                        out.writeInt(map.fleetCenterY)
                        require(map.futureFleetCentersX.size <= 60)
                        out.writeByte(map.futureFleetCentersX.size)
                        map.futureFleetCentersX.forEach(out::writeInt)
                        out.writeBoolean(map.currentFleetZoneX != null)
                        map.currentFleetZoneX?.let(out::writeInt)
                        require(map.sectorMap.size <= MAX_CAMPAIGN_MAP_SECTORS)
                        require(map.currentSectorIndex in map.sectorMap.indices)
                        require(map.sectorMap.map { it.columnNumber to it.columnIndex }.distinct().size == map.sectorMap.size)
                        out.writeInt(map.currentSectorIndex)
                        out.writeByte(map.sectorMap.size)
                        map.sectorMap.forEach { sector ->
                            require(sector.columnNumber in 0 until MAX_CAMPAIGN_MAP_SECTORS)
                            require(sector.columnIndex in 0 until MAX_CAMPAIGN_MAP_SECTORS)
                            require(sector.nextSectors.size <= MAX_CAMPAIGN_SECTOR_LINKS)
                            require(sector.nextSectors.all { it in map.sectorMap.indices })
                            out.writeInt(sector.columnNumber)
                            out.writeInt(sector.columnIndex)
                            out.writeString(sector.typeName)
                            out.writeByte(sector.sectorClass.ordinal)
                            out.writeByte(sector.nextSectors.size)
                            sector.nextSectors.forEach(out::writeInt)
                            out.writeBoolean(sector.visited)
                        }
                        out.writeByte(map.beacons.size)
                        map.beacons.forEach { beacon ->
                            require(beacon.neighbours.size <= MAX_CAMPAIGN_MAP_BEACONS)
                            out.writeInt(beacon.index)
                            out.writeInt(beacon.x)
                            out.writeInt(beacon.y)
                            out.writeByte(beacon.state.ordinal)
                            out.writeBoolean(beacon.isExit)
                            out.writeByte(beacon.neighbours.size)
                            beacon.neighbours.forEach(out::writeInt)
                            out.writeString(beacon.choiceId ?: "")
                            out.writeBoolean(beacon.hasQuest)
                            out.writeBoolean(beacon.hasStore)
                            require(beacon.nebulaType?.isNebula != false)
                            out.writeBoolean(beacon.nebulaType != null)
                            beacon.nebulaType?.let { out.writeByte(it.ordinal) }
                            out.writeBoolean(beacon.basicInfoVisible)
                            out.writeBoolean(beacon.advancedInfoVisible)
                            out.writeBoolean(beacon.deceptive)
                            out.writeBoolean(beacon.shipVisible)
                            out.writeByte(beacon.hazardIcon.ordinal)
                            out.writeBoolean(beacon.willBeOvertaken)
                            out.writeBoolean(beacon.distressBeacon)
                            out.writeBoolean(beacon.lastStandRepair)
                            out.writeBoolean(beacon.isBase)
                            out.writeBoolean(beacon.hasAntiShipBattery)
                            require(beacon.environmentTypes.size <= MAX_ENVIRONMENT_TYPES)
                            out.writeByte(beacon.environmentTypes.size)
                            beacon.environmentTypes.forEach { out.writeByte(it.ordinal) }
                            out.writeBoolean(beacon.chorusHeld)
                        }
                        require(map.bosses.size <= MAX_CAMPAIGN_MAP_BOSSES)
                        require(map.bosses.all { boss ->
                            listOf(boss.beaconIndex, boss.nextBeaconIndex).all { it == null || it in map.beacons.indices }
                        })
                        out.writeByte(map.bosses.size)
                        map.bosses.forEach { boss ->
                            out.writeInt(boss.beaconIndex ?: -1)
                            out.writeInt(boss.nextBeaconIndex ?: -1)
                            out.writeBoolean(boss.jumping)
                        }
                        out.writeBoolean(map.fleetOutOfFuel)
                        out.writeBoolean(map.distressBeaconOn)
                    }
                    out.writeEnvironment(message.environment)
                    out.writeBoolean(message.musicTrackTitle != null)
                    message.musicTrackTitle?.let { out.writeString(it) }
                    out.writeBoolean(message.musicDanger)
                }
                is CoopMessage.SeatReserved -> {
                    out.writeByte(37)
                    out.writeInt(message.seatId)
                    out.writeLong(message.reconnectDeadlineMillis)
                }
                is CoopMessage.SeatReclaimed -> {
                    out.writeByte(38)
                    out.writeString(message.gameId)
                    out.writeInt(message.seatId)
                    out.writeString(message.reconnectCredential)
                }
                is CoopMessage.PauseState -> {
                    out.writeByte(39)
                    out.writeBoolean(message.tacticalPaused)
                    out.writeInt(message.ownerSeatId ?: 0)
                    out.writeBoolean(message.reconnectHold)
                    out.writeLong(message.revision)
                }
                is CoopMessage.ReconnectVoteState -> {
                    require(message.eligibleSeatIds.size <= MAX_SEATS)
                    out.writeByte(42)
                    out.writeByte(message.eligibleSeatIds.size)
                    message.eligibleSeatIds.forEach(out::writeInt)
                    out.writeByte(message.resumeVotes)
                    out.writeByte(message.endVotes)
                    out.writeBoolean(message.resolved)
                    out.writeBoolean(message.ended)
                    out.writeLong(message.revision)
                }
                is CoopMessage.CommandResult -> {
                    out.writeByte(40)
                    out.writeLong(message.commandId)
                    out.writeBoolean(message.accepted)
                    out.writeLong(message.tick)
                    out.writeLong(message.revision)
                    out.writeString(message.reason)
                }
                is CoopMessage.Error -> {
                    out.writeByte(41)
                    out.writeString(message.code)
                    out.writeString(message.detail)
                }
                is CoopMessage.SelectHull -> {
                    out.writeByte(11)
                    out.writeString(message.shipBlueprintId)
                }
                is CoopMessage.SetReady -> {
                    out.writeByte(12)
                    out.writeBoolean(message.ready)
                }
                is CoopMessage.SetDifficulty -> {
                    out.writeByte(13)
                    out.writeByte(message.difficulty.ordinal)
                }
                is CoopMessage.CampaignVote -> {
                    out.writeByte(14)
                    out.writeLong(message.ballotId)
                    out.writeLong(message.expectedRevision)
                    out.writeString(message.choiceId)
                }
                is CoopMessage.PersonalEventChoice -> {
                    out.writeByte(26)
                    out.writeLong(message.expectedRevision)
                    out.writeString(message.choiceId)
                }
                CoopMessage.RequestStoreInventory -> out.writeByte(15)
                is CoopMessage.StorePurchase -> {
                    out.writeByte(16)
                    out.writeLong(message.actionId)
                    out.writeLong(message.expectedRevision)
                    out.writeByte(message.kind.ordinal)
                    out.writeInt(message.slot)
                    out.writeString(message.itemId)
                    out.writeInt(message.units)
                }
                is CoopMessage.RestoreSeatClaim -> {
                    out.writeByte(18)
                    out.writeString(message.gameId)
                    out.writeString(message.playerName)
                    out.writePingColour(message.colourRgb)
                }
                CoopMessage.LeaveGame -> out.writeByte(19)
                CoopMessage.RestartGame -> out.writeByte(20)
                is CoopMessage.StoreSell -> {
                    require(message.slot >= 0)
                    out.writeByte(21)
                    out.writeLong(message.actionId)
                    out.writeLong(message.expectedRevision)
                    out.writeByte(message.saleSlot.ordinal)
                    out.writeInt(message.slot)
                    out.writeString(message.itemId)
                }
                is CoopMessage.StoreRepair -> {
                    out.writeByte(22)
                    out.writeLong(message.actionId)
                    out.writeLong(message.expectedRevision)
                    out.writeBoolean(message.repairAll)
                }
                is CoopMessage.RearrangeEquipment -> {
                    require(message.srcIndex >= 0)
                    require(message.dstIndex >= -1)
                    out.writeByte(23)
                    out.writeByte(message.srcSlot.ordinal)
                    out.writeInt(message.srcIndex)
                    out.writeByte(message.dstSlot.ordinal)
                    out.writeInt(message.dstIndex)
                    out.writeBoolean(message.preserveState)
                }
                is CoopMessage.FleetGift -> {
                    require(message.blueprints.size <= MAX_GIFT_ITEMS)
                    require(message.crewEntityIds.size <= MAX_GIFT_ITEMS)
                    out.writeByte(17)
                    out.writeLong(message.actionId)
                    out.writeLong(message.expectedRevision)
                    out.writeInt(message.recipientSeatId)
                    out.writeInt(message.fuel)
                    out.writeInt(message.missiles)
                    out.writeInt(message.droneParts)
                    out.writeInt(message.scrap)
                    out.writeByte(message.blueprints.size)
                    message.blueprints.forEach {
                        require(it.slot >= 0)
                        out.writeByte(it.saleSlot.ordinal)
                        out.writeInt(it.slot)
                        out.writeString(it.blueprintId)
                    }
                    out.writeByte(message.crewEntityIds.size)
                    message.crewEntityIds.forEach { out.writeLong(it) }
                }
                is CoopMessage.CampaignBallotState -> {
                    require(message.eligibleSeatIds.size <= MAX_SEATS)
                    require(message.choices.size <= MAX_CAMPAIGN_CHOICES)
                    require(message.votes.size <= MAX_SEATS)
                    out.writeByte(44)
                    out.writeLong(message.ballotId)
                    out.writeByte(message.kind.ordinal)
                    out.writeLong(message.revision)
                    out.writeByte(message.eligibleSeatIds.size)
                    message.eligibleSeatIds.forEach(out::writeInt)
                    out.writeByte(message.choices.size)
                    message.choices.forEach { choice ->
                        out.writeString(choice.choiceId)
                        out.writeString(choice.contentId)
                        out.writeInt(choice.x)
                        out.writeInt(choice.y)
                    }
                    out.writeByte(message.votes.size)
                    message.votes.toSortedMap().forEach { (seatId, choiceId) ->
                        out.writeInt(seatId)
                        out.writeString(choiceId)
                    }
                    out.writeString(message.resolvedChoiceId ?: "")
                    out.writeLong(message.deadlineMillis)
                }
                is CoopMessage.CampaignEventState -> {
                    val state = message.presentation
                    require(state.choices.size <= MAX_EVENT_CHOICES)
                    out.writeByte(46)
                    out.writeBoolean(state.open)
                    out.writeLong(state.revision)
                    out.writeString(state.eventId)
                    out.writeString(state.text)
                    out.writeString(state.extraText)
                    out.writeBoolean(state.rewards != null)
                    state.rewards?.let { out.writeEventReward(it) }
                    out.writeByte(state.choices.size)
                    state.choices.forEach { choice ->
                        out.writeString(choice.choiceId)
                        out.writeString(choice.text)
                        out.writeBoolean(choice.blue)
                        out.writeBoolean(choice.enabled)
                        out.writeEventReward(choice.rewards)
                    }
                    out.writeBoolean(state.perPlayer)
                }
                is CoopMessage.StoreInventoryState -> {
                    require(message.resources.size <= 4)
                    require(message.offers.size <= StoreOfferKind.entries.size)
                    out.writeByte(47)
                    out.writeString(message.beaconId)
                    out.writeLong(message.revision)
                    out.writeByte(message.resources.size)
                    message.resources.toSortedMap().forEach { (resource, count) ->
                        out.writeString(resource)
                        out.writeInt(count)
                    }
                    out.writeByte(message.offers.size)
                    message.offers.toSortedMap(compareBy { it.ordinal }).forEach { (kind, slots) ->
                        require(slots.size <= MAX_STORE_SLOTS)
                        out.writeByte(kind.ordinal)
                        out.writeByte(slots.size)
                        slots.forEach { out.writeString(it) }
                    }
                    require(message.freeDroneIds.size <= MAX_STORE_SLOTS)
                    require(message.freeDroneIds.keys.all { it in 0 until MAX_STORE_SLOTS })
                    out.writeByte(message.freeDroneIds.size)
                    message.freeDroneIds.toSortedMap().forEach { (slot, droneId) ->
                        require(droneId.isNotEmpty())
                        out.writeByte(slot)
                        out.writeString(droneId)
                    }
                    require(message.crewOffers.size <= MAX_STORE_SLOTS)
                    out.writeByte(message.crewOffers.size)
                    message.crewOffers.forEach { offer ->
                        out.writeBoolean(offer != null)
                        if (offer != null) {
                            require(offer.colour >= 0)
                            require(offer.skillProgress.size == Skill.entries.size)
                            require(offer.skillProgress.all { it.isFinite() && it in 0f..1f })
                            out.writeString(offer.raceBlueprintId)
                            out.writeString(offer.name)
                            out.writeInt(offer.colour)
                            offer.skillProgress.forEach(out::writeFloat)
                        }
                    }
                    require(message.sections.size <= MAX_STORE_SECTIONS)
                    require(StoreOfferKind.RESOURCE !in message.sections)
                    out.writeByte(message.sections.size)
                    message.sections.forEach { out.writeByte(it.ordinal) }
                    require(message.repairPrice in 0..255)
                    out.writeByte(message.repairPrice)
                }
                is CoopMessage.StoreTransactionResult -> {
                    out.writeByte(48)
                    out.writeLong(message.actionId)
                    out.writeBoolean(message.accepted)
                    out.writeString(message.reason)
                    out.writeLong(message.revision)
                    out.writeInt(message.totalCost)
                }
                is CoopMessage.CheckpointNotice -> {
                    out.writeByte(50)
                    out.writeLong(message.committedRevision)
                    out.writeString(message.notice)
                }
                is CoopMessage.LeaveGameResult -> {
                    out.writeByte(51)
                    out.writeBoolean(message.accepted)
                    out.writeBoolean(message.hostSaved)
                    out.writeString(message.continuationGameId)
                    out.writeString(message.reason)
                }
                is CoopMessage.SessionEnded -> {
                    out.writeByte(52)
                    out.writeString(message.reason)
                    out.writeString(message.continuationGameId)
                }
                is CoopMessage.SeatDeparted -> {
                    out.writeByte(53)
                    out.writeInt(message.seatId)
                    out.writeString(message.playerName)
                }
                is CoopMessage.GameRestarted -> {
                    out.writeByte(54)
                    out.writeString(message.gameId)
                    out.writeLong(message.encounterId)
                    out.writeLong(message.revision)
                }
                is CoopMessage.GameFinished -> {
                    require(message.scores.size <= MAX_SEATS)
                    out.writeByte(59)
                    out.writeByte(message.outcome.ordinal)
                    out.writeByte(message.scores.size)
                    message.scores.sortedBy { it.seatId }.forEach { score ->
                        out.writeInt(score.seatId)
                        out.writeString(score.playerName)
                        out.writeInt(score.score)
                        out.writeInt(score.scrapCollected)
                        out.writeInt(score.crewLost)
                    }
                }
                is CoopMessage.ShipJumpedAway -> {
                    out.writeByte(55)
                    out.writeLong(message.encounterId)
                    out.writeLong(message.shipId)
                }
                is CoopMessage.PlayerPing -> {
                    require(message.seatId in 1..MAX_SEATS)
                    out.writeByte(56)
                    out.writeInt(message.seatId)
                    out.writeString(message.playerName)
                    out.writeByte(message.surface.ordinal)
                    out.writePingCoordinates(message.x, message.y)
                    out.writePingColour(message.colourRgb)
                }
                is CoopMessage.PlayerColour -> {
                    require(message.seatId in 1..MAX_SEATS)
                    out.writeByte(57)
                    out.writeInt(message.seatId)
                    out.writePingColour(message.colourRgb)
                }
                is CoopMessage.PersonalEventChoiceResult -> {
                    out.writeByte(58)
                    out.writeBoolean(message.accepted)
                    out.writeString(message.reason)
                    out.writeLong(message.revision)
                }
                is CoopMessage.FleetResourcesState -> {
                    require(message.seats.size <= MAX_SEATS)
                    out.writeByte(49)
                    out.writeLong(message.revision)
                    out.writeByte(message.seats.size)
                    message.seats.sortedBy { it.seatId }.forEach { seat ->
                        out.writeInt(seat.seatId)
                        out.writeInt(seat.fuel)
                        out.writeInt(seat.missiles)
                        out.writeInt(seat.droneParts)
                        out.writeInt(seat.scrap)
                    }
                }
                is CoopMessage.CampaignVoteResult -> {
                    out.writeByte(45)
                    out.writeLong(message.ballotId)
                    out.writeBoolean(message.accepted)
                    out.writeString(message.reason)
                    out.writeLong(message.revision)
                    out.writeString(message.resolvedChoiceId ?: "")
                }
            }
        }
        return bytes.toByteArray()
    }

    private fun decode(bytes: ByteArray): CoopMessage {
        val input = DataInputStream(ByteArrayInputStream(bytes))
        val message = when (val type = input.readUnsignedByte()) {
            1 -> CoopMessage.Hello(input.readInt(), input.readString(), input.readString())
            2 -> CoopMessage.CreateLobby(input.readString(), input.readPingColour())
            3 -> CoopMessage.JoinLobby(input.readString(), input.readString(), input.readPingColour())
            11 -> CoopMessage.SelectHull(input.readString())
            12 -> CoopMessage.SetReady(input.readBoolean())
            13 -> CoopMessage.SetDifficulty(
                CoopDifficulty.entries.getOrNull(input.readUnsignedByte())
                    ?: throw IOException("Unknown difficulty"),
            )
            14 -> CoopMessage.CampaignVote(input.readLong(), input.readLong(), input.readString())
            26 -> CoopMessage.PersonalEventChoice(input.readLong(), input.readString())
            15 -> CoopMessage.RequestStoreInventory
            16 -> CoopMessage.StorePurchase(
                input.readLong(),
                input.readLong(),
                StoreOfferKind.entries.getOrNull(input.readUnsignedByte())
                    ?: throw IOException("Unknown store offer kind"),
                input.readInt(),
                input.readString(),
                input.readInt(),
            )
            17 -> {
                val actionId = input.readLong()
                val revision = input.readLong()
                val recipient = input.readInt()
                val fuel = input.readInt()
                val missiles = input.readInt()
                val droneParts = input.readInt()
                val scrap = input.readInt()
                val blueprintCount = input.readUnsignedByte()
                if (blueprintCount > MAX_GIFT_ITEMS)
                    throw IOException("Too many gifted blueprints")
                val blueprints = List(blueprintCount) {
                    val saleSlot = StoreSaleSlot.entries.getOrNull(input.readUnsignedByte())
                        ?: throw IOException("Unknown gift blueprint slot")
                    val slot = input.readInt()
                    if (slot < 0)
                        throw IOException("Invalid gift blueprint slot index")
                    GiftedBlueprint(saleSlot, slot, input.readString())
                }
                val crewCount = input.readUnsignedByte()
                if (crewCount > MAX_GIFT_ITEMS)
                    throw IOException("Too many gifted crew")
                val crewIds = List(crewCount) { input.readLong() }
                CoopMessage.FleetGift(
                    actionId, revision, recipient, fuel, missiles, droneParts, scrap, blueprints, crewIds,
                )
            }
            18 -> CoopMessage.RestoreSeatClaim(input.readString(), input.readString(), input.readPingColour())
            19 -> CoopMessage.LeaveGame
            20 -> CoopMessage.RestartGame
            21 -> {
                val actionId = input.readLong()
                val revision = input.readLong()
                val saleSlot = StoreSaleSlot.entries.getOrNull(input.readUnsignedByte())
                    ?: throw IOException("Unknown store sale slot")
                val slot = input.readInt()
                if (slot < 0)
                    throw IOException("Invalid store sale slot index")
                CoopMessage.StoreSell(actionId, revision, saleSlot, slot, input.readString())
            }
            22 -> CoopMessage.StoreRepair(input.readLong(), input.readLong(), input.readBoolean())
            23 -> {
                val srcSlot = StoreSaleSlot.entries.getOrNull(input.readUnsignedByte())
                    ?: throw IOException("Unknown rearrange source slot")
                val srcIndex = input.readInt()
                val dstSlot = StoreSaleSlot.entries.getOrNull(input.readUnsignedByte())
                    ?: throw IOException("Unknown rearrange destination slot")
                val dstIndex = input.readInt()
                if (srcIndex < 0 || dstIndex < -1)
                    throw IOException("Invalid rearrange slot index")
                CoopMessage.RearrangeEquipment(srcSlot, srcIndex, dstSlot, dstIndex, input.readBoolean())
            }
            24 -> CoopMessage.Ping(
                input.readPingSurface(),
                input.readPingCoordinate(),
                input.readPingCoordinate(),
            )
            25 -> CoopMessage.SetPingColour(input.readPingColour())
            27 -> CoopMessage.SetDistressBeacon(input.readBoolean())
            4 -> CoopMessage.StartLobby
            5 -> CoopMessage.Reconnect(input.readString(), input.readInt(), input.readString())
            6 -> CoopMessage.RequestPause
            7 -> CoopMessage.ReleasePause
            8 -> CoopMessage.PauseVote(input.readBoolean())
            10 -> CoopMessage.ReconnectVote(input.readBoolean())
            9 -> {
                val commandId = input.readLong()
                val encounterId = input.readLong()
                val entityId = input.readLong()
                val expectedRevision = input.readLong()
                val kind = CoopCommandKind.entries.getOrNull(input.readUnsignedByte())
                    ?: throw IOException("Unknown command kind")
                val value = input.readLong()
                val powerLevelCount = input.readUnsignedByte()
                if (powerLevelCount > MAX_SNAPSHOT_SYSTEMS)
                    throw IOException("Too many power levels in command")
                val powerLevels = List(powerLevelCount) {
                    SnapshotPowerLevel(input.readLong(), input.readInt())
                }
                val beamTarget = if (input.readBoolean()) {
                    val startX = input.readInt()
                    val startY = input.readInt()
                    val angle = input.readFloat()
                    val length = input.readInt()
                    if (!angle.isFinite())
                        throw IOException("Invalid beam target angle")
                    BeamTarget(startX, startY, angle, length)
                } else null
                val droneTargetShipId = if (input.readBoolean()) input.readLong() else null
                CoopMessage.Command(
                    commandId, encounterId, entityId, expectedRevision, kind, value,
                    powerLevels, beamTarget, droneTargetShipId,
                )
            }
            32 -> CoopMessage.HelloAccepted(input.readString(), input.readString())
            33 -> CoopMessage.LobbyCreated(input.readString(), input.readInt(), input.readString(), input.readString())
            34 -> CoopMessage.LobbyJoined(input.readString(), input.readInt(), input.readString())
            35 -> {
                val id = input.readString()
                val started = input.readBoolean()
                val owner = input.readInt()
                val revision = input.readLong()
                val difficulty = CoopDifficulty.entries.getOrNull(input.readUnsignedByte())
                    ?: throw IOException("Unknown difficulty")
                val count = input.readUnsignedByte()
                if (count > MAX_SEATS)
                    throw IOException("Too many seats in lobby state")
                CoopMessage.LobbyState(
                    id,
                    started,
                    owner,
                    revision,
                    List(count) {
                        LobbySeat(
                            input.readInt(),
                            input.readString(),
                            input.readBoolean(),
                            input.readString(),
                            input.readBoolean(),
                            input.readPingColour(),
                        )
                    },
                    difficulty,
                )
            }
            36 -> CoopMessage.GameStarted(input.readString())
            43 -> {
                val gameId = input.readString()
                val encounterId = input.readLong()
                val tick = input.readLong()
                val revision = input.readLong()
                val phase = input.readString()
                val shipCount = input.readUnsignedByte()
                if (shipCount > MAX_SNAPSHOT_SHIPS)
                    throw IOException("Too many ships in battle snapshot")
                val ships = List(shipCount) {
                    val id = input.readLong()
                    val blueprintId = input.readString()
                    val hull = input.readFloat()
                    val maxHull = input.readFloat()
                    val hostile = input.readBoolean()
                    val ally = input.readBoolean()
                    val ownerSeatId = input.readInt().takeIf { it != 0 }
                    val ftlChargeProgress = input.readFloat()
                    val ftlReady = input.readBoolean()
                    val canChargeFtl = input.readBoolean()
                    val jumpAnimationProgress = if (input.readBoolean()) input.readFloat() else null
                    if (jumpAnimationProgress?.let { !it.isFinite() || it !in 0f..1f } == true)
                        throw IOException("Invalid jump animation progress")
                    val jumpAnimationArriving = input.readBoolean()
                    if (jumpAnimationArriving && jumpAnimationProgress == null)
                        throw IOException("Jump arrival without animation progress")
                    val escapeTimer = if (input.readBoolean()) input.readFloat() else null
                    val sensorPower = input.readInt()
                    val lifeformScanned = input.readBoolean()
                    val augmentCount = input.readUnsignedByte()
                    if (augmentCount > MAX_SNAPSHOT_AUGMENTS)
                        throw IOException("Too many augments in ship snapshot")
                    val augmentBlueprintIds = List(augmentCount) { input.readString() }
                    val overflowAugmentCount = input.readUnsignedByte()
                    if (overflowAugmentCount > MAX_SNAPSHOT_AUGMENTS)
                        throw IOException("Too many overflow augments in ship snapshot")
                    val overflowAugmentBlueprintIds = List(overflowAugmentCount) { input.readString() }
                    val cargoCount = input.readUnsignedByte()
                    if (cargoCount > MAX_SNAPSHOT_CARGO)
                        throw IOException("Too many cargo slots in ship snapshot")
                    val cargoBlueprintIds = List(cargoCount) { input.readString() }
                    val droneBlueprintCount = input.readUnsignedByte()
                    if (droneBlueprintCount > MAX_SNAPSHOT_DRONES)
                        throw IOException("Too many drone slots in ship snapshot")
                    val droneBlueprintIds = List(droneBlueprintCount) { input.readString() }
                    val overflowItemCount = input.readUnsignedByte()
                    if (overflowItemCount > MAX_SNAPSHOT_CARGO)
                        throw IOException("Too many overflow items in ship snapshot")
                    val overflowItemBlueprintIds = List(overflowItemCount) { input.readString() }
                    val upgradeUndoCount = input.readUnsignedByte()
                    if (upgradeUndoCount > MAX_SNAPSHOT_SYSTEMS)
                        throw IOException("Too many upgrade undo entries in ship snapshot")
                    val systemUpgradeUndo = List(upgradeUndoCount) {
                        SnapshotUpgradeUndo(input.readLong(), input.readUnsignedByte())
                    }
                    if (systemUpgradeUndo.map { it.systemId }.distinct().size != systemUpgradeUndo.size)
                        throw IOException("Duplicate upgrade undo system")
                    val reactorUpgradeUndo = input.readUnsignedByte()
                    val roomCount = input.readUnsignedShort()
                    if (roomCount > MAX_SNAPSHOT_ROOMS)
                        throw IOException("Too many rooms in ship snapshot")
                    val rooms = List(roomCount) {
                        val roomId = input.readLong()
                        val localRoomId = input.readInt()
                        val systemId = input.readLong().takeIf { it != 0L }
                        val oxygen = input.readFloat()
                        val visible = input.readBoolean()
                        val lockdownTime = input.readFloat()
                        val lockdownDuration = input.readFloat()
                        if (!lockdownTime.isFinite() || lockdownTime < 0f ||
                            !lockdownDuration.isFinite() || lockdownDuration < lockdownTime
                        )
                            throw IOException("Invalid room lockdown state")
                        val systemDamage = if (input.readBoolean()) {
                            SnapshotSystemDamage(
                                input.readInt(),
                                input.readInt(),
                                input.readFloat(),
                                input.readFloat(),
                                input.readFloat(),
                                if (input.readBoolean()) input.readInt() else null,
                            )
                        } else null
                        val fireCount = input.readUnsignedByte()
                        if (fireCount > MAX_SNAPSHOT_CELL_EFFECTS)
                            throw IOException("Too many fires in room snapshot")
                        val fires = List(fireCount) { SnapshotCellEffect(input.readInt(), input.readFloat()) }
                        val breachCount = input.readUnsignedByte()
                        if (breachCount > MAX_SNAPSHOT_CELL_EFFECTS)
                            throw IOException("Too many breaches in room snapshot")
                        val breaches = List(breachCount) { SnapshotCellEffect(input.readInt(), input.readFloat()) }
                        SnapshotRoom(
                            roomId, localRoomId, systemId, oxygen, fires, breaches, systemDamage, visible,
                            lockdownTime, lockdownDuration,
                        )
                    }
                    val doorCount = input.readUnsignedShort()
                    if (doorCount > MAX_SNAPSHOT_DOORS)
                        throw IOException("Too many doors in ship snapshot")
                    val doors = List(doorCount) {
                        SnapshotDoor(
                            input.readLong(),
                            input.readInt(),
                            input.readInt(),
                            input.readBoolean(),
                            input.readInt().takeIf { it >= 0 },
                            input.readInt().takeIf { it >= 0 },
                            input.readBoolean(),
                            input.readBoolean(),
                        )
                    }
                    val systemCount = input.readUnsignedShort()
                    if (systemCount > MAX_SNAPSHOT_SYSTEMS)
                        throw IOException("Too many systems in ship snapshot")
                    val systems = List(systemCount) {
                        val systemId = input.readLong()
                        val name = input.readString()
                        val selectedPower = input.readInt()
                        val maximumPower = input.readInt()
                        val usablePower = input.readInt()
                        val activeShieldLayers = if (input.readBoolean()) input.readInt() else null
                        val shieldRechargeTimer = if (input.readBoolean()) input.readFloat() else null
                        val artilleryChargeProgress = if (input.readBoolean()) input.readFloat() else null
                        val mindControlTimeRemaining = if (input.readBoolean()) input.readFloat() else null
                        if (mindControlTimeRemaining?.let { !it.isFinite() || it < 0f } == true)
                            throw IOException("Invalid mind control time remaining")
                        val mindControlPendingRoomId = input.readLong().takeIf { it != 0L }
                        val hackingProbeLaunched = if (input.readBoolean()) input.readBoolean() else null
                        val hackingProbeLanded = if (input.readBoolean()) input.readBoolean() else null
                        val hackingPendingRoomId = input.readLong().takeIf { it != 0L }
                        val hackingPulseTimeRemaining = if (input.readBoolean()) input.readFloat() else null
                        if (hackingPulseTimeRemaining?.let { !it.isFinite() || it < 0f } == true)
                            throw IOException("Invalid hacking pulse time remaining")
                        val hackedPoweredUp = input.readBoolean()
                        val hackedActive = input.readBoolean()
                        val cloakTimeRemaining = if (input.readBoolean()) input.readFloat() else null
                        if (cloakTimeRemaining?.let { !it.isFinite() || it < 0f } == true)
                            throw IOException("Invalid cloak time remaining")
                        val cloakAnimationTimer = if (input.readBoolean()) input.readFloat() else null
                        if (cloakAnimationTimer?.let { !it.isFinite() || it < 0f } == true)
                            throw IOException("Invalid cloak animation timer")
                        SnapshotSystem(
                            systemId, name, selectedPower, maximumPower, usablePower,
                            activeShieldLayers, shieldRechargeTimer, artilleryChargeProgress, mindControlTimeRemaining,
                            mindControlPendingRoomId, hackingProbeLaunched, hackingProbeLanded, hackingPendingRoomId,
                            hackingPulseTimeRemaining, hackedPoweredUp, hackedActive, cloakTimeRemaining, cloakAnimationTimer,
                        )
                    }
                    val subsystemCount = input.readUnsignedByte()
                    if (subsystemCount > MAX_SNAPSHOT_SYSTEMS)
                        throw IOException("Too many subsystems in ship snapshot")
                    val subsystems = List(subsystemCount) {
                        val subsystemId = input.readLong()
                        val name = input.readString()
                        val maximumPower = input.readInt()
                        val usablePower = input.readInt()
                        if (maximumPower < 0 || usablePower < 0 || usablePower > maximumPower)
                            throw IOException("Invalid subsystem power")
                        SnapshotSubSystem(
                            subsystemId,
                            name,
                            maximumPower,
                            usablePower,
                            input.readBoolean(),
                            input.readBoolean(),
                        )
                    }
                    if (subsystems.map { it.id }.distinct().size != subsystems.size)
                        throw IOException("Duplicate subsystem")
                    val backupBatteryCount = input.readUnsignedByte()
                    if (backupBatteryCount > MAX_SNAPSHOT_SYSTEMS)
                        throw IOException("Too many backup batteries in ship snapshot")
                    val backupBatteries = List(backupBatteryCount) {
                        val systemId = input.readLong()
                        val timeRemaining = if (input.readBoolean()) input.readFloat() else null
                        if (timeRemaining?.let { !it.isFinite() || it < 0f } == true)
                            throw IOException("Invalid backup battery time remaining")
                        SnapshotBackupBattery(systemId, timeRemaining)
                    }
                    if (backupBatteries.map { it.systemId }.distinct().size != backupBatteries.size)
                        throw IOException("Duplicate backup battery system")
                    val reactorPower = input.readInt()
                    val powerSourceCount = input.readUnsignedByte()
                    if (powerSourceCount > MAX_SNAPSHOT_POWER_SOURCES)
                        throw IOException("Too many power sources in ship snapshot")
                    val powerReserve = List(powerSourceCount) {
                        SnapshotPowerSource(input.readString(), input.readInt())
                    }
                    val blockedReactorPower = input.readInt()
                    val weaponCount = input.readUnsignedByte()
                    if (weaponCount > MAX_SNAPSHOT_WEAPONS)
                        throw IOException("Too many weapons in ship snapshot")
                    val weapons = List(weaponCount) {
                        val weaponSlot = input.readInt()
                        val weaponBlueprintId = input.readString()
                        val weaponPowered = input.readBoolean()
                        val weaponChargeProgress = input.readFloat()
                        val weaponChainCount = input.readInt()
                        val weaponTargetRoomId = input.readLong().takeIf { it != 0L }
                        val weaponAutofire = input.readBoolean()
                        val weaponFiring = input.readBoolean()
                        val weaponFiringProgress = input.readFloat()
                        val weaponExtraCharges = input.readInt()
                        if (weaponExtraCharges < 0)
                            throw IOException("Invalid weapon extra charge count")
                        SnapshotWeapon(
                            weaponSlot,
                            weaponBlueprintId,
                            weaponPowered,
                            weaponChargeProgress,
                            weaponChainCount,
                            weaponTargetRoomId,
                            weaponAutofire,
                            weaponFiring,
                            weaponFiringProgress,
                            weaponExtraCharges,
                        )
                    }
                    val dronePowerCount = input.readUnsignedByte()
                    if (dronePowerCount > MAX_SNAPSHOT_DRONES)
                        throw IOException("Too many drone power states in ship snapshot")
                    val dronePower = List(dronePowerCount) {
                        SnapshotDronePower(input.readInt(), input.readBoolean())
                    }
                    val crewCount = input.readUnsignedShort()
                    if (crewCount > MAX_SNAPSHOT_CREW)
                        throw IOException("Too much crew in ship snapshot")
                    val crew = List(crewCount) {
                        val crewId = input.readLong()
                        val ownerShipId = input.readLong().takeIf { it != 0L }
                        val roomId = input.readInt()
                        val name = input.readString()
                        val race = input.readString()
                        val health = input.readFloat()
                        val dead = input.readBoolean()
                        val pixelX = input.readFloat()
                        val pixelY = input.readFloat()
                        val targetRoomId = input.readInt().takeIf { it >= 0 }
                        val targetX = input.readInt()
                        val targetY = input.readInt()
                        val skillProgress = List(Skill.entries.size) {
                            val progress = input.readFloat()
                            if (!progress.isFinite() || progress !in 0f..1f)
                                throw IOException("Invalid crew skill progress")
                            progress
                        }
                        val animation = input.readCrewAnimation()
                        val mindControlledBySystemId = input.readLong().takeIf { it != 0L }
                        val lockdownCooldown = if (input.readBoolean()) {
                            input.readFloat().also {
                                if (!it.isFinite() || it < 0f)
                                    throw IOException("Invalid crew lockdown cooldown")
                            }
                        } else null
                        SnapshotCrew(
                            crewId,
                            ownerShipId,
                            roomId,
                            name,
                            race,
                            health,
                            dead,
                            pixelX,
                            pixelY,
                            targetRoomId,
                            targetX,
                            targetY,
                            skillProgress,
                            animation,
                            mindControlledBySystemId,
                            lockdownCooldown,
                        )
                    }
                    val projectileCount = input.readUnsignedShort()
                    if (projectileCount > MAX_SNAPSHOT_PROJECTILES)
                        throw IOException("Too many projectiles in ship snapshot")
                    val projectiles = List(projectileCount) {
                        SnapshotProjectile(
                            input.readLong(),
                            SnapshotProjectileVisual.entries.getOrNull(input.readUnsignedByte())
                                ?: throw IOException("Unknown projectile visual"),
                            input.readString(),
                            input.readString(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readBoolean(),
                            input.readFloat(),
                            input.readInt(),
                            input.readString().ifEmpty { null },
                            input.readLong().takeIf { it != 0L },
                            input.readLong().takeIf { it != 0L },
                        )
                    }
                    val droneCount = input.readUnsignedByte()
                    if (droneCount > MAX_SNAPSHOT_DRONES)
                        throw IOException("Too many drones in ship snapshot")
                    val drones = List(droneCount) {
                        SnapshotDrone(
                            input.readLong(),
                            input.readLong(),
                            input.readString(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readBoolean(),
                            input.readBoolean(),
                            input.readBoolean(),
                            input.readBoolean(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            SnapshotDronePathKind.entries.getOrNull(input.readUnsignedByte())
                                ?: throw IOException("Unknown drone path kind"),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                        )
                    }
                    val interiorDroneCount = input.readUnsignedByte()
                    if (interiorDroneCount > MAX_SNAPSHOT_DRONES)
                        throw IOException("Too many interior drones in ship snapshot")
                    val interiorDrones = List(interiorDroneCount) {
                        SnapshotInteriorDrone(
                            input.readLong(),
                            input.readLong().takeIf { it != 0L },
                            input.readString(),
                            input.readString(),
                            input.readInt(),
                            input.readFloat(),
                            input.readBoolean(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readInt().takeIf { it >= 0 },
                            input.readInt(),
                            input.readInt(),
                            input.readBoolean(),
                            input.readBoolean(),
                            input.readFloat(),
                            input.readCrewAnimation(),
                        )
                    }
                    val animationCount = input.readUnsignedByte()
                    if (animationCount > MAX_SNAPSHOT_ANIMATIONS)
                        throw IOException("Too many floating animations in ship snapshot")
                    val floatingAnimations = List(animationCount) {
                        SnapshotFloatingAnimation(
                            input.readLong(),
                            input.readString(),
                            input.readInt(),
                            input.readInt(),
                            input.readFloat(),
                            input.readFloat(),
                        )
                    }
                    val damageTextCount = input.readUnsignedByte()
                    if (damageTextCount > MAX_SNAPSHOT_DAMAGE_TEXTS)
                        throw IOException("Too many damage texts in ship snapshot")
                    val damageTexts = List(damageTextCount) {
                        SnapshotDamageText(
                            input.readLong(),
                            input.readString(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readInt(),
                            input.readInt(),
                            input.readInt(),
                        )
                    }
                    val beamCount = input.readUnsignedByte()
                    if (beamCount > MAX_SNAPSHOT_BEAMS)
                        throw IOException("Too many beams in ship snapshot")
                    val beams = List(beamCount) {
                        SnapshotBeam(
                            input.readLong(),
                            input.readString(),
                            input.readInt(),
                            input.readLong(),
                            input.readInt(),
                            input.readInt(),
                            input.readInt(),
                            input.readInt(),
                            input.readFloat(),
                            input.readInt(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readFloat(),
                            input.readBoolean(),
                            input.readLong().takeIf { it != 0L },
                        )
                    }
                    val superShield = input.readInt()
                    val maxSuperShield = input.readInt()
                    val shieldFlash = input.readFloat()
                    val cloningCrewCount = input.readUnsignedByte()
                    if (cloningCrewCount > MAX_SNAPSHOT_CREW)
                        throw IOException("Too much cloning crew in ship snapshot")
                    val clonebayQueue = List(cloningCrewCount) {
                        SnapshotCloningCrew(
                            input.readLong(),
                            input.readString(),
                            input.readString(),
                            input.readInt(),
                        )
                    }
                    if (clonebayQueue.map { it.id }.distinct().size != clonebayQueue.size)
                        throw IOException("Duplicate cloning crew entity")
                    if (clonebayQueue.any { it.colour < 0 })
                        throw IOException("Invalid cloning crew colour")
                    val clonebayProgress = input.readFloat()
                    val clonebayDyingProgress = input.readFloat()
                    if (!clonebayProgress.isFinite() || clonebayProgress !in 0f..1f ||
                        !clonebayDyingProgress.isFinite() || clonebayDyingProgress !in 0f..1f)
                        throw IOException("Invalid clonebay progress")
                    val usesBossUi = input.readBoolean()
                    SnapshotShip(
                        id, blueprintId, hull, maxHull, hostile, ally, rooms, doors, systems, crew,
                        reactorPower, powerReserve, blockedReactorPower, weapons, ownerSeatId,
                        ftlChargeProgress, ftlReady, canChargeFtl,
                        projectiles, drones, interiorDrones, floatingAnimations, damageTexts, beams,
                        superShield,
                        maxSuperShield,
                        shieldFlash,
                        dronePower = dronePower,
                        escapeTimer = escapeTimer,
                        sensorPower = sensorPower,
                        lifeformScanned = lifeformScanned,
                        systemUpgradeUndo = systemUpgradeUndo,
                        reactorUpgradeUndo = reactorUpgradeUndo,
                        clonebayQueue = clonebayQueue,
                        clonebayProgress = clonebayProgress,
                        clonebayDyingProgress = clonebayDyingProgress,
                        augmentBlueprintIds = augmentBlueprintIds,
                        overflowAugmentBlueprintIds = overflowAugmentBlueprintIds,
                        cargoBlueprintIds = cargoBlueprintIds,
                        droneBlueprintIds = droneBlueprintIds,
                        overflowItemBlueprintIds = overflowItemBlueprintIds,
                        jumpAnimationProgress = jumpAnimationProgress,
                        jumpAnimationArriving = jumpAnimationArriving,
                        backupBatteries = backupBatteries,
                        usesBossUi = usesBossUi,
                        subsystems = subsystems,
                    )
                }
                val campaignMap = if (input.readBoolean()) {
                    val sectorNumber = input.readInt()
                    val sectorType = input.readString()
                    val currentBeaconIndex = input.readInt()
                    val nextFleetZoneX = if (input.readBoolean()) input.readInt() else null
                    val fleetCenterY = input.readInt()
                    val forecastCount = input.readUnsignedByte()
                    if (forecastCount > 60)
                        throw IOException("Too many rebel fleet forecast points")
                    val futureFleetCentersX = List(forecastCount) { input.readInt() }
                    val currentFleetZoneX = if (input.readBoolean()) input.readInt() else null
                    val currentSectorIndex = input.readInt()
                    val sectorCount = input.readUnsignedByte()
                    if (sectorCount > MAX_CAMPAIGN_MAP_SECTORS)
                        throw IOException("Too many sectors in campaign map")
                    val sectorMap = List(sectorCount) {
                        val columnNumber = input.readInt()
                        val columnIndex = input.readInt()
                        if (columnNumber !in 0 until MAX_CAMPAIGN_MAP_SECTORS ||
                            columnIndex !in 0 until MAX_CAMPAIGN_MAP_SECTORS
                        )
                            throw IOException("Invalid campaign sector position")
                        val typeName = input.readString()
                        val sectorClass = CampaignSectorClass.entries.getOrNull(input.readUnsignedByte())
                            ?: throw IOException("Unknown campaign sector class")
                        val linkCount = input.readUnsignedByte()
                        if (linkCount > MAX_CAMPAIGN_SECTOR_LINKS)
                            throw IOException("Too many campaign sector connections")
                        val nextSectors = List(linkCount) { input.readInt() }
                        CampaignMapSector(
                            columnNumber,
                            columnIndex,
                            typeName,
                            sectorClass,
                            nextSectors,
                            input.readBoolean(),
                        )
                    }
                    if (currentSectorIndex !in sectorMap.indices)
                        throw IOException("Invalid current campaign sector")
                    if (sectorMap.map { it.columnNumber to it.columnIndex }.distinct().size != sectorMap.size)
                        throw IOException("Duplicate campaign sector")
                    if (sectorMap.any { sector -> sector.nextSectors.any { it !in sectorMap.indices } })
                        throw IOException("Invalid campaign sector connection")
                    val beaconCount = input.readUnsignedByte()
                    if (beaconCount > MAX_CAMPAIGN_MAP_BEACONS)
                        throw IOException("Too many beacons in campaign map")
                    val beacons = List(beaconCount) {
                        val index = input.readInt()
                        val x = input.readInt()
                        val y = input.readInt()
                        val state = CampaignBeaconState.entries.getOrNull(input.readUnsignedByte())
                            ?: throw IOException("Unknown campaign beacon state")
                        val isExit = input.readBoolean()
                        val neighbourCount = input.readUnsignedByte()
                        if (neighbourCount > MAX_CAMPAIGN_MAP_BEACONS)
                            throw IOException("Too many campaign map connections")
                        val neighbours = List(neighbourCount) { input.readInt() }
                        val choiceId = input.readString().ifEmpty { null }
                        val hasQuest = input.readBoolean()
                        val hasStore = input.readBoolean()
                        val nebulaType = if (input.readBoolean()) {
                            val environmentType = SnapshotEnvironmentType.entries.getOrNull(input.readUnsignedByte())
                                ?: throw IOException("Unknown campaign beacon nebula type")
                            if (!environmentType.isNebula)
                                throw IOException("Invalid campaign beacon nebula type")
                            environmentType
                        } else null
                        val basicInfoVisible = input.readBoolean()
                        val advancedInfoVisible = input.readBoolean()
                        val deceptive = input.readBoolean()
                        val shipVisible = input.readBoolean()
                        val hazardIcon = CampaignBeaconHazardIcon.entries.getOrNull(input.readUnsignedByte())
                            ?: throw IOException("Unknown campaign beacon hazard icon")
                        val willBeOvertaken = input.readBoolean()
                        val distressBeacon = input.readBoolean()
                        val lastStandRepair = input.readBoolean()
                        val isBase = input.readBoolean()
                        val hasAntiShipBattery = input.readBoolean()
                        val environmentTypeCount = input.readUnsignedByte()
                        if (environmentTypeCount > MAX_ENVIRONMENT_TYPES)
                            throw IOException("Too many campaign beacon environments")
                        val environmentTypes = List(environmentTypeCount) {
                            SnapshotEnvironmentType.entries.getOrNull(input.readUnsignedByte())
                                ?: throw IOException("Unknown campaign beacon environment type")
                        }
                        val chorusHeld = input.readBoolean()
                        CampaignMapBeacon(
                            index, x, y, state, isExit, neighbours,
                            choiceId,
                            hasQuest,
                            hasStore,
                            nebulaType,
                            basicInfoVisible,
                            advancedInfoVisible,
                            deceptive,
                            shipVisible,
                            hazardIcon,
                            willBeOvertaken,
                            distressBeacon,
                            lastStandRepair,
                            isBase,
                            hasAntiShipBattery,
                            environmentTypes,
                            chorusHeld,
                        )
                    }
                    val bossCount = input.readUnsignedByte()
                    if (bossCount > MAX_CAMPAIGN_MAP_BOSSES)
                        throw IOException("Too many bosses in campaign map")
                    val bosses = List(bossCount) {
                        CampaignMapBoss(
                            input.readInt().takeIf { it >= 0 },
                            input.readInt().takeIf { it >= 0 },
                            input.readBoolean(),
                        )
                    }
                    if (bosses.any { boss ->
                            listOf(boss.beaconIndex, boss.nextBeaconIndex).any { it != null && it !in beacons.indices }
                        })
                        throw IOException("Invalid campaign boss beacon")
                    val fleetOutOfFuel = input.readBoolean()
                    val distressBeaconOn = input.readBoolean()
                    CampaignMapSnapshot(
                        sectorNumber,
                        sectorType,
                        currentBeaconIndex,
                        beacons,
                        nextFleetZoneX,
                        fleetCenterY,
                        futureFleetCentersX,
                        currentFleetZoneX,
                        sectorMap,
                        currentSectorIndex,
                        bosses,
                        fleetOutOfFuel = fleetOutOfFuel,
                        distressBeaconOn = distressBeaconOn,
                    )
                } else null
                val environment = input.readEnvironment()
                val musicTrackTitle = if (input.readBoolean()) input.readString() else null
                val musicDanger = input.readBoolean()
                CoopMessage.BattleSnapshot(
                    gameId, encounterId, tick, revision, phase, ships, campaignMap,
                    environment = environment,
                    musicTrackTitle = musicTrackTitle,
                    musicDanger = musicDanger,
                )
            }
            44 -> {
                val ballotId = input.readLong()
                val kind = CampaignBallotKind.entries.getOrNull(input.readUnsignedByte())
                    ?: throw IOException("Unknown campaign ballot kind")
                val revision = input.readLong()
                val eligibleCount = input.readUnsignedByte()
                if (eligibleCount > MAX_SEATS)
                    throw IOException("Too many eligible campaign voters")
                val eligible = List(eligibleCount) { input.readInt() }
                val choiceCount = input.readUnsignedByte()
                if (choiceCount > MAX_CAMPAIGN_CHOICES)
                    throw IOException("Too many campaign choices")
                val choices = List(choiceCount) {
                    CampaignChoice(input.readString(), input.readString(), input.readInt(), input.readInt())
                }
                val voteCount = input.readUnsignedByte()
                if (voteCount > MAX_SEATS)
                    throw IOException("Too many campaign votes")
                val votes = linkedMapOf<Int, String>()
                repeat(voteCount) {
                    val seatId = input.readInt()
                    if (seatId !in 1..MAX_SEATS || votes.put(seatId, input.readString()) != null)
                        throw IOException("Invalid campaign voter")
                }
                val resolved = input.readString().ifEmpty { null }
                CoopMessage.CampaignBallotState(
                    ballotId,
                    kind,
                    revision,
                    eligible,
                    choices,
                    votes,
                    resolved,
                    input.readLong(),
                )
            }
            45 -> CoopMessage.CampaignVoteResult(
                input.readLong(),
                input.readBoolean(),
                input.readString(),
                input.readLong(),
                input.readString().ifEmpty { null },
            )
            46 -> {
                val open = input.readBoolean()
                val revision = input.readLong()
                val eventId = input.readString()
                val text = input.readString()
                val extraText = input.readString()
                val rewards = if (input.readBoolean()) input.readEventReward() else null
                val choiceCount = input.readUnsignedByte()
                if (choiceCount > MAX_EVENT_CHOICES)
                    throw IOException("Too many event choices")
                val choices = List(choiceCount) {
                    EventChoicePresentation(
                        input.readString(),
                        input.readString(),
                        input.readBoolean(),
                        input.readBoolean(),
                        input.readEventReward(),
                    )
                }
                CoopMessage.CampaignEventState(
                    CampaignEventPresentation(open, revision, eventId, text, extraText, rewards, choices, input.readBoolean()),
                )
            }
            47 -> {
                val beaconId = input.readString()
                val revision = input.readLong()
                val resourceCount = input.readUnsignedByte()
                if (resourceCount > 4)
                    throw IOException("Too many store resources")
                val resources = linkedMapOf<String, Int>()
                repeat(resourceCount) {
                    val resource = input.readString()
                    if (resources.put(resource, input.readInt()) != null)
                        throw IOException("Duplicate store resource")
                }
                val offerCount = input.readUnsignedByte()
                if (offerCount > StoreOfferKind.entries.size)
                    throw IOException("Too many store offer groups")
                val offers = linkedMapOf<StoreOfferKind, List<String>>()
                repeat(offerCount) {
                    val kind = StoreOfferKind.entries.getOrNull(input.readUnsignedByte())
                        ?: throw IOException("Unknown store offer kind")
                    val slotCount = input.readUnsignedByte()
                    if (slotCount > MAX_STORE_SLOTS || offers.containsKey(kind))
                        throw IOException("Invalid store offer slots")
                    offers[kind] = List(slotCount) { input.readString() }
                }
                val freeDroneCount = input.readUnsignedByte()
                if (freeDroneCount > MAX_STORE_SLOTS)
                    throw IOException("Invalid store free drones")
                val freeDroneIds = linkedMapOf<Int, String>()
                repeat(freeDroneCount) {
                    val slot = input.readUnsignedByte()
                    val droneId = input.readString()
                    if (slot >= MAX_STORE_SLOTS || droneId.isEmpty() || freeDroneIds.put(slot, droneId) != null)
                        throw IOException("Invalid store free drones")
                }
                val crewCount = input.readUnsignedByte()
                if (crewCount > MAX_STORE_SLOTS)
                    throw IOException("Invalid store crew slots")
                val crewOffers = List<StoreCrewOffer?>(crewCount) {
                    if (!input.readBoolean())
                        return@List null
                    val raceBlueprintId = input.readString()
                    val name = input.readString()
                    val colour = input.readInt()
                    if (colour < 0)
                        throw IOException("Invalid store crew colour")
                    val skillProgress = List(Skill.entries.size) {
                        val progress = input.readFloat()
                        if (!progress.isFinite() || progress !in 0f..1f)
                            throw IOException("Invalid store crew skill progress")
                        progress
                    }
                    StoreCrewOffer(raceBlueprintId, name, colour, skillProgress)
                }
                val sectionCount = input.readUnsignedByte()
                if (sectionCount > MAX_STORE_SECTIONS)
                    throw IOException("Too many store sections")
                val sections = List(sectionCount) {
                    StoreOfferKind.entries.getOrNull(input.readUnsignedByte())
                        ?: throw IOException("Unknown store section")
                }
                if (StoreOfferKind.RESOURCE in sections)
                    throw IOException("Invalid store sections")
                CoopMessage.StoreInventoryState(
                    beaconId, revision, resources, offers, freeDroneIds, crewOffers, sections, input.readUnsignedByte(),
                )
            }
            48 -> CoopMessage.StoreTransactionResult(
                input.readLong(),
                input.readBoolean(),
                input.readString(),
                input.readLong(),
                input.readInt(),
            )
            49 -> {
                val revision = input.readLong()
                val count = input.readUnsignedByte()
                if (count > MAX_SEATS)
                    throw IOException("Too many fleet resource records")
                val seats = List(count) {
                    val seatId = input.readInt()
                    if (seatId !in 1..MAX_SEATS)
                        throw IOException("Invalid resource seat")
                    SeatResources(
                        seatId,
                        input.readInt(),
                        input.readInt(),
                        input.readInt(),
                        input.readInt(),
                    )
                }
                if (seats.map { it.seatId }.distinct().size != seats.size)
                    throw IOException("Duplicate resource seat")
                CoopMessage.FleetResourcesState(revision, seats)
            }
            50 -> CoopMessage.CheckpointNotice(input.readLong(), input.readString())
            51 -> CoopMessage.LeaveGameResult(
                input.readBoolean(),
                input.readBoolean(),
                input.readString(),
                input.readString(),
            )
            52 -> CoopMessage.SessionEnded(input.readString(), input.readString())
            53 -> CoopMessage.SeatDeparted(input.readInt(), input.readString())
            54 -> CoopMessage.GameRestarted(input.readString(), input.readLong(), input.readLong())
            59 -> {
                val outcome = CoopGameOutcome.entries.getOrNull(input.readUnsignedByte())
                    ?: throw IOException("Unknown game outcome")
                val count = input.readUnsignedByte()
                if (count > MAX_SEATS)
                    throw IOException("Too many player scores")
                CoopMessage.GameFinished(
                    outcome,
                    List(count) {
                        CoopPlayerScore(
                            input.readInt(),
                            input.readString(),
                            input.readInt(),
                            input.readInt(),
                            input.readInt(),
                        )
                    },
                )
            }
            55 -> CoopMessage.ShipJumpedAway(input.readLong(), input.readLong())
            56 -> CoopMessage.PlayerPing(
                input.readInt().also { if (it !in 1..MAX_SEATS) throw IOException("Invalid ping seat") },
                input.readString(),
                input.readPingSurface(),
                input.readPingCoordinate(),
                input.readPingCoordinate(),
                input.readPingColour(),
            )
            57 -> CoopMessage.PlayerColour(
                input.readInt().also { if (it !in 1..MAX_SEATS) throw IOException("Invalid colour seat") },
                input.readPingColour(),
            )
            58 -> CoopMessage.PersonalEventChoiceResult(
                input.readBoolean(),
                input.readString(),
                input.readLong(),
            )
            37 -> CoopMessage.SeatReserved(input.readInt(), input.readLong())
            38 -> CoopMessage.SeatReclaimed(input.readString(), input.readInt(), input.readString())
            39 -> {
                val paused = input.readBoolean()
                val owner = input.readInt()
                CoopMessage.PauseState(paused, owner.takeIf { it != 0 }, input.readBoolean(), input.readLong())
            }
            42 -> {
                val count = input.readUnsignedByte()
                if (count > MAX_SEATS)
                    throw IOException("Too many voters in reconnect vote")
                val eligible = List(count) { input.readInt() }
                CoopMessage.ReconnectVoteState(
                    eligible,
                    input.readUnsignedByte(),
                    input.readUnsignedByte(),
                    input.readBoolean(),
                    input.readBoolean(),
                    input.readLong(),
                )
            }
            40 -> CoopMessage.CommandResult(
                input.readLong(), input.readBoolean(), input.readLong(), input.readLong(), input.readString()
            )
            41 -> CoopMessage.Error(input.readString(), input.readString())
            else -> throw IOException("Unknown message type: $type")
        }
        if (input.available() != 0)
            throw IOException("Trailing bytes in message")
        return message
    }

    private fun DataOutputStream.writePingCoordinates(x: Float, y: Float) {
        require(x.isFinite() && x in 0f..1f)
        require(y.isFinite() && y in 0f..1f)
        writeFloat(x)
        writeFloat(y)
    }

    private fun DataOutputStream.writePingColour(rgb: Int) {
        require(rgb in 0..0xFFFFFF)
        writeInt(rgb)
    }

    private fun DataInputStream.readPingSurface(): CoopPingSurface =
        CoopPingSurface.entries.getOrNull(readUnsignedByte())
            ?: throw IOException("Unknown ping surface")

    private fun DataInputStream.readPingColour(): Int {
        val rgb = readInt()
        if (rgb !in 0..0xFFFFFF)
            throw IOException("Invalid ping colour")
        return rgb
    }

    private fun DataInputStream.readPingCoordinate(): Float {
        val value = readFloat()
        if (!value.isFinite() || value !in 0f..1f)
            throw IOException("Invalid ping coordinate")
        return value
    }

    private fun DataOutputStream.writeCrewAnimation(animation: SnapshotCrewAnimation) {
        require(animation.speed.isFinite() && animation.speed > 0f)
        require(animation.duration.isFinite() && animation.duration > 0f)
        require(animation.revision >= 0)
        require(animation.fireSlot >= -1)
        require(animation.stunTime.isFinite() && animation.stunTime >= 0f)
        writeByte(animation.action.ordinal)
        writeString(animation.animationId)
        writeBoolean(animation.loop)
        writeBoolean(animation.backwards)
        writeBoolean(animation.paused)
        writeBoolean(animation.punching)
        writeBoolean(animation.sharesHostileCell)
        writeFloat(animation.speed)
        writeFloat(animation.duration)
        writeInt(animation.revision)
        writeInt(animation.fireSlot)
        writeFloat(animation.stunTime)
    }

    private fun DataInputStream.readCrewAnimation(): SnapshotCrewAnimation {
        val action = SnapshotCrewAction.entries.getOrNull(readUnsignedByte())
            ?: throw IOException("Unknown crew animation action")
        val animationId = readString()
        val loop = readBoolean()
        val backwards = readBoolean()
        val paused = readBoolean()
        val punching = readBoolean()
        val sharesHostileCell = readBoolean()
        val speed = readFloat()
        val duration = readFloat()
        val revision = readInt()
        val fireSlot = readInt()
        val stunTime = readFloat()
        if (!speed.isFinite() || speed <= 0f || !duration.isFinite() || duration <= 0f)
            throw IOException("Invalid crew animation playback")
        if (revision < 0 || fireSlot < -1 || !stunTime.isFinite() || stunTime < 0f)
            throw IOException("Invalid crew animation state")
        return SnapshotCrewAnimation(
            action,
            animationId,
            loop,
            backwards,
            paused,
            speed,
            duration,
            revision,
            punching,
            sharesHostileCell,
            fireSlot,
            stunTime,
        )
    }

    private fun DataOutputStream.writeEnvironment(environment: SnapshotEnvironment?) {
        writeBoolean(environment != null)
        if (environment == null)
            return
        require(environment.types.size in 1..MAX_ENVIRONMENT_TYPES)
        require(environment.fleetShips.size <= MAX_ENVIRONMENT_SHIPS)
        require(environment.nebulaClouds.size <= MAX_ENVIRONMENT_CLOUDS)

        writeByte(environment.types.size)
        environment.types.forEach { writeByte(it.ordinal) }
        writeOptionalString(environment.backgroundPath)
        writeOptionalString(environment.planetPath)
        writeOptionalString(environment.columnBackdropPath)
        writeByte(environment.fleetShips.size)
        environment.fleetShips.forEach { ship ->
            writeString(ship.imagePath)
            writeInt(ship.gridX)
            writeInt(ship.gridY)
            writeFloat(ship.offsetX)
            writeFloat(ship.offsetY)
        }

        writeBoolean(environment.asteroid != null)
        environment.asteroid?.let { writeFloat(it.animationTime) }
        writeBoolean(environment.sun != null)
        environment.sun?.let {
            writeFloat(it.time)
            writeFloat(it.nextFlareTime)
            writeFloat(it.lastFlareTime)
        }
        writeBoolean(environment.pulsar != null)
        environment.pulsar?.let {
            writeFloat(it.animationTime)
            writeFloat(it.timeToPulse)
            writeBoolean(it.pulseTimer != null)
            it.pulseTimer?.let { pulseTimer -> writeFloat(pulseTimer) }
        }

        writeByte(environment.nebulaClouds.size)
        environment.nebulaClouds.forEach { cloud ->
            writeInt(cloud.x)
            writeInt(cloud.y)
            writeFloat(cloud.alpha)
            writeFloat(cloud.scale)
            writeBoolean(cloud.fadingIn)
            writeBoolean(cloud.replaced)
            writeFloat(cloud.nextLightning)
            writeFloat(cloud.lightningTimer)
            writeFloat(cloud.lightningRotation)
            writeFloat(cloud.replaceThreshold)
        }

        writeBoolean(environment.antiShipBattery != null)
        environment.antiShipBattery?.let {
            writeByte(it.target.ordinal)
            writeFloat(it.timeToShot)
            writeBoolean(it.nextAtPlayer)
        }
    }

    private fun DataInputStream.readEnvironment(): SnapshotEnvironment? {
        if (!readBoolean())
            return null
        val typeCount = readUnsignedByte()
        if (typeCount !in 1..MAX_ENVIRONMENT_TYPES)
            throw IOException("Invalid environment type count")
        val types = List(typeCount) {
            SnapshotEnvironmentType.entries.getOrNull(readUnsignedByte())
                ?: throw IOException("Unknown environment type")
        }
        val backgroundPath = readOptionalString()
        val planetPath = readOptionalString()
        val columnBackdropPath = readOptionalString()
        val fleetShipCount = readUnsignedByte()
        if (fleetShipCount > MAX_ENVIRONMENT_SHIPS)
            throw IOException("Too many environment ships")
        val fleetShips = List(fleetShipCount) {
            SnapshotEnvironmentShip(readString(), readInt(), readInt(), readFloat(), readFloat())
        }

        val asteroid = if (readBoolean()) SnapshotAsteroidEnvironment(readFloat()) else null
        val sun = if (readBoolean()) {
            SnapshotSunEnvironment(readFloat(), readFloat(), readFloat())
        } else null
        val pulsar = if (readBoolean()) {
            SnapshotPulsarEnvironment(
                readFloat(),
                readFloat(),
                if (readBoolean()) readFloat() else null,
            )
        } else null

        val cloudCount = readUnsignedByte()
        if (cloudCount > MAX_ENVIRONMENT_CLOUDS)
            throw IOException("Too many nebula clouds")
        val clouds = List(cloudCount) {
            SnapshotEnvironmentCloud(
                readInt(),
                readInt(),
                readFloat(),
                readFloat(),
                readBoolean(),
                readBoolean(),
                readFloat(),
                readFloat(),
                readFloat(),
                readFloat(),
            )
        }

        val antiShipBattery = if (readBoolean()) {
            SnapshotAntiShipBattery(
                SnapshotAntiShipBatteryTarget.entries.getOrNull(readUnsignedByte())
                    ?: throw IOException("Unknown anti-ship battery target"),
                readFloat(),
                readBoolean(),
            )
        } else null

        return SnapshotEnvironment(
            types,
            backgroundPath,
            planetPath,
            columnBackdropPath,
            fleetShips,
            asteroid,
            sun,
            pulsar,
            clouds,
            antiShipBattery,
        )
    }

    private fun DataOutputStream.writeOptionalString(value: String?) {
        writeBoolean(value != null)
        value?.let { writeString(it) }
    }

    private fun DataInputStream.readOptionalString(): String? =
        if (readBoolean()) readString() else null

    private fun DataOutputStream.writeEventReward(reward: EventRewardSummary) {
        require(
            listOf(
                reward.itemBlueprintIds.size,
                reward.crew.size,
                reward.lostCrewNames.size,
                reward.intruders.size,
                reward.damage.size,
                reward.upgrades.size,
            ).all { it <= MAX_EVENT_REWARDS },
        )
        writeInt(reward.fuel)
        writeInt(reward.missiles)
        writeInt(reward.droneParts)
        writeInt(reward.scrap)
        writeByte(reward.itemBlueprintIds.size)
        reward.itemBlueprintIds.forEach { writeString(it) }
        writeByte(reward.crew.size)
        reward.crew.forEach {
            writeString(it.raceBlueprintId)
            writeString(it.name)
        }
        writeByte(reward.lostCrewNames.size)
        reward.lostCrewNames.forEach { writeString(it) }
        writeByte(reward.intruders.size)
        reward.intruders.forEach {
            writeString(it.raceBlueprintId)
            writeString(it.name)
        }
        writeByte(reward.damage.size)
        reward.damage.forEach {
            writeInt(it.amount)
            writeBoolean(it.system != null)
            it.system?.let { system -> writeString(system) }
            writeBoolean(it.fire)
            writeBoolean(it.breach)
        }
        writeByte(reward.upgrades.size)
        reward.upgrades.forEach {
            writeString(it.system)
            writeInt(it.amount)
        }
        writeInt(reward.pursuitChange)
    }

    private fun DataInputStream.readEventReward(): EventRewardSummary {
        val fuel = readInt()
        val missiles = readInt()
        val droneParts = readInt()
        val scrap = readInt()
        val items = List(readEventRewardCount()) { readString() }
        val crew = List(readEventRewardCount()) { EventCrewReward(readString(), readString()) }
        val lostCrew = List(readEventRewardCount()) { readString() }
        val intruders = List(readEventRewardCount()) { EventCrewReward(readString(), readString()) }
        val damage = List(readEventRewardCount()) {
            val amount = readInt()
            val system = if (readBoolean()) readString() else null
            EventDamageReward(amount, system, readBoolean(), readBoolean())
        }
        val upgrades = List(readEventRewardCount()) { EventSystemUpgradeReward(readString(), readInt()) }
        return EventRewardSummary(fuel, missiles, droneParts, scrap, items, crew, lostCrew, intruders, damage, upgrades, readInt())
    }

    private fun DataInputStream.readEventRewardCount(): Int =
        readUnsignedByte().also {
            if (it > MAX_EVENT_REWARDS)
                throw IOException("Too many event reward entries")
        }

    private fun DataOutputStream.writeString(value: String) {
        val bytes = value.toByteArray(Charsets.UTF_8)
        if (bytes.size > MAX_STRING_BYTES)
            throw IOException("String exceeds $MAX_STRING_BYTES bytes")
        writeShort(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readString(): String {
        val size = readUnsignedShort()
        if (size > MAX_STRING_BYTES)
            throw IOException("String exceeds $MAX_STRING_BYTES bytes")
        val bytes = ByteArray(size)
        readFully(bytes)
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
                .toString()
        } catch (exception: java.nio.charset.CharacterCodingException) {
            throw IOException("Invalid UTF-8 in message string", exception)
        }
    }
}
