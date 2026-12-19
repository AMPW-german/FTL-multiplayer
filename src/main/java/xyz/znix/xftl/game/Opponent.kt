package xyz.znix.xftl.game

import xyz.znix.xftl.Ship
import xyz.znix.xftl.ai.ShipAI
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.sector.GameMap
import kotlin.math.floor
import kotlin.random.Random

/**
 * A ship the player's facing at a beacon: the main enemy ship (slot 0, see
 * [InGameState.getEnemy]), or one of the extra ships fighting alongside it
 * (its wingmen, from slot 1, see [InGameState.getWingmen]), with its AI and
 * window.
 *
 * Bigger player ships fight several copies of each smaller hostile ship
 * (see [ShipBlueprint.shipSize] and [enemyShipCount]), so that ships much
 * stronger than vanilla still get a fight without having to scale up every
 * enemy ship.
 *
 * Wingmen escape too (without the escape and got-away events, which are
 * about the main ship), and surrender (later, at half the main ship's
 * hull), their surrender making only them stop fighting; the main ship's
 * surrender is sometimes for all of them (see
 * [InGameState.surrenderOffered]). Each one gives its own rewards when it's
 * destroyed or its crew are killed.
 */
class Opponent(val ship: Ship, player: Ship, slot: Int, game: InGameState) {
    val ai = ShipAI(ship, player)
    val ui = HostileShipUI(game, ship, slot)

    /**
     * Which window it's in: 0 for the main enemy ship, then counting up to
     * the left. It changes as the ships before it go, without the AI or
     * window being made again.
     */
    var slot: Int = slot
        set(value) {
            field = value
            ui.slot = value
        }

    /**
     * Whether it's fighting the player: until it surrenders, its crew are
     * all killed, or (for the main enemy ship) an event makes it friendly.
     */
    var hostile: Boolean = true

    /**
     * Whether it's fighting on the player's side: a mercenary hired for a
     * fight, or an enemy wingman the player's bribed (see
     * InGameState.bribe). An ally isn't [hostile]: it gives no rewards, and
     * leaves once the fight's over. Its window says so (see HostileShipUI).
     */
    var ally: Boolean = false

    /** The co-op seat that owns this allied hull, or null for ordinary wingmen. */
    var coopSeatId: Int? = null

    /**
     * Whether it's had its chance to offer to turn on its leader, for a
     * bribe (see InGameState.offerTurncoat): once a fight.
     */
    var turncoatOffered: Boolean = false

    /**
     * Whether it's had its chance to offer to turn as the fight starts,
     * before it's been hurt, for more (see InGameState.offerEarlyTurncoats).
     */
    var earlyTurncoatRolled: Boolean = false

    /**
     * Whether the player can see inside it: while it's fighting (on either
     * side), or while the player's boarders are still aboard.
     */
    fun isInteriorVisible(player: Ship): Boolean =
        hostile || ally || ship.hasCrewOwnedByShip(player) ||
                (player.coopFleetMember && ship.crew.any {
                    it is LivingCrew && it.ownerShip?.coopFleetMember == true
                })

    /**
     * Whether its crew are all dead (including its boarders on the [player]'s
     * ship), so it's beaten: automated ships have no crew to kill. The
     * crew's owners are checked, so mind controlling the last of them
     * doesn't count. They're dead as soon as they're killed, not once
     * their dying animation's done, so the shots still on their way miss.
     * But not while its clonebay may yet bring them back: while any are
     * dying, or waiting to be cloned (if it's broken or unpowered, they die
     * in turn, and then they're all dead; with Backup DNA they wait).
     */
    fun isCrewKilled(player: Ship): Boolean {
        val players = ship.sys.getHeadlessCoopPlayerShips().ifEmpty { listOf(player) }
        return !ship.isAutoScout && !ship.hasLivingCrewOwnedBy(ship) &&
                players.none { it.hasLivingCrewOwnedBy(ship) } && !awaitingClone(players)
    }

    private fun awaitingClone(players: List<Ship>): Boolean {
        val clonebay = ship.clonebay ?: return false
        // (any of its crew still aboard either side's ships are dying, as none are alive)
        return clonebay.queue.isNotEmpty() ||
                (listOf(ship) + players).any { aboard -> aboard.crew.any { it is LivingCrew && it.ownerShip == ship } }
    }

    companion object {
        /**
         * The most enemy ships there can be at once, including the main one.
         * This is limited by the space for their windows on the screen.
         */
        const val MAX_ENEMY_SHIPS = 3

        /**
         * How many copies of the [enemy] ship the [player] fights at once,
         * including the main one: the player ship's number of opponents (see
         * [ShipBlueprint.opponentShips], which is its size by default), divided
         * by the enemy ship's size.
         */
        @JvmStatic
        fun enemyShipCount(player: ShipBlueprint, enemy: ShipBlueprint): Int {
            return (player.opponentShips / enemy.shipSize).coerceIn(1, MAX_ENEMY_SHIPS)
        }

        /**
         * How many copies of the [enemy] ship the [player] fights at once in
         * a given sector (zero-indexed, out of [sectorCount]).
         *
         * Player ships can start the game fighting fewer ships (see
         * [ShipBlueprint.opponentShipsAtStart]), so the early game isn't too
         * hard. The number grows to [enemyShipCount] by the end of the first
         * half of the game (the end of act 1, see [GameMap.actOf]). Between
         * whole numbers, the fraction is the chance of fighting one more ship,
         * so the change is gradual.
         */
        @JvmStatic
        fun rampedEnemyShipCount(
            player: ShipBlueprint, enemy: ShipBlueprint,
            sector: Int, sectorCount: Int, random: Random
        ): Int = rampedEnemyShipCount(player, enemy.shipSize, sector, sectorCount, random)

        /**
         * The same, for an enemy ship of the given size.
         */
        @JvmStatic
        fun rampedEnemyShipCount(
            player: ShipBlueprint, enemySize: Int,
            sector: Int, sectorCount: Int, random: Random
        ): Int {
            val max = (player.opponentShips / enemySize).coerceIn(1, MAX_ENEMY_SHIPS)
            val expected = expectedEnemyShipCount(player, enemySize, sector, sectorCount)

            val whole = floor(expected).toInt()
            val extra = if (random.nextFloat() < expected - whole) 1 else 0
            return (whole + extra).coerceIn(1, max)
        }

        /**
         * How many ships of the given size the [player] fights at once on
         * average in a sector, see [rampedEnemyShipCount].
         */
        @JvmStatic
        fun expectedEnemyShipCount(player: ShipBlueprint, enemySize: Int, sector: Int, sectorCount: Int): Float {
            val max = (player.opponentShips / enemySize).coerceIn(1, MAX_ENEMY_SHIPS)
            val start = (player.opponentShipsAtStart / enemySize).coerceIn(1, max)

            val rampEnd = (sectorCount / 2 - 1).coerceAtLeast(1)
            val progress = sector.coerceIn(0, rampEnd).toFloat() / rampEnd
            return start + (max - start) * progress
        }

        /**
         * How many enemy ships a headless co-op fleet of [playerHullCount]
         * surviving hulls fights at once, including the main one, in the
         * given nominal (one-based) [sector].
         *
         * In the first sector crewed encounters spawn one fewer ships than
         * the fleet has hulls, so the opening fight isn't too hard; automated
         * ships ([Ship.isAutoScout]) skip that reduction.
         *
         * After that, the least ships spawned scales with the difficulty:
         * easy keeps the full random range; normal closes it to one short of
         * the fleet's size in the second sector and always fights a full
         * enemy fleet from the third; hard always fights a full enemy fleet
         * from the second.
         */
        @JvmStatic
        fun coopEnemyShipCount(
            playerHullCount: Int,
            sector: Int,
            automated: Boolean,
            random: Random,
            difficulty: Difficulty,
        ): Int {
            val max = playerHullCount.coerceIn(1, MAX_ENEMY_SHIPS)
            if (sector == 1 && !automated)
                return (max - 1).coerceAtLeast(1)

            val min = when (difficulty) {
                Difficulty.EASY -> 1
                Difficulty.NORMAL -> when {
                    sector <= 1 -> 1
                    sector == 2 -> (max - 1).coerceAtLeast(1)
                    else -> max
                }
                Difficulty.HARD -> if (sector <= 1) 1 else max
            }
            return random.nextInt(min.coerceAtMost(max), max + 1)
        }

        /**
         * The most enemy ships the [player] can fight at once.
         */
        @JvmStatic
        fun maxEnemyShipCount(player: ShipBlueprint): Int {
            return player.opponentShips.coerceIn(1, MAX_ENEMY_SHIPS)
        }
    }
}
