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
import xyz.znix.xftl.modding.SlipstreamDirectoryMod
import xyz.znix.xftl.sector.Event
import xyz.znix.xftl.sector.EventList
import xyz.znix.xftl.sector.EventManager
import xyz.znix.xftl.sector.IEvent
import java.io.File

/**
 * The hunting bosses' sectors' quests (see doc/game/bosses.md): the Maw's,
 * the Gullet's and the Belly's starts each mark the first step of a quest,
 * each step marks the next, ahead, and the last asks whether to weaken the
 * sector's boss (its counter, see ColossalBoss.isWeakened) or to keep what
 * was found.
 */
class BossQuestsTest {
    private val modded = Datafile(VanillaDatafile.createWithDefaultPath(), listOf(SlipstreamDirectoryMod(MOD_DIR.toPath())))
    private val blueprints = BlueprintManager(modded, true)
    private val translator = Translator(modded, "en")
    private val events = EventManager(modded, translator, blueprints)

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
    fun eachSectorHasItsQuest() {
        for ((sector, quest) in QUESTS) {
            val (steps, counter) = quest
            // The start marks the first step, ahead
            val start = events["XFTL_${sector}_START"] as Event
            assertEquals(sector, steps.first(), start.questName)
            assertTrue(sector, start.questAhead)

            // Each step can mark the next one, ahead
            for ((step, next) in steps.zipWithNext()) {
                val marks = reachable(events[step]).filterIsInstance<Event>().filter { it.questName == next }
                assertTrue("$step -> $next", marks.isNotEmpty())
                assertTrue("$step -> $next", marks.all { it.questAhead })
            }

            // The last weakens the boss, or gives a prize: a random weapon
            // or drone
            val last = reachable(events[steps.last()]).filterIsInstance<Event>()
            assertNotNull(sector, last.firstOrNull { (counter to 1) in it.counterChanges })
            assertNotNull(sector, last.firstOrNull { reward ->
                reward.counterChanges.isEmpty() && reward.blueprintRewards.any { it == "xftl_rand_weapon" || it == "xftl_rand_drone" }
            })
        }
    }

    @Test
    fun theirTextsAreTranslated() {
        val english = Translator(modded, "en")
        val keys = english.translations.keys.filter { key -> QUESTS.values.flatMap { it.first }.any { key.startsWith("event_$it") } }
        assertTrue(keys.size > 60)
        for (language in listOf("de", "es", "fr", "it", "ru")) {
            val translated = Translator(modded, language)
            for (key in keys)
                assertTrue("$language: $key", translated.translations[key].let { it != null && it != english[key] })
        }
    }

    companion object {
        // Each sector's quest: its steps, in order, and its counter
        private val QUESTS = mapOf(
            "MAW" to (listOf("XFTL_MAW_SONG_EXILE", "XFTL_MAW_SONG_LONGSHIP", "XFTL_MAW_SONG_FIELD") to InGameState.MAW_SONG),
            "GULLET" to (listOf("XFTL_GULLET_FORK_TECH", "XFTL_GULLET_FORK_SHARDS", "XFTL_GULLET_FORK_TUNE") to InGameState.GULLET_FORK),
            "BELLY" to (listOf("XFTL_BELLY_REST_KEEPER", "XFTL_BELLY_REST_STATION", "XFTL_BELLY_REST_SCUTTLE") to InGameState.BELLY_REST),
        )

        private val MOD_DIR = File("mods/chonkestrel")
    }
}
