package xyz.znix.xftl.game

import org.jdom2.Element
import xyz.znix.xftl.Blueprint
import xyz.znix.xftl.augments.AugZoltanShield
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint
import kotlin.random.Random

/**
 * The rewards for beating one of the size 3 bosses (see ColossalBoss and
 * doc/game/bosses.md), given by an event's `<xftlBossReward>` element (an
 * XFTL extension):
 *
 * ```xml
 * <xftlBossReward tier="2" weapon="LASER_HEAVY_2" augment="XFTL_COMMAND_CODES"/>
 * ```
 *
 * The tier sets how much of everything there is ([TIERS]): resources,
 * weapons (the first of them the boss's own [weapon]), rare drones and
 * augments, and the boss's own [augment].
 */
class BossRewards(elem: Element) {
    val tier: Int = elem.getAttributeValue("tier").toInt()
    val weapon: String? = elem.getAttributeValue("weapon")
    val augment: String? = elem.getAttributeValue("augment")

    /**
     * What one tier of boss gives: the resources, and how many of each kind
     * of item.
     */
    data class Tier(
        val scrap: Int, val fuel: Int, val missiles: Int, val droneParts: Int,
        val weapons: Int, val drones: Int, val augments: Int,
    )

    /**
     * Add the rewards to [resources].
     */
    fun addTo(resources: ResourceSet, game: InGameState, rand: Random) {
        val amounts = TIERS.getValue(tier.coerceIn(TIERS.keys.min(), TIERS.keys.max()))
        resources.scrap += amounts.scrap
        resources.fuel += amounts.fuel
        resources.missiles += amounts.missiles
        resources.droneParts += amounts.droneParts

        val manager = game.blueprintManager

        // The weapons: the boss's own first, then random ones of the
        // stronger vanilla weapons
        val signature = weapon?.let { manager.getOrNull(it) as? AbstractWeaponBlueprint }
        if (signature != null)
            resources.addItem(signature)
        val pool = strongWeapons(game)
        val randomWeapons = (amounts.weapons - if (signature != null) 1 else 0).coerceAtLeast(0)
        repeat(randomWeapons) {
            val base = pool.randomOrNull(rand) ?: return@repeat
            val generator = RandomRewardItem { rewardGame, random, _, _ ->
                strongWeapons(rewardGame).randomOrNull(random)
                    ?: error("No boss reward weapons available")
            }
            resources.addItem(base, generator)
        }

        // The rarer drones
        val drones = manager.blueprints.values.filterIsInstance<DroneBlueprint>()
            .filter { (it.rarity ?: 0) >= RARE }
        repeat(amounts.drones) {
            val base = drones.randomOrNull(rand) ?: return@repeat
            val generator = RandomRewardItem { rewardGame, random, _, _ ->
                rewardGame.blueprintManager.blueprints.values.filterIsInstance<DroneBlueprint>()
                    .filter { (it.rarity ?: 0) >= RARE }
                    .randomOrNull(random)
                    ?: error("No boss reward drones available")
            }
            resources.addItem(base, generator)
        }

        // Rare augments the player doesn't have yet (unless they stack),
        // and never a race's
        val augments = rareAugments(game, game.player).shuffled(rand)
        val augmentGenerator = RandomRewardItem { rewardGame, random, targetShip, alreadyRolled ->
            val available = rareAugments(rewardGame, targetShip)
            val unique = available.filter { it !in alreadyRolled }
            (unique.ifEmpty { available }).randomOrNull(random)
                ?: error("No boss reward augments available")
        }
        for (item in augments.take(amounts.augments))
            resources.addItem(item, augmentGenerator)

        // The boss's own augment
        augment?.let { manager.getOrNull(it) as? Blueprint }?.let { resources.addItem(it) }

        // Now and then, a Zoltan Shield too (which stacks, see
        // AugZoltanShield), on top of the rest
        val shield = manager.getOrNull(AugZoltanShield.NAME) as? AugmentBlueprint
        val shields = game.player.augments.count { it == shield }
        if (shield != null && shields < AugZoltanShield.MAX_STACKED && rand.nextFloat() < ZOLTAN_SHIELD_CHANCE)
            resources.addItem(shield)
    }

    private fun rareAugments(game: InGameState, ship: xyz.znix.xftl.Ship): List<AugmentBlueprint> {
        val owned = ship.augments.map { it.name }.toSet()
        return game.blueprintManager.blueprints.values.filterIsInstance<AugmentBlueprint>()
            .filter { (it.rarity ?: 0) >= RARE && it.name !in RACE_AUGMENTS }
            .filter { it.stackable || it.name !in owned }
    }

    /**
     * The stronger half of the vanilla weapons sold in stores, by price.
     */
    private fun strongWeapons(game: InGameState): List<AbstractWeaponBlueprint> {
        val sold = game.blueprintManager.blueprints.values.filterIsInstance<AbstractWeaponBlueprint>()
            .filter { (it.rarity ?: 0) > 0 }
            .sortedByDescending { it.cost }
        return sold.take((sold.size + 1) / 2)
    }

    companion object {
        /** The least rarity of a "rare" drone or augment. */
        const val RARE = 3

        /** The chance of a boss giving a Zoltan Shield as well. */
        const val ZOLTAN_SHIELD_CHANCE = 1f / 3

        val TIERS = mapOf(
            1 to Tier(150, 6, 6, 4, weapons = 1, drones = 1, augments = 1),
            2 to Tier(200, 8, 8, 6, weapons = 2, drones = 1, augments = 1),
            3 to Tier(300, 10, 10, 8, weapons = 2, drones = 1, augments = 1),
            4 to Tier(400, 12, 12, 10, weapons = 2, drones = 2, augments = 2),
        )

        /**
         * The races' augments, which the rewards leave out: they're for
         * their races' sectors.
         */
        val RACE_AUGMENTS = setOf(
            "CREW_STIMS", "CRYSTAL_SHARDS", "DRONE_SPEED", "ENERGY_SHIELD", "NANO_MEDBAY", "ROCK_ARMOR", "SLUG_GEL",
            "STASIS_POD",
        )
    }
}
