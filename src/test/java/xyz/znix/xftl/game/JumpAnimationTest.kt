package xyz.znix.xftl.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.Ship
import xyz.znix.xftl.testkit.InGameTest

class JumpAnimationTest {
    @Test
    fun playerJumpTransitionRunsWhenRetailAnimationFinishes() {
        val kit = InGameTest()
        var completed = false

        assertTrue(kit.state.startPlayerJump {
            completed = true
            kit.player.resetAfterJump()
        })
        assertNotNull(kit.player.jumpAnimationProgress)
        assertFalse(completed)

        kit.state.updatePlayerJump(Ship.JUMP_ANIMATION_DURATION / 2f)
        assertEquals(0.5f, kit.player.jumpAnimationProgress!!, 0.001f)
        assertFalse(completed)

        kit.state.updatePlayerJump(Ship.JUMP_ANIMATION_DURATION / 2f)
        assertTrue(completed)
        assertEquals(1f, kit.player.jumpAnimationProgress!!, 0.001f)
        assertTrue(kit.player.jumpAnimationArriving)

        kit.player.updateJumpArrival(Ship.JUMP_ANIMATION_DURATION / 2f)
        assertEquals(0.5f, kit.player.jumpAnimationProgress!!, 0.001f)
        kit.player.updateJumpArrival(Ship.JUMP_ANIMATION_DURATION / 2f)
        assertNull(kit.player.jumpAnimationProgress)
        assertFalse(kit.player.jumpAnimationArriving)
    }

    @Test
    fun jumpAnimationShrinksShipDuringFirstQuarter() {
        assertEquals(1f, Ship.jumpAnimationScale(0f), 0.001f)
        assertEquals(0.625f, Ship.jumpAnimationScale(0.125f), 0.001f)
        assertEquals(0.25f, Ship.jumpAnimationScale(0.25f), 0.001f)
        assertEquals(0.25f, Ship.jumpAnimationScale(0.5f), 0.001f)
        assertEquals(0.25f, Ship.jumpAnimationScale(1f), 0.001f)
    }

    @Test
    fun playerCannotStartOverlappingJumps() {
        val kit = InGameTest()
        assertTrue(kit.state.startPlayerJump {})
        assertFalse(kit.state.startPlayerJump {})

        kit.state.updatePlayerJump(Ship.JUMP_ANIMATION_DURATION)
        assertTrue(kit.player.jumpAnimationArriving)
        assertFalse(kit.state.startPlayerJump {})
    }
}
