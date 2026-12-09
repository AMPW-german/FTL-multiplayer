package xyz.znix.xftl.coop.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.ai.RandomizedTargetCycle
import xyz.znix.xftl.coop.protocol.COOP_TARGET_AUTOFIRE_FLAG
import xyz.znix.xftl.coop.protocol.CoopCommandKind
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.drones.DelayedTargetSwitch
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.testkit.InGameTest
import xyz.znix.xftl.weapons.DroneBlueprint
import xyz.znix.xftl.testkit.addCrew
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

    @Test
    fun commandedSeatWeaponFiresWithAutofireInHeadlessRuntime() {
        val kit = coopBattleKit()
        val runtime = HeadlessBattleRuntime(kit.state)
        val initial = runtime.snapshot(1)
        val enemyRoomId = initial.ships.first { it.hostile }.rooms.first().id
        val weaponIndex = kit.player.hardpoints.indexOfFirst { it.weapon != null }
        assertTrue(weaponIndex >= 0)
        val weapon = kit.player.hardpoints[weaponIndex].weapon!!
        val weapons = kit.player.weaponsFor(weaponIndex)!!
        if (!weapon.isPowered)
            weapons.setWeaponPower(weapon, true)

        val result = runtime.handleCommand(
            1,
            CoopMessage.Command(
                1, 1, weaponIndex.toLong(), 0, CoopCommandKind.TARGET_ENEMY,
                enemyRoomId or COOP_TARGET_AUTOFIRE_FLAG,
            ),
        )

        assertTrue(result.accepted)
        assertTrue(
            kit.player.weaponsFor(weaponIndex)!!.selectedTargets.getTarget(weaponIndex)?.autofire == true,
        )
        assertTrue(
            runtime.snapshot(1).ships.first { !it.hostile }.weapons.first { it.slot == weaponIndex }.autofire,
        )

        weapon.timeCharged = weapon.chargeTime
        assertEquals(1, runtime.advance(1.0 / HeadlessBattleRuntime.TICKS_PER_SECOND))
        assertTrue(weapon.isFiring)
        assertNotNull(kit.player.weaponsFor(weaponIndex)!!.selectedTargets.getTarget(weaponIndex))
        val firingSnapshot = runtime.snapshot(1).ships.first { !it.hostile }.weapons.first { it.slot == weaponIndex }
        assertTrue(firingSnapshot.firing)
        assertTrue(firingSnapshot.firingProgress >= 0f)

        repeat(20) { runtime.advance(1.0 / HeadlessBattleRuntime.TICKS_PER_SECOND) }
        val projectileSnapshot = runtime.snapshot(1).ships.flatMap { it.projectiles }.firstOrNull()
        assertNotNull(projectileSnapshot)
        assertEquals(xyz.znix.xftl.coop.protocol.SnapshotProjectileVisual.LASER, projectileSnapshot!!.visual)
        assertTrue(projectileSnapshot.velocityX != 0f || projectileSnapshot.velocityY != 0f)
    }

    @Test
    fun runtimeSnapshotPublishesBattleVisualState() {
        val kit = coopBattleKit()
        val room = kit.player.rooms.first()
        room.spawnFireAt(0)
        room.spawnBreachAt((room.cellCount - 1).coerceAtLeast(0))
        kit.player.playCentredAnimation(kit.state.animations["dummy_anim"], room.pixelCentre)
        kit.player.showDamageTextAt(room.pixelCentre, 3, Colour.white)
        val droneType = kit.state.blueprintManager["TEST_COOP_SHIP_REPAIR"] as DroneBlueprint
        droneType.makeInstance().init(kit.player)
        val interiorDroneType = kit.state.blueprintManager["TEST_COOP_REPAIR"] as DroneBlueprint
        interiorDroneType.makeInstance().init(kit.player)
        val runtime = HeadlessBattleRuntime(kit.state)

        val ship = runtime.snapshot(1).ships.first { !it.hostile }
        val roomSnapshot = ship.rooms.first { it.localRoomId == room.id }

        assertEquals(listOf(0), roomSnapshot.fires.map { it.slot })
        assertEquals(listOf(room.cellCount - 1), roomSnapshot.breaches.map { it.slot })
        assertTrue(ship.floatingAnimations.any { it.animationId == "dummy_anim" })
        assertTrue(ship.damageTexts.any { it.imageName == "Text_3_L" })
        assertTrue(ship.drones.any { it.blueprintId == "TEST_COOP_SHIP_REPAIR" })
        assertTrue(ship.interiorDrones.any { it.blueprintId == "TEST_COOP_REPAIR" && it.movementSpeed > 0f })
    }

    @Test
    fun coopAlliedHullDoesNotFireWithoutACommandedTarget() {
        val kit = coopBattleKit()
        val ally = kit.state.addHeadlessCoopAlly(2, "PLAYER_SHIP_COOP_TEST")
        val runtime = HeadlessBattleRuntime(
            kit.state,
            seatShips = mapOf(1 to kit.player, 2 to ally),
        )
        val weaponIndex = ally.hardpoints.indexOfFirst { it.weapon != null }
        assertTrue(weaponIndex >= 0)
        val weapon = ally.hardpoints[weaponIndex].weapon!!
        val weapons = ally.weaponsFor(weaponIndex)!!
        if (!weapon.isPowered)
            weapons.setWeaponPower(weapon, true)
        weapon.timeCharged = weapon.chargeTime

        assertEquals(1, runtime.advance(1.0 / HeadlessBattleRuntime.TICKS_PER_SECOND))

        assertFalse(weapon.isFiring)
        assertNull(weapons.selectedTargets.getTarget(weaponIndex))
    }

    @Test
    fun commandedAlliedCrewEarnsWeaponSkillInHeadlessRuntime() {
        val kit = coopBattleKit()
        val ally = kit.state.addHeadlessCoopAlly(2, "PLAYER_SHIP_COOP_TEST")
        val runtime = HeadlessBattleRuntime(
            kit.state,
            seatShips = mapOf(1 to kit.player, 2 to ally),
        )
        val weaponsSystem = ally.weaponSystems.single()
        val weaponsRoom = weaponsSystem.room!!
        val weaponIndex = ally.hardpoints.indexOfFirst { it.weapon != null }
        val weapon = ally.hardpoints[weaponIndex].weapon!!
        val weapons = ally.weaponsFor(weaponIndex)!!
        if (!weapon.isPowered)
            weapons.setWeaponPower(weapon, true)
        val crew = kit.addCrew(ally, weaponsRoom)
        var warmupTicks = 0
        while (weaponsSystem.manningCrew !== crew && warmupTicks < 600) {
            runtime.advance(1.0 / HeadlessBattleRuntime.TICKS_PER_SECOND)
            warmupTicks++
        }
        assertTrue(weaponsSystem.manningCrew === crew)

        val initial = runtime.snapshot(1)
        val enemyRoomId = initial.ships.first { it.hostile }.rooms.first().id
        val result = runtime.handleCommand(
            2,
            CoopMessage.Command(3, 1, weaponIndex.toLong(), 0, CoopCommandKind.TARGET_ENEMY, enemyRoomId),
        )
        assertTrue(result.accepted)

        weapon.timeCharged = weapon.chargeTime
        assertEquals(1, runtime.advance(1.0 / HeadlessBattleRuntime.TICKS_PER_SECOND))

        assertTrue(weapon.isFiring)
        assertTrue(crew.info.skills.getValue(Skill.WEAPONS) > 0f)
    }

    @Test
    fun runtimeSnapshotPublishesAuthoritativeSkillProgression() {
        val kit = coopBattleKit()
        val crew = kit.addCrew(kit.player, kit.player.rooms.first())
        val progress = Skill.entries.mapIndexed { index, _ -> index / (Skill.entries.size - 1f) }
        Skill.entries.zip(progress).forEach { (skill, value) -> crew.info.skills[skill] = value }
        val runtime = HeadlessBattleRuntime(kit.state)

        val snapshotCrew = runtime.snapshot(1).ships.first { !it.hostile }.crew.single()
        assertEquals(progress, snapshotCrew.skillProgress)

        crew.addSkillPoint(Skill.WEAPONS)
        val updated = runtime.snapshot(1).ships.first { !it.hostile }.crew.single()
        assertEquals(
            progress[Skill.WEAPONS.ordinal] + Skill.WEAPONS.amountPerAction,
            updated.skillProgress[Skill.WEAPONS.ordinal],
            0.0001f,
        )
    }

    private fun coopBattleKit(): InGameTest {
        val kit = InGameTest(
            extraBlueprints = listOf(COOP_BLUEPRINTS),
            extraAnimations = listOf(COOP_ANIMATIONS),
            extraEvents = listOf(COOP_EVENTS),
            playerShip = "PLAYER_SHIP_COOP_TEST",
        )
        kit.powerUpAll()
        kit.state.debugSpawnShip(kit.state.eventManager.getShip("COOP_TARGET_ENEMY"), Difficulty.NORMAL, 0, 1)
        val enemy = kit.state.enemy!!
        kit.addCrew(enemy, enemy.rooms.first())
        return kit
    }

    private fun assertInRetargetRange(seconds: Float) {
        assertTrue(seconds >= RandomizedTargetCycle.MIN_RETARGET_SECONDS)
        assertTrue(seconds < RandomizedTargetCycle.MAX_RETARGET_SECONDS)
    }
}

private const val COOP_BLUEPRINTS = """
<FTL>
    <weaponBlueprint name="TEST_COOP_LASER">
        <type>LASER</type>
        <weaponArt>generic_test_weapon</weaponArt>
        <iconImage>dummy_anim</iconImage>
        <image>dummy_anim</image>
    </weaponBlueprint>
    <crewBlueprint name="repair">
        <cost>1</cost>
    </crewBlueprint>
    <systemBlueprint name="drones">
        <type>drones</type>
        <startPower>1</startPower>
        <maxPower>1</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>
    <droneBlueprint name="TEST_COOP_REPAIR">
        <type>REPAIR</type>
        <power>1</power>
    </droneBlueprint>
    <droneBlueprint name="TEST_COOP_SHIP_REPAIR">
        <type>SHIP_REPAIR</type>
        <power>1</power>
        <speed>5</speed>
        <droneImage>test_ship_repair</droneImage>
    </droneBlueprint>
    <shipBlueprint name="PLAYER_SHIP_COOP_TEST" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="1" room="1"/>
            <engines power="1" max="1" room="2"/>
            <weapons power="3" max="3" room="3"/>
            <drones power="1" max="1" room="4"/>
        </systemList>
        <weaponList count="1" missiles="0">
            <weapon name="TEST_COOP_LASER"/>
        </weaponList>
    </shipBlueprint>
</FTL>
"""

private val COOP_ANIMATIONS = (
        listOf("portrait", "repair", "death_right", "teleport", "power_up", "power_down") +
                listOf("up", "down", "left", "right").flatMap { dir ->
                    listOf("shoot", "walk", "punch", "type", "fire").map { "${it}_$dir" }
                }
        ).map { "repair_$it" }.plus("fire_large").joinToString("\n", "<FTL>\n", "\n</FTL>") {
        """<anim name="$it"><sheet>dummy_sheet</sheet><desc length="1" x="0" y="0"/><time>1</time></anim>"""
    }

private const val COOP_EVENTS = """
<FTL>
    <ship name="COOP_TARGET_ENEMY" blueprint="TEST_SHIP"/>
</FTL>
"""
