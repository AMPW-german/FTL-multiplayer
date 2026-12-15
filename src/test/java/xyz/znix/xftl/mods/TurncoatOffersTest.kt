package xyz.znix.xftl.mods

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.BlueprintManager
import xyz.znix.xftl.Datafile
import xyz.znix.xftl.Translator
import xyz.znix.xftl.VanillaDatafile
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.InGameState.ShipKind
import xyz.znix.xftl.modding.SlipstreamDirectoryMod
import xyz.znix.xftl.sector.Event
import xyz.znix.xftl.sector.EventManager
import java.io.File

/**
 * The turncoats' offers (see doc/game/allies.md): each kind of ship that
 * turns has its own, for each part of the game and as a fight starts, with
 * its own ways of getting it for less (who's aboard, what the ship has).
 * Anyone else gets the general one.
 */
class TurncoatOffersTest {
    private val modded = Datafile(VanillaDatafile.createWithDefaultPath(), listOf(SlipstreamDirectoryMod(File("mods/chonkestrel").toPath())))
    private val events = EventManager(modded, Translator(modded, "en"), BlueprintManager(modded, true))

    // The scrap a choice costs straight away (not through an outcome list)
    private fun scrapCost(event: Event): Int =
        -((event.choices.first().event as Event).itemsModify.entries.single { it.key.name == "SCRAP" }.value.first)

    @Test
    fun eachKindHasItsOffers() {
        // (the Chorus never turns, and anyone else gets the general ones)
        val kinds = ShipKind.values().filter { it != ShipKind.CHORUS && it != ShipKind.OTHER } + listOf(null)
        for (kind in kinds) {
            run {
                val plain = events[InGameState.turncoatEventName(kind, false)] as Event
                val early = events[InGameState.turncoatEventName(kind, true)] as Event
                for (event in listOf(plain, early)) {
                    // A blue option
                    assertTrue(event.debugId, event.choices.any { it.req != null })
                    // Paying takes it, and refusing doesn't
                    assertTrue(event.debugId, (event.choices.first().event as Event).turncoat)
                    assertTrue(event.debugId, !(event.choices.last().event as Event).turncoat)
                }
                // Twice the price as the fight starts
                assertEquals("$kind", 2 * scrapCost(plain), scrapCost(early))
            }
        }
        assertEquals("XFTL_TURNCOAT_EARLY_PIRATE", InGameState.turncoatEventName(ShipKind.PIRATE, true))
        assertNotNull(events.getOrNull("XFTL_TURNCOAT"))
    }

    @Test
    fun thePriceGoesUpEverySector() {
        // From the first sector's to three and a quarter times it in the sixteenth
        assertEquals(1f, Event.sectorPriceFactor(1), 0.001f)
        assertEquals(3.25f, Event.sectorPriceFactor(16), 0.001f)
        for (sector in 2..16)
            assertTrue(Event.sectorPriceFactor(sector) > Event.sectorPriceFactor(sector - 1))
    }
}
