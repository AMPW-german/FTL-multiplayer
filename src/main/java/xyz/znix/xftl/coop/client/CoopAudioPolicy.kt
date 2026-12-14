package xyz.znix.xftl.coop.client

import xyz.znix.xftl.coop.protocol.SnapshotCrewAction

/** How a ship in a co-op battle relates to the local player's ship for audio mixing. */
enum class CoopAudioRelation {
    LOCAL,
    OTHER_PLAYER,
    ENEMY,
    NEUTRAL,
}

/** The inferred result of a projectile disappearing from the replicated state. */
enum class CoopProjectileImpact {
    HIT_SHIP,
    HIT_SHIELD,
    MISS,
}

object CoopAudioPolicy {
    const val OTHER_PLAYER_EXTERIOR_VOLUME = 0.5f

    fun relation(ownerSeatId: Int?, localSeatId: Int, hostile: Boolean): CoopAudioRelation = when {
        ownerSeatId == localSeatId -> CoopAudioRelation.LOCAL
        ownerSeatId != null -> CoopAudioRelation.OTHER_PLAYER
        hostile -> CoopAudioRelation.ENEMY
        else -> CoopAudioRelation.NEUTRAL
    }

    /** Weapon fire and impacts are the only other-player sounds that are merely attenuated. */
    fun exteriorVolume(relation: CoopAudioRelation): Float = when (relation) {
        CoopAudioRelation.OTHER_PLAYER -> OTHER_PLAYER_EXTERIOR_VOLUME
        else -> 1f
    }

    /** Interior ship noise is completely suppressed for the other players' ships. */
    fun interiorAudible(relation: CoopAudioRelation): Boolean =
        relation != CoopAudioRelation.OTHER_PLAYER

    /**
     * Classify a projectile that vanished between snapshots. Snapshot-rate replication
     * cannot reproduce the exact collision order, so this deliberately uses only
     * coarse state changes and favours avoiding duplicate impact sounds.
     */
    fun classifyProjectileImpact(
        shieldPiercing: Int,
        ignoresShields: Boolean,
        piercesSuperShield: Boolean,
        activeShieldLayers: Int,
        superShield: Int,
        damageWorsened: Boolean,
        closeToHullTarget: Boolean,
        closestTargetDistance: Float,
        shieldFlashIncreased: Boolean,
    ): CoopProjectileImpact {
        if (damageWorsened)
            return CoopProjectileImpact.HIT_SHIP

        val shieldBlocked = (superShield > 0 && !piercesSuperShield) ||
            (activeShieldLayers > 0 && !ignoresShields && shieldPiercing < activeShieldLayers)
        if (shieldBlocked && (shieldFlashIncreased || closestTargetDistance < SHIELD_IMPACT_DISTANCE))
            return CoopProjectileImpact.HIT_SHIELD

        if (!shieldBlocked && closeToHullTarget)
            return CoopProjectileImpact.HIT_SHIP

        return CoopProjectileImpact.MISS
    }

    fun crewLaserOnAttackCycle(
        action: SnapshotCrewAction,
        punching: Boolean,
        interiorDrone: Boolean,
        raceBlueprintId: String,
    ): Boolean = when (action) {
        SnapshotCrewAction.FIGHTING -> !punching && raceBlueprintId != "mantis"
        SnapshotCrewAction.SABOTAGE -> interiorDrone
        SnapshotCrewAction.ATTACKING_DOOR -> true
        else -> false
    }

    /** True when a timer crosses downward through a warning/sound threshold. */
    fun crossedDownward(previous: Float, current: Float, threshold: Float): Boolean =
        previous >= threshold && current < threshold

    private const val SHIELD_IMPACT_DISTANCE = 200f

    /** The base health of the implemented living races, used to reproduce low-health warnings. */
    fun maxHealthForRace(raceBlueprintId: String): Float = when (raceBlueprintId) {
        "rock" -> 150f
        "crystal" -> 125f
        "energy" -> 70f
        "ghost" -> 50f
        else -> 100f
    }
}
