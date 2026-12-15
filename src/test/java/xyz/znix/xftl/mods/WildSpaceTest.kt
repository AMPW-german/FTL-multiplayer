package xyz.znix.xftl.mods

import org.jdom2.Element
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.BlueprintManager
import xyz.znix.xftl.Datafile
import xyz.znix.xftl.Translator
import xyz.znix.xftl.VanillaDatafile
import xyz.znix.xftl.game.GameRecord
import xyz.znix.xftl.game.WildSpace
import xyz.znix.xftl.modding.SlipstreamDirectoryMod
import xyz.znix.xftl.sector.Event
import xyz.znix.xftl.sector.EventList
import xyz.znix.xftl.sector.EventManager
import xyz.znix.xftl.sector.GameMap
import xyz.znix.xftl.sector.IEvent
import java.io.File
import kotlin.random.Random

/**
 * Wild Space (see [WildSpace]): the Chonkestrel mod's wild events are only in
 * the sectors of games with it turned up to them.
 */
class WildSpaceTest {
    private val modded = Datafile(VanillaDatafile.createWithDefaultPath(), listOf(SlipstreamDirectoryMod(MOD_DIR.toPath())))
    private val blueprints = BlueprintManager(modded, true)
    private val translator = Translator(modded, "en")
    private val events = EventManager(modded, translator, blueprints)

    // The wild lists a game at [wildSpace] gets, in every sector of a few
    // maps (so every faction's sectors turn up)
    private fun wildLists(wildSpace: WildSpace): Set<String> = (0 until 20).flatMap { seed ->
        val map = GameMap(modded, events, true, Random(seed))
        map.sectors.flatten().flatMap { map.eventsFor(it, wildSpace) }
            .map { it.name }.filter { it.startsWith("XFTL_WILD_") }
    }.toSet()

    // Every event reachable from [event], through lists and choices
    private fun reachable(event: IEvent, visited: MutableSet<IEvent> = HashSet()): Set<IEvent> {
        if (!visited.add(event))
            return visited
        when (event) {
            is EventList -> event.events.forEach { reachable(it, visited) }
            is Event -> event.choices.forEach { reachable(it.event, visited) }
        }
        return visited
    }

    @Test
    fun offHasNoWildEvents() {
        assertEquals(emptySet<String>(), wildLists(WildSpace.OFF))
    }

    @Test
    fun strangeHasTheStrangeOnes() {
        // The general list, and each faction's in its sectors
        assertEquals(setOf(STRANGE) + FACTIONS.map { "${STRANGE}_$it" }, wildLists(WildSpace.STRANGE))
    }

    @Test
    fun unhingedHasBoth() {
        val lists = listOf(STRANGE, UNHINGED).flatMap { level -> listOf(level) + FACTIONS.map { "${level}_$it" } }
        assertEquals(lists.toSet(), wildLists(WildSpace.UNHINGED))
    }

    @Test
    fun theListsHaveTheirEvents() {
        for (level in listOf(STRANGE, UNHINGED)) {
            assertEquals(level, if (level == STRANGE) 11 else 10, (events[level] as EventList).events.size)
            for (faction in FACTIONS - "CHORUS")
                assertEquals("${level}_$faction", 2, (events["${level}_$faction"] as EventList).events.size)
            // (act 2's, the Chorus's, have more: there's only the one for its sectors)
            assertTrue("${level}_CHORUS", (events["${level}_CHORUS"] as EventList).events.size >= 5)
            // (and the viewer's list of them all, see EventsDemo)
            assertEquals(1 + FACTIONS.size, (events["${level}_ALL"] as EventList).events.size)
        }
    }

    @Test
    fun theirShipsAreThere() {
        // Every ship a wild event can bring is one the game has (vanilla's
        // or the mod's): getShip fails for one it hasn't
        for (level in listOf(STRANGE, UNHINGED)) {
            val ships = reachable(events["${level}_ALL"]).filterIsInstance<Event>().mapNotNull { it.loadShipName }
            assertTrue(ships.isNotEmpty())
            for (ship in ships.toSet())
                events.getShip(ship)
        }
    }

    @Test
    fun everyWildTextIsTranslated() {
        val english = Translator(modded, "en")
        for (language in listOf("de", "es", "fr", "it", "ru")) {
            val translated = Translator(modded, language)
            val keys = english.translations.keys.filter { it.startsWith("event_XFTL_WILD_") }
            assertTrue(keys.size > 500)
            for (key in keys) {
                val text = translated.translations[key]
                assertTrue("$language: $key", text != null && text != english[key])
            }
        }
    }


    @Test
    fun theStatisticsKeepTheGamesLevel() {
        // (a record from before Wild Space, as the profile has it)
        val old = Element("game").apply {
            setAttribute("score", "100")
            setAttribute("outcome", "WIN")
            setAttribute("difficulty", "NORMAL")
            setAttribute("ship", "Chonkestrel")
        }
        val record = GameRecord.loadFromXML(old)!!
        assertEquals(WildSpace.OFF, GameRecord.loadFromXML(record.saveToXML())!!.wildSpace)
        val wild = record.copy(wildSpace = WildSpace.STRANGE)
        assertEquals(WildSpace.STRANGE, GameRecord.loadFromXML(wild.saveToXML())!!.wildSpace)
    }

    companion object {
        private const val STRANGE = "XFTL_WILD_STRANGE"
        private const val UNHINGED = "XFTL_WILD_UNHINGED"

        private val FACTIONS = listOf(
            "CIVILIAN", "ENGI", "ZOLTAN", "REBEL", "PIRATE", "MANTIS", "ROCK", "LANIUS", "NEBULA", "SLUG", "CRYSTAL",
            // act 2's sectors', where the Chorus holds the galaxy
            "CHORUS"
        )

        private val MOD_DIR = File("mods/chonkestrel")
    }
}
