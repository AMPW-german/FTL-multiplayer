package xyz.znix.xftl.coop.client

import org.intellij.lang.annotations.Language
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.drones.AbstractExternalDrone
import xyz.znix.xftl.drones.DroneFlightController
import xyz.znix.xftl.math.FPoint
import xyz.znix.xftl.math.MutFPoint
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.testkit.InGameTest
import xyz.znix.xftl.weapons.DroneBlueprint

class CoopProjectionDroneTest {
    @Test
    fun opponentRebuildIgnoresUninitialisedVisualDrones() {
        val kit = InGameTest(extraBlueprints = listOf(BLUEPRINT_XML))
        val type = kit.state.blueprintManager["TEST_EXTERNAL_DRONE"] as DroneBlueprint
        val drone = UninitialisedExternalDrone(type)
        drone.isPowered = true
        kit.player.externalDrones += drone

        kit.state.finishCoopProjectionOpponents()

        assertTrue(drone.isPowered)
    }

    private class UninitialisedExternalDrone(type: DroneBlueprint) : AbstractExternalDrone(type, false) {
        override val flightController = StaticFlightController(this)

        private class StaticFlightController(drone: AbstractExternalDrone) : DroneFlightController(drone) {
            private val vel = MutFPoint(0f, 0f)
            override val pixelAligned: Boolean get() = true
            override val velocity: FPoint get() = vel
            override fun update(dt: Float) {
            }
        }

        override fun onInit() {
        }

        override fun onRender(g: Graphics) {
        }
    }

    companion object {
        @Language("XML")
        private const val BLUEPRINT_XML = """
<FTL>
    <droneBlueprint name="TEST_EXTERNAL_DRONE">
        <type>COMBAT</type>
        <power>1</power>
    </droneBlueprint>
</FTL>
"""
    }
}
