package xyz.znix.xftl.game

import org.jdom2.Element
import xyz.znix.xftl.Ship
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.savegame.SaveUtil
import xyz.znix.xftl.sector.Beacon
import xyz.znix.xftl.sector.Event
import xyz.znix.xftl.sector.EventList
import xyz.znix.xftl.sector.IEvent
import java.util.Collections
import java.util.IdentityHashMap
import xyz.znix.xftl.sector.Sector

/**
 * A sector boss that hunts the player across the map (see
 * doc/game/bosses.md), rather than holding its sector's exit: the Maw's,
 * the Gullet's and the Belly's (a sector's `xftlHunter`, see
 * [xyz.znix.xftl.sector.SectorType.hunterJumps]). There's no Rebel fleet
 * in its sector; it's what the player has to keep ahead of.
 *
 * It sets out from the sector's exit, and jumps one beacon towards the
 * beacon the player was at with each of the player's jumps, [jumps] in a
 * row, then stops for one (as vanilla's flagship, at 1: a jump and a
 * stop), drawn on the map as the flagship is. If it ends up where the player does, they
 * fight: the first time, its sector's boss event ([event]) is shown, as it
 * was at the exit; after that, it's the same ship, as the player left it
 * (its ship moves with it, from beacon to beacon). It brings its own
 * environment with it ([environment]), the one its beacon had at the exit,
 * and repairs when it stops (see ColossalBoss.repairWhileAway).
 * Once beaten, it's gone from the map, half the hazardous beacons in its
 * sector have one hazard fewer (see [Beacon.hazardsEased]), as if it had
 * been what made the sector so dangerous, and the Rebel fleet takes up the
 * chase (see [Sector.startFleetPursuit]).
 */
class HunterBoss private constructor(val sector: Sector, val game: InGameState) : BossManager {
    override val serialisationType: String get() = SERIALISATION_TYPE

    override val useBossShipUI: Boolean get() = false

    // Can't make beacon lateinit since the parent is nullable
    private lateinit var realBeacon: Beacon

    /** Where it is, or null once it's beaten. */
    override val beacon: Beacon? get() = if (defeated) null else realBeacon

    override var nextBeacon: Beacon? = null
        private set

    /** True if it jumps (to [nextBeacon]) along with the player's next jump. */
    override val jumping: Boolean
        get() = !defeated && nextBeacon != null && jumpsInARow < jumps

    // How many jumps it makes in a row before stopping for one
    private val jumps: Int get() = sector.type.hunterJumps ?: 1

    // How many jumps it's made in a row since it last stopped
    private var jumpsInARow = 0

    // Whether the player's met it (so its ship's been built, and is at its
    // beacon), and whether it's been beaten since
    private var met = false
    private var defeated = false

    private val mapIcon = BossMapIcon(game)

    constructor(sector: Sector, game: InGameState, start: Beacon) : this(sector, game) {
        realBeacon = start
        start.hunterEnvironment = environment
        start.clearEnvironment()
    }

    /** The event for meeting it the first time: its sector's boss event. */
    val event: Event get() = sector.type.finishEvent!!.resolve()

    /**
     * The environment it brings: its event's own (its nebula being the
     * sector's kind, as the exit's was, see GameMap.addHazards), and the
     * event's extra hazards on top.
     */
    val environment: List<Beacon.EnvironmentType>
        get() {
            val event = event
            var own = event.environment ?: Beacon.EnvironmentType.NORMAL
            val sectorNebula = sector.type.nebula
            if (own == Beacon.EnvironmentType.NEBULA && sectorNebula != null)
                own = sectorNebula

            val types = ArrayList<Beacon.EnvironmentType>()
            if (own != Beacon.EnvironmentType.NORMAL)
                types += own
            for (hazard in event.extraHazards) {
                if (types.size < Beacon.MAX_HAZARDS && types.none { it.family == hazard.family })
                    types += hazard
            }
            return types.ifEmpty { listOf(Beacon.EnvironmentType.NORMAL) }
        }

    /** Its ship, if the player's met it and it's still fighting. */
    private val ship: Ship?
        get() = realBeacon.ship?.takeIf { it.colossal != null && !it.isGone }

    override fun createShip(): Ship = error("A hunting boss's ship comes from its event (see HunterBoss)")

    override fun drawMapIcon(g: Graphics, centre: IPoint) = mapIcon.drawCircling(g, centre)

    override fun drawJumpArc(g: Graphics, from: IPoint, to: IPoint) = mapIcon.drawJumpArc(g, from, to)

    /**
     * Called as the player jumps away from the beacon they're at (before
     * they arrive at the next): it jumps to [nextBeacon], if it's its turn,
     * and otherwise stops, and repairs. Once it's beaten, the fleet's there instead,
     * and this isn't called; in a game saved after beating it but before
     * that came in, the sector changes now, as it would have then (see
     * [aftermath]).
     */
    override fun advanceFleet() {
        if (defeated) {
            if (!sector.fleetPursuing)
                aftermath()
            return
        }

        val next = nextBeacon
        if (!jumping || next == null) {
            // (a stop: the next jumps start over)
            jumpsInARow = 0
            ship?.colossal?.repairWhileAway()
            return
        }

        // Its ship goes with it, if it's been built
        val old = realBeacon
        val ship = ship
        if (ship != null) {
            old.ship = null
            next.ship = ship
        }

        old.hunterEnvironment = null
        old.clearEnvironment()
        next.hunterEnvironment = environment
        next.clearEnvironment()

        realBeacon = next
        nextBeacon = null
        jumpsInARow++
    }

    /**
     * Called once the player's arrived at [playerBeacon] (after any fight
     * there's started): it picks the next beacon on its way to them.
     */
    fun playerArrived(playerBeacon: Beacon) {
        if (defeated || realBeacon == playerBeacon) {
            nextBeacon = null
            return
        }
        nextBeacon = sector.findShortestPath(realBeacon, playerBeacon)?.firstOrNull()
    }

    /** Whether it's at [beacon], and the player hasn't met it yet (so its event's due there). */
    fun isWaitingAt(beacon: Beacon): Boolean = !defeated && !met && realBeacon == beacon

    /**
     * The player's arrived where it's waiting (see [isWaitingAt]). Returns
     * its event, to show.
     */
    fun startEncounter(): Event {
        met = true
        return event
    }

    /**
     * Called when a size 3 boss is beaten (destroyed, or its crew killed)
     * in its sector, which can only be this one: it's gone from the map.
     */
    fun bossBeaten() {
        if (defeated)
            return
        defeated = true
        nextBeacon = null
        realBeacon.hunterEnvironment = null
        realBeacon.clearEnvironment()
        aftermath()
    }

    /**
     * What beating it does to its sector: half its hazardous beacons
     * (rounding up), picked at random, calm down, and the Rebel fleet takes
     * up the chase from where it was beaten.
     */
    private fun aftermath() {
        dropTheQuest()

        val hazardous = sector.beacons.filter { it.environmentTypes != listOf(Beacon.EnvironmentType.NORMAL) }
        for (beacon in hazardous.shuffled().take((hazardous.size + 1) / 2)) {
            beacon.hazardsEased = true
            beacon.clearEnvironment()
        }

        sector.startFleetPursuit(realBeacon, game.difficulty)
    }

    /**
     * The sector's quest, which its start marks (the Maw's, the Gullet's and
     * the Belly's, each of whose last steps weakens the boss, see
     * doc/game/bosses.md), is over once the boss is: its beacons the player
     * hasn't been to get one of the sector's ordinary events instead, and
     * no more of its steps come (not in the next sector either).
     */
    private fun dropTheQuest() {
        val steps = questSteps(sector.type.startEvent)
        if (steps.isEmpty())
            return
        game.dropDelayedQuests(steps)

        // (the sector's events that come up more than once: not its story's)
        val pool = game.gameMap.eventsFor(sector.info, game.wildSpace)
            .filter { it.count.last > 1 }
        // One of them, as a beacon would get it: not a quest or a store
        fun ordinaryEvent(): Event? = (1..ORDINARY_EVENT_TRIES).firstNotNullOfOrNull {
            pool.randomOrNull()?.event?.resolve()?.takeIf { !it.givesQuest && !it.isStore }
        }
        for (beacon in sector.beacons) {
            if (beacon.visited || !(beacon.hasQuest || beacon.hasHiddenQuest) || beacon.event !in steps)
                continue
            beacon.event = ordinaryEvent() ?: continue
            beacon.hasQuest = false
            beacon.hasHiddenQuest = false
            beacon.clearEnvironment()
        }
    }

    override fun bossShipKilled(enemy: Ship) {
        // Its ship's an ordinary event ship, not one of this manager's (see
        // createShip): InGameState calls bossBeaten instead
    }

    // Every step of the quest [start] begins: the events its quests name,
    // and theirs, through its choices and lists
    private fun questSteps(start: IEvent): Set<Event> {
        val steps = Collections.newSetFromMap(IdentityHashMap<Event, Boolean>())
        val seen = Collections.newSetFromMap(IdentityHashMap<IEvent, Boolean>())
        val queue = ArrayDeque<Pair<IEvent, Boolean>>()
        queue.add(start to false)
        while (queue.isNotEmpty()) {
            val (event, isStep) = queue.removeFirst()
            if (!seen.add(event))
                continue
            when (event) {
                is EventList -> event.events.forEach { queue.add(it to false) }
                is Event -> {
                    if (isStep)
                        steps += event
                    event.choices.forEach { queue.add(it.event to false) }
                    event.questName?.let { game.eventManager.getOrNull(it) }?.let { queue.add(it to true) }
                }
            }
        }
        return steps
    }

    override fun saveToXML(elem: Element, refs: ObjectRefs) {
        SaveUtil.addAttrRef(elem, "beacon", refs, realBeacon)
        SaveUtil.addAttrRef(elem, "next", refs, nextBeacon)
        SaveUtil.addAttrInt(elem, "jumpsInARow", jumpsInARow)
        SaveUtil.addAttrBool(elem, "met", met)
        SaveUtil.addAttrBool(elem, "defeated", defeated)
    }

    override fun loadFromXML(elem: Element, refs: RefLoader) {
        // (an older save has how long it had waited instead: it starts its
        // jumps over)
        jumpsInARow = SaveUtil.getOptionalAttrInt(elem, "jumpsInARow") ?: 0
        met = SaveUtil.getAttrBool(elem, "met")
        defeated = SaveUtil.getAttrBool(elem, "defeated")
        SaveUtil.getAttrRef(elem, "beacon", refs, Beacon::class.java) {
            realBeacon = it!!
            // (not saved with the beacon; the environment that's already
            // been made for it, if the player's there, is loaded with it)
            if (!defeated)
                it.hunterEnvironment = environment
        }
        SaveUtil.getAttrRef(elem, "next", refs, Beacon::class.java) { nextBeacon = it }
    }

    companion object {
        const val SERIALISATION_TYPE = "xftl.hunter"

        // How many of the sector's events are tried for one that's neither
        // a quest nor a store, for a beaten boss's quest beacon
        private const val ORDINARY_EVENT_TRIES = 20

        fun createForDeserialisation(sector: Sector, game: InGameState): HunterBoss = HunterBoss(sector, game)
    }
}
