package xyz.znix.xftl.game

import org.intellij.lang.annotations.Language
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.testkit.InGameTest

/**
 * The blue options' requirements (see [BlueOptions]), and what XFTL adds to
 * them: how many of a race or an augment.
 */
class BlueOptionsTest {
    private val kit = InGameTest(extraBlueprints = listOf(AUGMENT_XML))
    private val ship get() = kit.player
    private val blueprints get() = kit.state.blueprintManager

    private fun meets(req: String, lvl: Int? = null, maxLvl: Int? = null) =
        BlueOptions.meets(ship, blueprints, req, lvl, maxLvl)

    @Test
    fun howManyOfARace() {
        val race = ship.crew.firstOrNull()?.codename
        assumeTrue(race != null)
        val count = ship.crew.count { it.codename == race }
        assertTrue(meets(race!!))
        assertTrue(meets(race, lvl = count))
        assertFalse(meets(race, lvl = count + 1))
    }

    @Test
    fun howManyOfAnAugment() {
        val augment = blueprints[TEST_AUGMENT] as AugmentBlueprint
        assertFalse(meets(augment.name))
        ship.augments.add(augment)
        assertTrue(meets(augment.name))
        assertFalse(meets(augment.name, lvl = 2))
        ship.augments.add(augment)
        assertTrue(meets(augment.name, lvl = 2))
    }

    @Test
    fun howManyOfASystem() {
        val system = ship.systems.first()
        val best = ship.systems.filter { it.codename == system.codename }.maxOf { it.energyLevels }
        assertTrue(meets(system.codename, lvl = best))
        assertFalse(meets(system.codename, lvl = best + 1))
    }

    @Test
    fun aCounterRemembersWhatThePlayerDid() {
        val req = BlueOptions.COUNTER + "TEST_DEED"
        assertFalse(meets(req))
        kit.state.addToCounter("TEST_DEED", 1)
        assertTrue(meets(req))
        assertFalse(meets(req, lvl = 2))
        kit.state.addToCounter("TEST_DEED", 1)
        assertTrue(meets(req, lvl = 2))
    }

    @Test
    fun somethingTheShipHasntGot() {
        assertFalse(meets("NO_SUCH_THING"))
    }

    companion object {
        private const val TEST_AUGMENT = "TEST_BLUE_OPTION_AUG"

        @Language("XML")
        private const val AUGMENT_XML = """
<FTL>
    <augBlueprint name="TEST_BLUE_OPTION_AUG">
        <cost>10</cost>
        <rarity>1</rarity>
        <stackable>true</stackable>
    </augBlueprint>
</FTL>
"""
    }
}
