package xyz.znix.xftl.coop.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.Ship
import xyz.znix.xftl.coop.protocol.SnapshotSystem
import xyz.znix.xftl.coop.protocol.SnapshotWeapon
import xyz.znix.xftl.systems.MainSystem
import xyz.znix.xftl.testkit.InGameTest

class CoopProjectionPowerTest {
    @Test
    fun poweredWeaponsKeepTheirSystemPowerInProjectionShips() {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINTS),
            playerShip = "PLAYER_SHIP_PROJECTION_POWER",
        )
        val ship = Ship(
            kit.state.blueprintManager.getShip("PLAYER_SHIP_PROJECTION_POWER"),
            kit.state,
            null,
            null,
            null,
        )
        ship.loadDefaultContents()
        ship.purchasedReactorPower = 8
        ship.updateAvailablePower()

        val selectedPower = mapOf(
            "oxygen" to 1,
            "engines" to 2,
            "weapons" to 2,
            "medbay" to 1,
        )
        val systems = ship.systems.filterIsInstance<MainSystem>()
        val systemSnapshots = systems.mapIndexed { index, system ->
            SnapshotSystem(
                index + 1L,
                system.codename,
                selectedPower[system.codename] ?: 0,
                system.energyLevels,
            )
        }
        syncCoopProjectionPowerState(
            ship,
            systemSnapshots,
            listOf(SnapshotWeapon(0, powered = true, chargeProgress = 0f, targetRoomId = null, autofire = false)),
        )

        val weapon = ship.hardpoints[0].weapon!!
        assertTrue(weapon.isPowered)
        assertEquals(2, ship.weaponSystems.single().powerSelected)
        assertEquals(2, ship.powerAvailable)
    }

    companion object {
        private const val BLUEPRINTS = """
<FTL>
    <weaponBlueprint name="TEST_PROJECTION_LASER">
        <type>LASER</type>
        <damage>1</damage>
        <shots>1</shots>
        <cooldown>10</cooldown>
        <power>2</power>
        <cost>10</cost>
        <rarity>0</rarity>
        <weaponArt>generic_test_weapon</weaponArt>
        <iconImage>dummy_anim</iconImage>
    </weaponBlueprint>

    <shipBlueprint name="PLAYER_SHIP_PROJECTION_POWER" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="8"/>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="1" room="1"/>
            <engines power="2" max="2" room="2"/>
            <weapons power="3" max="3" room="3"/>
            <medbay power="1" max="1" room="4"/>
        </systemList>
        <weaponList count="1" missiles="0">
            <weapon name="TEST_PROJECTION_LASER"/>
        </weaponList>
    </shipBlueprint>
</FTL>
"""
    }
}
