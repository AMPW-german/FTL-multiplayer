package xyz.znix.xftl.coop.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.ai.RandomizedTargetCycle
import xyz.znix.xftl.drones.DelayedTargetSwitch
import kotlin.random.Random

class CoopTargetingTest {
    @Test
    fun eachEnemyGetsAnIndependentFiveToTwentySecondCycleAndCanShareTargets() {
        val candidates = listOf(1, 2, 3)
        val firstEnemy = RandomizedTargetCycle<Int>(Random(1234))
        val secondEnemy = RandomizedTargetCycle<Int>(Random(1234))

        val firstTarget = firstEnemy.update(0f, candidates)!!
        val secondTarget = secondEnemy.update(0f, candidates)!!
        val firstDelay = firstEnemy.timeToRetargetSeconds()
        val secondDelay = secondEnemy.timeToRetargetSeconds()

        assertEquals(firstTarget, secondTarget)
        assertInRetargetRange(firstDelay)
        assertInRetargetRange(secondDelay)
        assertEquals(firstTarget, firstEnemy.update(4.999f, candidates))

        val nextTarget = firstEnemy.update(firstDelay, candidates)!!
        assertNotEquals(firstTarget, nextTarget)
        assertInRetargetRange(firstEnemy.timeToRetargetSeconds())
        assertEquals(secondDelay, secondEnemy.timeToRetargetSeconds())
    }

    @Test
    fun invalidOrRemovedTargetsAreReplacedImmediately() {
        val cycle = RandomizedTargetCycle<Int>(Random(7))
        assertEquals(1, cycle.update(0f, listOf(1)))
        assertEquals(2, cycle.update(0f, listOf(2)))
        assertNull(cycle.update(0f, emptyList()))
    }

    @Test
    fun droneTargetSwitchWaitsOneSecondAndRestartsWhenDesiredTargetChanges() {
        val switch = DelayedTargetSwitch<Int>(1f)

        assertEquals(1, switch.update(1, 2, 0.75f))
        assertEquals(1, switch.update(1, 2, 0.24f))
        assertEquals(2, switch.update(1, 2, 0.02f))
        assertEquals(2, switch.update(2, 3, 0.5f))
        assertEquals(2, switch.update(2, 4, 0.5f))
        assertTrue(switch.update(2, 4, 0.5f) == 4)
    }

    private fun assertInRetargetRange(seconds: Float) {
        assertTrue(seconds >= RandomizedTargetCycle.MIN_RETARGET_SECONDS)
        assertTrue(seconds < RandomizedTargetCycle.MAX_RETARGET_SECONDS)
    }
}
