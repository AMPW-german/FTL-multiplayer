package xyz.znix.xftl.coop.client

import org.intellij.lang.annotations.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.znix.xftl.Ship
import xyz.znix.xftl.coop.protocol.SnapshotRoom
import xyz.znix.xftl.coop.protocol.SnapshotSystem
import xyz.znix.xftl.testkit.InGameTest

class CoopProjectionShieldTest {
    @Test
    fun shieldStateSyncsWhenServerHasAnExtraSystemBeforeIt() {
        val kit = InGameTest(extraBlueprints = listOf(BLUEPRINT_XML))
        val blueprint = kit.state.blueprintManager.getShip("TEST_ENEMY_PROJECTION")
        val ship = Ship(blueprint, kit.state, null, null, null)
        ship.loadDefaultContents()
        val shields = ship.shields!!
        assertEquals(0, shields.activeShields)

        syncCoopProjectionPowerState(
            ship,
            listOf(
                SnapshotSystem(1, "medbay", 1, 1, 1),
                SnapshotSystem(2, "shields", 4, 4, 4, 2, 0.5f),
            ),
            emptyList(),
            listOf(
                SnapshotRoom(10, 0, 1),
                SnapshotRoom(11, 1, 2),
            ),
        )

        assertEquals(4, shields.powerSelected)
        assertEquals(2, shields.activeShields)
        assertEquals(0.5f, shields.rechargeTimer)
    }

    @Test
    fun optionalShieldsAreInstalledFromTheSnapshot() {
        val kit = InGameTest(extraBlueprints = listOf(BLUEPRINT_XML))
        val blueprint = kit.state.blueprintManager.getShip("TEST_ENEMY_OPTIONAL_SHIELDS")
        val ship = Ship(blueprint, kit.state, null, null, null)
        ship.loadDefaultContents()
        assertNull(ship.shields)

        syncCoopProjectionPowerState(
            ship,
            listOf(SnapshotSystem(2, "shields", 4, 4, 4, 2, 0.25f)),
            emptyList(),
            listOf(SnapshotRoom(11, 1, 2)),
        )

        val shields = ship.shields!!
        assertEquals(4, shields.powerSelected)
        assertEquals(2, shields.activeShields)
        assertEquals(0.25f, shields.rechargeTimer)
    }

    companion object {
        @Language("XML")
        private const val BLUEPRINT_XML = """
<FTL>
    <shipBlueprint name="TEST_ENEMY_PROJECTION" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>

        <systemList>
            <medbay power="1" max="1" room="0" start="false"/>
            <shields power="4" max="4" room="1"/>
        </systemList>
    </shipBlueprint>

    <shipBlueprint name="TEST_ENEMY_OPTIONAL_SHIELDS" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>

        <systemList>
            <shields power="4" max="4" room="1" start="false"/>
        </systemList>
    </shipBlueprint>

    <systemBlueprint name="shields">
        <type>shields</type>
        <startPower>2</startPower>
        <maxPower>8</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>
</FTL>
"""
    }
}
