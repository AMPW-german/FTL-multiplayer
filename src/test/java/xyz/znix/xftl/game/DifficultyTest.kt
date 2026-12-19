package xyz.znix.xftl.game

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.Ship

/** The three retail difficulties' values (see Difficulty and doc/game/difficulty.md). */
class DifficultyTest {
    @Test
    fun theOrder() {
        assertEquals(listOf("EASY", "NORMAL", "HARD"), Difficulty.entries.map { it.name })
    }

    @Test
    fun legacyInsaneSavesContinueAsHard() {
        assertEquals(Difficulty.HARD, Difficulty.fromSaveValue("INSANE"))
    }

    @Test
    fun theValues() {
        fun <T> row(expected: List<T>, value: (Difficulty) -> T) =
            assertEquals(expected, Difficulty.entries.map(value))

        row(listOf(-1, 0, 0)) { it.sectorOffset }
        row(listOf(1, 0, -1)) { it.rewardSectorOffset }
        row(listOf(-1, 0, 1)) { it.mapSectorOffset }
        row(listOf(-1, 0, 1)) { it.boardingSectorOffset }
        row(listOf(30, 10, 10)) { it.startingScrapPerSize }
        row(listOf(10, 20, 30)) { it.optionalSystemBaseChance }
        row(listOf(0, 0, 1)) { it.extraGeneralPower }
        row(listOf(false, false, true)) { it.cheapOptionalSystems }
        row(listOf(1, 2, 2)) { it.systemPowerOffsetMax }
        row(listOf(listOf(12, 16, 20), listOf(8, 12, 18), listOf(6, 10, 15))) { it.doorHealths }
        row(listOf(0.5f, 1f, 1.5f)) { it.scoreMultiplier }
        row(listOf("easy_button", "normal_button", "hard_button")) { it.startButtonKey }
        row(listOf("ach_easy", "ach_normal", "ach_hard")) { it.achievementUnlockKey }
    }

    @Test
    fun theOrderIsByDifficulty() {
        assertTrue(Difficulty.HARD.atLeast(Difficulty.HARD))
        assertFalse(Difficulty.NORMAL.atLeast(Difficulty.HARD))
        assertTrue(Difficulty.NORMAL.atLeast(Difficulty.NORMAL))
        assertFalse(Difficulty.EASY.atLeast(Difficulty.NORMAL))
    }

    @Test
    fun theStartingScrap() {
        assertEquals(60, Ship.startingScrap(Difficulty.EASY, 2))
        assertEquals(20, Ship.startingScrap(Difficulty.HARD, 2))
    }
}
