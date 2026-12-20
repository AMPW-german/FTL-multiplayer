package xyz.znix.xftl.coop.client

import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.Constants
import xyz.znix.xftl.Ship
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.coop.protocol.COOP_TARGET_AUTOFIRE_FLAG
import xyz.znix.xftl.coop.protocol.BeamTarget
import xyz.znix.xftl.coop.protocol.CoopCommandKind
import xyz.znix.xftl.coop.protocol.CoopGameOutcome
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.DEFAULT_COOP_PING_RGB
import xyz.znix.xftl.coop.protocol.CoopPingSurface
import xyz.znix.xftl.coop.protocol.StoreSaleSlot
import xyz.znix.xftl.coop.protocol.SnapshotCrew
import xyz.znix.xftl.coop.protocol.SnapshotCrewAnimation
import xyz.znix.xftl.coop.protocol.SnapshotCloningCrew
import xyz.znix.xftl.coop.protocol.SnapshotRoom
import xyz.znix.xftl.coop.protocol.SnapshotDoor
import xyz.znix.xftl.coop.protocol.SnapshotShip
import xyz.znix.xftl.coop.protocol.SnapshotSubSystem
import xyz.znix.xftl.coop.protocol.SnapshotSystem
import xyz.znix.xftl.coop.protocol.SnapshotWeapon
import xyz.znix.xftl.coop.protocol.SnapshotAntiShipBatteryTarget
import xyz.znix.xftl.coop.protocol.SnapshotBackupBattery
import xyz.znix.xftl.coop.protocol.SnapshotBeam
import xyz.znix.xftl.coop.protocol.SnapshotDrone
import xyz.znix.xftl.coop.protocol.SnapshotDronePathKind
import xyz.znix.xftl.coop.protocol.SnapshotDronePower
import xyz.znix.xftl.coop.protocol.SnapshotFloatingAnimation
import xyz.znix.xftl.coop.protocol.SnapshotInteriorDrone
import xyz.znix.xftl.coop.protocol.SnapshotProjectile
import xyz.znix.xftl.coop.protocol.SnapshotProjectileVisual
import xyz.znix.xftl.coop.protocol.SnapshotDamageText
import xyz.znix.xftl.coop.protocol.SnapshotEnvironment
import xyz.znix.xftl.coop.protocol.SnapshotPowerLevel
import xyz.znix.xftl.coop.protocol.SnapshotPowerSource
import xyz.znix.xftl.coop.protocol.SnapshotSystemDamage
import xyz.znix.xftl.crew.CrewBlueprint
import xyz.znix.xftl.crew.CrewCrystal
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.drones.AbstractExternalDrone
import xyz.znix.xftl.drones.DroneFlightController
import xyz.znix.xftl.environment.AntiShipBattery
import xyz.znix.xftl.game.Buttons
import xyz.znix.xftl.game.EnergySource
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.JumpWindow
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.SectorMapWindow
import xyz.znix.xftl.game.ShipUpgradeHandler
import xyz.znix.xftl.game.StoreWindow
import xyz.znix.xftl.game.VanillaHotkeys
import xyz.znix.xftl.layout.Door
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.RoomPoint
import xyz.znix.xftl.math.FPoint
import xyz.znix.xftl.math.MutFPoint
import xyz.znix.xftl.systems.Artillery
import xyz.znix.xftl.systems.BackupBattery
import xyz.znix.xftl.systems.Cloaking
import xyz.znix.xftl.systems.Drones
import xyz.znix.xftl.systems.Hacking
import xyz.znix.xftl.systems.MindControl
import xyz.znix.xftl.systems.MainSystem
import xyz.znix.xftl.systems.Shields
import xyz.znix.xftl.systems.SelectedTarget
import xyz.znix.xftl.systems.SubSystem
import xyz.znix.xftl.weapons.IRoomTargetingWeapon
import xyz.znix.xftl.weapons.IProjectile
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint
import xyz.znix.xftl.weapons.BeamBlueprint
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.sys.InterfaceScale
import xyz.znix.xftl.f
import xyz.znix.xftl.layout.BreachInstance
import xyz.znix.xftl.layout.FireInstance
import org.jdom2.Element
import xyz.znix.xftl.savegame.ObjectRefs
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.max

internal fun coopOpponentWindowStates(ships: List<SnapshotShip>): List<Pair<Long, Boolean>> =
    ships.filter { !it.ally }.map { it.id to it.hostile }

internal fun syncCoopProjectionDamageState(system: AbstractSystem?, damage: SnapshotSystemDamage?) {
    system?.setCoopProjectionDamageState(
        damage?.energyLevels ?: system.energyLevels,
        damage?.damagedEnergyLevels ?: 0,
        damage?.repairProgress ?: 0f,
        damage?.damageProgress ?: 0f,
        damage?.ionTimer ?: 0f,
        damage?.ionPowerLimit,
    )
}

internal fun syncCoopProjectionBackupBatteries(
    ship: Ship,
    batterySnapshots: List<SnapshotBackupBattery>,
    roomSnapshots: List<SnapshotRoom>,
) {
    var systemLayoutChanged = false
    for (batterySnapshot in batterySnapshots) {
        val roomSnapshot = roomSnapshots.firstOrNull { it.systemId == batterySnapshot.systemId } ?: continue
        val room = ship.rooms.firstOrNull { it.id == roomSnapshot.localRoomId } ?: continue
        if (room.system is BackupBattery)
            continue
        val configuration = room.systemSlots.firstOrNull { it.system.type == "battery" } ?: continue
        room.setSystem(configuration)
        systemLayoutChanged = true
    }

    val systemIdsByLocalRoom = roomSnapshots.mapNotNull { room ->
        room.systemId?.let { room.localRoomId to it }
    }.toMap()
    for (battery in ship.batterySystems) {
        val room = battery.room ?: continue
        val systemId = systemIdsByLocalRoom[room.id]
        battery.setCoopProjectionState(
            batterySnapshots.firstOrNull { it.systemId == systemId }?.timeRemaining,
        )
    }
    if (systemLayoutChanged)
        ship.sys.shipUI?.shipModified()
}

internal fun syncCoopProjectionAugments(
    ship: Ship,
    augmentBlueprintIds: List<String>,
    overflowAugmentBlueprintIds: List<String>,
) {
    if (ship.augments.map { it.name } == augmentBlueprintIds &&
        ship.overflowAugments.map { it.name } == overflowAugmentBlueprintIds
    )
        return
    val blueprints = augmentBlueprintIds.map {
        ship.sys.blueprintManager.getOrNull(it) as? AugmentBlueprint ?: return
    }
    val overflowBlueprints = overflowAugmentBlueprintIds.map {
        ship.sys.blueprintManager.getOrNull(it) as? AugmentBlueprint ?: return
    }
    ship.augments.clear()
    ship.augments.addAll(blueprints)
    ship.overflowAugments.clear()
    ship.overflowAugments.addAll(overflowBlueprints)
    ship.cargoUpdated()
}

internal fun syncCoopProjectionEquipment(
    ship: Ship,
    cargoBlueprintIds: List<String>,
    droneBlueprintIds: List<String>,
    overflowItemBlueprintIds: List<String>,
) {
    if (cargoBlueprintIds.size != ship.cargoBlueprints.size)
        return
    val cargo = cargoBlueprintIds.map { id ->
        if (id.isEmpty()) null
        else ship.sys.blueprintManager.getOrNull(id) as? xyz.znix.xftl.Blueprint ?: return
    }
    val overflowItems = overflowItemBlueprintIds.map {
        ship.sys.blueprintManager.getOrNull(it) as? xyz.znix.xftl.Blueprint ?: return
    }
    val droneBlueprints = droneBlueprintIds.map { id ->
        if (id.isEmpty()) null
        else ship.sys.blueprintManager.getOrNull(id) as? DroneBlueprint ?: return
    }
    val droneSlotCount = ship.droneSystems.sumOf { it.drones.size }
    if (droneBlueprints.size != droneSlotCount)
        return

    var changed = false
    for (index in cargo.indices) {
        if (ship.cargoBlueprints[index] != cargo[index]) {
            ship.cargoBlueprints[index] = cargo[index]
            changed = true
        }
    }
    if (ship.overflowItems != overflowItems) {
        ship.overflowItems.clear()
        ship.overflowItems.addAll(overflowItems)
        changed = true
    }

    var flatSlot = 0
    for (system in ship.droneSystems) {
        for (slot in system.drones.indices) {
            val wanted = droneBlueprints[flatSlot++]
            val current = system.drones[slot]
            if (wanted == null) {
                if (current != null) {
                    current.removeAll()
                    system.drones[slot] = null
                    changed = true
                }
            } else if (current?.type != wanted) {
                current?.removeAll()
                system.drones[slot] = Drones.DroneInfo(wanted, null)
                changed = true
            }
        }
    }
    if (changed)
        ship.sys.shipUI?.shipModified()
}

private const val PING_DURATION_SECONDS = 2.2f
private const val PING_RING_DELAY_SECONDS = 0.14f
private const val PING_RING_DURATION_SECONDS = 0.9f

internal fun SnapshotCrewAnimation.toProjectionState(): AbstractCrew.CoopAnimationState =
    AbstractCrew.CoopAnimationState(
        AbstractCrew.Action.valueOf(action.name),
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

internal fun syncCoopProjectionPowerState(
    ship: Ship,
    systemSnapshots: List<SnapshotSystem>,
    weaponSnapshots: List<SnapshotWeapon>,
    roomSnapshots: List<SnapshotRoom>,
) {
    val systemLocalRoomIds = roomSnapshots.mapNotNull { room ->
        room.systemId?.let { it to room.localRoomId }
    }.toMap()
    var systemLayoutChanged = false
    for (systemSnapshot in systemSnapshots) {
        val roomId = systemLocalRoomIds[systemSnapshot.id] ?: continue
        val room = ship.rooms.firstOrNull { it.id == roomId } ?: continue
        val existing = room.system
        val system = when {
            existing?.codename == systemSnapshot.name -> existing
            else -> {
                val configuration = room.systemSlots.firstOrNull { it.system.type == systemSnapshot.name } ?: continue
                room.setSystem(configuration)
                systemLayoutChanged = true
                room.system
            }
        } as? MainSystem ?: continue

        system.energyLevels = systemSnapshot.maximumPower
        system.setCoopProjectionPowerLimit(systemSnapshot.usablePower)
        system.setCoopProjectionPower(systemSnapshot.selectedPower)
        (system as? Shields)?.setCoopProjectionState(
            systemSnapshot.activeShieldLayers ?: 0,
            systemSnapshot.shieldRechargeTimer ?: 0f,
        )
        (system as? Artillery)?.setCoopProjectionChargeProgress(systemSnapshot.artilleryChargeProgress ?: 0f)
        (system as? MindControl)?.timeRemaining = systemSnapshot.mindControlTimeRemaining
        (system as? Hacking)?.setCoopProjectionState(
            systemSnapshot.hackingProbeLaunched == true,
            systemSnapshot.hackingProbeLanded == true,
            systemSnapshot.hackingPulseTimeRemaining,
        )
        (system as? Cloaking)?.setCoopProjectionState(
            systemSnapshot.cloakTimeRemaining,
            systemSnapshot.cloakAnimationTimer,
        )
        system.setCoopProjectionHackedState(systemSnapshot.hackedPoweredUp, systemSnapshot.hackedActive)
    }
    val weaponSnapshotsBySlot = weaponSnapshots.associateBy { it.slot }
    var equipmentChanged = false
    for ((slot, hardpoint) in ship.hardpoints.withIndex()) {
        val weaponSnapshot = weaponSnapshotsBySlot[slot]
        if (weaponSnapshot == null) {
            if (hardpoint.weapon != null) {
                hardpoint.weapon = null
                equipmentChanged = true
            }
            continue
        }
        val type = ship.sys.blueprintManager.getOrNull(weaponSnapshot.blueprintId) as? AbstractWeaponBlueprint
        if (type == null) {
            if (hardpoint.weapon != null) {
                hardpoint.weapon = null
                equipmentChanged = true
            }
            continue
        }
        if (hardpoint.weapon?.type != type) {
            hardpoint.weapon = type.buildInstance(ship)
            equipmentChanged = true
        }
        val weapon = hardpoint.weapon ?: continue
        weapon.setCoopProjectionState(
            weaponSnapshot.powered,
            weaponSnapshot.chargeProgress,
            weaponSnapshot.chainCount,
            weaponSnapshot.extraCharges,
        )
        weapon.setCoopProjectionFiringState(weaponSnapshot.firing, weaponSnapshot.firingProgress)
    }
    if (equipmentChanged || systemLayoutChanged)
        ship.sys.shipUI?.shipModified()
    // Recalculate the reserve after installing the authoritative distribution;
    // the ship snapshot then replaces it with the server's exact reserve.
    ship.updateAvailablePower()
}

internal fun syncCoopProjectionSubsystemState(
    ship: Ship,
    subsystemSnapshots: List<SnapshotSubSystem>,
    roomSnapshots: List<SnapshotRoom>,
) {
    val systemLocalRoomIds = roomSnapshots.mapNotNull { room ->
        room.systemId?.let { it to room.localRoomId }
    }.toMap()
    var systemLayoutChanged = false
    for (systemSnapshot in subsystemSnapshots) {
        val roomId = systemLocalRoomIds[systemSnapshot.id] ?: continue
        val room = ship.rooms.firstOrNull { it.id == roomId } ?: continue
        val existing = room.system
        val system = when {
            existing?.codename == systemSnapshot.name -> existing
            else -> {
                val configuration = room.systemSlots.firstOrNull { it.system.type == systemSnapshot.name } ?: continue
                room.setSystem(configuration)
                systemLayoutChanged = true
                room.system
            }
        } as? SubSystem ?: continue

        system.energyLevels = systemSnapshot.maximumPower
        system.setCoopProjectionPowerLimit(systemSnapshot.usablePower)
        system.setCoopProjectionHackedState(systemSnapshot.hackedPoweredUp, systemSnapshot.hackedActive)
    }
    if (systemLayoutChanged)
        ship.sys.shipUI?.shipModified()
}

internal fun coopDronePowerStates(ship: Ship): Map<Int, Boolean> {
    var flatSlot = 0
    return buildMap {
        for (system in ship.droneSystems) {
            for (info in system.drones) {
                put(flatSlot++, info?.powered == true)
            }
        }
    }
}

internal fun coopDroneBlueprintAtSlot(ship: Ship, targetSlot: Int): DroneBlueprint? {
    var flatSlot = 0
    for (system in ship.droneSystems) {
        for (info in system.drones) {
            if (flatSlot++ == targetSlot)
                return info?.type
        }
    }
    return null
}

internal fun syncCoopProjectionDronePower(ship: Ship, dronePower: List<SnapshotDronePower>) {
    val states = dronePower.associate { it.slot to it.powered }
    var flatSlot = 0
    for (system in ship.droneSystems) {
        for (slot in system.drones.indices) {
            system.setCoopProjectionDronePower(slot, states[flatSlot] == true)
            flatSlot++
        }
    }
}

internal fun syncCoopProjectionPowerReserve(
    ship: Ship,
    powerReserve: List<SnapshotPowerSource>,
    blockedReactorPower: Int,
) {
    val power = powerReserve.mapNotNull { source ->
        val type = EnergySource.GLOBAL_TYPES.firstOrNull { it.serialisationId == source.type }
            ?: return@mapNotNull null
        type to source.amount.coerceAtLeast(0)
    }.toMap()
    ship.setCoopProjectionPowerReserve(power, blockedReactorPower)
}

internal fun syncCoopProjectionCrewMindControl(
    crewSnapshots: List<SnapshotCrew>,
    projectionCrew: Map<Long, LivingCrew>,
    mindControlsById: Map<Long, MindControl>,
) {
    for (snapshot in crewSnapshots) {
        projectionCrew[snapshot.id]?.mindControlledBy =
            snapshot.mindControlledBySystemId?.let(mindControlsById::get)
    }
}

internal fun syncCoopProjectionClonebay(
    ship: Ship,
    queueSnapshots: List<SnapshotCloningCrew>,
    cloneProgress: Float,
    dyingProgress: Float,
    projectionCrew: MutableMap<Long, LivingCrew>,
) {
    val clonebay = ship.clonebay
    if (clonebay == null) {
        projectionCrew.clear()
        return
    }

    clonebay.cloneProgress = cloneProgress
    clonebay.dyingProgress = dyingProgress

    val spawnRoom = clonebay.room ?: ship.rooms.first()
    val seen = HashSet<Long>()
    for (snapshot in queueSnapshots) {
        seen += snapshot.id
        val member = projectionCrew.getOrPut(snapshot.id) {
            val race = ship.sys.blueprintManager.getOrNull(snapshot.race) as? CrewBlueprint
                ?: ship.sys.blueprintManager["human"] as CrewBlueprint
            val crewInfo = LivingCrewInfo(ship.sys, race, snapshot.name, snapshot.colour)
            race.spawn(spawnRoom, AbstractCrew.SlotType.CREW).apply {
                info = crewInfo
                isCoopProjection = true
                health = 0f
            }
        }
        member.info.name = snapshot.name
        member.info.colour = snapshot.colour
    }
    projectionCrew.entries.removeIf { it.key !in seen }

    clonebay.queue.clear()
    clonebay.queue.addAll(queueSnapshots.mapNotNull { projectionCrew[it.id] })
}

/**
 * Server-authoritative co-op battle. The stock single-player scene renders the
 * focused hull in the primary view, the local captain's ship UI, hostile target
 * windows, environment and menus; the ships inside it are projection objects
 * corrected from server snapshots.
 */
class CoopBattleState(
    private val main: MainGame,
    private val content: InGameState.GameContent,
    private val session: CoopClientSession,
) : MainGame.GameState() {
    private val scene = InGameState.forMainMenu(main, content, content.blueprintManager.defaultPlayerShip).apply {
        setCoopMultiplayer(true)
    }
    private val font = scene.getFont("HL2", 2f)
    private val smallFont = scene.getFont("c&c")
    private val eventFont = scene.getFont("JustinFont11Bold")
    private val rewardRenderer = CoopEventRewardRenderer(scene)
    private val audioDirector = CoopAudioDirector(
        scene,
        session.seatId,
        { main.profile.soundVolume },
        { main.profile.musicVolume },
    )
    private val projections = LinkedHashMap<Long, ProjectionShip>()
    private var visualEnvironment: CoopVisualEnvironment? = null
    private var visualAntiShipBattery: AntiShipBattery? = null
    private var visualEnvironmentSnapshot: SnapshotEnvironment? = null
    private var focusedShipId: Long? = null
    private var installedFleetSignature = ""
    private var selectedWeapon = 0
    private var status = ""
    private var announcedPingColourRgb: Int? = null
    private var upgradeSessionDirty = false

    private val equipmentRearrangeHandler: (StoreSaleSlot, Int, StoreSaleSlot, Int) -> Unit =
        { srcSlot, srcIndex, dstSlot, dstIndex ->
            session.send(CoopMessage.RearrangeEquipment(srcSlot, srcIndex, dstSlot, dstIndex))
        }

    private val barSwapHandler: (StoreSaleSlot, Int, StoreSaleSlot, Int) -> Unit =
        { srcSlot, srcIndex, dstSlot, dstIndex ->
            session.send(CoopMessage.RearrangeEquipment(srcSlot, srcIndex, dstSlot, dstIndex, preserveState = true))
        }

    private val shipUpgradeHandler = object : ShipUpgradeHandler {
        override fun upgradeSystem(system: AbstractSystem) {
            val projection = localProjection() ?: return
            val entityId = systemEntityId(projection, system) ?: return
            if (system !in projection.ship.systems)
                return
            val snapshot = session.snapshot ?: return
            queueCommand(snapshot, entityId, CoopCommandKind.UPGRADE_SYSTEM, 1L)
            upgradeSessionDirty = true
            status = "System upgrade order pending"
        }

        override fun undoSystemUpgrade(system: AbstractSystem) {
            val projection = localProjection() ?: return
            val entityId = systemEntityId(projection, system) ?: return
            if (undoableSystemUpgrades(system) <= 0)
                return
            val snapshot = session.snapshot ?: return
            queueCommand(snapshot, entityId, CoopCommandKind.UNDO_SYSTEM_UPGRADE, 1L)
            upgradeSessionDirty = true
            status = "System downgrade order pending"
        }

        override fun upgradeReactor() {
            if (localProjection() == null)
                return
            val snapshot = session.snapshot ?: return
            queueCommand(snapshot, 0L, CoopCommandKind.UPGRADE_REACTOR, 1L)
            upgradeSessionDirty = true
            status = "Reactor upgrade order pending"
        }

        override fun undoReactorUpgrade() {
            if (undoableReactorUpgrades() <= 0)
                return
            val snapshot = session.snapshot ?: return
            queueCommand(snapshot, 0L, CoopCommandKind.UNDO_REACTOR_UPGRADE, 1L)
            upgradeSessionDirty = true
            status = "Reactor downgrade order pending"
        }

        override fun undoAllUpgrades() {
            val projection = localProjection() ?: return
            val snapshot = session.snapshot ?: return
            var queued = false
            for (undo in projection.snapshot.systemUpgradeUndo) {
                repeat(undo.count) {
                    queueCommand(snapshot, undo.systemId, CoopCommandKind.UNDO_SYSTEM_UPGRADE, 1L)
                    queued = true
                }
            }
            repeat(projection.snapshot.reactorUpgradeUndo) {
                queueCommand(snapshot, 0L, CoopCommandKind.UNDO_REACTOR_UPGRADE, 1L)
                queued = true
            }
            if (queued) {
                upgradeSessionDirty = true
                status = "Upgrade undo orders pending"
            }
        }

        override fun commitUpgrades() {
            if (!upgradeSessionDirty)
                return
            val snapshot = session.snapshot ?: return
            queueCommand(snapshot, 0L, CoopCommandKind.COMMIT_UPGRADES, 0L)
            upgradeSessionDirty = false
        }

        override fun undoableSystemUpgrades(system: AbstractSystem): Int {
            val projection = localProjection() ?: return 0
            val entityId = systemEntityId(projection, system) ?: return 0
            return projection.snapshot.systemUpgradeUndo.firstOrNull { it.systemId == entityId }?.count ?: 0
        }

        override fun undoableReactorUpgrades(): Int =
            localProjection()?.snapshot?.reactorUpgradeUndo ?: 0

        override fun hasUndoableUpgrades(): Boolean {
            val projection = localProjection() ?: return false
            return projection.snapshot.reactorUpgradeUndo > 0 || projection.snapshot.systemUpgradeUndo.any { it.count > 0 }
        }
    }

    private data class ActivePing(
        val ping: CoopMessage.PlayerPing,
        val startedNanos: Long,
    )

    private data class PendingCommand(
        val encounterId: Long,
        val entityId: Long,
        val kind: CoopCommandKind,
        val value: Long,
        val powerLevels: List<SnapshotPowerLevel> = emptyList(),
        val beamTarget: BeamTarget? = null,
        val droneTargetShipId: Long? = null,
        val retries: Int = 0,
    )
    private val pendingCommands = ArrayDeque<PendingCommand>()
    private var commandInFlight = false
    private var inFlightCommand: PendingCommand? = null
    private val acknowledgedMindControlTargets = HashMap<Long, Pair<PendingCommand, Long>>()
    private val acknowledgedHackingTargets = HashMap<Long, Pair<PendingCommand, Long>>()
    private var commandRevision: Long? = null
    private val activePings = ArrayList<ActivePing>()
    private var containerWidth = 1
    private var containerHeight = 1
    private var mouseX = 0
    private var mouseY = 0
    private var uiMouseX = 0
    private var uiMouseY = 0
    private val alliedViewRotation: Int get() = main.profile.coopFleetRotation
    private var leaveInProgress = false
    private var quitAfterLeave = false
    private var gameFinishedDismissed = false
    private var lastStoreBeaconKey: String? = null
    private var lastStoreButtonVisible: Boolean? = null

    init {
        scene.pauseMenuScaleFollowsInterfaceAdjustment = false
        scene.shipUI.coopCrewStationHandler = ::handleCrewStationsClicked
        scene.shipUI.coopCrewDismissHandler = ::handleCrewDismissed
        scene.shipUI.coopBeamTargetHandler = ::handleBeamTargeted
        scene.shipUI.coopCloakingActivationHandler = ::handleCloakingActivated
        scene.shipUI.coopBatteryActivationHandler = ::handleBatteryActivated
        scene.shipUI.coopLockdownHandler = ::handleLockdownActivated
        scene.shipUI.coopShipUpgradeHandler = shipUpgradeHandler
        scene.shipUI.coopEquipmentRearrangeHandler = equipmentRearrangeHandler
        scene.shipUI.coopBarSwapHandler = barSwapHandler
        scene.shipUI.setCoopStoreOpener(::openCoopStore)
        scene.shipUI.setCoopGiftOpener(::openCoopGift)
        scene.shipUI.setCoopStoreVisibilityProvider(::coopStoreVisible)
        scene.shipUI.pauseWindowFactory = { game, close ->
            CoopPauseWindow(game, close, session, ::requestLeave, ::requestRestart) { status = it }
        }
    }

    override fun shutdown() {
        session.client.close()
    }

    override fun update(container: GameContainer, delta: Float) {
        val uiContainer = interfaceContainer(container)
        containerWidth = uiContainer.width
        containerHeight = uiContainer.height
        mouseX = container.input.mouseX
        mouseY = container.input.mouseY
        uiMouseX = uiCoordinate(mouseX)
        uiMouseY = uiCoordinate(mouseY)
        scene.shipUI.autofireModifierHeld = scene.isHotkeyHeld(VanillaHotkeys.WEAPON_AUTOFIRE_TARGET, container.input)
        scene.updateCoopPresentationClock(delta)
        session.update()
        announcePingColourIfChanged()
        val pingNow = System.nanoTime()
        while (true) {
            val ping = session.pings.removeFirstOrNull() ?: break
            activePings += ActivePing(ping, pingNow)
        }
        activePings.removeIf {
            (pingNow - it.startedNanos) / 1_000_000_000f > PING_DURATION_SECONDS
        }
        if (!leaveInProgress)
            session.rememberReconnect(main.profile)
        handleSessionControlMessages()
        if (main.currentState !== this)
            return
        handleShipJumpedAwayMessages()
        val snapshot = session.snapshot ?: return
        syncStoreState(snapshot)
        val navigationBallot = session.ballot?.takeIf {
            it.kind == xyz.znix.xftl.coop.protocol.CampaignBallotKind.NAVIGATION && it.resolvedChoiceId == null
        }
        if (navigationBallot != null && session.event?.presentation?.open != true) {
            snapshot.campaignMap?.let { map ->
                scene.shipUI.updateCoopJumpMap(map, navigationBallot) { choiceId ->
                    session.ballot?.takeIf { it.ballotId == navigationBallot.ballotId }?.let {
                        session.send(CoopMessage.CampaignVote(it.ballotId, it.revision, choiceId))
                    }
                }
            }
        }
        if (session.event?.presentation?.open == true ||
            (session.ballot?.kind == xyz.znix.xftl.coop.protocol.CampaignBallotKind.NAVIGATION &&
                session.ballot?.resolvedChoiceId != null)
        ) {
            scene.shipUI.closeCoopJumpMap()
        }

        val seen = HashSet<Long>()
        val presentationFrozen = session.pause?.tacticalPaused == true ||
                session.pause?.reconnectHold == true ||
                session.event?.presentation?.open == true
        syncEnvironment(snapshot)
        if (!presentationFrozen) {
            visualEnvironment?.advanceVisualTime(delta)
            visualAntiShipBattery?.advanceCoopVisualTime(delta)
        }
        val localOwnerShipId = snapshot.ships.firstOrNull { it.ownerSeatId == session.seatId }?.id
        var jumpSoundPlayed = false
        for (shipSnapshot in snapshot.ships) {
            seen += shipSnapshot.id
            val existing = projections[shipSnapshot.id]
            val projection = existing ?: ProjectionShip(shipSnapshot).also { projections[shipSnapshot.id] = it }
            val previousSnapshot = existing?.snapshot
            val wasInSameJumpPhase = previousSnapshot?.jumpAnimationProgress != null &&
                    previousSnapshot.jumpAnimationArriving == shipSnapshot.jumpAnimationArriving
            projection.sync(shipSnapshot, localOwnerShipId)
            if (!wasInSameJumpPhase && shipSnapshot.jumpAnimationProgress != null && !jumpSoundPlayed) {
                val sound = if (shipSnapshot.jumpAnimationArriving) "jumpArrive" else "jumpLeave"
                scene.sounds.getSampleOrWarn(sound)?.play()
                jumpSoundPlayed = true
            }
            if (!presentationFrozen || shipSnapshot.jumpAnimationArriving)
                projection.updateJumpAnimation(delta)
            if (!presentationFrozen)
                projection.update(delta)
        }
        projections.keys.removeIf { it !in seen }
        updateTargetingShips(snapshot)
        acknowledgedMindControlTargets.values.removeIf { (command, revision) ->
            command.encounterId != snapshot.encounterId || snapshot.revision >= revision
        }
        acknowledgedHackingTargets.values.removeIf { (command, revision) ->
            command.encounterId != snapshot.encounterId || snapshot.revision >= revision
        }
        resolveCrewOwnership(snapshot.encounterId)
        syncHackingTargets(snapshot.encounterId)
        applyFleetResources()
        applyWeaponSnapshots()
        audioDirector.update(snapshot, delta, presentationFrozen)

        if (focusedShipId !in projections.keys) {
            focusedShipId = snapshot.ships.firstOrNull { it.ownerSeatId == session.seatId }?.id
                ?: snapshot.ships.firstOrNull { it.ally }?.id
        }
        installFleetIfNeeded()

        // Keep the stock buttons/weapon boxes animating, but never run the
        // local simulation: the server is authoritative.
        scene.shipUI.updateAlways(delta)
        val pos = playerShipPosition()
        scene.shipUI.updateUI(mouseX, mouseY, ConstPoint(pos[0], pos[1]))
        session.commandResults.removeFirstOrNull()?.let {
            commandInFlight = false
            commandRevision = it.revision
            val completed = inFlightCommand
            inFlightCommand = null
            if (!it.accepted && it.reason == "STALE_REVISION" && completed?.retries == 0) {
                pendingCommands.addFirst(completed.copy(retries = 1))
                status = "Resyncing order"
            } else {
                if (it.accepted && completed?.kind == CoopCommandKind.TARGET_MIND_CONTROL &&
                    completed.encounterId == snapshot.encounterId && it.revision > snapshot.revision
                ) {
                    acknowledgedMindControlTargets[completed.entityId] = completed to it.revision
                }
                if (it.accepted && completed?.kind == CoopCommandKind.TARGET_HACKING &&
                    completed.encounterId == snapshot.encounterId && it.revision > snapshot.revision
                ) {
                    acknowledgedHackingTargets[completed.entityId] = completed to it.revision
                }
                status = if (it.accepted) "Order ${it.reason.lowercase()}" else "Order rejected: ${it.reason}"
            }
        }
        flushPendingCommand(snapshot)
    }

    private fun syncEnvironment(snapshot: CoopMessage.BattleSnapshot) {
        val state = snapshot.environment ?: return
        if (visualEnvironmentSnapshot === state)
            return
        visualEnvironmentSnapshot = state

        val beacon = scene.currentBeacon
        val existing = visualEnvironment
        val environment = if (existing == null) {
            CoopVisualEnvironment(scene, beacon, state).also { visualEnvironment = it }
        } else {
            existing.apply { sync(state) }
        }
        beacon.setEnvironmentOverride(environment)

        val batteryState = state.antiShipBattery
        if (batteryState == null) {
            visualAntiShipBattery = null
            beacon.setAntiShipBatteryOverride(null)
            return
        }

        val target = when (batteryState.target) {
            SnapshotAntiShipBatteryTarget.PLAYER -> AntiShipBattery.Target.PLAYER
            SnapshotAntiShipBatteryTarget.ENEMY -> AntiShipBattery.Target.ENEMY
            SnapshotAntiShipBatteryTarget.ALL -> AntiShipBattery.Target.ALL
        }
        var battery = visualAntiShipBattery
        if (battery?.target != target) {
            battery = AntiShipBattery(scene, target)
            visualAntiShipBattery = battery
        }
        battery.applyCoopVisualState(batteryState.timeToShot, batteryState.nextAtPlayer)
        beacon.setAntiShipBatteryOverride(battery)
    }

    private fun handleSessionControlMessages() {
        session.departureNotices.removeFirstOrNull()?.let {
            status = "${it.playerName} left the fleet; their ship and crew were removed"
        }
        session.lastError?.let {
            status = "${it.code}: ${it.detail}"
            if ((it.code == "NO_STORE" || it.code == "UNSAFE_BEACON") &&
                scene.shipUI.openWindow is StoreWindow
            )
                scene.shipUI.closeCoopStoreWindow()
            session.lastError = null
        }
        session.gameRestarted?.let {
            session.gameRestarted = null
            resetForRestart()
        }
        session.leaveResult?.let { result ->
            session.leaveResult = null
            handleLeaveResult(result)
            return
        }
        session.sessionEnded?.let { ended ->
            session.sessionEnded = null
            session.clearReconnect(main.profile)
            ended.continuationGameId.ifBlank { null }?.let { main.profile.coopContinuationGameId = it }
            main.setCurrentState(
                CoopSavedSessionState(
                    main,
                    scene,
                    ended.continuationGameId.ifBlank { null },
                    "HOST LEFT",
                    "The host saved the fleet. Original captains can enter this ID as the room ID.",
                ),
            )
            return
        }
        if (leaveInProgress && session.client.phase == CoopClient.Phase.FAILED) {
            leaveInProgress = false
            status = "Leave failed: ${session.client.failure ?: "connection closed"}"
        }
    }

    private fun handleShipJumpedAwayMessages() {
        val encounterId = session.snapshot?.encounterId
        while (true) {
            val jumped = session.shipsJumpedAway.removeFirstOrNull() ?: break
            if (encounterId != null && jumped.encounterId != encounterId)
                continue
            val projection = projections[jumped.shipId] ?: continue
            scene.showCoopJumpAwayEffect(projection.ship)
        }
    }

    private fun resetForRestart() {
        projections.clear()
        audioDirector.reset()
        visualEnvironment = null
        visualAntiShipBattery = null
        visualEnvironmentSnapshot = null
        scene.currentBeacon.clearEnvironment()
        focusedShipId = null
        scene.setCoopFocusedProjection(null)
        installedFleetSignature = ""
        selectedWeapon = 0
        activePings.clear()
        pendingCommands.clear()
        commandInFlight = false
        inFlightCommand = null
        acknowledgedMindControlTargets.clear()
        acknowledgedHackingTargets.clear()
        commandRevision = null
        upgradeSessionDirty = false
        gameFinishedDismissed = false
        lastStoreBeaconKey = null
        lastStoreButtonVisible = null
        scene.shipUI.closeMenuWindow()
        scene.shipUI.debugCloseWindow()
        scene.clearCoopProjectionOpponents()
        status = "The host restarted the fleet"
    }

    private fun requestLeave(quitAfterwards: Boolean) {
        if (leaveInProgress)
            return
        leaveInProgress = true
        quitAfterLeave = quitAfterwards
        session.send(CoopMessage.LeaveGame)
        status = "Leaving fleet..."
    }

    private fun requestRestart() {
        scene.shipUI.closeMenuWindow()
        status = "Restart request sent"
    }

    private fun handleLeaveResult(result: CoopMessage.LeaveGameResult) {
        if (!result.accepted) {
            leaveInProgress = false
            status = "Leave failed: ${result.reason}"
            return
        }
        session.clearReconnect(main.profile)
        if (result.hostSaved) {
            main.profile.coopContinuationGameId = result.continuationGameId
            main.setCurrentState(
                CoopSavedSessionState(
                    main,
                    scene,
                    result.continuationGameId,
                    "FLEET SAVED",
                    "Campaign saved. Use this ID as the room ID.",
                ),
            )
            return
        }
        if (quitAfterLeave)
            main.quitGame()
        else
            main.switchToMainMenu()
    }

    private fun applyFleetResources() {
        val resources = session.resources ?: return
        for (seatResources in resources.seats) {
            val projection = projections.values.firstOrNull { it.snapshot.ownerSeatId == seatResources.seatId } ?: continue
            projection.ship.fuelCount = seatResources.fuel
            projection.ship.missilesCount = seatResources.missiles
            projection.ship.dronesCount = seatResources.droneParts
            projection.ship.scrap = seatResources.scrap
        }
    }

    private fun findRoomByEntity(entityId: Long): Room? {
        for (projection in projections.values) {
            val snapshotRoom = projection.snapshot.rooms.firstOrNull { it.id == entityId } ?: continue
            return projection.ship.rooms.firstOrNull { it.id == snapshotRoom.localRoomId }
        }
        return null
    }

    private fun applyWeaponSnapshots() {
        for (projection in projections.values) {
            for (weaponSnapshot in projection.snapshot.weapons) {
                val weapon = projection.ship.hardpoints.getOrNull(weaponSnapshot.slot)?.weapon ?: continue
                val weapons = projection.ship.weaponsFor(weapon) ?: continue
                val current = weapons.selectedTargets.getTarget(weaponSnapshot.slot)
                val targetRoomId = weaponSnapshot.targetRoomId
                if (targetRoomId == null) {
                    if (current != null)
                        weapons.selectedTargets.unTarget(weaponSnapshot.slot)
                    continue
                }
                val targetRoom = findRoomByEntity(targetRoomId) ?: continue
                if ((current as? SelectedTarget.RoomAim)?.room !== targetRoom) {
                    weapons.selectedTargets.unTarget(weaponSnapshot.slot)
                    if (weapon is IRoomTargetingWeapon)
                        weapons.selectedTargets.targetRoom(weaponSnapshot.slot, targetRoom, weaponSnapshot.autofire)
                }
                weapons.selectedTargets.getTarget(weaponSnapshot.slot)?.autofire = weaponSnapshot.autofire
            }
        }
    }

    private fun updateTargetingShips(snapshot: CoopMessage.BattleSnapshot) {
        val allied = snapshot.ships.filter { it.ally }.mapNotNull { projections[it.id]?.ship }
        val remoteSnapshots = snapshot.ships.filter { it.ally && it.ownerSeatId != session.seatId }
        val remote = remoteSnapshots.mapNotNull { projections[it.id]?.ship }
        val remoteColours = remoteSnapshots.mapNotNull { shipSnapshot ->
            val ship = projections[shipSnapshot.id]?.ship ?: return@mapNotNull null
            val rgb = session.seatPingColours[shipSnapshot.ownerSeatId]
                ?: session.lobby?.seats?.firstOrNull { it.seatId == shipSnapshot.ownerSeatId }?.colourRgb
                ?: return@mapNotNull null
            ship to coopPingColour(rgb, 0.75f)
        }.toMap()
        scene.setCoopTargetingShips(allied, remote, remoteColours)
    }

    private fun syncHackingTargets(encounterId: Long) {
        for (projection in projections.values) {
            val systemLocalRoomIds = projection.snapshot.rooms.mapNotNull { room ->
                room.systemId?.let { it to room.localRoomId }
            }.toMap()
            for (systemSnapshot in projection.snapshot.systems) {
                val roomId = systemLocalRoomIds[systemSnapshot.id] ?: continue
                val room = projection.ship.rooms.firstOrNull { it.id == roomId } ?: continue
                val system = room.system as? Hacking ?: continue
                if (system.codename != systemSnapshot.name)
                    continue
                val systemId = systemSnapshot.id
                fun isTargetOrder(command: PendingCommand): Boolean =
                    command.encounterId == encounterId && command.kind == CoopCommandKind.TARGET_HACKING &&
                        command.entityId == systemId

                // Preview the newest local click until a snapshot contains the server's answer.
                val preview = pendingCommands.lastOrNull(::isTargetOrder)
                    ?: inFlightCommand?.takeIf(::isTargetOrder)
                    ?: acknowledgedHackingTargets[systemId]?.first
                system.setCoopProjectionPendingTarget(
                    (preview?.value ?: systemSnapshot.hackingPendingRoomId)?.let(::findRoomByEntity),
                )
            }
        }
    }

    private fun resolveCrewOwnership(encounterId: Long) {
        val mindControlsById = HashMap<Long, MindControl>()
        for (projection in projections.values) {
            val systems = projection.ship.systems.filterIsInstance<MainSystem>()
            for ((index, systemSnapshot) in projection.snapshot.systems.withIndex()) {
                val system = systems.getOrNull(index) as? MindControl ?: continue
                if (system.codename != systemSnapshot.name)
                    continue
                val systemId = systemSnapshot.id
                mindControlsById[systemId] = system
                fun isTargetOrder(command: PendingCommand): Boolean =
                    command.encounterId == encounterId && command.kind == CoopCommandKind.TARGET_MIND_CONTROL &&
                        command.entityId == systemId

                // Preview the newest local click until a snapshot contains the server's answer.
                val preview = pendingCommands.lastOrNull(::isTargetOrder)
                    ?: inFlightCommand?.takeIf(::isTargetOrder)
                    ?: acknowledgedMindControlTargets[systemId]?.first
                system.pendingRoom = (preview?.value ?: systemSnapshot.mindControlPendingRoomId)
                    ?.let(::findRoomByEntity)
            }
        }

        for (projection in projections.values) {
            for ((crewId, member) in projection.crew) {
                val snapshot = projection.snapshot.crew.firstOrNull { it.id == crewId } ?: continue
                member.ownerShip = projections[snapshot.ownerShipId]?.ship
            }
            syncCoopProjectionCrewMindControl(projection.snapshot.crew, projection.crew, mindControlsById)
            projection.ship.updateCoopProjectionCrewSides()
            projection.ship.updateCoopProjectionCrewSlots()
        }
        scene.updatePlayerCrew()
    }

    private fun installFleetIfNeeded() {
        val snapshot = session.snapshot ?: return
        val focused = focusedShipId?.let { projections[it] } ?: return
        val local = localProjection()
        val uiProjection = local ?: focused
        if (scene.player != uiProjection.ship) {
            scene.installCoopProjectionPlayer(uiProjection.ship)
            scene.shipUI.pauseWindowFactory = { game, close ->
                CoopPauseWindow(game, close, session, ::requestLeave, ::requestRestart) { status = it }
            }
            scene.shipUI.setCoopJumpMapOpener(::openCoopNavigationMap)
            scene.shipUI.setCoopStoreOpener(::openCoopStore)
            scene.shipUI.setCoopGiftOpener(::openCoopGift)
            scene.shipUI.setCoopStoreVisibilityProvider(::coopStoreVisible)
            scene.shipUI.coopCrewStationHandler = ::handleCrewStationsClicked
            scene.shipUI.coopCrewDismissHandler = ::handleCrewDismissed
            scene.shipUI.coopBeamTargetHandler = ::handleBeamTargeted
            scene.shipUI.coopHackingTargetHandler = ::handleHackingTargeted
            scene.shipUI.coopHackingActivationHandler = ::handleHackingActivated
            scene.shipUI.coopCloakingActivationHandler = ::handleCloakingActivated
            scene.shipUI.coopBatteryActivationHandler = ::handleBatteryActivated
            scene.shipUI.coopLockdownHandler = ::handleLockdownActivated
            scene.shipUI.coopShipUpgradeHandler = shipUpgradeHandler
            scene.shipUI.coopEquipmentRearrangeHandler = equipmentRearrangeHandler
            scene.shipUI.coopBarSwapHandler = barSwapHandler
        }
        scene.setCoopFocusedProjection(focused.ship)
        scene.shipUI.coopShipInteriorInputEnabled = local != null && focused == local

        val opponentStates = coopOpponentWindowStates(snapshot.ships)
        val signature = "${snapshot.encounterId}:${opponentStates.joinToString(",") { "${it.first}:${it.second}" }}"
        if (signature == installedFleetSignature)
            return
        scene.clearCoopProjectionOpponents()
        for ((shipId, hostile) in opponentStates) {
            val projection = projections[shipId] ?: continue
            scene.addCoopProjectionOpponent(projection.ship, hostile, false, null)
        }
        scene.finishCoopProjectionOpponents()
        installedFleetSignature = signature
    }

    private fun openCoopNavigationMap() {
        val snapshot = session.snapshot ?: return
        val map = snapshot.campaignMap ?: return
        val ballot = session.ballot?.takeIf {
            it.kind == xyz.znix.xftl.coop.protocol.CampaignBallotKind.NAVIGATION &&
                it.resolvedChoiceId == null
        }
        scene.shipUI.openCoopJumpMap(
            map,
            ballot,
            { choiceId ->
                session.ballot?.takeIf { it.ballotId == ballot?.ballotId }?.let {
                    session.send(CoopMessage.CampaignVote(it.ballotId, it.revision, choiceId))
                }
            },
            {
                val current = session.snapshot?.campaignMap?.distressBeaconOn ?: map.distressBeaconOn
                session.send(CoopMessage.SetDistressBeacon(!current))
                status = "Distress beacon update pending"
            },
            session.lobby?.ownerSeatId == session.seatId,
        )
    }

    private fun coopStoreVisible(): Boolean {
        val map = session.snapshot?.campaignMap ?: return false
        return map.beacons.getOrNull(map.currentBeaconIndex)?.hasStore == true
    }

    private fun giftsAvailable(snapshot: CoopMessage.BattleSnapshot): Boolean =
        snapshot.phase == "CAMPAIGN" &&
            (session.ballot?.kind != xyz.znix.xftl.coop.protocol.CampaignBallotKind.EVENT ||
                session.ballot?.resolvedChoiceId != null) &&
            session.pause?.reconnectHold != true

    private fun syncStoreState(snapshot: CoopMessage.BattleSnapshot) {
        val map = snapshot.campaignMap
        val sector = map?.sectorMap?.getOrNull(map.currentSectorIndex)
        val beaconKey = if (map != null && sector != null)
            "${sector.columnNumber}:${sector.columnIndex}:${map.currentBeaconIndex}"
        else null
        if (beaconKey != lastStoreBeaconKey) {
            lastStoreBeaconKey = beaconKey
            if (session.store?.beaconId != beaconKey)
                session.store = null
            if (scene.shipUI.openWindow is StoreWindow)
                scene.shipUI.closeCoopStoreWindow()
        }
        if ((snapshot.phase != "CAMPAIGN" || session.event?.presentation?.open == true) &&
            scene.shipUI.openWindow is StoreWindow
        )
            scene.shipUI.closeCoopStoreWindow()
        val visible = coopStoreVisible()
        if (visible != lastStoreButtonVisible) {
            lastStoreButtonVisible = visible
            scene.shipUI.updateButtons()
        }
        if (!giftsAvailable(snapshot) && scene.shipUI.openWindow is CoopGiftWindow)
            scene.shipUI.closeCoopWindow()
    }

    private fun openCoopGift() {
        val snapshot = session.snapshot
        if (snapshot == null || !giftsAvailable(snapshot)) {
            status = "Gifts are only available at a safe beacon"
            return
        }
        if (session.lobby?.seats?.any { it.seatId != session.seatId } != true) {
            status = "No other captain can receive a gift"
            return
        }
        val ship = localProjection()?.ship
        if (ship == null) {
            status = "Your ship is unavailable"
            return
        }
        scene.shipUI.openCoopWindow(
            CoopGiftWindow(scene, ship, session, { status = it }) {
                scene.shipUI.closeCoopWindow()
            },
        )
    }

    private fun openCoopStore() {
        val snapshot = session.snapshot
        val map = snapshot?.campaignMap
        val beacon = map?.beacons?.getOrNull(map.currentBeaconIndex)
        if (beacon?.hasStore != true) {
            status = "There is no store at this beacon"
            return
        }
        if (session.event?.presentation?.open == true || snapshot.phase == "BATTLE") {
            status = "The store is not safe right now"
            return
        }
        val sector = map.sectorMap.getOrNull(map.currentSectorIndex)
        if (sector == null) {
            status = "The store location is unavailable"
            return
        }
        val beaconKey = "${sector.columnNumber}:${sector.columnIndex}:${map.currentBeaconIndex}"
        val ship = localProjection()?.ship
        if (ship == null) {
            status = "Your ship is unavailable"
            return
        }
        val backend = CoopStoreBackend(
            scene,
            session,
            beaconKey,
            { localProjection()?.ship },
        ) { status = it }
        val window = StoreWindow(
            scene,
            ship,
            backend.store,
            transactionBackend = backend,
        ) {
            scene.shipUI.closeCoopStoreWindow()
        }
        backend.refreshContents = window::refreshContents
        scene.shipUI.openCoopStoreWindow(window)
    }

    private fun uiScale(container: GameContainer): Float =
        InterfaceScale.effectiveScale(container, main.profile.uiScale)

    private fun uiCoordinate(value: Int): Int =
        InterfaceScale.coordinate(value, uiScale(main.gameContainer))

    private fun interfaceContainer(container: GameContainer): GameContainer =
        InterfaceScale.container(container, uiScale(container))

    override fun render(container: GameContainer, g: Graphics) {
        val uiContainer = interfaceContainer(container)
        containerWidth = uiContainer.width
        containerHeight = uiContainer.height
        val snapshot = session.snapshot
        if (snapshot == null) {
            g.clear(Colour.black)
            font.drawStringCentred(0f, container.height / 2f, container.width.toFloat(), "WAITING FOR FLEET STATE", Colour.white)
            return
        }

        // The complete stock single-player battle scene and UI.
        scene.render(container, g)

        val uiScale = uiScale(container)
        InterfaceScale.drawScaled(container, uiScale) {
            if (!scene.shipUI.isWindowOpen) {
                drawAlliedPanels(g, uiContainer)
                drawFocusedAllyHull(g)
                drawEventAndBallots(uiContainer, g)
                drawPauseAndReconnectStatus(uiContainer, g)
            }
            drawPings(uiContainer, g)
            drawGameFinished(uiContainer, g)
            if (status.isNotBlank())
                font.drawStringCentred(0f, (uiContainer.height - 8).toFloat(), uiContainer.width.toFloat(), status, Colour.white)
        }
    }

    private fun gameFinishedVisible(): Boolean =
        !gameFinishedDismissed && session.gameFinished != null

    private fun gameFinishedPanel(container: GameContainer, result: CoopMessage.GameFinished): IntArray {
        val width = 560
        val height = 178 + result.scores.size * 25
        return intArrayOf((container.width - width) / 2, (container.height - height) / 2, width, height)
    }

    private fun drawGameFinished(container: GameContainer, g: Graphics) {
        val result = session.gameFinished ?: return
        if (gameFinishedDismissed)
            return
        val (x, y, w, h) = gameFinishedPanel(container, result)
        scene.windowRenderer.render(x, y, w, h)

        val titleKey = when (result.outcome) {
            CoopGameOutcome.VICTORY -> "gameover_title_victory"
            else -> "gameover_title_gameover"
        }
        val bodyKey = when (result.outcome) {
            CoopGameOutcome.VICTORY -> "gameover_win"
            CoopGameOutcome.HULL_DESTROYED -> "gameover_blowup"
            CoopGameOutcome.CREW_LOST -> "gameover_crew"
            CoopGameOutcome.BASE_DESTROYED -> "gameover_fedbase"
        }
        font.drawStringCentred(x.toFloat(), y + 34f, w.toFloat(), scene.translator[titleKey], Colour.white)
        smallFont.wrapString(scene.translator[bodyKey], w - 80).forEachIndexed { index, line ->
            smallFont.drawStringCentred(x.toFloat(), y + 59f + index * 17, w.toFloat(), line, Colour.lightGray)
        }

        smallFont.drawString(x + 40f, y + 105f, "CAPTAIN", Colour.lightGray)
        smallFont.drawStringCentred(x + 260f, y + 105f, 70f, "SCRAP", Colour.lightGray)
        smallFont.drawStringCentred(x + 335f, y + 105f, 70f, "CREW LOST", Colour.lightGray)
        smallFont.drawStringLeftAligned(x + w - 40f, y + 105f, "SCORE", Colour.lightGray)
        result.scores.sortedBy { it.seatId }.forEachIndexed { index, score ->
            val baseline = y + 130f + index * 25
            val captain = score.playerName + if (score.seatId == session.seatId) " (YOU)" else ""
            smallFont.drawString(x + 40f, baseline, captain.take(26), Colour.white)
            smallFont.drawStringCentred(x + 260f, baseline, 70f, score.scrapCollected.toString(), Colour.white)
            smallFont.drawStringCentred(x + 335f, baseline, 70f, score.crewLost.toString(), Colour.white)
            smallFont.drawStringLeftAligned(x + w - 40f, baseline, score.score.toString(), Colour.white)
        }

        drawButton(g, x + w / 2 - 55, y + h - 42, 110, "CLOSE", true)
    }

    private fun handleGameFinishedClick(button: Int, x: Int, y: Int, container: GameContainer): Boolean {
        val result = session.gameFinished ?: return false
        if (gameFinishedDismissed)
            return false
        if (button == Input.MOUSE_LEFT_BUTTON) {
            val (panelX, panelY, panelW, panelH) = gameFinishedPanel(container, result)
            if (hit(x, y, panelX + panelW / 2 - 55, panelY + panelH - 42, 110, 28))
                gameFinishedDismissed = true
        }
        return true
    }

    private fun pingPosition(container: GameContainer, ping: CoopMessage.PlayerPing): Pair<Float, Float>? {
        if (scene.shipUI.isPauseWindowOpen)
            return null
        val window = scene.shipUI.openWindow
        return when (ping.surface) {
            CoopPingSurface.SHIP -> {
                if (scene.shipUI.isWindowOpen) null
                else container.width * ping.x to container.height * ping.y
            }
            CoopPingSurface.NAVIGATION_MAP -> {
                val map = window as? JumpWindow
                if (map?.isCoopNavigationMap != true) null
                else map.position.x + map.size.x * ping.x to map.position.y + map.size.y * ping.y
            }
            CoopPingSurface.SECTOR_MAP -> {
                val map = window as? SectorMapWindow<*>
                if (map == null) null
                else map.position.x + map.size.x * ping.x to map.position.y + map.size.y * ping.y
            }
        }
    }

    private fun drawPings(container: GameContainer, g: Graphics) {
        val now = System.nanoTime()
        for (active in activePings) {
            val elapsed = (now - active.startedNanos) / 1_000_000_000f
            if (elapsed > PING_DURATION_SECONDS)
                continue
            val (x, y) = pingPosition(container, active.ping) ?: continue

            val pingR = ((active.ping.colourRgb shr 16) and 0xff) / 255f
            val pingG = ((active.ping.colourRgb shr 8) and 0xff) / 255f
            val pingB = (active.ping.colourRgb and 0xff) / 255f

            g.lineWidth = 3f
            for (ring in 0..2) {
                val ringElapsed = elapsed - (ring + 1) * PING_RING_DELAY_SECONDS
                if (ringElapsed < 0f)
                    continue
                val progress = ringElapsed / PING_RING_DURATION_SECONDS
                if (progress >= 1f)
                    continue
                val easeOut = 1f - (1f - progress) * (1f - progress)
                val radius = 7f + 28f * easeOut
                g.colour = Colour(pingR, pingG, pingB, 0.95f * (1f - progress))
                g.drawOval(x - radius, y - radius, radius * 2f, radius * 2f)
            }
            g.lineWidth = 1f

            val labelAlpha = 1f - elapsed / PING_DURATION_SECONDS
            val label = active.ping.playerName
            val labelWidth = smallFont.getWidth(label) + 8
            val labelBoxY = if (y >= 70f) y - 58f else y + 42f
            g.colour = Colour(0f, 0f, 0f, 0.75f * labelAlpha)
            g.fillRect(x - labelWidth / 2f, labelBoxY, labelWidth.toFloat(), 17f)
            smallFont.drawStringCentred(
                x, labelBoxY + 14f, 0f,
                label, Colour(pingR, pingG, pingB, labelAlpha),
            )
        }
    }

    private fun trySendPing(x: Int, y: Int) {
        if (scene.shipUI.isPauseWindowOpen)
            return
        val uiX = uiCoordinate(x)
        val uiY = uiCoordinate(y)
        val window = scene.shipUI.openWindow
        val surface: CoopPingSurface
        val pingX: Float
        val pingY: Float
        when {
            window is JumpWindow && window.isCoopNavigationMap -> {
                surface = CoopPingSurface.NAVIGATION_MAP
                pingX = (uiX - window.position.x).toFloat() / window.size.x
                pingY = (uiY - window.position.y).toFloat() / window.size.y
            }
            window is SectorMapWindow<*> -> {
                surface = CoopPingSurface.SECTOR_MAP
                pingX = (uiX - window.position.x).toFloat() / window.size.x
                pingY = (uiY - window.position.y).toFloat() / window.size.y
            }
            !scene.shipUI.isWindowOpen -> {
                surface = CoopPingSurface.SHIP
                pingX = uiX.toFloat() / containerWidth
                pingY = uiY.toFloat() / containerHeight
            }
            else -> return
        }
        if (pingX !in 0f..1f || pingY !in 0f..1f)
            return
        announcePingColourIfChanged()
        session.send(CoopMessage.Ping(surface, pingX, pingY))
    }

    private fun announcePingColourIfChanged() {
        val colourRgb = parseCoopPingHex(main.profile.coopPingColour) ?: DEFAULT_COOP_PING_RGB
        if (colourRgb == announcedPingColourRgb)
            return
        announcedPingColourRgb = colourRgb
        session.send(CoopMessage.SetPingColour(colourRgb))
    }

    private data class AlliedPanel(val projection: ProjectionShip, val x: Int, val y: Int, val w: Int, val h: Int)

    private fun alliedPanels(container: GameContainer): List<AlliedPanel> {
        val snapshot = session.snapshot ?: return emptyList()
        val allies = snapshot.ships.filter { it.ally && it.id != focusedShipId }
        val placement = CoopFleetPlacement.valueOf(main.profile.coopFleetPlacement)
        val result = ArrayList<AlliedPanel>()
        val panelScale = main.profile.coopFleetPanelScale
        val w = (270 * panelScale).roundToInt()
        val h = (210 * panelScale).roundToInt()
        allies.forEachIndexed { index, shipSnapshot ->
            val projection = projections[shipSnapshot.id] ?: return@forEachIndexed
            val x = when (placement) {
                CoopFleetPlacement.LEFT -> 12
                CoopFleetPlacement.RIGHT -> 505
                else -> 220 + index * (w + 10)
            }
            val y = when (placement) {
                CoopFleetPlacement.TOP -> 68
                CoopFleetPlacement.BOTTOM -> container.height - h - 205
                else -> 78 + index * (h + 10)
            }
            result += AlliedPanel(projection, x, y, w, h)
        }
        return result
    }

    private fun alliedPanelShipScale(panel: AlliedPanel, projection: ProjectionShip): Float {
        val rotatedWidth = if (alliedViewRotation % 2 == 0) projection.width else projection.height
        val rotatedHeight = if (alliedViewRotation % 2 == 0) projection.height else projection.width
        val baseScale = minOf(
            240f / max(rotatedWidth, 1),
            148f / max(rotatedHeight, 1),
            0.72f,
        )
        return baseScale * (panel.w / 270f)
    }

    private fun drawFocusedAllyHull(g: Graphics) {
        val focused = focusedShipId?.let { projections[it] } ?: return
        if (!focused.snapshot.ally || ownsProjection(focused))
            return

        val x = 110
        val y = 91
        val width = 250
        g.colour = Colour(0f, 0f, 0f, 0.58f)
        g.fillRect(x, y, width, 28)
        g.colour = Constants.SHIP_BOX_ALLY
        g.drawRect(x, y, width - 1, 27)
        smallFont.drawStringCentred(x.f, y + 10f, width.f, "${seatName(focused)} HULL", Constants.SHIP_BOX_TEXT_ALLY)
        drawHull(g, focused, x + 5, y + 15, width - 10)
    }

    private fun drawAlliedPanels(g: Graphics, container: GameContainer) {
        for (panel in alliedPanels(container)) {
            val ship = panel.projection
            val panelScale = panel.w / 270f
            g.pushTransform()
            g.translate(panel.x.f, panel.y.f)
            g.scale(panelScale, panelScale)

            g.colour = Colour(0f, 0f, 0f, 0.58f)
            g.fillRect(0, 0, 270, 210)
            g.colour = Constants.SHIP_BOX_ALLY
            g.drawRect(0, 0, 269, 209)
            smallFont.drawStringCentred(0f, 17f, 270f, seatName(ship), Constants.SHIP_BOX_TEXT_ALLY)
            val scale = alliedPanelShipScale(panel, ship) / panelScale
            drawShip(g, ship, 135f, 108f, scale)
            drawButton(
                g, 188, 5, 72, "ENLARGE", true,
                hoverX = ((uiMouseX - panel.x) / panelScale).roundToInt(),
                hoverY = ((uiMouseY - panel.y) / panelScale).roundToInt(),
            )
            drawHull(g, ship, 10, 190, 250)
            g.popTransform()
        }
    }

    private fun drawShip(g: Graphics, projection: ProjectionShip, centreX: Float, centreY: Float, scale: Float) {
        g.pushTransform()
        g.translate(centreX, centreY)
        g.rotate(0f, 0f, alliedViewRotation * 90f)
        g.scale(scale, scale)
        g.translate(-projection.width / 2f, -projection.height / 2f)
        projection.ship.render(g, true, null)
        g.popTransform()
    }

    private fun seatName(ship: ProjectionShip): String {
        val seat = ship.snapshot.ownerSeatId ?: return "ALLY"
        val captain = session.lobby?.seats?.firstOrNull { it.seatId == seat }?.playerName ?: "Seat $seat"
        return if (seat == session.seatId) "$captain (YOU)" else captain
    }

    private fun drawHull(g: Graphics, ship: ProjectionShip, x: Int, y: Int, width: Int) {
        val fraction = (ship.snapshot.hull / ship.snapshot.maxHull).coerceIn(0f, 1f)
        g.colour = Colour(0f, 0f, 0f, 0.7f)
        g.fillRect(x, y, width, 10)
        g.colour = if (fraction < 0.3f) Colour.red else Colour.green
        g.fillRect(x, y, (width * fraction).toInt(), 10)
        g.colour = Colour.white
        g.drawRect(x, y, width - 1, 9)
    }

    private fun drawEventAndBallots(container: GameContainer, g: Graphics) {
        val event = session.event?.presentation?.takeIf { it.open }
        if (event != null)
            drawEvent(container, event, g)
    }

    private data class RewardBoxLayout(
        val reward: CoopEventRewardRenderer.RewardVisual,
        val x: Int,
        val y: Int,
        val width: Int,
        val height: Int,
    ) {
        fun offset(dx: Int, dy: Int): RewardBoxLayout = copy(x = x + dx, y = y + dy)
    }

    private data class EventOptionLayout(
        val choice: xyz.znix.xftl.coop.protocol.EventChoicePresentation,
        val index: Int,
        val lines: List<String>,
        val baseline: Int,
        val bottom: Int,
        val rewardBox: RewardBoxLayout?,
        val voters: List<String>,
        val voterBaseline: Int?,
    )

    private data class EventLayout(
        val x: Int,
        val y: Int,
        val w: Int,
        val h: Int,
        val textLines: List<String>,
        val eventRewardBox: RewardBoxLayout?,
        val options: List<EventOptionLayout>,
    )

    private fun layoutEvent(container: GameContainer, event: xyz.znix.xftl.coop.protocol.CampaignEventPresentation): EventLayout {
        // Match DialogueWindow's vanilla geometry: text at x+18/y+35, numbered
        // text options, and single-player-style reward boxes.
        val textXOffset = 18
        val eventReward = event.rewards?.let(rewardRenderer::visualFor)?.takeIf { it.hasAnything }
        val eventRewardSize = eventReward?.let(rewardRenderer::measure)
        val w = max(602, (eventRewardSize?.x ?: 0) + 60)
        val maxWidth = w - textXOffset - 25
        val text = event.text + event.extraText
        val textLines = eventFont.wrapString(text, maxWidth)
        val textLastBaseline = 35 + (textLines.size - 1).coerceAtLeast(0) * 20

        var cursor: Int
        var eventRewardBox: RewardBoxLayout? = null
        if (eventReward != null && eventRewardSize != null) {
            val boxMiddleY = textLastBaseline + 43
            val boxY = max(boxMiddleY - eventRewardSize.y / 2, textLastBaseline + CoopEventRewardRenderer.RESOURCE_TOP_MARGIN)
            val boxX = (w - eventRewardSize.x) / 2
            eventRewardBox = RewardBoxLayout(eventReward, boxX, boxY, eventRewardSize.x, eventRewardSize.y)
            cursor = max(textLastBaseline + 95, boxY + eventRewardSize.y + CoopEventRewardRenderer.RESOURCE_OPTIONS_MARGIN)
        } else {
            cursor = textLastBaseline + 45
        }

        val votes = session.ballot?.takeIf { it.kind.name == "EVENT" }?.votes ?: emptyMap()
        val options = event.choices.mapIndexed { index, choice ->
            val choiceText = "${index + 1}. ${choice.text}"
            val reward = rewardRenderer.visualFor(choice.rewards).takeIf { it.hasAnything }
            val voters = votes.filterValues { it == choice.choiceId }.keys
                .mapNotNull { seat -> session.lobby?.seats?.firstOrNull { it.seatId == seat }?.playerName }

            fun finishOption(lines: List<String>, baseline: Int, contentBottom: Int, rewardBox: RewardBoxLayout?): EventOptionLayout {
                val voterBaseline = if (voters.isEmpty()) null else contentBottom + 10
                cursor = contentBottom + if (voters.isEmpty()) 0 else 14
                return EventOptionLayout(choice, index, lines, baseline, cursor, rewardBox, voters, voterBaseline)
            }

            if (reward == null) {
                val lines = eventFont.wrapString(choiceText, maxWidth)
                val baseline = cursor + 15
                val choiceBottom = baseline + (lines.size - 1) * 20
                finishOption(lines, baseline, choiceBottom + 17, null)
            } else {
                val boxSize = rewardRenderer.measure(reward)
                val textResourceMargin = 10

                // As in single-player, reserve the right-hand side for the
                // reward box while wrapping the choice text.
                val maxBoxRHS = w - 34
                val maxBoxX = maxBoxRHS - boxSize.x
                val maxTextX = maxBoxX - textResourceMargin
                val lines = eventFont.wrapString(choiceText, maxTextX - textXOffset)

                val textTop = cursor + (boxSize.y - CoopEventRewardRenderer.FONT_HEIGHT) / 2
                val baseline = textTop + CoopEventRewardRenderer.FONT_HEIGHT
                val textEndBaseline = baseline + (lines.size - 1) * 20

                val boxX: Int
                val boxY: Int
                if (lines.size == 1) {
                    boxX = textXOffset + eventFont.getWidth(choiceText) + textResourceMargin
                    boxY = cursor
                } else {
                    val firstLineTop = baseline - CoopEventRewardRenderer.FONT_HEIGHT
                    val textHeight = textEndBaseline - firstLineTop
                    boxX = maxBoxX
                    boxY = firstLineTop + textHeight / 2 - boxSize.y / 2
                }

                val boxBottom = boxY + boxSize.y
                val contentBottom = max(
                    textEndBaseline + 17,
                    boxBottom - CoopEventRewardRenderer.ROW_GAP + CoopEventRewardRenderer.RESOURCE_BOTTOM_MARGIN,
                )
                finishOption(
                    lines, baseline, contentBottom,
                    RewardBoxLayout(reward, boxX, boxY, boxSize.x, boxSize.y),
                )
            }
        }
        val h = max(377, cursor + 10)
        val x = (container.width - w) / 2
        val y = (container.height - h) / 2
        val positionedOptions = options.map {
            it.copy(
                baseline = it.baseline + y,
                bottom = it.bottom + y,
                rewardBox = it.rewardBox?.offset(x, y),
                voterBaseline = it.voterBaseline?.plus(y),
            )
        }
        return EventLayout(
            x, y, w, h, textLines, eventRewardBox?.offset(x, y), positionedOptions,
        )
    }

    private fun drawEvent(container: GameContainer, event: xyz.znix.xftl.coop.protocol.CampaignEventPresentation, g: Graphics) {
        val layout = layoutEvent(container, event)
        scene.windowRenderer.render(layout.x, layout.y, layout.w, layout.h)
        smallFont.drawStringLeftAligned(
            (layout.x + layout.w - 18).toFloat(),
            layout.y + 18f,
            if (event.perPlayer) "PERSONAL EVENT" else "FLEET PAUSED FOR VOTE",
            Colour.lightGray,
        )
        val textX = layout.x + 18f
        layout.textLines.forEachIndexed { index, line ->
            eventFont.drawString(textX, (layout.y + 35 + index * 20).toFloat(), line, Colour.white)
        }
        layout.eventRewardBox?.let { box ->
            rewardRenderer.draw(g, box.reward, ConstPoint(box.x, box.y), ConstPoint(box.width, box.height), Colour.white)
        }
        for (option in layout.options) {
            val hovered = uiMouseX in layout.x + 18 until layout.x + layout.w - 25 &&
                uiMouseY in option.baseline - 11 until option.bottom
            val colour = when {
                !option.choice.enabled -> Constants.TEXT_OPTION_DISABLED
                hovered -> Constants.TEXT_OPTION_HOVER
                option.choice.blue -> Constants.TEXT_OPTION_BLUE
                else -> Colour.white
            }
            option.lines.forEachIndexed { lineIndex, line ->
                eventFont.drawString(textX, (option.baseline + lineIndex * 20).toFloat(), line, colour)
            }
            option.rewardBox?.let { box ->
                rewardRenderer.draw(g, box.reward, ConstPoint(box.x, box.y), ConstPoint(box.width, box.height), colour)
            }
            if (option.voters.isNotEmpty() && option.voterBaseline != null) {
                val label = "Voted: ${option.voters.joinToString(", ")}"
                smallFont.drawStringLeftAligned(
                    (layout.x + layout.w - 28).toFloat(),
                    option.voterBaseline.toFloat(),
                    label.take(52),
                    Colour.lightGray,
                )
            }
        }
    }

    private fun sessionIdTop(voting: Boolean): Int? {
        if (session.pause?.reconnectHold != true || session.gameId == null)
            return null
        return if (voting) 156 else 72
    }

    private fun reconnectPanel(container: GameContainer): IntArray {
        val voting = session.reconnectVote?.takeIf { !it.resolved } != null
        val width = 430
        val height = sessionIdTop(voting)?.plus(68) ?: if (voting) 165 else 105
        return intArrayOf((container.width - width) / 2, 105, width, height)
    }

    private fun drawPauseAndReconnectStatus(container: GameContainer, g: Graphics) {
        val pause = session.pause
        if (pause?.reconnectHold == true) {
            val (x, y, w, h) = reconnectPanel(container)
            scene.windowRenderer.render(x, y, w, h)
            font.drawStringCentred(x.toFloat(), y + 28f, w.toFloat(), "CONNECTION HOLD", Colour.white)
            val disconnected = session.lobby?.seats?.filter { !it.connected }?.map { it.playerName } ?: emptyList()
            val waiting = if (disconnected.isEmpty()) "Waiting for a captain to reconnect" else
                "Waiting for ${disconnected.joinToString(", ")} to reconnect"
            smallFont.drawStringCentred(x.toFloat(), y + 52f, w.toFloat(), waiting.take(72), Colour.lightGray)
            val vote = session.reconnectVote?.takeIf { !it.resolved }
            if (vote != null) {
                smallFont.drawStringCentred(x.toFloat(), y + 76f, w.toFloat(),
                    "Keep waiting, resume without them, or end the campaign.", Colour.lightGray)
                drawButton(g, x + 45, y + 95, 150, "RESUME (${vote.resumeVotes})", session.seatId in vote.eligibleSeatIds)
                drawButton(g, x + w - 195, y + 95, 150, "END (${vote.endVotes})", session.seatId in vote.eligibleSeatIds)
                smallFont.drawStringCentred(x.toFloat(), y + 143f, w.toFloat(),
                    "${vote.eligibleSeatIds.size} connected captain(s) may vote", Colour.lightGray)
            }
            val continuationGameId = session.gameId
            if (continuationGameId != null) {
                sessionIdTop(vote != null)?.let { top ->
                    smallFont.drawStringCentred(x.toFloat(), y + top.toFloat(), w.toFloat(),
                        "ROOM / SAVE ID", Colour.lightGray)
                    font.drawStringCentred(x.toFloat(), y + top + 24f, w.toFloat(), continuationGameId, Colour.white)
                    drawButton(g, x + w / 2 - 45, y + top + 34, 90, "COPY ID", true)
                }
            }
            return
        }
        val eventPaused = session.event?.presentation?.open == true
        if (!eventPaused && pause?.tacticalPaused != true)
            return

        val pauseImg = scene.getImg("img/Text_pause2.png")
        val imgY = container.height - 193 - scene.shipUI.weaponBoxStackHeight
        val imgX = container.width / 2 - pauseImg.width / 2
        pauseImg.draw(imgX, imgY)
        val ownerName = pause?.ownerSeatId?.let { ownerId ->
            session.lobby?.seats?.firstOrNull { it.seatId == ownerId }?.playerName
        }
        val text = when {
            eventPaused -> if (session.event?.presentation?.perPlayer == true) "PAUSED - EVENT" else "PAUSED - EVENT VOTE"
            pause?.ownerSeatId == session.seatId -> {
            val pauseKey = scene.getButtonNameForHotkey(VanillaHotkeys.PAUSE, "<unbound>")
            "PAUSED - Press ESC or $pauseKey to resume"
            }
            else -> "PAUSED BY ${ownerName ?: "another captain"}"
        }
        smallFont.drawStringCentred(
            container.width / 2f, (imgY + 64).toFloat(), 0f,
            text, Constants.PAUSE_TEXT_COLOUR,
        )
    }

    private fun drawButton(
        g: Graphics,
        x: Int,
        y: Int,
        w: Int,
        text: String,
        enabled: Boolean,
        hoverX: Int = uiMouseX,
        hoverY: Int = uiMouseY,
    ) {
        val hover = enabled && hoverX in x until x + w && hoverY in y until y + 28
        g.colour = if (hover) Constants.UI_BUTTON_HOVER else Constants.SECTOR_CUTOUT_TEXT
        Buttons.drawRounded(g, x, y, w, 28, 4)
        smallFont.drawStringCentred(x.toFloat(), y + 19f, w.toFloat(), text, if (enabled) Constants.JUMP_DISABLED_TEXT else Colour.gray)
    }

    override fun mousePressed(button: Int, x: Int, y: Int) {
        val uiX = uiCoordinate(x)
        val uiY = uiCoordinate(y)
        if (handleGameFinishedClick(button, uiX, uiY, interfaceContainer(main.gameContainer))) return
        if (button == Input.MOUSE_MIDDLE_BUTTON) {
            trySendPing(x, y)
            return
        }
        if (button != Input.MOUSE_LEFT_BUTTON && button != Input.MOUSE_RIGHT_BUTTON) return
        if (scene.shipUI.isWindowOpen) {
            val pos = playerShipPosition()
            scene.shipUI.mouseClick(button, x, y, ConstPoint(pos[0], pos[1]))
            return
        }
        if (handleOverlayClick(button, uiX, uiY)) return
        if (handleAlliedPanelClick(uiX, uiY)) return

        if (processStockTargetClick(button, x, y)) return
        if (button == Input.MOUSE_RIGHT_BUTTON && handleCoopCrewMove(x, y)) return
        delegateStockMouseDown(button, x, y)
    }

    override fun mouseReleased(button: Int, x: Int, y: Int) {
        if (scene.shipUI.isWindowOpen) {
            val pos = playerShipPosition()
            scene.shipUI.mouseUp(button, x, y, ConstPoint(pos[0], pos[1]))
            return
        }
        val local = localProjection() ?: return
        val before = captureControlState(local)
        val pos = playerShipPosition()
        scene.shipUI.mouseUp(button, x, y, ConstPoint(pos[0], pos[1]))
        sendControlChanges(local, before)
    }

    override fun mouseWheelMoved(change: Int) {
        if (scene.shipUI.isWindowOpen)
            scene.shipUI.mouseScroll(change)
    }

    private data class ControlState(
        val systems: Map<Long, Int>,
        val weapons: Map<Int, Boolean>,
        val drones: Map<Int, Boolean>,
        val weaponTargetKind: Map<Int, CoopCommandKind?>,
        val weaponAutofire: Map<Int, Boolean>,
        val doors: Map<Long, Boolean>,
    )

    private fun ownsProjection(projection: ProjectionShip): Boolean =
        projection.snapshot.ownerSeatId == session.seatId

    private fun localProjection(): ProjectionShip? =
        projections.values.firstOrNull(::ownsProjection)

    private fun handleCrewStationsClicked(save: Boolean) {
        if (localProjection() == null) return
        val snap = session.snapshot ?: return
        val kind = if (save) CoopCommandKind.SAVE_CREW_POSITIONS else CoopCommandKind.RETURN_CREW_POSITIONS
        queueCommand(snap, 0L, kind, 0L)
        status = if (save) "Save stations order pending" else "Return to stations order pending"
    }

    private fun handleCrewDismissed(crew: LivingCrew) {
        val local = localProjection() ?: return
        val snapshot = session.snapshot ?: return
        if (crew.ownerShip !== local.ship) return
        val crewId = local.cloningCrew.entries.firstOrNull { it.value === crew }?.key
            ?: projections.values.firstNotNullOfOrNull { projection ->
                projection.crew.entries.firstOrNull { it.value === crew }?.key
            } ?: return
        queueCommand(snapshot, crewId, CoopCommandKind.DISMISS_CREW, 0L)
        status = "Crew dismissal pending"
    }

    private fun handleLockdownActivated(crew: CrewCrystal) {
        val snap = session.snapshot ?: return
        val local = localProjection() ?: return
        val owner = crew.ownerShip
        val commandable = owner === local.ship ||
                (crew.room.ship === local.ship && owner?.coopFleetMember == true)
        if (!commandable || !crew.canLockDown)
            return
        val crewId = projections.values.firstNotNullOfOrNull { projection ->
            projection.crew.entries.firstOrNull { it.value === crew }?.key
        } ?: return
        queueCommand(snap, crewId, CoopCommandKind.ACTIVATE_LOCKDOWN, 0L)
        status = "Lockdown order pending"
    }

    private fun handleBeamTargeted(beam: SelectedTarget.BeamAim) {
        val snap = session.snapshot ?: return
        val targetProjection = projections.values.firstOrNull { it.ship == beam.targetShip } ?: return
        val weaponIndex = scene.player.hardpoints.indexOfFirst { it.weapon == beam.weapon }
        if (weaponIndex < 0) return
        val autofireFlag = if (beam.autofire) COOP_TARGET_AUTOFIRE_FLAG else 0L
        queueCommand(
            snap,
            weaponIndex.toLong(),
            CoopCommandKind.TARGET_BEAM,
            targetProjection.snapshot.id or autofireFlag,
            beamTarget = BeamTarget(beam.startShipPoint.x, beam.startShipPoint.y, beam.angle, beam.length),
        )
        status = "Beam target order pending"
    }

    private fun handleHackingTargeted(hacking: Hacking, room: Room) {
        val local = localProjection() ?: return
        val targetProjection = projections.values.firstOrNull { it.ship == room.ship } ?: return
        val snap = session.snapshot
        val systemId = systemEntityId(local, hacking)
        val roomId = roomEntity(targetProjection, room)
        if (snap == null || systemId == null || roomId == null || hacking !in local.ship.hackingSystems) {
            status = "Hacking order rejected: unknown target"
            return
        }
        if (!scene.isEnemyOf(local.ship, room.ship)) {
            status = "Hacking target unavailable"
            return
        }
        queueCommand(snap, systemId, CoopCommandKind.TARGET_HACKING, roomId)
        hacking.setCoopProjectionPendingTarget(room)
        status = "Hacking order pending"
    }

    private fun handleHackingActivated(hacking: Hacking) {
        val local = localProjection() ?: return
        val snap = session.snapshot
        val systemId = systemEntityId(local, hacking)
        if (snap == null || systemId == null || hacking !in local.ship.hackingSystems) {
            status = "Hacking pulse unavailable"
            return
        }
        queueCommand(snap, systemId, CoopCommandKind.ACTIVATE_HACKING, 0L)
        status = "Hacking pulse order pending"
    }

    private fun handleCloakingActivated(cloaking: Cloaking) {
        val local = localProjection() ?: return
        val snap = session.snapshot
        val systemId = systemEntityId(local, cloaking)
        if (snap == null || systemId == null || cloaking !in local.ship.cloakingSystems) {
            status = "Cloak unavailable"
            return
        }
        queueCommand(snap, systemId, CoopCommandKind.ACTIVATE_CLOAKING, 0L)
        status = "Cloak order pending"
    }

    private fun handleBatteryActivated(battery: BackupBattery) {
        val local = localProjection() ?: return
        val snap = session.snapshot
        val systemId = systemEntityId(local, battery)
        if (snap == null || systemId == null || battery !in local.ship.batterySystems) {
            status = "Battery unavailable"
            return
        }
        queueCommand(snap, systemId, CoopCommandKind.ACTIVATE_BATTERY, 0L)
        status = "Battery order pending"
    }

    private fun systemEntityId(projection: ProjectionShip, system: AbstractSystem): Long? {
        val room = system.room ?: return null
        return projection.snapshot.rooms.firstOrNull { it.localRoomId == room.id }?.systemId
    }

    private fun captureControlState(projection: ProjectionShip): ControlState {
        val systems = projection.ship.systems.filterIsInstance<MainSystem>().mapIndexedNotNull { index, system ->
            projection.snapshot.systems.getOrNull(index)?.id?.to(system.powerSelected)
        }.toMap()
        val weapons = projection.ship.hardpoints.mapIndexedNotNull { index, hardpoint ->
            hardpoint.weapon?.let { index to it.isPowered }
        }.toMap()
        val weaponTargetKind = projection.ship.hardpoints.mapIndexedNotNull { index, hardpoint ->
            hardpoint.weapon?.let { weapon ->
                val target = projection.ship.weaponsFor(weapon)?.selectedTargets?.getTarget(index)
                val kind = when (target) {
                    null -> null
                    is SelectedTarget.BeamAim -> CoopCommandKind.TARGET_BEAM
                    else -> CoopCommandKind.TARGET_ENEMY
                }
                index to kind
            }
        }.toMap()
        val weaponAutofire = projection.ship.hardpoints.mapIndexedNotNull { index, hardpoint ->
            hardpoint.weapon?.let { weapon ->
                index to (projection.ship.weaponsFor(weapon)?.selectedTargets?.getTarget(index)?.autofire == true)
            }
        }.toMap()
        val doors = projection.snapshot.doors.mapNotNull { snapshotDoor ->
            val door = projection.localDoor(snapshotDoor) ?: return@mapNotNull null
            snapshotDoor.id to door.isSetOpen
        }.toMap()
        return ControlState(
            systems, weapons, coopDronePowerStates(projection.ship), weaponTargetKind, weaponAutofire, doors,
        )
    }

    private fun projectedPowerLevels(projection: ProjectionShip): List<SnapshotPowerLevel> {
        return projection.ship.systems.filterIsInstance<MainSystem>().mapIndexedNotNull { index, system ->
            projection.snapshot.systems.getOrNull(index)?.let { SnapshotPowerLevel(it.id, system.powerSelected) }
        }
    }

    private fun sendControlChanges(projection: ProjectionShip, before: ControlState) {
        if (!ownsProjection(projection)) return
        val snap = session.snapshot ?: return
        for ((entityId, beforeOpen) in before.doors) {
            val snapshotDoor = projection.snapshot.doors.firstOrNull { it.id == entityId } ?: continue
            val door = projection.localDoor(snapshotDoor) ?: continue
            if (door.isSetOpen != beforeOpen) {
                queueCommand(snap, entityId, CoopCommandKind.SET_DOOR_OPEN, if (door.isSetOpen) 1L else 0L)
                status = "Door order pending"
            }
        }
        projection.ship.hardpoints.forEachIndexed { index, hardpoint ->
            val weapon = hardpoint.weapon ?: return@forEachIndexed
            if (before.weapons[index] != weapon.isPowered) {
                queueCommand(snap, index.toLong(), CoopCommandKind.SET_WEAPON_POWER, if (weapon.isPowered) 1L else 0L)
                status = "Weapon power order pending"
            }
            val target = projection.ship.weaponsFor(weapon)?.selectedTargets?.getTarget(index)
            val targetKind = before.weaponTargetKind[index]
            if (targetKind != null && target == null) {
                queueCommand(snap, index.toLong(), CoopCommandKind.CANCEL_ORDER, targetKind.ordinal.toLong())
                status = "Weapon cancel order pending"
            }
        }
        val dronePower = coopDronePowerStates(projection.ship)
        for ((slot, beforePowered) in before.drones) {
            val powered = dronePower[slot] ?: continue
            if (powered != beforePowered) {
                val targetShipId = focusedShipId?.takeIf { id ->
                    powered &&
                        coopDroneBlueprintAtSlot(projection.ship, slot)?.type == DroneBlueprint.DroneType.SHIP_REPAIR &&
                        projections[id]?.snapshot?.ally == true
                }
                queueCommand(
                    snap,
                    slot.toLong(),
                    CoopCommandKind.SET_DRONE_POWER,
                    if (powered) 1L else 0L,
                    droneTargetShipId = targetShipId,
                )
                status = "Drone power order pending"
            }
        }
        var powerAnchor: Long? = null
        projection.ship.systems.filterIsInstance<MainSystem>().forEachIndexed { index, system ->
            val entityId = projection.snapshot.systems.getOrNull(index)?.id ?: return@forEachIndexed
            if (before.systems[entityId] != system.powerSelected && powerAnchor == null)
                powerAnchor = entityId
        }
        powerAnchor?.let { entityId ->
            queueCommand(snap, entityId, CoopCommandKind.SET_SYSTEM_POWER, 0L, projectedPowerLevels(projection))
            status = "Power order pending"
        }
        projection.ship.hardpoints.forEachIndexed { index, hardpoint ->
            val weapon = hardpoint.weapon ?: return@forEachIndexed
            val target = projection.ship.weaponsFor(weapon)?.selectedTargets?.getTarget(index) ?: return@forEachIndexed
            if (before.weaponAutofire[index] != target.autofire) {
                queueCommand(snap, index.toLong(), CoopCommandKind.SET_WEAPON_AUTO_FIRE, if (target.autofire) 1L else 0L)
                status = "Weapon autofire order pending"
            }
        }
    }

    private fun queueCommand(
        snapshot: CoopMessage.BattleSnapshot,
        entityId: Long,
        kind: CoopCommandKind,
        value: Long,
        powerLevels: List<SnapshotPowerLevel> = emptyList(),
        beamTarget: BeamTarget? = null,
        droneTargetShipId: Long? = null,
    ) {
        pendingCommands.addLast(
            PendingCommand(snapshot.encounterId, entityId, kind, value, powerLevels, beamTarget, droneTargetShipId),
        )
    }

    private fun flushPendingCommand(snapshot: CoopMessage.BattleSnapshot) {
        if (commandInFlight)
            return
        while (pendingCommands.isNotEmpty()) {
            val pending = pendingCommands.removeFirst()
            if (pending.encounterId != snapshot.encounterId)
                continue
            val expectedRevision = maxOf(
                snapshot.revision,
                commandRevision ?: snapshot.revision,
                session.pause?.revision ?: 0,
            )
            session.send(
                CoopMessage.Command(
                    session.client.nextCommandId(), pending.encounterId, pending.entityId,
                    expectedRevision, pending.kind, pending.value, pending.powerLevels, pending.beamTarget,
                    pending.droneTargetShipId,
                ),
            )
            inFlightCommand = pending
            commandInFlight = true
            return
        }
    }

    private fun delegateStockMouseDown(button: Int, x: Int, y: Int) {
        val local = localProjection() ?: return
        val before = captureControlState(local)
        val pos = playerShipPosition()
        val shift = main.gameContainer.input.isKeyDown(Input.KEY_LSHIFT) || main.gameContainer.input.isKeyDown(Input.KEY_RSHIFT)
        scene.shipUI.mouseClick(button, x, y, ConstPoint(pos[0], pos[1]), shift)
        sendControlChanges(local, before)
    }

    private fun roomAt(ship: Ship, shipX: Int, shipY: Int, x: Int, y: Int): Room? {
        val localX = x - shipX
        val localY = y - shipY
        return ship.rooms.firstOrNull { room ->
            localX >= room.offsetX && localY >= room.offsetY &&
                localX < room.offsetX + room.width * 35 && localY < room.offsetY + room.height * 35
        }
    }

    private fun roomEntity(projection: ProjectionShip, room: Room): Long? =
        projection.snapshot.rooms.firstOrNull { it.localRoomId == room.id }?.id

    private fun queueTeleportTarget(projection: ProjectionShip, room: Room): Boolean {
        val send = scene.shipUI.teleportMode ?: return false
        val snap = session.snapshot
        val roomEntityId = roomEntity(projection, room)
        if (snap == null || roomEntityId == null) {
            status = "Teleport order rejected: unknown room"
            scene.clickEvent = null
            return true
        }
        val kind = if (send) CoopCommandKind.TELEPORT_SEND else CoopCommandKind.TELEPORT_RETRIEVE
        queueCommand(snap, roomEntityId, kind, 0L)
        status = if (send) "Teleport order pending" else "Retrieval order pending"
        scene.clickEvent = null
        return true
    }

    private fun queueMindControlTarget(projection: ProjectionShip, room: Room): Boolean {
        val system = scene.shipUI.selectedMindControl ?: return false
        val snap = session.snapshot
        val local = localProjection()
        val systemIndex = local?.ship?.systems?.filterIsInstance<MainSystem>()?.indexOf(system) ?: -1
        val systemSnapshot = local?.snapshot?.systems?.getOrNull(systemIndex)
        val roomId = roomEntity(projection, room)
        val focusedFleetTarget = projection.snapshot.ally && projection.snapshot.id == focusedShipId
        if (snap != null && systemSnapshot?.name == system.codename && roomId != null && system.ready &&
            (scene.isEnemyOf(local?.ship, room.ship) || focusedFleetTarget)
        ) {
            queueCommand(snap, systemSnapshot.id, CoopCommandKind.TARGET_MIND_CONTROL, roomId)
            system.pendingRoom = room
            status = "Mind control order pending"
        } else {
            status = "Mind control target unavailable"
        }
        scene.clickEvent = null
        return true
    }

    private fun processStockTargetClick(button: Int, x: Int, y: Int): Boolean {
        val listener = scene.clickEvent ?: return false
        if (button == Input.MOUSE_RIGHT_BUTTON) {
            scene.clickEvent = null
            scene.shipUI.cancelWeaponTargeting()
            return true
        }
        if (button != Input.MOUSE_LEFT_BUTTON) return false

        val playerPos = playerShipPosition()
        val viewX = scene.toViewX(x)
        val viewY = scene.toViewY(y)
        val focused = projections[focusedShipId]
        var room = focused?.let { roomAt(it.ship, playerPos[0], playerPos[1], viewX, viewY) }
        var roomProjection = focused
        if (room == null) {
            for (opponent in scene.opponents) {
                val pos = opponent.ui.shipPos
                val opponentRoom = roomAt(opponent.ship, pos.x, pos.y, viewX, viewY)
                if (opponentRoom != null) {
                    room = opponentRoom
                    roomProjection = projections.values.firstOrNull { it.ship == opponent.ship }
                    break
                }
            }
        }
        val targetRoom = room ?: return false
        val projection = roomProjection ?: return false
        if (!listener.canTargetRoom(targetRoom)) return false

        if (queueMindControlTarget(projection, targetRoom)) return true
        if (queueTeleportTarget(projection, targetRoom)) return true

        val weaponIndex = scene.shipUI.coopTargetingWeapon
        val roomEntityId = roomEntity(projection, targetRoom)
        val snap = session.snapshot
        val weapon = weaponIndex?.let { localProjection()?.ship?.hardpoints?.getOrNull(it)?.weapon }
        if (weaponIndex != null && roomEntityId != null && snap != null && !projection.snapshot.ally &&
            weapon !is BeamBlueprint.BeamInstance
        ) {
            val autofireFlag = if (scene.shipUI.coopAimingWithAutofire) COOP_TARGET_AUTOFIRE_FLAG else 0L
            queueCommand(snap, weaponIndex.toLong(), CoopCommandKind.TARGET_ENEMY, roomEntityId or autofireFlag)
            status = "Weapon target order pending"
        }
        listener.roomClicked(targetRoom, main.gameContainer)
        scene.clickEvent = null
        return true
    }

    private fun handleCoopCrewMove(x: Int, y: Int): Boolean {
        if (scene.shipUI.coopBeamTargeting) return false
        val local = localProjection() ?: return false
        var projection: ProjectionShip? = null
        var room: Room? = null
        val uiX = uiCoordinate(x)
        val uiY = uiCoordinate(y)
        for (panel in alliedPanels(interfaceContainer(main.gameContainer))) {
            val panelRoom = alliedPanelRoom(panel, uiX, uiY)
            if (panelRoom != null) {
                projection = panel.projection
                room = panelRoom
                break
            }
        }
        if (room == null) {
            val focused = projections[focusedShipId]
            val pos = playerShipPosition()
            val viewX = scene.toViewX(x)
            val viewY = scene.toViewY(y)
            val focusedRoom = focused?.let { roomAt(it.ship, pos[0], pos[1], viewX, viewY) }
            if (focusedRoom != null) {
                projection = focused
                room = focusedRoom
            }
        }
        if (room == null) {
            val viewX = scene.toViewX(x)
            val viewY = scene.toViewY(y)
            for (opponent in scene.opponents) {
                val pos = opponent.ui.shipPos
                val opponentRoom = roomAt(opponent.ship, pos.x, pos.y, viewX, viewY)
                if (opponentRoom != null) {
                    projection = projections.values.firstOrNull { it.ship == opponent.ship }
                    room = opponentRoom
                    break
                }
            }
        }
        val targetProjection = projection ?: return false
        val targetRoom = room ?: return false
        val snap = session.snapshot ?: return true
        val roomEntityId = roomEntity(targetProjection, targetRoom) ?: return true
        var sent = false
        for (member in scene.shipUI.coopSelectedCrew) {
            val living = member as? LivingCrew ?: continue
            val owner = living.ownerShip
            val commandable = owner === local.ship ||
                    (living.room.ship === local.ship && owner?.coopFleetMember == true)
            if (!commandable || living.mindControlledBy != null || living.room.ship !== targetProjection.ship)
                continue
            val crewId = targetProjection.crew.entries.firstOrNull { it.value == member }?.key ?: continue
            queueCommand(snap, crewId, CoopCommandKind.MOVE_CREW, roomEntityId)
            sent = true
        }
        if (sent) status = "Move order pending"
        return true
    }

    private fun handleContinuationIdClick(button: Int, x: Int, y: Int, container: GameContainer): Boolean {
        if (button != Input.MOUSE_LEFT_BUTTON) return false
        val voting = session.reconnectVote?.takeIf { !it.resolved } != null
        val top = sessionIdTop(voting) ?: return false
        val (panelX, panelY, panelW) = reconnectPanel(container)
        if (!hit(x, y, panelX + panelW / 2 - 45, panelY + top + 34, 90, 28))
            return false
        val gameId = session.gameId ?: return true
        try {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(gameId), null)
            status = "Room/save ID copied"
        } catch (_: Exception) {
            status = "Clipboard is unavailable"
        }
        return true
    }

    private fun handleReconnectVoteClick(button: Int, x: Int, y: Int, container: GameContainer): Boolean {
        if (button != Input.MOUSE_LEFT_BUTTON) return false
        if (session.pause?.reconnectHold != true) return false
        val vote = session.reconnectVote?.takeIf { !it.resolved } ?: return false
        if (session.seatId !in vote.eligibleSeatIds) return false
        val (panelX, panelY, panelW) = reconnectPanel(container)
        if (hit(x, y, panelX + 45, panelY + 95, 150, 28)) {
            session.send(CoopMessage.ReconnectVote(true))
            return true
        }
        if (hit(x, y, panelX + panelW - 195, panelY + 95, 150, 28)) {
            session.send(CoopMessage.ReconnectVote(false))
            return true
        }
        return false
    }

    private fun handleOverlayClick(button: Int, x: Int, y: Int): Boolean {
        val container = interfaceContainer(main.gameContainer)
        if (handleContinuationIdClick(button, x, y, container)) return true
        if (handleReconnectVoteClick(button, x, y, container)) return true
        val event = session.event?.presentation?.takeIf { it.open }
        if (event != null) {
            val layout = layoutEvent(container, event)
            for (option in layout.options) {
                val inX = x in layout.x + 18 until layout.x + layout.w - 25
                val inY = y in option.baseline - 11 until option.bottom
                if (option.choice.enabled && inX && inY) {
                    if (event.perPlayer) {
                        session.send(CoopMessage.PersonalEventChoice(event.revision, option.choice.choiceId))
                    } else {
                        val ballot = session.ballot?.takeIf {
                            it.kind == xyz.znix.xftl.coop.protocol.CampaignBallotKind.EVENT && it.resolvedChoiceId == null
                        }
                        if (ballot != null)
                            session.send(CoopMessage.CampaignVote(ballot.ballotId, ballot.revision, option.choice.choiceId))
                    }
                    return true
                }
            }
        }
        return false
    }

    private fun alliedPanelRoom(panel: AlliedPanel, x: Int, y: Int): Room? {
        val projection = panel.projection
        val scale = alliedPanelShipScale(panel, projection)
        val centreX = panel.x + panel.w / 2f
        val centreY = panel.y + 108f * (panel.w / 270f)
        val inverseRotation = Math.toRadians((-alliedViewRotation * 90).toDouble())
        val dx = x - centreX
        val dy = y - centreY
        val unflippedX = dx / scale
        val unflippedY = dy / scale
        val localX = (unflippedX * cos(inverseRotation) - unflippedY * sin(inverseRotation)).toFloat() +
            projection.width / 2f
        val localY = (unflippedX * sin(inverseRotation) + unflippedY * cos(inverseRotation)).toFloat() +
            projection.height / 2f
        return projection.ship.rooms.firstOrNull { room ->
            localX >= room.offsetX && localY >= room.offsetY &&
                localX < room.offsetX + room.width * 35 && localY < room.offsetY + room.height * 35
        }
    }

    private fun handleAlliedPanelClick(x: Int, y: Int): Boolean {
        for (panel in alliedPanels(interfaceContainer(main.gameContainer))) {
            val panelScale = panel.w / 270f
            if (hit(
                    x, y,
                    panel.x + (188 * panelScale).roundToInt(),
                    panel.y + (5 * panelScale).roundToInt(),
                    (72 * panelScale).roundToInt(),
                    (28 * panelScale).roundToInt(),
                )
            ) {
                focusedShipId = panel.projection.snapshot.id
                return true
            }
            val room = alliedPanelRoom(panel, x, y) ?: continue
            if (scene.shipUI.selectedMindControl != null) {
                status = "Focus the allied ship to target it with mind control"
                return true
            }
            if (scene.clickEvent?.canTargetRoom(room) == true && queueTeleportTarget(panel.projection, room))
                return true
        }
        return false
    }

    private fun rotateFocusedPlayer(direction: Int) {
        val snapshot = session.snapshot ?: return
        val allies = snapshot.ships.filter { it.ally }.map { it.id }
        if (allies.isEmpty()) return
        val current = allies.indexOf(focusedShipId).takeIf { it >= 0 } ?: 0
        focusedShipId = allies[(current + direction + allies.size) % allies.size]
        val seat = projections[focusedShipId]?.snapshot?.ownerSeatId
        val name = session.lobby?.seats?.firstOrNull { it.seatId == seat }?.playerName
        status = if (name == null) "Focused allied ship" else "Focused $name"
    }

    override fun keyPressed(key: Int, c: Char) {
        if (gameFinishedVisible()) {
            if (key == Input.KEY_ESCAPE || key == Input.KEY_ENTER)
                gameFinishedDismissed = true
            return
        }
        if (key == pauseKeyCode()) {
            toggleTacticalPause()
            return
        }
        if (key == Input.KEY_TAB) {
            val reverse = main.gameContainer.input.isKeyDown(Input.KEY_LSHIFT) || main.gameContainer.input.isKeyDown(Input.KEY_RSHIFT)
            rotateFocusedPlayer(if (reverse) -1 else 1)
            return
        }
        if (key == Input.KEY_ESCAPE) {
            if (scene.shipUI.isWindowOpen) {
                scene.shipUI.escapePressed()
            } else {
                scene.shipUI.showPauseWindow()
            }
            return
        }
        if (c == '+' || c == '=') adjustPower(1)
        if (c == '-') adjustPower(-1)
        val shift = main.gameContainer.input.isKeyDown(Input.KEY_LSHIFT) || main.gameContainer.input.isKeyDown(Input.KEY_RSHIFT)
        scene.hotkeyManager.byID[VanillaHotkeys.SYS_ACTION_CLOAKING]?.let { hotkey ->
            val binding = scene.reverseHotkeyBindings[hotkey]
            if (binding != null && key == binding.keyID) {
                val local = localProjection()
                if (local != null) {
                    for (system in local.ship.cloakingSystems)
                        system.hotkeyPressed(hotkey)
                }
                return
            }
        }
        scene.hotkeyManager.byID[VanillaHotkeys.SYS_ACTION_HACKING]?.let { hotkey ->
            val binding = scene.reverseHotkeyBindings[hotkey]
            if (binding != null && key == binding.keyID) {
                val local = localProjection()
                if (local != null) {
                    for (system in local.ship.hackingSystems)
                        system.hotkeyPressed(hotkey)
                }
                return
            }
        }
        scene.hotkeyManager.byID[VanillaHotkeys.LOCKDOWN_ACTIVATE]?.let { hotkey ->
            val binding = scene.reverseHotkeyBindings[hotkey]
            if (binding != null && key == binding.keyID) {
                for (crew in scene.shipUI.coopSelectedCrew) {
                    if (crew is CrewCrystal && crew.playerControllable)
                        handleLockdownActivated(crew)
                }
                return
            }
        }
        for ((index, hotkeyId) in VanillaHotkeys.DRONE_SLOTS.withIndex()) {
            val hotkey = scene.hotkeyManager.byID[hotkeyId] ?: continue
            val button = scene.reverseHotkeyBindings[hotkey] ?: continue
            if (key != button.keyID)
                continue
            val local = localProjection() ?: return
            val before = captureControlState(local)
            scene.shipUI.droneHotkeyPressed(index, shift)
            sendControlChanges(local, before)
            return
        }
        if (c in '1'..'8') {
            selectedWeapon = c - '1'
            val local = localProjection()
            if (local != null) {
                val before = captureControlState(local)
                scene.shipUI.weaponHotkeyPressed(selectedWeapon, shift)
                sendControlChanges(local, before)
            }
        }
    }

    private fun pauseKeyCode(): Int? {
        val hotkey = scene.hotkeyManager.byID[VanillaHotkeys.PAUSE] ?: return null
        return scene.reverseHotkeyBindings[hotkey]?.keyID
    }

    private fun toggleTacticalPause() {
        val pause = session.pause
        if (pause?.reconnectHold == true) {
            status = "A disconnected captain is holding the session"
            return
        }
        if (pause?.tacticalPaused != true) {
            session.send(CoopMessage.RequestPause)
            return
        }
        if (pause.ownerSeatId == session.seatId) {
            session.send(CoopMessage.ReleasePause)
            return
        }
        val owner = session.lobby?.seats?.firstOrNull { it.seatId == pause.ownerSeatId }
        if (owner?.connected == false) {
            session.send(CoopMessage.PauseVote(true))
        } else {
            status = "Only ${owner?.playerName ?: "the pause owner"} can resume"
        }
    }

    private fun adjustPower(delta: Int) {
        val focused = projections[focusedShipId] ?: return
        if (!ownsProjection(focused)) return
        val shipPos = playerShipPosition()
        val localX = scene.toViewX(mouseX) - shipPos[0]
        val localY = scene.toViewY(mouseY) - shipPos[1]
        val systemSnapshot = focused.snapshot.systems.firstOrNull { system ->
            val room = focused.ship.systems.firstOrNull { it.codename == system.name }?.room
            room != null && localX >= room.offsetX && localY >= room.offsetY &&
                localX < room.offsetX + room.width * 35 && localY < room.offsetY + room.height * 35
        } ?: return
        val level = (systemSnapshot.selectedPower + delta).coerceIn(0, systemSnapshot.usablePower)
        val powerLevels = focused.snapshot.systems.map { system ->
            SnapshotPowerLevel(system.id, if (system.id == systemSnapshot.id) level else system.selectedPower)
        }
        val snap = session.snapshot ?: return
        queueCommand(snap, systemSnapshot.id, CoopCommandKind.SET_SYSTEM_POWER, 0L, powerLevels)
        status = "Power order pending"
    }

    private fun playerShipPosition(): IntArray {
        val edges = scene.playerSpaceScreen
        return intArrayOf(-edges[0], -edges[1])
    }

    private fun hit(mx: Int, my: Int, x: Int, y: Int, w: Int, h: Int = 28) = mx in x until x + w && my in y until y + h

    private inner class ProjectionShip(initial: SnapshotShip) {
        val blueprint = content.blueprintManager.getShip(initial.blueprintId)
        val ship = Ship(blueprint, scene, null, null, null)
        var snapshot: SnapshotShip = initial
            private set
        val crew = LinkedHashMap<Long, LivingCrew>()
        val cloningCrew = LinkedHashMap<Long, LivingCrew>()
        val projectiles = LinkedHashMap<Long, CoopProjectileProjection>()
        val externalDrones = LinkedHashMap<Long, CoopExternalDroneProjection>()
        val interiorDrones = LinkedHashMap<Long, CoopInteriorDroneProjection>()
        val floatingAnimations = LinkedHashMap<Long, Ship.FloatingAnimation>()
        val damageTexts = LinkedHashMap<Long, Ship.DamageNumber>()
        val beams = LinkedHashMap<Long, BeamBlueprint.BeamInstance>()
        val beamDroneIds = HashMap<Long, Long>()
        val width: Int
        val height: Int

        init {
            ship.loadDefaultContents()
            ship.jumpAnimationProgress = initial.jumpAnimationProgress
            ship.jumpAnimationArriving = initial.jumpAnimationArriving
            ship.coopFleetMember = initial.ally
            ship.coopUseBossUIOverride = initial.usesBossUi
            ship.teleporterSystems.forEach { it.allowCoopFriendlyTargets = initial.ally }
            ship.droneSystems.forEach { it.deferDroneDeployment = true }
            ship.crew.clear()
            ship.projectiles.clear()
            ship.externalDrones.clear()
            ship.animations.clear()
            val minX = ship.rooms.minOf { it.offsetX }
            val minY = ship.rooms.minOf { it.offsetY }
            val maxX = ship.rooms.maxOf { it.offsetX + it.width * 35 }
            val maxY = ship.rooms.maxOf { it.offsetY + it.height * 35 }
            width = max(maxX - minX, ship.hullImage.width)
            height = max(maxY - minY, ship.hullImage.height)
        }

        fun sync(next: SnapshotShip, localOwnerShipId: Long?) {
            val jumpAnimationChanged = next.jumpAnimationProgress != snapshot.jumpAnimationProgress ||
                    next.jumpAnimationArriving != snapshot.jumpAnimationArriving
            snapshot = next
            ship.coopUseBossUIOverride = next.usesBossUi
            syncCoopProjectionAugments(ship, next.augmentBlueprintIds, next.overflowAugmentBlueprintIds)
            ship.health = next.hull.toInt()
            ship.coopObservedBySensorPower = next.sensorPower
            ship.coopLifeformScanned = next.lifeformScanned
            ship.coopMaxSuperShieldOverride = next.maxSuperShield
            ship.superShield = next.superShield
            ship.coopShieldFlash = next.shieldFlash
            ship.ftlChargeProgress = next.ftlChargeProgress.coerceIn(0f, 1f)
            ship.coopFtlReadyOverride = next.ftlReady
            ship.coopCanChargeFtlOverride = next.canChargeFtl
            if (jumpAnimationChanged) {
                ship.jumpAnimationProgress = next.jumpAnimationProgress
                ship.jumpAnimationArriving = next.jumpAnimationArriving
            }
            ship.escapeTimer = next.escapeTimer
            ship.purchasedReactorPower = next.reactorPower
            ship.updateAvailablePower()
            syncCoopProjectionBackupBatteries(ship, next.backupBatteries, next.rooms)
            val snapshotRooms = next.rooms.associateBy { it.localRoomId }
            ship.rooms.forEach { room ->
                val roomSnapshot = snapshotRooms[room.id]
                room.setCoopProjectionVision(roomSnapshot?.visible ?: next.ally)
                roomSnapshot?.let {
                    room.oxygen = it.oxygen
                    room.setCoopProjectionLockdown(it.lockdownTime, it.lockdownDuration)
                    syncCoopProjectionDamageState(room.system, it.systemDamage)
                    syncRoomEffects(room, it)
                }
            }
            ship.updateCoopProjectionOxygen()
            for (doorSnapshot in next.doors) {
                val door = localDoor(doorSnapshot) ?: continue
                if (door.isSetOpen != doorSnapshot.open)
                    door.open = doorSnapshot.open
            }
            syncCoopProjectionPowerState(ship, next.systems, next.weapons, next.rooms)
            syncCoopProjectionSubsystemState(ship, next.subsystems, next.rooms)
            for (door in ship.doors)
                door.updateCoopProjectionHackState()
            syncCoopProjectionEquipment(
                ship,
                next.cargoBlueprintIds,
                next.droneBlueprintIds,
                next.overflowItemBlueprintIds,
            )
            syncCoopProjectionDronePower(ship, next.dronePower)
            syncCoopProjectionPowerReserve(ship, next.powerReserve, next.blockedReactorPower)
            syncCoopProjectionClonebay(
                ship, next.clonebayQueue, next.clonebayProgress, next.clonebayDyingProgress, cloningCrew,
            )
            val seen = HashSet<Long>()
            for (crewSnapshot in next.crew) {
                seen += crewSnapshot.id
                val room = ship.rooms.firstOrNull { it.id == crewSnapshot.roomId } ?: continue
                val existing = crew[crewSnapshot.id]
                val member = existing ?: spawnCrew(crewSnapshot, room).also { crew[crewSnapshot.id] = it }
                val levelledUp = member.setCoopProjectionSkills(crewSnapshot.skillProgress, showLevelUp = existing != null)
                if (levelledUp != null && crewSnapshot.ownerShipId != null && crewSnapshot.ownerShipId == localOwnerShipId)
                    scene.sounds.getSampleOrWarn("levelup")?.play()
                member.health = crewSnapshot.health
                (member as? CrewCrystal)?.setCoopProjectionLockdownCooldown(crewSnapshot.lockdownCooldown ?: 0f)
                member.setCoopProjectionAnimation(crewSnapshot.animation.toProjectionState())
                val targetRoom = crewSnapshot.targetRoomId?.let { targetId ->
                    ship.rooms.firstOrNull { it.id == targetId }
                }
                val target = targetRoom?.let { RoomPoint(it, crewSnapshot.targetX, crewSnapshot.targetY) }
                member.setCoopProjectionState(
                    room, crewSnapshot.pixelX, crewSnapshot.pixelY, target,
                    forcePosition = existing == null,
                )
            }
            crew.entries.removeIf { (id, member) ->
                val remove = id !in seen
                if (remove) member.removeFromShip()
                remove
            }
            syncProjectiles(next.projectiles)
            syncExternalDrones(next.drones)
            syncInteriorDrones(next.interiorDrones)
            syncFloatingAnimations(next.floatingAnimations)
            syncDamageTexts(next.damageTexts)
            syncBeams(next.beams)
        }

        private fun syncRoomEffects(room: Room, snapshot: SnapshotRoom) {
            for ((slot, fire) in room.fires.withIndex().toList()) {
                val wanted = snapshot.fires.firstOrNull { it.slot == slot }
                if (wanted == null) {
                    if (fire != null)
                        room.fires[slot] = null
                    continue
                }
                val instance = fire ?: FireInstance(room, slot).also { room.fires[slot] = it }
                instance.health = wanted.health
            }
            for ((slot, breach) in room.breaches.withIndex().toList()) {
                val wanted = snapshot.breaches.firstOrNull { it.slot == slot }
                if (wanted == null) {
                    if (breach != null)
                        room.breaches[slot] = null
                    continue
                }
                val instance = breach ?: BreachInstance(room, slot).also { room.breaches[slot] = it }
                instance.health = wanted.health
            }
        }

        private fun syncProjectiles(snapshots: List<SnapshotProjectile>) {
            val seen = HashSet<Long>()
            for (snapshot in snapshots) {
                seen += snapshot.id
                val projectile = projectiles[snapshot.id]
                    ?: CoopProjectileProjection(snapshot).also {
                        projectiles[snapshot.id] = it
                        ship.projectiles += it
                    }
                projectile.sync(snapshot)
            }
            projectiles.entries.removeIf { (id, projectile) ->
                val remove = id !in seen
                if (remove)
                    ship.projectiles.remove(projectile)
                remove
            }
        }

        private fun syncExternalDrones(snapshots: List<SnapshotDrone>) {
            val seen = HashSet<Long>()
            for (snapshot in snapshots) {
                val blueprint = content.blueprintManager.getOrNull(snapshot.blueprintId) as? DroneBlueprint ?: continue
                seen += snapshot.id
                val drone = externalDrones[snapshot.id]
                    ?: CoopExternalDroneProjection(blueprint).also {
                        externalDrones[snapshot.id] = it
                        ship.externalDrones += it
                    }
                drone.sync(snapshot)
            }
            externalDrones.entries.removeIf { (id, drone) ->
                val remove = id !in seen
                if (remove)
                    ship.externalDrones.remove(drone)
                remove
            }
        }

        private fun syncInteriorDrones(snapshots: List<SnapshotInteriorDrone>) {
            val seen = HashSet<Long>()
            for (snapshot in snapshots) {
                seen += snapshot.id
                val room = ship.rooms.firstOrNull { it.id == snapshot.roomId } ?: continue
                val existing = interiorDrones[snapshot.id]
                val drone = existing ?: spawnInteriorDrone(snapshot, room).also { interiorDrones[snapshot.id] = it }
                if (existing == null)
                    drone.initialiseRunning(snapshot.running)
                drone.running = snapshot.running
                drone.intruder = snapshot.intruder
                drone.projectionMovementSpeed = snapshot.movementSpeed
                drone.health = snapshot.health
                drone.setCoopProjectionAnimation(snapshot.animation.toProjectionState())
                val targetRoom = snapshot.targetRoomId?.let { targetId ->
                    ship.rooms.firstOrNull { it.id == targetId }
                }
                val target = targetRoom?.let { RoomPoint(it, snapshot.targetX, snapshot.targetY) }
                drone.setCoopProjectionState(
                    room, snapshot.pixelX, snapshot.pixelY, target,
                    forcePosition = existing == null,
                )
            }
            interiorDrones.entries.removeIf { (id, drone) ->
                val remove = id !in seen
                if (remove)
                    drone.removeFromShip()
                remove
            }
        }

        private fun spawnInteriorDrone(snapshot: SnapshotInteriorDrone, room: Room): CoopInteriorDroneProjection {
            val race = content.blueprintManager.getOrNull(snapshot.lookId) as? CrewBlueprint
                ?: content.blueprintManager.getOrNull("battle") as? CrewBlueprint
                ?: content.blueprintManager.get("human") as CrewBlueprint
            val droneType = (content.blueprintManager.getOrNull(snapshot.blueprintId) as? DroneBlueprint)?.type
            return CoopInteriorDroneProjection(race, snapshot.lookId, droneType, room).also {
                it.isCoopProjection = true
                ship.crew += it
                it.jumpTo(RoomPoint(room, 0, 0))
            }
        }

        private fun coopFloatingAnimationCap(animation: Ship.FloatingAnimation): Float =
            (animation.spec.totalTime - 1f / 60f).coerceAtLeast(0f)

        private fun syncFloatingAnimations(snapshots: List<SnapshotFloatingAnimation>) {
            val seen = HashSet<Long>()
            for (snapshot in snapshots) {
                val spec = if (snapshot.animationId == FireInstance.SMOKE_ANIMATION.name) {
                    FireInstance.SMOKE_ANIMATION
                } else {
                    scene.animations.animations[snapshot.animationId]
                } ?: continue
                seen += snapshot.id
                val animation = floatingAnimations[snapshot.id]
                    ?: Ship.FloatingAnimation(scene, spec, ConstPoint(snapshot.x, snapshot.y), snapshot.scaling).also {
                        floatingAnimations[snapshot.id] = it
                        ship.animations += it
                    }
                if (kotlin.math.abs(animation.coopTimer - snapshot.timer) > 0.2f)
                    animation.coopTimer = snapshot.timer
                animation.coopTimer = animation.coopTimer.coerceAtMost(coopFloatingAnimationCap(animation))
            }
            floatingAnimations.entries.removeIf { (id, animation) ->
                val remove = id !in seen
                if (remove)
                    ship.animations.remove(animation)
                remove
            }
        }

        private fun syncDamageTexts(snapshots: List<SnapshotDamageText>) {
            val seen = HashSet<Long>()
            for (snapshot in snapshots) {
                if (snapshot.imageName.isEmpty())
                    continue
                seen += snapshot.id
                val colour = Colour(snapshot.colourR, snapshot.colourG, snapshot.colourB)
                val number = damageTexts[snapshot.id]
                    ?: ship.addCoopDamageNumber(
                        snapshot.imageName, snapshot.x, snapshot.y, snapshot.timer, colour,
                    ).also { damageTexts[snapshot.id] = it }
                number.x = number.x * 0.75f + snapshot.x * 0.25f
                number.y = number.y * 0.75f + snapshot.y * 0.25f
                if (kotlin.math.abs(number.timer - snapshot.timer) > 0.2f)
                    number.timer = snapshot.timer
            }
            damageTexts.entries.removeIf { (id, number) ->
                val remove = id !in seen
                if (remove)
                    ship.removeCoopDamageNumber(number)
                remove
            }
        }

        private fun syncBeams(snapshots: List<SnapshotBeam>) {
            val seen = HashSet<Long>()
            for (snapshot in snapshots) {
                val blueprint = content.blueprintManager.getOrNull(snapshot.blueprintId) as? BeamBlueprint ?: continue
                seen += snapshot.id
                val beam = beams[snapshot.id]
                    ?: (blueprint.buildInstance(ship) as BeamBlueprint.BeamInstance).also {
                        beams[snapshot.id] = it
                    }
                val drone = externalDrones[snapshot.droneId]
                if (snapshot.droneId != 0L)
                    beamDroneIds[snapshot.id] = snapshot.droneId
                else
                    beamDroneIds.remove(snapshot.id)
                val originX = drone?.beamOriginX() ?: snapshot.originX
                val originY = drone?.beamOriginY() ?: snapshot.originY
                beam.setCoopProjectionBeamState(
                    ship,
                    snapshot.startX,
                    snapshot.startY,
                    originX,
                    originY,
                    snapshot.angle,
                    snapshot.length,
                    snapshot.attackTimer,
                    snapshot.fireDuration,
                    snapshot.contactTimer,
                )
            }
            beams.entries.removeIf { (id, beam) ->
                val remove = id !in seen
                if (remove) {
                    beam.clearCoopProjectionBeamState()
                    beamDroneIds.remove(id)
                }
                remove
            }
        }

        fun localDoor(snapshot: SnapshotDoor): Door? = ship.doors.firstOrNull { door ->
            door.position.x == snapshot.x && door.position.y == snapshot.y &&
                door.isVertical == snapshot.vertical &&
                door.left?.id == snapshot.leftLocalRoomId &&
                door.right?.id == snapshot.rightLocalRoomId
        }

        private fun spawnCrew(snapshot: SnapshotCrew, room: Room): LivingCrew {
            val race = content.blueprintManager.getOrNull(snapshot.race) as? CrewBlueprint
                ?: content.blueprintManager.get("human") as CrewBlueprint
            val info = LivingCrewInfo(scene, race, snapshot.name, 0)
            return ship.addCrewMember(info, false, false, room).apply { isCoopProjection = true }
        }

        fun updateJumpAnimation(dt: Float) {
            val progress = ship.jumpAnimationProgress ?: return
            if (ship.jumpAnimationArriving) {
                val nextProgress = progress - dt / Ship.JUMP_ANIMATION_DURATION
                if (nextProgress <= 0f) {
                    ship.jumpAnimationProgress = null
                    ship.jumpAnimationArriving = false
                } else {
                    ship.jumpAnimationProgress = nextProgress
                }
            } else {
                ship.jumpAnimationProgress = (progress + dt / Ship.JUMP_ANIMATION_DURATION).coerceAtMost(1f)
            }
        }

        private fun allOpponentsCloaked(): Boolean {
            val opponents = when {
                snapshot.ally -> projections.values.filter { !it.snapshot.ally && it.snapshot.hostile }
                snapshot.hostile -> projections.values.filter { it.snapshot.ally }
                else -> emptyList()
            }
            return opponents.isNotEmpty() && opponents.all { it.ship.isCloakActive }
        }

        fun update(dt: Float) {
            ship.doors.forEach { it.clearCoopProjectionOpenDemand() }
            val allOpponentsCloaked = allOpponentsCloaked()
            ship.opponentCloakActive = allOpponentsCloaked
            ship.hardpoints.forEachIndexed { slot, hardpoint ->
                val weapon = hardpoint.weapon ?: return@forEachIndexed
                val aimedAtCloaked = ship.weaponsFor(weapon)?.selectedTargets?.targetShipOf(slot)?.isCloakActive == true
                weapon.updateCoopProjectionWeaponState(dt, !allOpponentsCloaked && !aimedAtCloaked)
            }
            ship.cloakingSystems.forEach { it.updateCoopProjection(dt) }
            ship.batterySystems.forEach { it.updateCoopProjection(dt) }
            ship.updateCoopShieldFlash(dt)
            if (ship.isDead)
                ship.gibs.forEach { it.update(dt) }
            crew.values.forEach { it.updateCoopProjection(dt) }
            interiorDrones.values.forEach { it.updateCoopProjection(dt) }
            projectiles.values.forEach { it.update(dt, ship) }
            externalDrones.values.forEach { it.updateProjection(dt) }
            ship.rooms.forEach { room ->
                room.updateCoopProjectionLockdown(dt)
                room.fires.filterNotNull().forEach { it.updateCoopProjection(dt) }
            }
            floatingAnimations.values.forEach {
                it.update(dt)
                it.coopTimer = it.coopTimer.coerceAtMost(coopFloatingAnimationCap(it))
            }
            ship.updateCoopDamageNumbers(dt)
            beams.forEach { (id, beam) ->
                externalDrones[beamDroneIds[id]]?.let {
                    beam.updateCoopProjectionOrigin(it.beamOriginX(), it.beamOriginY())
                }
                beam.updateCoopProjection(dt)
            }
        }

        private inner class CoopProjectileProjection(initial: SnapshotProjectile) : IProjectile {
            private val pos = MutFPoint(initial.x, initial.y)
            private val vel = MutFPoint(initial.velocityX, initial.velocityY)
            private var visual = initial.visual
            private var animationId = initial.animationId
            private var imagePath = initial.imagePath
            private var animationTime = initial.animationTime
            private var state = initial.state
            private var rotation = initial.rotation
            private var scale = initial.drawScale
            private var animation: xyz.znix.xftl.FTLAnimation? = null
            private var animationKey = ""
            private var hackingFlashTimer = initial.animationTime

            override val position: FPoint get() = pos
            override val velocity: FPoint get() = vel
            override var drawUnderShip: Boolean = initial.drawUnderShip
            override val antiDroneBP: xyz.znix.xftl.weapons.AbstractWeaponBlueprint? get() = null
            override val antiDroneExemption: Ship? get() = null
            override val serialisationType: String get() = "coopProjection"

            init {
                updateAnimation(true)
            }

            fun sync(snapshot: SnapshotProjectile) {
                visual = snapshot.visual
                animationId = snapshot.animationId
                imagePath = snapshot.imagePath
                state = snapshot.state
                rotation = snapshot.rotation
                scale = snapshot.drawScale
                drawUnderShip = snapshot.drawUnderShip
                vel.xf = snapshot.velocityX
                vel.yf = snapshot.velocityY

                val errorX = snapshot.x - pos.xf
                val errorY = snapshot.y - pos.yf
                val error = hypot(errorX, errorY)
                if (error > 48f) {
                    pos.xf = snapshot.x
                    pos.yf = snapshot.y
                } else {
                    pos.xf += errorX * 0.2f
                    pos.yf += errorY * 0.2f
                }

                animationTime = when (visual) {
                    SnapshotProjectileVisual.ASTEROID -> animationTime + wrapAngleDifference(snapshot.animationTime - animationTime) * 0.35f
                    else -> if (kotlin.math.abs(animationTime - snapshot.animationTime) > 0.25f) snapshot.animationTime else animationTime
                }
                if (visual == SnapshotProjectileVisual.HACKING_DRONE)
                    hackingFlashTimer = snapshot.animationTime
                updateAnimation(false)
                animation?.let {
                    if (kotlin.math.abs(it.timer - snapshot.animationTime) > 0.25f)
                        it.timer = snapshot.animationTime
                }
            }

            private fun wrapAngleDifference(value: Float): Float {
                val twoPi = (Math.PI * 2).toFloat()
                var result = value % twoPi
                if (result > Math.PI)
                    result -= twoPi
                if (result < -Math.PI)
                    result += twoPi
                return result
            }

            private fun updateAnimation(force: Boolean) {
                val key = "$visual:$animationId:$state"
                if (!force && key == animationKey)
                    return
                animationKey = key
                animation = when (visual) {
                    SnapshotProjectileVisual.FLAK -> scene.animations.animations[animationId]?.startLooping(scene)
                    SnapshotProjectileVisual.BOMB -> scene.animations.animations[animationId]?.startSingle(scene, 0.5f, true)
                    SnapshotProjectileVisual.HACKING_DRONE -> when (state) {
                        0 -> scene.animations.animations["drone_hack_fly"]?.startLooping(scene)
                        1 -> scene.animations.animations["drone_hack_land"]?.startSingle(scene)
                        2 -> scene.animations.animations["drone_hack_extend"]?.startSingle(scene)
                        else -> null
                    }
                    else -> null
                }
                animation?.timer = animationTime
            }

            override fun update(dt: Float, currentSpace: Ship) {
                pos.xf += vel.xf * dt
                pos.yf += vel.yf * dt
                animation?.update(dt)
                when (visual) {
                    SnapshotProjectileVisual.ASTEROID -> animationTime += (160f / 360f * (Math.PI * 2).toFloat()) * dt
                    SnapshotProjectileVisual.BOMB -> animationTime += dt * 0.5f
                    SnapshotProjectileVisual.FLAK -> animationTime += dt
                    SnapshotProjectileVisual.HACKING_DRONE -> hackingFlashTimer = (hackingFlashTimer + dt).rem(1f)
                    else -> Unit
                }
            }

            override fun render(g: Graphics, currentSpace: Ship) {
                if (visual == SnapshotProjectileVisual.BOMB) {
                    if (state != 0)
                        return
                    val bombAnimation = animation ?: return
                    bombAnimation.draw(pos.xf - bombAnimation.width / 2f, pos.yf - bombAnimation.height / 2f)
                    return
                }

                g.pushTransform()
                g.translate(pos.xf, pos.yf)
                g.rotate(0f, 0f, Math.toDegrees(rotation.toDouble()).toFloat())
                if (scale != 1f)
                    g.scale(scale, scale)

                when (visual) {
                    SnapshotProjectileVisual.LASER, SnapshotProjectileVisual.ASB -> {
                        val sprite = scene.animations.animations[animationId]?.spriteAt(scene, 0)
                        if (sprite != null)
                            sprite.draw(-sprite.width / 2f, -sprite.height / 2f)
                    }
                    SnapshotProjectileVisual.MISSILE -> {
                        val sprite = scene.animations.animations[animationId]?.spriteAt(scene, 0)
                        if (sprite != null) {
                            g.rotate(0f, 0f, 90f)
                            sprite.draw(-sprite.width.f / 2, 0f)
                        }
                    }
                    SnapshotProjectileVisual.FLAK -> {
                        animation?.draw(-(animation!!.width / 2f), -(animation!!.height / 2f))
                    }
                    SnapshotProjectileVisual.ASTEROID -> {
                        val image = scene.getImgIfExists(imagePath) ?: scene.getImg(Constants.MISSING_FILE_PATH)
                        g.rotateRadians(0f, 0f, animationTime)
                        image.draw(-image.width / 2f, -image.height / 2f)
                    }
                    SnapshotProjectileVisual.BOARDING_DRONE -> {
                        val portrait = scene.animations.animations[animationId]?.spriteAt(scene, 0)
                            ?: scene.getImg(Constants.MISSING_FILE_PATH)
                        val thruster = scene.getImgIfExists(imagePath) ?: scene.getImg(Constants.MISSING_FILE_PATH)
                        val offsetX = -portrait.width / 2f
                        val offsetY = -portrait.height / 2f
                        g.rotate(0f, 0f, 90f)
                        portrait.draw(offsetX, offsetY)
                        thruster.draw(offsetX, offsetY)
                    }
                    SnapshotProjectileVisual.HACKING_DRONE -> renderHackingProbe(g)
                    else -> Unit
                }

                g.popTransform()
            }

            private fun renderHackingProbe(g: Graphics) {
                val offImage = scene.getImg("img/ship/drones/drone_hack_base.png")
                val onImage = scene.getImg("img/ship/drones/drone_hack_on.png")
                val lightOverlay = scene.getImg("img/ship/drones/drone_hack_light1.png")
                g.rotate(0f, 0f, 90f)
                when (state) {
                    0, 1, 2 -> animation?.draw(-(offImage.width / 2f), -6f)
                    3 -> offImage.draw(-(offImage.width / 2f), -6f)
                    else -> {
                        onImage.draw(-(offImage.width / 2f), -6f)
                        var alpha = hackingFlashTimer * 2f
                        if (alpha > 1f)
                            alpha = 2f - alpha
                        lightOverlay.draw(-(offImage.width / 2f), -6f, Colour(1f, 1f, 1f, alpha))
                    }
                }
            }

            override fun hitOtherProjectile(currentSpace: Ship) {
            }

            override fun saveToXML(elem: Element, refs: ObjectRefs) {
                error("Co-op projectile projections cannot be serialised")
            }
        }

        private inner class CoopExternalDroneProjection(blueprint: DroneBlueprint) : AbstractExternalDrone(blueprint, false) {
            override val flightController = ProjectionFlightController(this)
            private var powered = false
            private var running = false
            private var stunned = false
            private var paused = false
            private var chargeProgress = 0f
            private var animationProgress = 0f
            private var aimAngle = 0f
            private var pathKind = SnapshotDronePathKind.NONE
            private var pathX = 0f
            private var pathY = 0f
            private var pathSpeed = 0f
            private var pathState = 0f
            private var pathStopX = 0f
            private var pathStopY = 0f
            private var pathPauseTime = 0f
            private var stunRotation = 0f
            private var stunAnimation: xyz.znix.xftl.FTLAnimation? = null

            override val isStunned: Boolean get() = stunned

            fun sync(snapshot: SnapshotDrone) {
                powered = snapshot.powered
                running = snapshot.running
                stunned = snapshot.stunned
                paused = snapshot.paused
                chargeProgress = snapshot.chargeProgress
                aimAngle = snapshot.aimAngle
                flightController.velocitySet(snapshot.velocityX, snapshot.velocityY)
                val errorX = snapshot.x - flightController.position.xf
                val errorY = snapshot.y - flightController.position.yf
                if (hypot(errorX, errorY) > 48f) {
                    flightController.position.xf = snapshot.x
                    flightController.position.yf = snapshot.y
                } else {
                    flightController.position.xf += errorX * 0.2f
                    flightController.position.yf += errorY * 0.2f
                }
                flightController.rotation = correctedAngle(flightController.rotation, snapshot.rotation)
                pathKind = snapshot.pathKind
                pathX = snapshot.pathX
                pathY = snapshot.pathY
                pathSpeed = snapshot.pathSpeed
                pathState = if (snapshot.pathKind == SnapshotDronePathKind.ORBIT)
                    correctedAngle(pathState, snapshot.pathState)
                else
                    snapshot.pathState
                pathStopX = snapshot.pathStopX
                pathStopY = snapshot.pathStopY
                pathPauseTime = snapshot.pathPauseTime
                animationProgress = if (type.type == DroneBlueprint.DroneType.DEFENSE) {
                    snapshot.animationProgress
                } else if (kotlin.math.abs(animationProgress - snapshot.animationProgress) > 0.25f) {
                    snapshot.animationProgress
                } else {
                    animationProgress
                }
            }

            private fun correctedAngle(current: Float, authoritative: Float): Float {
                val twoPi = (Math.PI * 2).toFloat()
                var difference = (authoritative - current) % twoPi
                if (difference > Math.PI)
                    difference -= twoPi
                if (difference < -Math.PI)
                    difference += twoPi
                return if (kotlin.math.abs(difference) > 1f) authoritative else current + difference * 0.35f
            }

            fun updateProjection(dt: Float) {
                if (!stunned)
                    flightController.update(dt)
                if (type.type == DroneBlueprint.DroneType.SHIP_REPAIR && running && paused)
                    animationProgress = (animationProgress + dt / 0.2f).rem(1f)
                if (type.type == DroneBlueprint.DroneType.DEFENSE && animationProgress > 0f) {
                    animationProgress += dt
                    aimAngle = (aimAngle - (Math.PI * 2).toFloat() / 1.5f * dt).rem((Math.PI * 2).toFloat())
                }
                if (stunned) {
                    stunRotation += Math.toRadians(480.0).toFloat() * dt
                    if (stunAnimation == null || stunAnimation?.isStopped == true)
                        stunAnimation = scene.animations.animations["stun_spark_big"]?.startSingle(scene)
                    stunAnimation?.update(dt)
                } else {
                    stunRotation = 0f
                    stunAnimation = null
                }
            }

            fun beamOriginX(): Int = (flightController.position.xf + cos(flightController.rotation)).roundToInt()
            fun beamOriginY(): Int = (flightController.position.yf + sin(flightController.rotation)).roundToInt()

            override fun renderExternal(g: Graphics) {
                g.pushTransform()
                var x = flightController.position.xf
                var y = flightController.position.yf
                if (flightController.pixelAligned) {
                    x = x.roundToInt().f
                    y = y.roundToInt().f
                }
                val rotation = flightController.rotation + if (useCustomStunRotation) 0f else stunRotation
                g.translate(x, y)
                g.rotate(0f, 0f, Math.toDegrees(rotation.toDouble()).toFloat())
                onRender(g)
                g.popTransform()
                if (stunned) {
                    val frame = stunAnimation?.currentFrame
                    frame?.draw(flightController.position.xf - 16f, flightController.position.yf - 16f)
                }
            }

            override fun onInit() {
            }

            override fun onRender(g: Graphics) {
                when (type.type) {
                    DroneBlueprint.DroneType.COMBAT -> {
                        val image = when {
                            !running -> droneImage("_base", "_off", "_charged")
                            paused -> droneImage("_charged", "_on", "_base")
                            else -> droneImage("_on", "_charged", "_base")
                        }
                        drawCentred(image)
                    }
                    DroneBlueprint.DroneType.DEFENSE -> renderDefenceDrone(g)
                    DroneBlueprint.DroneType.SHIP_REPAIR -> renderHullRepairDrone(g)
                    DroneBlueprint.DroneType.SHIELD -> renderShieldDrone(g)
                    else -> drawCentred(droneImage("_charged", "_on", "_base", "_off"))
                }
            }

            private fun renderDefenceDrone(g: Graphics) {
                drawCentred(droneImage(if (running) "_charged" else "_base", "_base"))
                if (running) {
                    val engine = scene.getImgIfExists("img/ship/drones/drone_engine.png")
                    if (engine != null) {
                        g.pushTransform()
                        val movementAngle = kotlin.math.atan2(flightController.velocity.xf, flightController.velocity.yf)
                        g.rotate(0f, 0f, Math.toDegrees(movementAngle.toDouble()).toFloat() + 90f)
                        drawCentred(engine)
                        g.popTransform()
                    }
                }
                g.pushTransform()
                g.rotate(0f, 0f, Math.toDegrees((aimAngle + stunRotation).toDouble()).toFloat())
                drawCentred(droneImage(if (running) "_gun_on" else "_gun", "_gun"))
                if (running)
                    drawCentred(droneImage("_gun_charged", "_gun_on"), Colour(1f, 1f, 1f, chargeProgress))
                g.popTransform()

                if (running && animationProgress > 0f) {
                    val scrambled = scene.getImgIfExists("img/effects/stun_computer.png") ?: return
                    val frames = 7
                    val frame = (animationProgress * 14f).toInt() % frames
                    val size = scrambled.width / frames
                    val half = size / 2f
                    scrambled.draw(
                        -half, -half, half, half,
                        frame * size.f, 0f, (frame + 1) * size.f, scrambled.height.f,
                    )
                }
            }

            private fun renderHullRepairDrone(g: Graphics) {
                if (running && paused) {
                    val repairWave = scene.getImgIfExists("img/effects/drone_ship_repair_wave.png")
                    if (repairWave != null) {
                        val colour = Colour(Colour.white)
                        val numSteps = 4
                        for (i in 0 until numSteps) {
                            val progress = i.f / numSteps + animationProgress / numSteps
                            g.pushTransform()
                            g.translate(0f, -100f * progress)
                            g.scale(progress, progress)
                            colour.a = 1f - progress
                            g.rotate(0f, 0f, 90f)
                            drawCentred(repairWave, colour)
                            g.popTransform()
                        }
                    }
                }
                drawCentred(droneImage(if (running) "_on" else "_base", "_base"))
            }

            private fun renderShieldDrone(g: Graphics) {
                if (!running) {
                    drawCentred(droneImage("_off", "_base"))
                    return
                }
                drawCentred(droneImage("_charged", "_on", "_base"))
                if (chargeProgress > 0f)
                    drawCentred(droneImage("_glow", "_charged"), Colour(1f, 1f, 1f, chargeProgress))
            }

            private fun droneImage(vararg suffixes: String): xyz.znix.xftl.rendering.Image {
                val imageName = type.droneImage.orEmpty()
                for (suffix in suffixes) {
                    scene.getImgIfExists("img/ship/drones/$imageName$suffix.png")?.let { return it }
                }
                return scene.getImg(Constants.MISSING_FILE_PATH)
            }

            private inner class ProjectionFlightController(drone: AbstractExternalDrone) : DroneFlightController(drone) {
                override val pixelAligned: Boolean get() = pathKind == SnapshotDronePathKind.ORBIT
                private val vel = MutFPoint(0f, 0f)
                override val velocity: FPoint get() = vel

                fun velocitySet(x: Float, y: Float) {
                    vel.xf = x
                    vel.yf = y
                }

                override fun update(dt: Float) {
                    when (pathKind) {
                        SnapshotDronePathKind.ORBIT -> updateOrbit(dt)
                        SnapshotDronePathKind.COMBAT -> updateCombat(dt)
                        SnapshotDronePathKind.NONE -> {
                            position.xf += velocity.xf * dt
                            position.yf += velocity.yf * dt
                        }
                    }
                }

                private fun updateOrbit(dt: Float) {
                    if (!powered) {
                        coast(dt)
                        return
                    }
                    if (pathPauseTime > 0f) {
                        pathPauseTime = max(0f, pathPauseTime - dt)
                        return
                    }

                    val targetShip = this@ProjectionShip.ship
                    val a = targetShip.shieldHalfSize.x.f
                    val b = targetShip.shieldHalfSize.y.f
                    val tangentX = -a * sin(pathState)
                    val tangentY = b * cos(pathState)
                    val tangentLength = sqrt(tangentX * tangentX + tangentY * tangentY)
                    if (tangentLength <= 0f)
                        return
                    val unitX = tangentX / tangentLength
                    val unitY = tangentY / tangentLength
                    vel.xf = unitX * pathSpeed
                    vel.yf = unitY * pathSpeed

                    val x = a * cos(pathState)
                    val y = b * sin(pathState)
                    val angleRate = if (kotlin.math.abs(x) > kotlin.math.abs(y)) {
                        kotlin.math.abs(unitY / (b * sqrt((1f - y * y / (b * b)).coerceAtLeast(0.0001f))))
                    } else {
                        kotlin.math.abs(unitX / (a * sqrt((1f - x * x / (a * a)).coerceAtLeast(0.0001f))))
                    }
                    pathState = (pathState + angleRate * pathSpeed * dt).rem((Math.PI * 2).toFloat())
                    rotation = 0f
                    position.xf = targetShip.shieldOrigin.x.f + a * cos(pathState)
                    position.yf = targetShip.shieldOrigin.y.f + b * sin(pathState)
                }

                private fun updateCombat(dt: Float) {
                    if (paused) {
                        pathState += dt
                        val remaining = pathPauseTime - pathState
                        if (remaining > 0f) {
                            val speedMultiplier = remaining / 1.5f
                            position.xf += vel.xf * dt * speedMultiplier
                            position.yf += vel.yf * dt * speedMultiplier
                        }
                        return
                    }
                    if (!powered) {
                        coast(dt)
                        return
                    }

                    val deltaX = pathX - position.xf
                    val deltaY = pathY - position.yf
                    val distance = sqrt(deltaX * deltaX + deltaY * deltaY)
                    if (distance <= 0.001f)
                        return
                    val finalRotation = angleFrom(pathX, pathY, pathStopX, pathStopY)
                    if (distance <= dt * pathSpeed) {
                        position.xf = pathX
                        position.yf = pathY
                        rotation = finalRotation
                        vel.xf = 0f
                        vel.yf = 0f
                        return
                    }

                    val twoPi = (Math.PI * 2).toFloat()
                    val deltaRotation = when {
                        kotlin.math.abs(finalRotation - rotation) < Math.PI -> finalRotation - rotation
                        finalRotation < rotation -> finalRotation + (twoPi - rotation)
                        else -> -(rotation + (twoPi - finalRotation))
                    }
                    rotation += deltaRotation / distance * pathSpeed * dt
                    val unitX = deltaX / distance
                    val unitY = deltaY / distance
                    vel.xf = unitX * pathSpeed
                    vel.yf = unitY * pathSpeed
                    position.xf += vel.xf * dt
                    position.yf += vel.yf * dt
                }

                private fun coast(dt: Float) {
                    position.xf += vel.xf * dt
                    position.yf += vel.yf * dt
                    val slowdownFactor = 0.1f * dt * 16
                    vel *= 1f - slowdownFactor
                    if (vel.fLength < 16f)
                        vel.set(0f, 0f)
                }

                private fun angleFrom(atX: Float, atY: Float, toX: Float, toY: Float): Float {
                    val twoPi = (Math.PI * 2).toFloat()
                    var corrected = kotlin.math.atan2(toY - atY, toX - atX) + twoPi / 4f
                    if (corrected < 0f)
                        corrected += twoPi
                    if (corrected > twoPi)
                        corrected -= twoPi
                    return corrected
                }
            }
        }

        private inner class CoopInteriorDroneProjection(
            blueprint: CrewBlueprint,
            private val look: String,
            private val droneType: DroneBlueprint.DroneType?,
            room: Room,
        ) : AbstractCrew(blueprint, scene.animations, room, look) {
            var running = true
            var intruder = false
            var projectionMovementSpeed = BASE_MOVEMENT_SPEED
            private var powerUpDuration = 0f
            private var runningLastUpdate = true

            fun initialiseRunning(value: Boolean) {
                runningLastUpdate = value
                updateAnimation()
            }

            override val mode: SlotType get() = if (intruder) SlotType.INTRUDER else SlotType.CREW
            override val movementSpeed: Float get() = projectionMovementSpeed
            override val maxHealth: Float get() = when (droneType) {
                DroneBlueprint.DroneType.BATTLE, DroneBlueprint.DroneType.BOARDER -> 150f
                else -> 100f
            }
            override val canManSystem: Boolean get() = false
            override val canFight: Boolean get() = false
            override val canRepair: Boolean get() = false
            override val hasDyingAnimation: Boolean get() = false
            override val suffocationMultiplier: Float get() = 0f
            override val fireDamageMult: Float get() = 0f
            override val providesPlayerVision: Boolean get() = false


            override fun updateCoopProjection(dt: Float) {
                if (running != runningLastUpdate) {
                    powerUpDuration = if (running) {
                        scene.animations.animations["${look}_power_up"]?.totalTime ?: 0f
                    } else {
                        0f
                    }
                    runningLastUpdate = running
                    updateAnimation()
                }

                if (!running || powerUpDuration != 0f) {
                    icon.update(dt)
                    if (powerUpDuration != 0f && running) {
                        powerUpDuration = (powerUpDuration - dt).coerceAtLeast(0f)
                        if (powerUpDuration == 0f)
                            updateAnimation()
                    }
                    return
                }
                super.updateCoopProjection(dt)
            }

            override fun updateAnimation() {
                if (powerUpDuration != 0f) {
                    scene.animations.animations["${look}_power_up"]?.let { icon = it.startSingle(scene) }
                    return
                }
                if (!runningLastUpdate) {
                    scene.animations.animations["${look}_power_down"]?.let { icon = it.startSingle(scene) }
                    return
                }
                super.updateAnimation()
            }

            override fun drawImage(x0: Float, y0: Float, x1: Float, y1: Float, baseFrame: xyz.znix.xftl.rendering.Image, alpha: Float) {
                super.drawImage(x0, y0, x1, y1, baseFrame, alpha)
                if (runningLastUpdate && powerUpDuration == 0f)
                    drawDroneLightLayer(x0, y0, x1, y1, baseFrame, alpha)
            }

            private fun drawDroneLightLayer(
                x0: Float,
                y0: Float,
                x1: Float,
                y1: Float,
                baseFrame: xyz.znix.xftl.rendering.Image,
                alpha: Float,
            ) {
                val base = scene.getImgIfExists("img/people/${look}_base.png") ?: return
                val glow = scene.getImgIfExists("img/people/${look}_layer1.png") ?: return
                val frameX = baseFrame.textureOffsetX - base.textureOffsetX
                val frameY = baseFrame.textureOffsetY - base.textureOffsetY
                if (frameX < 0 || frameY < 0 || frameX + baseFrame.width > glow.width || frameY + baseFrame.height > glow.height)
                    return
                val layer = glow.getSubImage(frameX, frameY, baseFrame.width, baseFrame.height)
                layer.draw(x0, y0, x1, y1, 0f, 0f, layer.width.f, layer.height.f, alpha, Colour.white)
            }

        }
    }
}
