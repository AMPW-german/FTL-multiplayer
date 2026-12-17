package xyz.znix.xftl.coop.server

import org.jdom2.input.SAXBuilder
import xyz.znix.xftl.Datafile
import xyz.znix.xftl.LazyShipBlueprint
import xyz.znix.xftl.Ship
import xyz.znix.xftl.Translator
import xyz.znix.xftl.VanillaDatafile
import xyz.znix.xftl.coop.protocol.CoopDifficulty
import xyz.znix.xftl.crew.CrewNameManager
import xyz.znix.xftl.game.Achievement
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.HotkeyManager
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.InGameState.GameContent
import xyz.znix.xftl.game.ShipFamily
import xyz.znix.xftl.game.SilentSoundManager
import xyz.znix.xftl.sector.EventManager
import xyz.znix.xftl.shipgen.ShipGenerator
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import java.nio.file.Path
import java.security.MessageDigest

class HeadlessGameContent private constructor(
    val datafile: Datafile,
    val content: GameContent,
    val gameplayFingerprint: String,
    private val vanilla: VanillaDatafile,
) : AutoCloseable {
    val playerShipBlueprintIds: Set<String> by lazy {
        content.blueprintManager.blueprints.values
            .filterIsInstance<LazyShipBlueprint>()
            .map { it.name }
            .filter { it.startsWith("PLAYER_SHIP_") }
            .toSortedSet()
    }

    val defaultPlayerShipBlueprintId: String get() = content.blueprintManager.defaultPlayerShip

    fun createBattleRuntime(gameId: String, seatCount: Int, finalRun: Boolean = false): HeadlessBattleRuntime {
        require(seatCount in 2..3)
        return createFleetRuntime(
            gameId,
            (1..seatCount).map { CoopSeatLoadout(it, defaultPlayerShipBlueprintId) },
            Difficulty.NORMAL,
            finalRun,
        )
    }

    fun createFleetRuntime(
        gameId: String,
        seats: List<CoopSeatLoadout>,
        difficulty: Difficulty = Difficulty.NORMAL,
        finalRun: Boolean = false,
    ): HeadlessBattleRuntime {
        require(gameId.isNotBlank())
        require(seats.size in 2..3)
        require(seats.any { it.seatId == 1 })
        require(seats.map { it.seatId }.toSet().size == seats.size)
        require(seats.all { it.seatId in 1..3 })
        require(seats.all { it.shipBlueprintId in playerShipBlueprintIds })
        val orderedSeats = seats.sortedBy { it.seatId }
        val state = InGameState.forHeadlessCoopCampaign(
            content,
            orderedSeats.first { it.seatId == 1 }.shipBlueprintId,
            difficulty,
            finalRun,
        )
        val seatShips = linkedMapOf(1 to state.player)
        orderedSeats.drop(1).forEach { seat ->
            seatShips[seat.seatId] = state.addHeadlessCoopAlly(seat.seatId, seat.shipBlueprintId)
        }
        if (finalRun) {
            seatShips.values.forEach(::applyFinalRunLoadout)
            guaranteeFinalRunStores(state)
        }
        return HeadlessBattleRuntime(state, seatShips = seatShips)
    }

    private fun guaranteeFinalRunStores(state: InGameState) {
        val sector = state.currentBeacon.sector
        val missingStores = FINAL_RUN_STORE_COUNT - sector.beacons.count { it.hasStore }
        if (missingStores <= 0)
            return

        val eligible = sector.beacons.filter { it != sector.startBeacon && !it.hasStore && !it.isExit }
        val safe = eligible.filter {
            !it.isDangerous && it.event.loadShipName == null && it.event.boarderRace == null
        }
        val rest = eligible - safe.toSet()
        (safe.shuffled() + rest.shuffled()).take(missingStores).forEach { beacon ->
            beacon.event = state.eventManager["STORE"].resolve()
            beacon.hasStore = true
        }
    }

    private fun applyFinalRunLoadout(ship: Ship) {
        val weapons = listOf("LASER_CHAINGUN_2", "SHOTGUN", "SHOTGUN").map { id ->
            content.blueprintManager[id] as? AbstractWeaponBlueprint
                ?: error("Final-run weapon '$id' is missing or not a weapon")
        }
        val weaponSlots = ship.weaponSlots ?: ship.hardpoints.size
        for (slot in 0 until weaponSlots) {
            ship.hardpoints[slot].weapon = null
        }
        weapons.forEach { weapon ->
            check(ship.addBlueprint(weapon, false)) {
                "Final-run weapon '${weapon.name}' does not fit on ${ship.type.name}"
            }
        }
        ship.scrap = 100_000
    }

    fun coopRuntimeFactory(finalRun: Boolean = false): CoopRuntimeFactory = object : CoopRuntimeFactory {
        override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
            createBattleRuntime(gameId, seatCount, finalRun)

        override fun createFleet(gameId: String, seats: List<CoopSeatLoadout>): HeadlessBattleRuntime =
            createFleetRuntime(gameId, seats, finalRun = finalRun)

        override fun createFleet(
            gameId: String,
            seats: List<CoopSeatLoadout>,
            difficulty: CoopDifficulty,
        ): HeadlessBattleRuntime =
            createFleetRuntime(gameId, seats, Difficulty.valueOf(difficulty.name), finalRun)

        override fun restoreCheckpoint(file: Path, gameplayFingerprint: String): RestoredCheckpoint =
            CoopCheckpointStore(file, gameplayFingerprint).load(content)
    }

    override fun close() {
        vanilla.close()
    }

    companion object {
        private const val FINAL_RUN_STORE_COUNT = 6

        fun load(ftlDat: Path, enableAdvancedEdition: Boolean): HeadlessGameContent {
            require(ftlDat.toFile().isFile) { "ftl.dat not found: $ftlDat" }
            val vanilla = VanillaDatafile(ftlDat.toFile())
            try {
                val datafile = HeadlessDatafile(vanilla)
                val blueprints = xyz.znix.xftl.BlueprintManager(datafile, enableAdvancedEdition)
                val animations = xyz.znix.xftl.Animations(datafile)
                val translator = Translator(datafile, "en")
                val events = EventManager(datafile, translator, blueprints)
                val names = CrewNameManager(datafile, "en", CrewNameManager.DEFAULT_PRESET)
                val familyDocument = HeadlessGameContent::class.java
                    .getResourceAsStream("/assets/data/xftl_ships.xml")
                    ?.use { stream -> SAXBuilder().apply { setExpandEntities(false) }.build(stream) }
                    ?: error("Missing XFTL ship-family definitions")
                val content = GameContent(
                    datafile,
                    enableAdvancedEdition,
                    blueprints,
                    events,
                    names,
                    animations,
                    SilentSoundManager(),
                    translator,
                    ShipGenerator(datafile, blueprints),
                    Achievement.AchievementTable(datafile),
                    ShipFamily.FamilyTable(familyDocument),
                    HotkeyManager(),
                )
                blueprints.finishLoading(content)
                return HeadlessGameContent(
                    datafile,
                    content,
                    fingerprint(datafile, enableAdvancedEdition),
                    vanilla,
                )
            } catch (failure: Throwable) {
                vanilla.close()
                throw failure
            }
        }

        private fun fingerprint(datafile: Datafile, enableAdvancedEdition: Boolean): String {
            val digest = MessageDigest.getInstance("SHA-256")
            digest.update(if (enableAdvancedEdition) 1 else 0)
            val presentationFiles = setOf(
                "data/achievements.xml",
                "data/animations.xml",
                "data/dlcAnimations.xml",
                "data/music.xml",
                "data/sounds.xml",
            )
            datafile.getAllFiles()
                .filter { file ->
                    file.name.startsWith("data/") &&
                        file.name.endsWith(".xml") &&
                        !file.name.substringAfter("data/").startsWith("text") &&
                        file.name !in presentationFiles
                }
                .sortedBy { it.name }
                .forEach { file ->
                    digest.update(file.name.toByteArray(Charsets.UTF_8))
                    digest.update(0.toByte())
                    digest.update(datafile.read(file))
                }
            HeadlessGameContent::class.java.getResourceAsStream("/assets/data/xftl_ships.xml")?.use {
                digest.update(it.readAllBytes())
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
