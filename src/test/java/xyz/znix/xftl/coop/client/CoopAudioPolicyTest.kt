package xyz.znix.xftl.coop.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.coop.protocol.SnapshotCrewAction

class CoopAudioPolicyTest {
    @Test
    fun classifiesShipRelationsAndMixing() {
        assertEquals(CoopAudioRelation.LOCAL, CoopAudioPolicy.relation(2, 2, hostile = false))
        assertEquals(CoopAudioRelation.OTHER_PLAYER, CoopAudioPolicy.relation(3, 2, hostile = false))
        assertEquals(CoopAudioRelation.ENEMY, CoopAudioPolicy.relation(null, 2, hostile = true))
        assertEquals(CoopAudioRelation.NEUTRAL, CoopAudioPolicy.relation(null, 2, hostile = false))

        assertEquals(0.5f, CoopAudioPolicy.exteriorVolume(CoopAudioRelation.OTHER_PLAYER))
        assertEquals(1f, CoopAudioPolicy.exteriorVolume(CoopAudioRelation.ENEMY))
        assertFalse(CoopAudioPolicy.interiorAudible(CoopAudioRelation.OTHER_PLAYER))
        assertTrue(CoopAudioPolicy.interiorAudible(CoopAudioRelation.LOCAL))
        assertTrue(CoopAudioPolicy.interiorAudible(CoopAudioRelation.ENEMY))
    }

    @Test
    fun classifiesHullShieldAndMissImpacts() {
        assertEquals(
            CoopProjectileImpact.HIT_SHIP,
            impact(damageWorsened = true, activeShieldLayers = 3),
        )
        assertEquals(
            CoopProjectileImpact.HIT_SHIELD,
            impact(activeShieldLayers = 2, closestTargetDistance = 120f),
        )
        assertEquals(
            CoopProjectileImpact.HIT_SHIP,
            impact(activeShieldLayers = 0, closeToHullTarget = true),
        )
        assertEquals(
            CoopProjectileImpact.MISS,
            impact(activeShieldLayers = 0, closestTargetDistance = 220f),
        )
    }

    @Test
    fun shieldPiercingAndSuperShieldAffectImpactClassification() {
        assertEquals(
            CoopProjectileImpact.HIT_SHIP,
            impact(activeShieldLayers = 2, shieldPiercing = 2, closeToHullTarget = true),
        )
        assertEquals(
            CoopProjectileImpact.HIT_SHIELD,
            impact(superShield = 1, closestTargetDistance = 120f),
        )
        assertEquals(
            CoopProjectileImpact.HIT_SHIP,
            impact(superShield = 1, piercesSuperShield = true, closeToHullTarget = true),
        )
    }


    @Test
    fun classifiesCrewLaserAttackCycles() {
        assertTrue(CoopAudioPolicy.crewLaserOnAttackCycle(SnapshotCrewAction.FIGHTING, false, false, "human"))
        assertFalse(CoopAudioPolicy.crewLaserOnAttackCycle(SnapshotCrewAction.FIGHTING, true, false, "human"))
        assertFalse(CoopAudioPolicy.crewLaserOnAttackCycle(SnapshotCrewAction.FIGHTING, false, false, "mantis"))
        assertFalse(CoopAudioPolicy.crewLaserOnAttackCycle(SnapshotCrewAction.SABOTAGE, false, false, "human"))
        assertTrue(CoopAudioPolicy.crewLaserOnAttackCycle(SnapshotCrewAction.SABOTAGE, false, true, "battle"))
        assertTrue(CoopAudioPolicy.crewLaserOnAttackCycle(SnapshotCrewAction.ATTACKING_DOOR, false, false, "mantis"))
        assertFalse(CoopAudioPolicy.crewLaserOnAttackCycle(SnapshotCrewAction.REPAIRING, false, false, "human"))
    }

    @Test
    fun detectsOnlyDownwardThresholdCrossings() {
        assertTrue(CoopAudioPolicy.crossedDownward(5f, 4.9f, 5f))
        assertFalse(CoopAudioPolicy.crossedDownward(4.9f, 4.8f, 5f))
        assertFalse(CoopAudioPolicy.crossedDownward(4.8f, 5.1f, 5f))
    }

    private fun impact(
        shieldPiercing: Int = 0,
        ignoresShields: Boolean = false,
        piercesSuperShield: Boolean = false,
        activeShieldLayers: Int = 0,
        superShield: Int = 0,
        damageWorsened: Boolean = false,
        closeToHullTarget: Boolean = false,
        closestTargetDistance: Float = 0f,
        shieldFlashIncreased: Boolean = false,
    ) = CoopAudioPolicy.classifyProjectileImpact(
        shieldPiercing,
        ignoresShields,
        piercesSuperShield,
        activeShieldLayers,
        superShield,
        damageWorsened,
        closeToHullTarget,
        closestTargetDistance,
        shieldFlashIncreased,
    )
}
