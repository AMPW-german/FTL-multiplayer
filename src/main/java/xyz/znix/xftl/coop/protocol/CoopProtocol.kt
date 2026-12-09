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

const val COOP_PROTOCOL_VERSION = 17
const val COOP_TARGET_AUTOFIRE_FLAG = 1L shl 62
const val MAX_FRAME_BYTES = 256 * 1024
private const val MAX_STRING_BYTES = 4096
private const val MAX_SEATS = 3
private const val MAX_SNAPSHOT_SHIPS = 6
private const val MAX_SNAPSHOT_ROOMS = 64
private const val MAX_SNAPSHOT_DOORS = 128
private const val MAX_SNAPSHOT_SYSTEMS = 64
private const val MAX_SNAPSHOT_CREW = 128
private const val MAX_SNAPSHOT_WEAPONS = 16
private const val MAX_SNAPSHOT_PROJECTILES = 192
private const val MAX_SNAPSHOT_DRONES = 96
private const val MAX_SNAPSHOT_ANIMATIONS = 96
private const val MAX_SNAPSHOT_DAMAGE_TEXTS = 96
private const val MAX_SNAPSHOT_BEAMS = 32
private const val MAX_SNAPSHOT_CELL_EFFECTS = 64
private const val MAX_CAMPAIGN_CHOICES = 64
private const val MAX_CAMPAIGN_MAP_BEACONS = 64
private const val MAX_EVENT_CHOICES = 32
private const val MAX_EVENT_REWARDS = 128
private const val MAX_STORE_SLOTS = 24
private const val MAX_GIFT_ITEMS = 24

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
    SET_DOOR_OPEN,
    SAVE_CREW_POSITIONS,
    RETURN_CREW_POSITIONS,
}

enum class CoopDifficulty {
    EASY,
    NORMAL,
    HARD,
    INSANE,
}

data class LobbySeat(
    val seatId: Int,
    val playerName: String,
    val connected: Boolean,
    val shipBlueprintId: String = "PLAYER_SHIP_HARD",
    val ready: Boolean = false,
)
data class SnapshotCellEffect(val slot: Int, val health: Float)
data class SnapshotRoom(
    val id: Long,
    val localRoomId: Int,
    val systemId: Long?,
    val oxygen: Float = 1f,
    val fires: List<SnapshotCellEffect> = emptyList(),
    val breaches: List<SnapshotCellEffect> = emptyList(),
)
data class SnapshotDoor(
    val id: Long,
    val x: Int,
    val y: Int,
    val vertical: Boolean,
    val leftLocalRoomId: Int?,
    val rightLocalRoomId: Int?,
    val open: Boolean,
)
data class SnapshotSystem(
    val id: Long,
    val name: String,
    val selectedPower: Int,
    val maximumPower: Int,
    val activeShieldLayers: Int? = null,
    val shieldRechargeTimer: Float? = null,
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
)
data class SnapshotWeapon(
    val slot: Int,
    val powered: Boolean,
    val chargeProgress: Float,
    val targetRoomId: Long?,
    val autofire: Boolean,
    val firing: Boolean = false,
    val firingProgress: Float = 0f,
)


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
    val scale: Int,
    val copyIndex: Int,
    val movementSpeed: Float = 80f,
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
    val copyIndex: Int,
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
)
data class SeatResources(
    val seatId: Int,
    val fuel: Int,
    val missiles: Int,
    val droneParts: Int,
    val scrap: Int,
)
data class GiftedBlueprint(val slot: Int, val blueprintId: String)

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

data class CampaignMapBeacon(
    val index: Int,
    val x: Int,
    val y: Int,
    val state: CampaignBeaconState,
    val isExit: Boolean,
    val neighbours: List<Int>,
    val choiceId: String?,
)

data class CampaignMapSnapshot(
    val sectorNumber: Int,
    val sectorType: String,
    val currentBeaconIndex: Int,
    val beacons: List<CampaignMapBeacon>,
    val nextFleetZoneX: Int? = null,
    val fleetCenterY: Int = 0,
    val futureFleetCentersX: List<Int> = emptyList(),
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
)

sealed interface CoopMessage {
    data class Hello(val protocolVersion: Int, val buildVersion: String, val gameplayFingerprint: String) : CoopMessage
    data class CreateLobby(val playerName: String) : CoopMessage
    data class JoinLobby(val inviteCode: String, val playerName: String) : CoopMessage
    data class SelectHull(val shipBlueprintId: String) : CoopMessage
    data class SetReady(val ready: Boolean) : CoopMessage
    data class SetDifficulty(val difficulty: CoopDifficulty) : CoopMessage
    data class CampaignVote(val ballotId: Long, val expectedRevision: Long, val choiceId: String) : CoopMessage
    data object RequestStoreInventory : CoopMessage
    data class StorePurchase(
        val actionId: Long,
        val expectedRevision: Long,
        val kind: StoreOfferKind,
        val slot: Int,
        val itemId: String,
        val units: Int = 1,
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
    data object StartLobby : CoopMessage
    data class Reconnect(val gameId: String, val seatId: Int, val credential: String) : CoopMessage
    data class RestoreSeatClaim(val gameId: String, val playerName: String) : CoopMessage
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
    ) : CoopMessage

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
    ) : CoopMessage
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
        val freeDroneId: String?,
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
    data class SeatReserved(val seatId: Int, val reconnectDeadlineMillis: Long) : CoopMessage
    data class SeatReclaimed(val seatId: Int, val reconnectCredential: String) : CoopMessage
    data class CheckpointNotice(val committedRevision: Long, val notice: String) : CoopMessage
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
                }
                is CoopMessage.JoinLobby -> {
                    out.writeByte(3)
                    out.writeString(message.inviteCode)
                    out.writeString(message.playerName)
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
                        require(ship.projectiles.size <= MAX_SNAPSHOT_PROJECTILES)
                        require(ship.drones.size <= MAX_SNAPSHOT_DRONES)
                        require(ship.interiorDrones.size <= MAX_SNAPSHOT_DRONES)
                        require(ship.floatingAnimations.size <= MAX_SNAPSHOT_ANIMATIONS)
                        require(ship.damageTexts.size <= MAX_SNAPSHOT_DAMAGE_TEXTS)
                        require(ship.beams.size <= MAX_SNAPSHOT_BEAMS)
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
                        out.writeShort(ship.rooms.size)
                        ship.rooms.forEach { room ->
                            require(room.fires.size <= MAX_SNAPSHOT_CELL_EFFECTS)
                            require(room.breaches.size <= MAX_SNAPSHOT_CELL_EFFECTS)
                            out.writeLong(room.id)
                            out.writeInt(room.localRoomId)
                            out.writeLong(room.systemId ?: 0L)
                            out.writeFloat(room.oxygen)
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
                        }
                        out.writeShort(ship.systems.size)
                        ship.systems.forEach { system ->
                            out.writeLong(system.id)
                            out.writeString(system.name)
                            out.writeInt(system.selectedPower)
                            out.writeInt(system.maximumPower)
                            out.writeBoolean(system.activeShieldLayers != null)
                            system.activeShieldLayers?.let(out::writeInt)
                            out.writeBoolean(system.shieldRechargeTimer != null)
                            system.shieldRechargeTimer?.let(out::writeFloat)
                        }
                        out.writeInt(ship.reactorPower)
                        out.writeByte(ship.weapons.size)
                        ship.weapons.forEach { weapon ->
                            out.writeInt(weapon.slot)
                            out.writeBoolean(weapon.powered)
                            out.writeFloat(weapon.chargeProgress)
                            out.writeLong(weapon.targetRoomId ?: 0L)
                            out.writeBoolean(weapon.autofire)
                            out.writeBoolean(weapon.firing)
                            out.writeFloat(weapon.firingProgress)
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
                            out.writeInt(drone.copyIndex)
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
                            out.writeInt(drone.scale)
                            out.writeInt(drone.copyIndex)
                            out.writeFloat(drone.movementSpeed)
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
                        }
                        out.writeInt(ship.superShield)
                        out.writeInt(ship.maxSuperShield)
                        out.writeFloat(ship.shieldFlash)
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
                        }
                    }
                }
                is CoopMessage.SeatReserved -> {
                    out.writeByte(37)
                    out.writeInt(message.seatId)
                    out.writeLong(message.reconnectDeadlineMillis)
                }
                is CoopMessage.SeatReclaimed -> {
                    out.writeByte(38)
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
                    out.writeString(message.freeDroneId ?: "")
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
            2 -> CoopMessage.CreateLobby(input.readString())
            3 -> CoopMessage.JoinLobby(input.readString(), input.readString())
            11 -> CoopMessage.SelectHull(input.readString())
            12 -> CoopMessage.SetReady(input.readBoolean())
            13 -> CoopMessage.SetDifficulty(
                CoopDifficulty.entries.getOrNull(input.readUnsignedByte())
                    ?: throw IOException("Unknown difficulty"),
            )
            14 -> CoopMessage.CampaignVote(input.readLong(), input.readLong(), input.readString())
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
                    GiftedBlueprint(input.readInt(), input.readString())
                }
                val crewCount = input.readUnsignedByte()
                if (crewCount > MAX_GIFT_ITEMS)
                    throw IOException("Too many gifted crew")
                val crewIds = List(crewCount) { input.readLong() }
                CoopMessage.FleetGift(
                    actionId, revision, recipient, fuel, missiles, droneParts, scrap, blueprints, crewIds,
                )
            }
            18 -> CoopMessage.RestoreSeatClaim(input.readString(), input.readString())
            4 -> CoopMessage.StartLobby
            5 -> CoopMessage.Reconnect(input.readString(), input.readInt(), input.readString())
            6 -> CoopMessage.RequestPause
            7 -> CoopMessage.ReleasePause
            8 -> CoopMessage.PauseVote(input.readBoolean())
            10 -> CoopMessage.ReconnectVote(input.readBoolean())
            9 -> CoopMessage.Command(
                input.readLong(), input.readLong(), input.readLong(), input.readLong(),
                CoopCommandKind.entries.getOrNull(input.readUnsignedByte())
                    ?: throw IOException("Unknown command kind"),
                input.readLong()
            )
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
                    val roomCount = input.readUnsignedShort()
                    if (roomCount > MAX_SNAPSHOT_ROOMS)
                        throw IOException("Too many rooms in ship snapshot")
                    val rooms = List(roomCount) {
                        val roomId = input.readLong()
                        val localRoomId = input.readInt()
                        val systemId = input.readLong().takeIf { it != 0L }
                        val oxygen = input.readFloat()
                        val fireCount = input.readUnsignedByte()
                        if (fireCount > MAX_SNAPSHOT_CELL_EFFECTS)
                            throw IOException("Too many fires in room snapshot")
                        val fires = List(fireCount) { SnapshotCellEffect(input.readInt(), input.readFloat()) }
                        val breachCount = input.readUnsignedByte()
                        if (breachCount > MAX_SNAPSHOT_CELL_EFFECTS)
                            throw IOException("Too many breaches in room snapshot")
                        val breaches = List(breachCount) { SnapshotCellEffect(input.readInt(), input.readFloat()) }
                        SnapshotRoom(roomId, localRoomId, systemId, oxygen, fires, breaches)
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
                        val activeShieldLayers = if (input.readBoolean()) input.readInt() else null
                        val shieldRechargeTimer = if (input.readBoolean()) input.readFloat() else null
                        SnapshotSystem(systemId, name, selectedPower, maximumPower, activeShieldLayers, shieldRechargeTimer)
                    }
                    val reactorPower = input.readInt()
                    val weaponCount = input.readUnsignedByte()
                    if (weaponCount > MAX_SNAPSHOT_WEAPONS)
                        throw IOException("Too many weapons in ship snapshot")
                    val weapons = List(weaponCount) {
                        SnapshotWeapon(
                            input.readInt(),
                            input.readBoolean(),
                            input.readFloat(),
                            input.readLong().takeIf { it != 0L },
                            input.readBoolean(),
                            input.readBoolean(),
                            input.readFloat(),
                        )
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
                            input.readInt(),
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
                            input.readInt(),
                            input.readInt(),
                            input.readFloat(),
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
                        )
                    }
                    SnapshotShip(
                        id, blueprintId, hull, maxHull, hostile, ally, rooms, doors, systems, crew,
                        reactorPower, weapons, ownerSeatId, ftlChargeProgress, ftlReady, canChargeFtl,
                        projectiles, drones, interiorDrones, floatingAnimations, damageTexts, beams,
                        input.readInt(),
                        input.readInt(),
                        input.readFloat(),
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
                        CampaignMapBeacon(
                            index, x, y, state, isExit, neighbours,
                            input.readString().ifEmpty { null },
                        )
                    }
                    CampaignMapSnapshot(sectorNumber, sectorType, currentBeaconIndex, beacons, nextFleetZoneX, fleetCenterY, futureFleetCentersX)
                } else null
                CoopMessage.BattleSnapshot(gameId, encounterId, tick, revision, phase, ships, campaignMap)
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
                    CampaignEventPresentation(open, revision, eventId, text, extraText, rewards, choices),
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
                CoopMessage.StoreInventoryState(
                    beaconId, revision, resources, offers, input.readString().ifEmpty { null },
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
            37 -> CoopMessage.SeatReserved(input.readInt(), input.readLong())
            38 -> CoopMessage.SeatReclaimed(input.readInt(), input.readString())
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
