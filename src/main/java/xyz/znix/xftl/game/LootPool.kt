package xyz.znix.xftl.game

import xyz.znix.xftl.Blueprint
import xyz.znix.xftl.BlueprintManager
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.crew.CrewBlueprint
import xyz.znix.xftl.sector.SectorType
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint
import kotlin.math.min
import kotlin.random.Random

class LootPool(private val bpManager: BlueprintManager, sector: SectorType?) {
    val pool: List<Blueprint>

    // Each blueprint's rarity (1 the commonest, 5 the rarest), for picking
    // the rarer ones (see getManyRandom)
    private val rarities = HashMap<Blueprint, Int>()

    init {
        pool = ArrayList()

        val overrides = sector?.rarityOverrides ?: emptyMap()

        for (bp in bpManager.blueprints.values) {
            if (bp !is Blueprint) continue

            // First check if a BP's rarity has been overridden by the sector. If not, use
            // it's standard rarity. If that's not defined then it's inaccessible.
            val rarity = overrides[bp.name] ?: bp.rarity ?: continue

            // See https://subsetgames.com/forum/viewtopic.php?t=33471
            check(rarity in 0..5) { "Invalid rarity $rarity for blueprint ${bp.name}" }
            if (rarity == 0) continue
            rarities[bp] = rarity
            val entries = 6 - rarity

            for (i in 1..entries) {
                pool += bp
            }
        }
    }

    fun getWeapon(rand: Random): AbstractWeaponBlueprint =
        getRandom(rand) { it is AbstractWeaponBlueprint } as AbstractWeaponBlueprint? ?: error("No available weapons!")

    fun getDrone(rand: Random): DroneBlueprint =
        getRandom(rand) { it is DroneBlueprint } as DroneBlueprint? ?: error("No available drones!")

    fun getAugment(rand: Random) = getRandom(rand) { it is AugmentBlueprint } ?: error("No available augments!")

    fun getCrewOrRandom(rand: Random, race: String): CrewBlueprint {
        if (race != "random") {
            return bpManager[race].resolve(rand) as CrewBlueprint
        }

        return getRandom(rand) { it is CrewBlueprint } as CrewBlueprint? ?: error("No available crew!")
    }

    /**
     * [limit] crew blueprints for hire. Unlike equipment, every slot rolls
     * independently and races can repeat: each one is a separate person, and
     * retail stores still fill the shelf in sectors whose racial pool is
     * narrower than the shelf.
     */
    fun getManyCrewForHire(rand: Random, limit: Int): List<CrewBlueprint> {
        val candidates = pool.filterIsInstance<CrewBlueprint>()
        if (candidates.isEmpty())
            return emptyList()
        return List(limit) { candidates.random(rand) }
    }

    fun getRandom(rand: Random, filter: (Blueprint) -> Boolean): Blueprint? {
        val candidates = pool.asSequence().filter(filter).toList()
        if (candidates.isEmpty()) return null
        return candidates.random(rand)
    }

    /**
     * Up to [limit] different random blueprints of [type], for a store's
     * section, say. The commoner ones are likelier, or with [rareBias], the
     * rarer ones.
     */
    fun <T> getManyRandom(
        type: Class<T>, rand: Random, limit: Int,
        rareBias: Boolean = false,
        // (only those it's true for, such as a store's augments the player can buy)
        allowed: (T) -> Boolean = { true },
    ): List<T> {
        // The pool has several copies of the more common blueprints, so remove
        // the duplicates after shuffling it, so the same thing doesn't
        // appear twice (in a store, for example). For the rarer ones, each is
        // picked as likely as its rarity, instead.
        val ordered = when (rareBias) {
            false -> pool.filterIsInstance(type).shuffled(rand).distinct()
            // (each one's random key drawn once: drawn again at every
            // comparison, the sort sees a different order each time, which
            // can throw "Comparison method violates its general contract!")
            true -> pool.filterIsInstance(type).distinct().map { bp ->
                val weight = rarities[bp as Blueprint] ?: 1
                bp to Math.pow(rand.nextDouble(), 1.0 / weight)
            }.sortedByDescending { it.second }.map { it.first }
        }
        val matching = ordered.filter(allowed).take(limit)
        return matching.subList(0, min(matching.size, limit))
    }
}
