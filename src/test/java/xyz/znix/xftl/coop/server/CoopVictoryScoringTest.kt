package xyz.znix.xftl.coop.server

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.GameStats

class CoopVictoryScoringTest {
    @Test
    fun `seat score shares fleet progress but uses hull scrap and crew losses`() {
        val shared = GameStats()
        shared.beaconsExplored = 61
        shared.shipsDestroyed = 9
        shared.shipsCrewKilled = 3
        shared.scrapCollected = 999
        shared.crewLost = 7

        assertEquals(
            3060,
            cooperativeSeatScore(
                shared,
                sector = 8,
                win = true,
                difficulty = Difficulty.NORMAL,
                scrapCollected = 300,
                crewLost = 2,
            ),
        )
    }

    @Test
    fun `seat scores differ by their hull scrap and crew losses`() {
        val shared = GameStats()
        shared.beaconsExplored = 20
        shared.shipsDestroyed = 5

        val cautious = cooperativeSeatScore(shared, 4, false, Difficulty.NORMAL, 500, 0)
        val battered = cooperativeSeatScore(shared, 4, false, Difficulty.NORMAL, 350, 3)

        assertEquals(180, cautious - battered)
    }
}
