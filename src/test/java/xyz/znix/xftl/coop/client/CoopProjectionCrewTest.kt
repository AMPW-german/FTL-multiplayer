package xyz.znix.xftl.coop.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.crew.SkillLevel
import xyz.znix.xftl.math.RoomPoint
import xyz.znix.xftl.systems.Engines
import xyz.znix.xftl.systems.Piloting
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

    private fun skillProgress(vararg values: Pair<Skill, Float>): List<Float> =
        Skill.entries.map { skill ->
            values.firstOrNull { (candidate, _) -> candidate == skill }?.second ?: 0f
        }
}
