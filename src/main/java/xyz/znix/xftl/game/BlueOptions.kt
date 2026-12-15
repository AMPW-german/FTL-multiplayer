package xyz.znix.xftl.game

import xyz.znix.xftl.BlueprintList
import xyz.znix.xftl.BlueprintManager
import xyz.znix.xftl.Ship

/**
 * Whether the player's ship meets an event choice's requirement, its
 * `req`, as vanilla's blue options (see [xyz.znix.xftl.sector.Choice.req]):
 * a race among the crew, a weapon, drone or augment, a blueprint list, a
 * system, or the reactor.
 *
 * XFTL adds to what `lvl` and `max_lvl` (the bounds) mean, so events can
 * ask for what big ships have more of (see doc/game/events.md):
 *
 * - a race: how many of the crew are of it (`req="engi" lvl="2"` is two
 *   Engi or more), not just one;
 * - an augment: how many of it the ship has (stacked Zoltan Shields, say);
 * - a system: the level of the best one of that kind;
 * - [COUNTER] and a game-wide counter's name (`req="xftl_counter:XFTL_GUILD_FAVOUR"`):
 *   the counter, between the bounds (at least 1 if there are none), for
 *   events that remember what the player did before (see InGameState.getCounter).
 */
object BlueOptions {
    /** The req prefix for a game-wide counter, `xftl_counter:<name>`. */
    const val COUNTER = "xftl_counter:"

    fun meets(
        ship: Ship, blueprints: BlueprintManager,
        req: String, minLevel: Int?, maxLevel: Int?
    ): Boolean {
        fun inBounds(value: Int): Boolean =
            (minLevel == null || value >= minLevel) && (maxLevel == null || value <= maxLevel)

        // A counter: what the player's done before
        if (req.startsWith(COUNTER)) {
            val value = ship.sys.getCounter(req.removePrefix(COUNTER))
            return if (minLevel == null && maxLevel == null) value > 0 else inBounds(value)
        }

        // A race: how many of the crew are of it
        val raceCount = ship.crew.count { it.codename == req }
        if (raceCount > 0)
            return inBounds(raceCount)

        // An augment: how many of it the ship has
        val augmentCount = ship.augments.count { it.name == req }
        if (augmentCount > 0)
            return inBounds(augmentCount)

        // Weapons and drones (and augments in the cargo) anywhere aboard:
        // none of these checks are specific to the blueprint's kind. For
        // example, a weapon in the cargo hold counts just the same as one
        // in the weapons slots.
        fun hasBlueprint(name: String): Boolean {
            if (ship.hardpoints.any { it.weapon?.type?.name == name })
                return true
            if (ship.droneSystems.any { system -> system.drones.any { it?.type?.type?.name == name } })
                return true
            if (ship.augmentValues.any { it.key.name == name })
                return true
            return ship.cargoBlueprints.any { it?.name == name }
        }
        if (hasBlueprint(req))
            return true

        // A blueprint list: anything from it. For example,
        // DISTRESS_SATELLITE_DEFENSE's ion weapon option.
        val list = blueprints.blueprints[req] as? BlueprintList
        if (list != null && list.list().any { hasBlueprint(it.name) })
            return true

        // A system: the best one of its kind
        val systems = ship.systems.filter { it.codename == req }
        if (systems.isNotEmpty()) {
            // (max_group is dealt with as the event's set up)
            return inBounds(systems.maxOf { it.energyLevels })
        }

        if (req == "reactor")
            return inBounds(ship.purchasedReactorPower)

        return false
    }

}
