package xyz.znix.xftl.coop.client

import xyz.znix.xftl.XftlDebug
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.SnapshotCrew
import xyz.znix.xftl.coop.protocol.SnapshotCrewAction
import xyz.znix.xftl.coop.protocol.SnapshotProjectile
import xyz.znix.xftl.coop.protocol.SnapshotProjectileVisual
import xyz.znix.xftl.coop.protocol.SnapshotShip
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.RealSoundManager
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.BeamBlueprint
import xyz.znix.xftl.weapons.BombBlueprint
import kotlin.math.hypot
import kotlin.math.min

/**
 * Reconstructs client-side battle audio from authoritative co-op state transitions.
 *
 * The server only identifies the music track and combat state; ordinary ship sounds are
 * inferred here from the same projectile, system, room, door and crew state that drives
 * the visual projection. Snapshot inference is necessarily approximate for simultaneous
 * events, but ownership and suppression rules are applied centrally here.
 */
class CoopAudioDirector(
    private val scene: InGameState,
    private val localSeatId: Int,
    private val soundVolume: () -> Float,
    private val musicVolume: () -> Float,
) {
    private val fireLoop by lazy { scene.sounds.getLoop("fire") }
    private val airLeakLoop by lazy { scene.sounds.getLoop("airLeak") }
    private val brawlingLoop by lazy { scene.sounds.getLoop("brawling") }
    private val extinguishLoop by lazy { scene.sounds.getLoop("extinguish") }
    private val healingLoop by lazy { scene.sounds.getLoop("healing") }
    private val cloneBrokenLoop by lazy { scene.sounds.getLoop("cloneBroken") }
    private val hackLoop by lazy { scene.sounds.getLoop("hackLoop") }

    private var previous: CoopMessage.BattleSnapshot? = null
    private var encounterId: Long? = null
    private var projectileStates = emptyMap<Long, ProjectileAudioState>()
    private val knownBeamIds = HashSet<Long>()
    private val pendingCrewLasers = HashMap<Long, PendingCrewLaser>()

    fun reset() {
        previous = null
        encounterId = null
        projectileStates = emptyMap()
        knownBeamIds.clear()
        pendingCrewLasers.clear()
    }

    fun update(snapshot: CoopMessage.BattleSnapshot, delta: Float, presentationFrozen: Boolean) {
        val sounds = scene.sounds as? RealSoundManager ?: return
        if (encounterId != snapshot.encounterId)
            reset()

        encounterId = snapshot.encounterId

        sounds.updateLoopedSounds(presentationFrozen)
        sounds.updateMusic(delta)
        val silent = XftlDebug.autoplay
        sounds.soundEffectVolume = if (silent) 0f else soundVolume()
        sounds.musicVolume = if (silent) 0f else musicVolume()

        updateMusic(snapshot, sounds)
        continueLoops(snapshot)

        val oldSnapshot = previous
        if (oldSnapshot != null && oldSnapshot !== snapshot) {
            processProjectiles(oldSnapshot, snapshot)
            processBeams(snapshot)
            processShipEvents(oldSnapshot, snapshot)
            processCrewEvents(oldSnapshot, snapshot)
            processEnvironmentEvents(oldSnapshot, snapshot)
        } else if (oldSnapshot == null) {
            seedProjectileStates(snapshot)
            seedBeams(snapshot)
        }

        previous = snapshot
        processCrewLaserTimers(delta)
    }

    private fun updateMusic(snapshot: CoopMessage.BattleSnapshot, sounds: RealSoundManager) {
        val map = snapshot.campaignMap ?: return
        val type = scene.gameMap.sectorType(map.sectorType) ?: return
        val tracks = type.soundtracks.map { sounds.getTrack(it) }
        sounds.synchronizeMusicList(tracks, snapshot.musicTrackTitle, snapshot.musicDanger)
    }

    private fun relation(ship: SnapshotShip): CoopAudioRelation =
        CoopAudioPolicy.relation(ship.ownerSeatId, localSeatId, ship.hostile)

    private fun interiorAudible(ship: SnapshotShip): Boolean =
        CoopAudioPolicy.interiorAudible(relation(ship))

    private fun exteriorVolume(sourceShipId: Long?, ships: Map<Long, SnapshotShip>): Float {
        val source = sourceShipId?.let { ships[it] } ?: return 1f
        return CoopAudioPolicy.exteriorVolume(relation(source))
    }

    private fun playSample(name: String, volume: Float = 1f) {
        if (volume <= 0f)
            return
        scene.sounds.getSampleOrWarn(name)?.play(volume)
    }

    private fun weapon(blueprintId: String?): AbstractWeaponBlueprint? {
        if (blueprintId == null)
            return null
        return scene.content.blueprintManager.getOrNull(blueprintId) as? AbstractWeaponBlueprint
    }

    private fun continueLoops(snapshot: CoopMessage.BattleSnapshot) {
        for (ship in snapshot.ships) {
            val rel = relation(ship)
            val interior = CoopAudioPolicy.interiorAudible(rel)

            if (rel == CoopAudioRelation.LOCAL) {
                val fires = ship.rooms.sumOf { it.fires.size }
                repeat(fires) { fireLoop.continueLoopAnyShip() }

                var leakSources = 0
                for (room in ship.rooms) {
                    val openAirlocks = ship.doors.count { door ->
                        door.open && (door.leftLocalRoomId == null || door.rightLocalRoomId == null) &&
                            (door.leftLocalRoomId == room.localRoomId || door.rightLocalRoomId == room.localRoomId)
                    }
                    if ((openAirlocks > 0 || room.breaches.isNotEmpty()) && room.oxygen > 0.01f)
                        leakSources++
                }
                repeat(leakSources) { airLeakLoop.continueLoopAnyShip() }

                if (medbayHealing(ship))
                    healingLoop.continueLoopAnyShip()
                if (ship.clonebayQueue.isNotEmpty() && ship.clonebayDyingProgress > 0f)
                    cloneBrokenLoop.continueLoopAnyShip()
            }

            if (!interior)
                continue

            for (crew in ship.crew) {
                val roomVisible = rel == CoopAudioRelation.LOCAL ||
                    ship.rooms.firstOrNull { it.localRoomId == crew.roomId }?.visible == true
                when (crew.animation.action) {
                    SnapshotCrewAction.FIGHTING -> {
                        if (roomVisible && crew.animation.punching)
                            brawlingLoop.continueLoopAnyShip()
                    }
                    SnapshotCrewAction.SABOTAGE -> {
                        if (crew.animation.punching)
                            brawlingLoop.continueLoopAnyShip()
                    }
                    SnapshotCrewAction.FIRE_FIGHTING -> {
                        if (roomVisible)
                            extinguishLoop.continueLoopAnyShip()
                    }
                    else -> Unit
                }
            }

            if (ship.systems.any { it.hackingPulseTimeRemaining != null })
                hackLoop.continueLoopAnyShip()
        }
    }

    private fun medbayHealing(ship: SnapshotShip): Boolean {
        val medbayRooms = ship.systems
            .filter { it.name == "medbay" && it.selectedPower > 0 && !it.hackedActive }
            .mapNotNull { system -> ship.rooms.firstOrNull { it.systemId == system.id }?.localRoomId }
        if (medbayRooms.isEmpty())
            return false
        return ship.crew.any { crew ->
            !crew.dead && crew.roomId in medbayRooms &&
                crew.health < CoopAudioPolicy.maxHealthForRace(crew.race)
        }
    }

    private data class PendingCrewLaser(
        val shipId: Long,
        val action: SnapshotCrewAction,
        val revision: Int,
        var remaining: Float,
    )

    private data class ProjectileAudioState(
        val snapshot: SnapshotProjectile,
        val containingShipId: Long,
        val sourceShipId: Long?,
        val targetShipId: Long?,
        val closestTargetDistance: Float,
        val missPlayed: Boolean,
    )

    private fun seedProjectileStates(snapshot: CoopMessage.BattleSnapshot) {
        projectileStates = currentProjectileStates(snapshot, playLaunches = false, oldSnapshot = null)
    }

    private fun currentProjectileStates(
        snapshot: CoopMessage.BattleSnapshot,
        playLaunches: Boolean,
        oldSnapshot: CoopMessage.BattleSnapshot?,
    ): Map<Long, ProjectileAudioState> {
        val result = LinkedHashMap<Long, ProjectileAudioState>()
        val ships = snapshot.ships.associateBy { it.id }
        val simultaneousLaunches = HashSet<Pair<String?, Long?>>()
        for (ship in snapshot.ships) {
            for (projectile in ship.projectiles) {
                val old = projectileStates[projectile.id]
                val source = old?.sourceShipId
                    ?: projectile.sourceShipId
                    ?: if (projectile.targetShipId != ship.id) ship.id else null
                if (playLaunches && old == null)
                    playProjectileLaunch(projectile, source, ships, simultaneousLaunches)

                val distance = targetDistance(projectile)
                val closest = min(old?.closestTargetDistance ?: Float.MAX_VALUE, distance)
                var missPlayed = old?.missPlayed == true
                if (!missPlayed && old != null && projectile.visual != SnapshotProjectileVisual.BOMB &&
                    old.closestTargetDistance < 150f && distance > old.closestTargetDistance + 2f
                ) {
                    val type = weapon(projectile.weaponBlueprintId)
                    val sound = type?.missSounds?.get() ?: scene.sounds.getSampleOrWarn("miss")
                    sound?.play(exteriorVolume(source, ships))
                    missPlayed = true
                }

                if (old != null && projectile.visual == SnapshotProjectileVisual.BOMB &&
                    old.snapshot.state == 0 && projectile.state == 1
                ) {
                    processBombImpact(oldSnapshot, snapshot, projectile, source)
                }

                result[projectile.id] = ProjectileAudioState(
                    projectile,
                    ship.id,
                    source,
                    projectile.targetShipId,
                    closest,
                    missPlayed,
                )
            }
        }
        return result
    }

    private fun processProjectiles(oldSnapshot: CoopMessage.BattleSnapshot, snapshot: CoopMessage.BattleSnapshot) {
        val oldStates = projectileStates
        val newStates = currentProjectileStates(snapshot, playLaunches = true, oldSnapshot = oldSnapshot)
        val ships = snapshot.ships.associateBy { it.id }

        val vanished = oldStates.filterKeys { it !in newStates }
        val collisionIds = HashSet<Long>()
        for ((id, old) in vanished) {
            if (old.targetShipId != null || old.missPlayed)
                continue
            val target = vanished.entries.firstOrNull {
                it.value.targetShipId != null && it.value.containingShipId == old.containingShipId && it.key !in collisionIds
            } ?: continue
            collisionIds += id
            collisionIds += target.key
            playSample("hitHull1", exteriorVolume(old.sourceShipId, ships))
        }

        for ((id, old) in vanished) {
            if (id in collisionIds || old.targetShipId == null || old.missPlayed ||
                old.snapshot.visual == SnapshotProjectileVisual.BOMB
            )
                continue
            inferProjectileImpact(oldSnapshot, snapshot, old, ships)
        }
        projectileStates = newStates
    }

    private fun playProjectileLaunch(
        projectile: SnapshotProjectile,
        sourceShipId: Long?,
        ships: Map<Long, SnapshotShip>,
        simultaneousLaunches: HashSet<Pair<String?, Long?>>,
    ) {
        if (projectile.visual == SnapshotProjectileVisual.ASTEROID ||
            projectile.visual == SnapshotProjectileVisual.ASB ||
            projectile.visual == SnapshotProjectileVisual.BOARDING_DRONE ||
            projectile.visual == SnapshotProjectileVisual.HACKING_DRONE
        )
            return

        val type = weapon(projectile.weaponBlueprintId) ?: return
        if (type is BeamBlueprint || type is BombBlueprint)
            return
        if (!simultaneousLaunches.add(projectile.weaponBlueprintId to sourceShipId))
            return
        type.launchSounds?.get()?.play(exteriorVolume(sourceShipId, ships))
    }

    private fun inferProjectileImpact(
        oldSnapshot: CoopMessage.BattleSnapshot,
        snapshot: CoopMessage.BattleSnapshot,
        old: ProjectileAudioState,
        ships: Map<Long, SnapshotShip>,
    ) {
        val projectile = old.snapshot
        val type = weapon(projectile.weaponBlueprintId)
        if (type == null && projectile.visual != SnapshotProjectileVisual.ASTEROID &&
            projectile.visual != SnapshotProjectileVisual.ASB
        )
            return
        val targetId = old.targetShipId ?: old.containingShipId
        val before = oldSnapshot.ships.firstOrNull { it.id == targetId } ?: return
        val after = snapshot.ships.firstOrNull { it.id == targetId } ?: return
        val volume = exteriorVolume(old.sourceShipId, ships)

        val speed = hypot(projectile.velocityX, projectile.velocityY)
        val hitTolerance = speed / 15f + 8f
        val closeToTarget = targetDistance(projectile) <= hitTolerance
        val shieldFlashIncreased = after.shieldFlash > before.shieldFlash + 0.04f
        val activeShieldLayers = before.systems
            .filter { it.name == "shields" }
            .sumOf { it.activeShieldLayers ?: 0 }
        val impact = CoopAudioPolicy.classifyProjectileImpact(
            type?.shieldPiercing ?: 0,
            type?.ignoresShields == true,
            piercesSuperShield = projectile.visual == SnapshotProjectileVisual.ASB,
            activeShieldLayers = activeShieldLayers,
            superShield = before.superShield,
            damageWorsened = damageWorsened(before, after),
            closeToHullTarget = closeToTarget,
            closestTargetDistance = old.closestTargetDistance,
            shieldFlashIncreased = shieldFlashIncreased,
        )

        when (impact) {
            CoopProjectileImpact.HIT_SHIP -> playHitShipSound(type, projectile.visual, volume)
            CoopProjectileImpact.HIT_SHIELD -> playHitShieldSound(type, projectile.visual, volume)
            CoopProjectileImpact.MISS ->
                (type?.missSounds?.get() ?: scene.sounds.getSampleOrWarn("miss"))?.play(volume)
        }
    }

    private fun playHitShipSound(
        type: AbstractWeaponBlueprint?,
        visual: SnapshotProjectileVisual,
        volume: Float,
    ) {
        if (visual == SnapshotProjectileVisual.ASTEROID || visual == SnapshotProjectileVisual.ASB) {
            playSample("hitHull${(1..3).random()}", volume)
            return
        }
        type?.hitShipSounds?.get()?.play(volume)
    }

    private fun playHitShieldSound(
        type: AbstractWeaponBlueprint?,
        visual: SnapshotProjectileVisual,
        volume: Float,
    ) {
        if (visual == SnapshotProjectileVisual.ASTEROID || visual == SnapshotProjectileVisual.ASB) {
            playSample("hitShield${(1..3).random()}", volume)
            return
        }
        type?.hitShieldSounds?.get()?.play(volume)
    }

    private fun processBombImpact(
        oldSnapshot: CoopMessage.BattleSnapshot?,
        snapshot: CoopMessage.BattleSnapshot,
        projectile: SnapshotProjectile,
        sourceShipId: Long?,
    ) {
        val before = oldSnapshot?.ships?.firstOrNull { it.id == projectile.targetShipId } ?: return
        val after = snapshot.ships.firstOrNull { it.id == projectile.targetShipId } ?: return
        if (!damageWorsened(before, after))
            return
        val type = weapon(projectile.weaponBlueprintId) as? BombBlueprint ?: return
        type.hitShipSounds?.get()?.play(exteriorVolume(sourceShipId, snapshot.ships.associateBy { it.id }))
    }

    private fun damageWorsened(before: SnapshotShip, after: SnapshotShip): Boolean {
        if (after.hull < before.hull - 0.01f)
            return true
        for (afterRoom in after.rooms) {
            val beforeRoom = before.rooms.firstOrNull { it.localRoomId == afterRoom.localRoomId } ?: continue
            val beforeDamage = beforeRoom.systemDamage
            val afterDamage = afterRoom.systemDamage
            if ((afterDamage?.damagedEnergyLevels ?: 0) > (beforeDamage?.damagedEnergyLevels ?: 0) ||
                (afterDamage?.ionTimer ?: 0f) > (beforeDamage?.ionTimer ?: 0f) + 0.01f ||
                afterRoom.fires.size > beforeRoom.fires.size ||
                afterRoom.breaches.size > beforeRoom.breaches.size
            )
                return true
        }
        return false
    }

    private fun targetDistance(projectile: SnapshotProjectile): Float =
        hypot(projectile.x - projectile.targetX, projectile.y - projectile.targetY)

    private fun seedBeams(snapshot: CoopMessage.BattleSnapshot) {
        snapshot.ships.flatMap { it.beams }.forEach { knownBeamIds += it.id }
    }

    private fun processBeams(snapshot: CoopMessage.BattleSnapshot) {
        val ships = snapshot.ships.associateBy { it.id }
        val beams = snapshot.ships.flatMap { it.beams }
        for (beam in beams) {
            if (beam.id in knownBeamIds)
                continue
            val type = weapon(beam.blueprintId) as? BeamBlueprint ?: continue
            type.launchSounds?.get()?.play(exteriorVolume(beam.sourceShipId, ships))
        }
        knownBeamIds.clear()
        beams.forEach { knownBeamIds += it.id }
    }

    private fun processShipEvents(oldSnapshot: CoopMessage.BattleSnapshot, snapshot: CoopMessage.BattleSnapshot) {
        val oldShips = oldSnapshot.ships.associateBy { it.id }
        for (ship in snapshot.ships) {
            val old = oldShips[ship.id] ?: continue
            val rel = relation(ship)
            val interior = CoopAudioPolicy.interiorAudible(rel)

            processDoorEvents(old, ship, rel)
            processBreachEvents(old, ship, rel, interior)

            val oldEngines = old.systems.count { it.name == "engines" && it.selectedPower > 0 }
            val engines = ship.systems.count { it.name == "engines" && it.selectedPower > 0 }
            if (rel == CoopAudioRelation.LOCAL) {
                if (oldEngines == 0 && engines > 0)
                    playSample("enginesOn")
                else if (oldEngines > 0 && engines == 0)
                    playSample("enginesOff")
            }

            for (weaponSnapshot in ship.weapons) {
                val oldWeapon = old.weapons.firstOrNull { it.slot == weaponSnapshot.slot } ?: continue
                if (oldWeapon.firing || !weaponSnapshot.firing)
                    continue
                val type = weapon(weaponSnapshot.blueprintId) as? BombBlueprint ?: continue
                type.launchSounds?.get()?.play(CoopAudioPolicy.exteriorVolume(rel))
            }

            if (old.systems.any { it.name == "hacking" && it.hackingProbeLaunched == false } &&
                ship.systems.any { it.name == "hacking" && it.hackingProbeLaunched == true }
            )
                playSample("droneLaunch", CoopAudioPolicy.exteriorVolume(rel))

            val oldPoweredDrones = old.dronePower.filter { it.powered }.map { it.slot }.toSet()
            if (ship.dronePower.any { it.powered && it.slot !in oldPoweredDrones })
                playSample("droneLaunch", CoopAudioPolicy.exteriorVolume(rel))

            val currentDroneIds = ship.drones.map { it.id }.toSet()
            val ships = snapshot.ships.associateBy { it.id }
            for (oldDrone in old.drones) {
                if (oldDrone.id !in currentDroneIds)
                    playSample("smallExplosion", exteriorVolume(oldDrone.ownerShipId, ships))
            }

            if (!interior)
                continue

            for (system in ship.systems) {
                val oldSystem = old.systems.firstOrNull { it.id == system.id } ?: continue
                when (system.name) {
                    "shields" -> {
                        val oldLayers = oldSystem.activeShieldLayers ?: continue
                        val layers = system.activeShieldLayers ?: continue
                        if (oldLayers == 0 && layers > 0)
                            playSample("shieldsUp")
                        else if (layers < oldLayers)
                            playSample("shieldsDown")
                    }
                    "cloaking" -> {
                        if (oldSystem.cloakTimeRemaining == null && system.cloakTimeRemaining != null)
                            playSample("cloak")
                        else if (oldSystem.cloakTimeRemaining != null && system.cloakTimeRemaining == null)
                            playSample("decloak")
                    }
                    "mind" -> {
                        if (oldSystem.mindControlTimeRemaining == null && system.mindControlTimeRemaining != null)
                            playSample("mindControl")
                        else if (oldSystem.mindControlTimeRemaining != null && system.mindControlTimeRemaining == null)
                            playSample("mindControlEnd")
                    }
                    "hacking" -> {
                        if (oldSystem.hackingProbeLanded == false && system.hackingProbeLanded == true)
                            playSample("hackLand")
                        if (oldSystem.hackingPulseTimeRemaining == null && system.hackingPulseTimeRemaining != null)
                            playSample("hackStart")
                    }
                }
            }

            for (room in ship.rooms) {
                val oldRoom = old.rooms.firstOrNull { it.localRoomId == room.localRoomId } ?: continue
                if (oldRoom.lockdownTime <= 0f && room.lockdownTime > 0f)
                    playSample("lockdown${(1..2).random()}")
            }

            val clonesArrived = old.clonebayQueue.count { it.id !in ship.clonebayQueue.map { crew -> crew.id }.toSet() }
            if (clonesArrived > 0 && old.clonebayProgress > 0.85f)
                playSample("cloneArrive")
        }
    }

    private fun processDoorEvents(old: SnapshotShip, ship: SnapshotShip, rel: CoopAudioRelation) {
        if (rel != CoopAudioRelation.LOCAL)
            return
        val oldDoors = old.doors.associateBy { it.id }
        for (door in ship.doors) {
            val oldDoor = oldDoors[door.id] ?: continue
            val oldAudibleOpen = oldDoor.open || oldDoor.crewOpenDemand
            val audibleOpen = door.open || door.crewOpenDemand
            if (oldAudibleOpen == audibleOpen)
                continue
            playSample(if (audibleOpen) "doorOpen" else "doorClose")
            if (door.open && (door.leftLocalRoomId == null || door.rightLocalRoomId == null)) {
                val oxygen = listOfNotNull(door.leftLocalRoomId, door.rightLocalRoomId)
                    .mapNotNull { roomId -> old.rooms.firstOrNull { it.localRoomId == roomId }?.oxygen }
                    .maxOrNull() ?: 0f
                if (oxygen > 0.1f)
                    playSample("airLoss")
            }
        }
    }

    private fun processBreachEvents(old: SnapshotShip, ship: SnapshotShip, rel: CoopAudioRelation, interior: Boolean) {
        for (room in ship.rooms) {
            val oldRoom = old.rooms.firstOrNull { it.localRoomId == room.localRoomId } ?: continue
            val oldSlots = oldRoom.breaches.map { it.slot }.toSet()
            val newCount = room.breaches.count { it.slot !in oldSlots }
            if (newCount <= 0)
                continue
            repeat(newCount) {
                playSample("hullBreach", CoopAudioPolicy.exteriorVolume(rel))
                if (interior && oldRoom.oxygen > 0f)
                    playSample("airLoss")
            }
        }
    }

    private fun processEnvironmentEvents(oldSnapshot: CoopMessage.BattleSnapshot, snapshot: CoopMessage.BattleSnapshot) {
        val oldEnvironment = oldSnapshot.environment ?: return
        val environment = snapshot.environment ?: return

        val oldSun = oldEnvironment.sun
        val sun = environment.sun
        if (oldSun != null && sun != null) {
            val oldRemaining = oldSun.nextFlareTime - oldSun.time
            val remaining = sun.nextFlareTime - sun.time
            if (CoopAudioPolicy.crossedDownward(oldRemaining, remaining, 5f))
                playSample("environWarning")
            if (CoopAudioPolicy.crossedDownward(oldRemaining, remaining, 1.2f))
                playSample("solarFlare")
        }

        val oldPulsar = oldEnvironment.pulsar
        val pulsar = environment.pulsar
        if (oldPulsar != null && pulsar != null) {
            if (CoopAudioPolicy.crossedDownward(oldPulsar.timeToPulse, pulsar.timeToPulse, 5f))
                playSample("environWarning")
            if (CoopAudioPolicy.crossedDownward(oldPulsar.timeToPulse, pulsar.timeToPulse, 1.2f))
                playSample("pulsar")
        }

        val oldBattery = oldEnvironment.antiShipBattery
        val battery = environment.antiShipBattery
        if (oldBattery != null && battery != null && battery.nextAtPlayer) {
            if (CoopAudioPolicy.crossedDownward(oldBattery.timeToShot, battery.timeToShot, 3f))
                playSample("environWarning")
        }
    }

    private fun processCrewEvents(oldSnapshot: CoopMessage.BattleSnapshot, snapshot: CoopMessage.BattleSnapshot) {
        val localShipId = snapshot.ships.firstOrNull { it.ownerSeatId == localSeatId }?.id ?: return
        val teleportHeardShips = HashSet<Long>()
        for (ship in snapshot.ships) {
            val oldShip = oldSnapshot.ships.firstOrNull { it.id == ship.id } ?: continue
            val interior = interiorAudible(ship)
            val oldCrew = oldShip.crew.associateBy { it.id }
            for (crew in ship.crew) {
                val oldMember = oldCrew[crew.id]

                if (ship.id !in teleportHeardShips && interior && oldMember != null &&
                    oldMember.animation.action != SnapshotCrewAction.TELEPORTING &&
                    crew.animation.action == SnapshotCrewAction.TELEPORTING
                ) {
                    playSample("teleport")
                    teleportHeardShips += ship.id
                }

                if (oldMember != null)
                    scheduleCrewLaser(oldMember, crew, ship, interior)

                if (crew.ownerShipId == localShipId && oldMember != null &&
                    ship.interiorDrones.none { it.id == crew.id }
                )
                    processLowHealth(oldMember, crew)
            }
        }
    }

    private fun scheduleCrewLaser(
        old: SnapshotCrew,
        crew: SnapshotCrew,
        ship: SnapshotShip,
        interior: Boolean,
    ) {
        if (!interior || old.animation.revision == crew.animation.revision)
            return
        val interiorDrone = ship.interiorDrones.any { it.id == crew.id }
        if (!CoopAudioPolicy.crewLaserOnAttackCycle(
                crew.animation.action,
                crew.animation.punching,
                interiorDrone,
                crew.race,
            )
        )
            return
        val rel = relation(ship)
        val roomVisible = rel == CoopAudioRelation.LOCAL ||
            ship.rooms.firstOrNull { it.localRoomId == crew.roomId }?.visible == true
        if (!roomVisible)
            return
        pendingCrewLasers[crew.id] = PendingCrewLaser(
            ship.id,
            crew.animation.action,
            crew.animation.revision,
            crew.animation.duration.coerceAtLeast(0.1f) / 2f,
        )
    }

    private fun processCrewLaserTimers(delta: Float) {
        if (pendingCrewLasers.isEmpty())
            return
        val snapshot = previous ?: return
        val iterator = pendingCrewLasers.iterator()
        while (iterator.hasNext()) {
            val (crewId, pending) = iterator.next()
            pending.remaining -= delta
            val ship = snapshot.ships.firstOrNull { it.id == pending.shipId }
            val crew = ship?.crew?.firstOrNull { it.id == crewId }
            val roomVisible = ship != null && crew != null &&
                (relation(ship) == CoopAudioRelation.LOCAL ||
                    ship.rooms.firstOrNull { it.localRoomId == crew.roomId }?.visible == true)
            if (ship == null || crew == null || crew.animation.action != pending.action ||
                crew.animation.revision != pending.revision || !interiorAudible(ship) || !roomVisible
            ) {
                iterator.remove()
                continue
            }
            if (pending.remaining <= 0f) {
                playSample("crewLaser${(1..3).random()}")
                iterator.remove()
            }
        }
    }

    private fun processLowHealth(old: SnapshotCrew, crew: SnapshotCrew) {
        val maxHealth = CoopAudioPolicy.maxHealthForRace(crew.race)
        val threshold = maxHealth * 0.25f
        if (old.health >= threshold && crew.health >= 0.01f && crew.health < threshold)
            playSample("lowCrewHealth")
    }
}
