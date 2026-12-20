package xyz.znix.xftl.coop.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.crew.CrewCrystal
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.crew.SkillLevel
import xyz.znix.xftl.coop.protocol.SnapshotCloningCrew
import xyz.znix.xftl.coop.protocol.SnapshotCrew
import xyz.znix.xftl.coop.protocol.SnapshotCrewAction
import xyz.znix.xftl.coop.protocol.SnapshotCrewAnimation
import xyz.znix.xftl.math.RoomPoint
import xyz.znix.xftl.systems.Engines
import xyz.znix.xftl.systems.MindControl
import xyz.znix.xftl.systems.Piloting
import xyz.znix.xftl.systems.SystemBlueprint
import xyz.znix.xftl.testkit.InGameTest
import xyz.znix.xftl.testkit.addCrew

class CoopProjectionCrewTest {
    @Test
    fun projectionCrewSideListsFollowOwnership() {
        val kit = InGameTest()
        val ship = kit.player
        val crew = kit.addCrew(ship, ship.rooms.first())

        crew.ownerShip = null
        ship.updateCoopProjectionCrewSides()
        assertTrue(crew in ship.intruders)
        assertFalse(crew in ship.friendlyCrew)

        crew.ownerShip = ship
        ship.updateCoopProjectionCrewSides()
        assertTrue(crew in ship.friendlyCrew)
        assertFalse(crew in ship.intruders)
    }

    @Test
    fun projectionCrewReceivesAuthoritativeMindControlState() {
        val kit = InGameTest(extraBlueprints = listOf(MIND_SYSTEM_BLUEPRINT))
        val ship = kit.player
        val crew = kit.addCrew(ship, ship.rooms.first())
        val mind = MindControl(kit.state.blueprintManager["mind"] as SystemBlueprint)
        val snapshot = SnapshotCrew(
            id = 17,
            ownerShipId = null,
            roomId = crew.room.id,
            name = crew.info.name,
            race = crew.codename,
            health = crew.health,
            dead = false,
            animation = SnapshotCrewAnimation(
                SnapshotCrewAction.IDLE,
                "",
                loop = true,
                backwards = false,
                paused = false,
                speed = 1f,
                duration = 1f,
                revision = 0,
                punching = false,
                sharesHostileCell = false,
                fireSlot = -1,
                stunTime = 0f,
            ),
            mindControlledBySystemId = 29,
        )

        syncCoopProjectionCrewMindControl(listOf(snapshot), mapOf(17L to crew), mapOf(29L to mind))

        assertSame(mind, crew.mindControlledBy)
        assertEquals(AbstractCrew.SlotType.INTRUDER, crew.mode)
        syncCoopProjectionCrewMindControl(
            listOf(snapshot.copy(mindControlledBySystemId = null)),
            mapOf(17L to crew),
            mapOf(29L to mind),
        )
        assertNull(crew.mindControlledBy)
        assertEquals(AbstractCrew.SlotType.CREW, crew.mode)
    }

    @Test
    fun projectionTargetRefreshesPresentationSlots() {
        val kit = InGameTest()
        val ship = kit.player
        val source = ship.rooms[0]
        val targetRoom = ship.rooms[1]
        val crew = kit.addCrew(ship, source)
        crew.isCoopProjection = true

        ship.updateCoopProjectionCrewSlots()
        assertTrue(source.isCrewAssigned(crew))

        crew.setCoopProjectionState(
            source, crew.shipPixelX, crew.shipPixelY, RoomPoint(targetRoom, 0, 0),
        )
        ship.updateCoopProjectionCrewSlots()

        assertFalse(source.isCrewAssigned(crew))
        assertTrue(targetRoom.isCrewAssigned(crew))
    }

    @Test
    fun projectionTargetIsKeptBeforeServerMovementStarts() {
        val kit = InGameTest()
        val ship = kit.player
        val source = ship.rooms[0]
        val targetRoom = ship.rooms[1]
        val crew = kit.addCrew(ship, source)
        crew.isCoopProjection = true
        crew.setCoopProjectionAnimation(coopAnimation(AbstractCrew.Action.IDLE, ""))

        crew.setCoopProjectionState(
            source, crew.shipPixelX, crew.shipPixelY, RoomPoint(targetRoom, 0, 0),
        )
        ship.updateCoopProjectionCrewSlots()

        assertEquals(RoomPoint(targetRoom, 0, 0), crew.pathingTarget)
        assertTrue(targetRoom.isCrewAssigned(crew))
    }

    @Test
    fun projectionCrewUsesStockPathingMovement() {
        val kit = InGameTest()
        val ship = kit.player
        val source = ship.rooms[0]
        val targetRoom = ship.rooms[1]
        val crew = kit.addCrew(ship, source)
        crew.isCoopProjection = true

        val startX = crew.shipPixelX
        val startY = crew.shipPixelY
        crew.setCoopProjectionState(source, startX, startY, RoomPoint(targetRoom, 0, 0))
        repeat(10) { crew.updateCoopProjection(1f / 60f) }

        assertEquals(AbstractCrew.Action.MOVING, crew.currentAction)
        assertTrue(crew.shipPixelY > startY)
    }

    @Test
    fun projectionCanChangeRoomsWhileItsPixelPositionLagsBehind() {
        val kit = InGameTest()
        val ship = kit.player
        val source = ship.rooms[1]
        val destination = ship.rooms[0]
        val crew = kit.addCrew(ship, source)
        crew.isCoopProjection = true
        crew.setCoopProjectionAnimation(coopAnimation(AbstractCrew.Action.MOVING, ""))
        val target = RoomPoint(ship.rooms[2], 0, 0)

        crew.setCoopProjectionState(destination, destination.offsetX.toFloat(), destination.offsetY.toFloat(), target)

        assertSame(destination, crew.room)
        assertEquals(target, crew.pathingTarget)
    }

    @Test
    fun projectionCrystalLockdownTicksAndUnsealsDoors() {
        val kit = InGameTest(
            extraBlueprints = listOf(CRYSTAL_BLUEPRINT),
            extraAnimations = listOf(CRYSTAL_ANIMATIONS),
        )
        val room = kit.player.rooms.first()
        val crystal = kit.addCrew(kit.player, room, race = "crystal") as CrewCrystal
        crystal.isCoopProjection = true

        room.setCoopProjectionLockdown(2f, CrewCrystal.LOCKDOWN_TIME)
        crystal.setCoopProjectionLockdownCooldown(3f)

        assertTrue(room.isLockedDown)
        assertTrue(room.doors.isNotEmpty())
        assertTrue(room.doors.all { it.isSealed })

        crystal.updateCoopProjection(1f)
        room.updateCoopProjectionLockdown(1f)
        assertEquals(2f, crystal.lockdownCooldown, 0.001f)
        assertEquals(1f, room.lockdownTime, 0.001f)
        assertTrue(room.isLockedDown)

        crystal.updateCoopProjection(2f)
        room.updateCoopProjectionLockdown(1f)
        assertEquals(0f, crystal.lockdownCooldown, 0.001f)
        assertEquals(0f, room.lockdownTime, 0.001f)
        assertFalse(room.isLockedDown)
        assertTrue(room.doors.none { it.isSealed })
    }

    @Test
    fun projectionUsesAuthoritativeActionAnimation() {
        val kit = InGameTest()
        val ship = kit.player
        val room = ship.rooms.first()
        val crew = kit.addCrew(ship, room)
        crew.isCoopProjection = true

        crew.setCoopProjectionAnimation(
            coopAnimation(AbstractCrew.Action.FIRE_FIGHTING, "human_fire_down", revision = 3),
        )
        crew.setCoopProjectionState(room, crew.shipPixelX, crew.shipPixelY, null, forcePosition = true)
        crew.updateCoopProjection(1f / 60f)

        assertEquals(AbstractCrew.Action.FIRE_FIGHTING, crew.currentAction)
        assertEquals("human_fire_down", crew.icon.spec.name)
        assertTrue(crew.icon.loop)

        crew.setCoopProjectionAnimation(
            coopAnimation(AbstractCrew.Action.FIRE_FIGHTING, "human_fire_left", revision = 4),
        )
        crew.updateCoopProjection(0f)
        assertEquals("human_fire_left", crew.icon.spec.name)
    }

    @Test
    fun projectionAttackingDoorDoesNotKeepWalkingTowardsTarget() {
        val kit = InGameTest()
        val ship = kit.player
        val source = ship.rooms[0]
        val targetRoom = ship.rooms[1]
        val crew = kit.addCrew(ship, source)
        crew.isCoopProjection = true
        val startX = crew.shipPixelX
        val startY = crew.shipPixelY

        crew.setCoopProjectionAnimation(
            coopAnimation(AbstractCrew.Action.ATTACKING_DOOR, "human_shoot_right", loop = false, revision = 7),
        )
        crew.setCoopProjectionState(source, startX, startY, RoomPoint(targetRoom, 0, 0))
        repeat(10) { crew.updateCoopProjection(1f / 60f) }

        assertEquals(AbstractCrew.Action.ATTACKING_DOOR, crew.currentAction)
        assertEquals(startX, crew.shipPixelX, 0.001f)
        assertEquals(startY, crew.shipPixelY, 0.001f)
        assertEquals("human_shoot_right", crew.icon.spec.name)
    }

    @Test
    fun projectionAuthoritativeIdleDoesNotGuessManning() {
        val kit = InGameTest()
        kit.powerUpAll()
        val pilot = kit.addCrew(kit.player, kit.player.piloting!!.room!!)
        pilot.isCoopProjection = true

        pilot.setCoopProjectionAnimation(coopAnimation(AbstractCrew.Action.IDLE, ""))
        pilot.updateCoopProjection(0f)

        assertEquals(AbstractCrew.Action.IDLE, pilot.currentAction)
    }

    @Test
    fun projectionAttackAnimationRepeatsLocally() {
        val kit = InGameTest()
        val crew = kit.addCrew(kit.player, kit.player.rooms.first())
        crew.isCoopProjection = true
        crew.setCoopProjectionAnimation(
            coopAnimation(
                AbstractCrew.Action.FIGHTING,
                "human_punch_up",
                loop = false,
                duration = 0.5f,
                revision = 9,
                punching = true,
            ),
        )

        repeat(3) { crew.updateCoopProjection(0.2f) }

        assertEquals(AbstractCrew.Action.FIGHTING, crew.currentAction)
        assertEquals("human_punch_up", crew.icon.spec.name)
        assertFalse(crew.icon.isStopped)
        assertEquals(0.2f, crew.icon.timer, 0.001f)
    }

    @Test
    fun projectionPilotRestoresEngineEvasion() {
        val kit = InGameTest()
        val ship = kit.player
        kit.powerUpAll()
        val pilot = kit.addCrew(ship, ship.piloting!!.room!!)
        val engineer = kit.addCrew(ship, ship.engines!!.room!!)
        pilot.isCoopProjection = true
        engineer.isCoopProjection = true

        pilot.updateCoopProjection(0f)
        engineer.updateCoopProjection(0f)
        ship.updateCoopProjectionCrewSides()

        val singleplayerEvasion = Engines.EVASIONS[0] + Piloting.SKILL_BONUSES[0] + Engines.SKILL_BONUSES[0]
        assertEquals(singleplayerEvasion, ship.evasion)
    }

    @Test
    fun projectionSkillsApplyAuthoritativeLevelEffects() {
        val kit = InGameTest()
        val ship = kit.player
        kit.powerUpAll()
        val pilot = kit.addCrew(ship, ship.piloting!!.room!!)
        val engineer = kit.addCrew(ship, ship.engines!!.room!!)
        pilot.isCoopProjection = true
        engineer.isCoopProjection = true
        pilot.setCoopProjectionSkills(
            skillProgress(Skill.PILOTING to SkillLevel.progressAt(3)),
            showLevelUp = false,
        )
        engineer.setCoopProjectionSkills(
            skillProgress(
                Skill.ENGINES to SkillLevel.progressAt(4),
                Skill.REPAIRS to 1f,
                Skill.COMBAT to 1f,
            ),
            showLevelUp = false,
        )

        pilot.updateCoopProjection(0f)
        engineer.updateCoopProjection(0f)
        ship.updateCoopProjectionCrewSides()

        val expectedEvasion = Engines.EVASIONS[0] + Piloting.SKILL_BONUSES[3] + Engines.SKILL_BONUSES[4]
        assertEquals(expectedEvasion, ship.evasion)
        assertEquals(
            1f + LivingCrew.REPAIR_SKILL_BONUS[SkillLevel.MAX_LEVEL] / 100f,
            engineer.repairSpeed,
            0.0001f,
        )
        assertEquals(
            1f + LivingCrew.COMBAT_SKILL_BONUS[SkillLevel.MAX_LEVEL] / 100f,
            engineer.attackDamageMult,
            0.0001f,
        )
    }

    @Test
    fun projectionSkillsReplaceAllProgressAndFlashOnLevelUp() {
        val kit = InGameTest()
        val crew = kit.addCrew(kit.player, kit.player.rooms.first())
        crew.isCoopProjection = true
        val allProgress = Skill.entries.mapIndexed { index, _ -> index / (Skill.entries.size - 1f) }

        crew.setCoopProjectionSkills(allProgress, showLevelUp = false)

        Skill.entries.zip(allProgress).forEach { (skill, expected) ->
            assertEquals(expected, crew.info.skills.getValue(skill), 0.0001f)
        }
        assertNull(crew.skillUp)

        crew.setCoopProjectionSkills(List(Skill.entries.size) { 0f }, showLevelUp = false)
        crew.setCoopProjectionSkills(
            skillProgress(Skill.WEAPONS to SkillLevel.progressAt(1)),
            showLevelUp = true,
        )

        assertEquals(Skill.WEAPONS, crew.skillUp)
        assertEquals(LivingCrew.SKILL_UP_TIME, crew.skillUpTime, 0.0001f)
        crew.updateCoopProjection(0.5f)
        assertEquals(LivingCrew.SKILL_UP_TIME - 0.5f, crew.skillUpTime, 0.0001f)
    }

    private fun coopAnimation(
        action: AbstractCrew.Action,
        animationId: String,
        loop: Boolean = true,
        duration: Float = 1f,
        revision: Int = 1,
        punching: Boolean = false,
    ) = AbstractCrew.CoopAnimationState(
        action,
        animationId,
        loop,
        backwards = false,
        paused = false,
        speed = 1f,
        duration,
        revision,
        punching,
        sharesHostileCell = false,
        fireSlot = -1,
        stunTime = 0f,
    )

    @Test
    fun clonebayProjectionInstallsOrderedQueueAndProgressWithoutShipCrew() {
        val kit = InGameTest(
            extraBlueprints = listOf(CLONEBAY_BLUEPRINT),
            playerShip = "PLAYER_SHIP_PROJECTION_CLONEBAY",
        )
        val ship = kit.player
        val clonebay = ship.clonebay!!
        val projectionCrew = LinkedHashMap<Long, LivingCrew>()
        val first = SnapshotCloningCrew(11, "Queued One", "human", 1)
        val second = SnapshotCloningCrew(12, "Queued Two", "engi", 2)

        syncCoopProjectionClonebay(ship, listOf(first, second), 0.4f, 0.7f, projectionCrew)

        assertEquals(2, clonebay.queue.size)
        assertSame(projectionCrew[11], clonebay.queue[0])
        assertSame(projectionCrew[12], clonebay.queue[1])
        assertEquals("Queued One", clonebay.queue[0].info.name)
        assertEquals("human", clonebay.queue[0].blueprint.name)
        assertEquals(1, clonebay.queue[0].info.colour)
        assertTrue(clonebay.queue[0].isCoopProjection)
        assertTrue(clonebay.queue.none { it in ship.crew })
        kit.state.updatePlayerCrew()
        assertTrue(clonebay.queue[0] in kit.state.playerCrew)
        assertEquals(0.4f, clonebay.cloneProgress, 0.0001f)
        assertEquals(0.7f, clonebay.dyingProgress, 0.0001f)

        syncCoopProjectionClonebay(ship, listOf(second), 0.1f, 0.2f, projectionCrew)

        assertEquals(1, clonebay.queue.size)
        assertSame(projectionCrew[12], clonebay.queue[0])
        assertEquals(0.1f, clonebay.cloneProgress, 0.0001f)
        assertEquals(0.2f, clonebay.dyingProgress, 0.0001f)

        syncCoopProjectionClonebay(ship, emptyList(), 0f, 0f, projectionCrew)

        assertTrue(clonebay.queue.isEmpty())
    }

    private fun skillProgress(vararg values: Pair<Skill, Float>): List<Float> =
        Skill.entries.map { skill ->
            values.firstOrNull { (candidate, _) -> candidate == skill }?.second ?: 0f
        }

    companion object {
        private const val CRYSTAL_BLUEPRINT = """
<FTL>
    <crewBlueprint name="crystal">
        <cost>1</cost>
    </crewBlueprint>
</FTL>
"""

        private val CRYSTAL_ANIMATIONS = (
                listOf("portrait", "repair", "death_right", "teleport") +
                        listOf("up", "down", "left", "right").flatMap { dir ->
                            listOf("shoot", "walk", "punch", "type", "fire").map { "${it}_$dir" }
                        }
                ).joinToString("\n", "<FTL>\n", "\n</FTL>") {
                """<anim name="crystal_$it"><sheet>dummy_sheet</sheet><desc length="1" x="0" y="0"/><time>1</time></anim>"""
            }

        private const val MIND_SYSTEM_BLUEPRINT = """
<FTL>
    <systemBlueprint name="mind">
        <type>mind</type>
        <startPower>1</startPower>
        <maxPower>3</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>
</FTL>
"""

        private const val CLONEBAY_BLUEPRINT = """
<FTL>
    <systemBlueprint name="clonebay">
        <type>clonebay</type>
        <startPower>1</startPower>
        <maxPower>3</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>

    <shipBlueprint name="PLAYER_SHIP_PROJECTION_CLONEBAY" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <crewCount amount="0" max="0" class="human"/>
        <systemList>
            <pilot power="1" max="1" room="1"/>
            <oxygen power="1" max="1" room="0"/>
            <clonebay power="1" max="3" room="2"/>
        </systemList>
    </shipBlueprint>
</FTL>
"""
    }
}
