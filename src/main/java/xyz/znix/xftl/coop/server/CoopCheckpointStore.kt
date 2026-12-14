package xyz.znix.xftl.coop.server

import org.jdom2.Document
import org.jdom2.Element
import org.jdom2.input.SAXBuilder
import org.jdom2.output.Format
import org.jdom2.output.XMLOutputter
import xyz.znix.xftl.coop.protocol.DEFAULT_COOP_PING_RGB
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.InGameState.GameContent
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

data class CheckpointSeat(
    val seatId: Int,
    val playerName: String,
    val opponentIndex: Int? = null,
    val pingColourRgb: Int = DEFAULT_COOP_PING_RGB,
)

data class RestoredCheckpoint(
    val gameId: String,
    val ownerSeatId: Int,
    val game: InGameState,
    val seats: List<CheckpointSeat>,
    val committedRevision: Long,
    val encounterId: Long,
    val nextCampaignBallotId: Long,
    val eventRevision: Long,
    val rollbackNotice: String,
    val initialEventSeed: Int? = null,
) {
    fun createRuntime(): HeadlessBattleRuntime {
        val primarySeat = seats.singleOrNull { it.opponentIndex == null }
            ?: throw CheckpointCompatibilityException("Checkpoint has no primary seat")
        val seatShips = linkedMapOf(primarySeat.seatId to game.player)
        for (seat in seats.filter { it.seatId != primarySeat.seatId }) {
            val opponent = game.opponents.singleOrNull { it.coopSeatId == seat.seatId }
                ?: throw CheckpointCompatibilityException("Checkpoint has no co-op hull for seat ${seat.seatId}")
            opponent.hostile = false
            opponent.ally = true
            seatShips[seat.seatId] = opponent.ship
        }
        return HeadlessBattleRuntime(game, seatShips = seatShips).also {
            it.restoreEventRevision(eventRevision)
            initialEventSeed?.let(game::replayCurrentBeaconEventHeadless)
        }
    }
}

class CheckpointCompatibilityException(message: String, cause: Throwable? = null) :
    IllegalArgumentException(message, cause)

class CoopCheckpointStore(private val file: Path, private val gameplayFingerprint: String) {
    fun save(game: InGameState, seats: List<CheckpointSeat>, committedRevision: Long) {
        val opponentIndexes = game.opponents.mapIndexedNotNull { index, opponent ->
            opponent.coopSeatId?.let { it to index }
        }.toMap()
        val mappedSeats = seats.map { seat ->
            if (seat.seatId == 1)
                seat.copy(opponentIndex = null)
            else
                seat.copy(
                    opponentIndex = seat.opponentIndex ?: opponentIndexes[seat.seatId]
                    ?: throw IllegalArgumentException("No co-op hull for checkpoint seat ${seat.seatId}"),
                )
        }
        save(game.saveGameState(), "standalone", 1, mappedSeats, committedRevision, 1, 1, 0)
    }

    fun save(
        runtime: HeadlessBattleRuntime,
        gameId: String,
        seats: List<CheckpointSeat>,
        committedRevision: Long,
        ownerSeatId: Int = 1,
        encounterId: Long = 1,
        nextCampaignBallotId: Long = 1,
    ) {
        require(runtime.isAtSafeBeacon()) { "Co-op checkpoints can only be saved at a stable beacon" }
        val mappings = runtime.checkpointSeatMappings()
        val mappedSeats = seats.map { seat ->
            if (seat.seatId !in mappings)
                throw IllegalArgumentException("No runtime hull for checkpoint seat ${seat.seatId}")
            seat.copy(opponentIndex = mappings[seat.seatId])
        }
        save(
            runtime.game.saveGameState(),
            gameId,
            ownerSeatId,
            mappedSeats,
            committedRevision,
            encounterId,
            nextCampaignBallotId,
            runtime.currentEventRevision(),
        )
    }

    /** Save the rollback state captured before the session's opening event started. */
    fun saveInitial(
        runtime: HeadlessBattleRuntime,
        gameId: String,
        seats: List<CheckpointSeat>,
        committedRevision: Long,
        ownerSeatId: Int = 1,
        encounterId: Long = 1,
        nextCampaignBallotId: Long = 1,
    ) {
        val document = runtime.initialCheckpointDocument
            ?: throw IllegalArgumentException("Runtime has no pre-event checkpoint state")
        val eventSeed = runtime.initialCheckpointEventSeed
            ?: throw IllegalArgumentException("Runtime has no opening event seed")
        val mappings = runtime.checkpointSeatMappings()
        val mappedSeats = seats.map { seat ->
            if (seat.seatId !in mappings)
                throw IllegalArgumentException("No runtime hull for checkpoint seat ${seat.seatId}")
            seat.copy(opponentIndex = mappings[seat.seatId])
        }
        save(
            document,
            gameId,
            ownerSeatId,
            mappedSeats,
            committedRevision,
            encounterId,
            nextCampaignBallotId,
            0,
            eventSeed,
        )
    }

    private fun save(
        gameStateDocument: Document,
        gameId: String,
        ownerSeatId: Int,
        seats: List<CheckpointSeat>,
        committedRevision: Long,
        encounterId: Long,
        nextCampaignBallotId: Long,
        eventRevision: Long,
        initialEventSeed: Int? = null,
    ) {
        require(gameId.matches(Regex("[A-Za-z0-9-]{1,64}")))
        require(committedRevision >= 0)
        require(encounterId > 0 && nextCampaignBallotId > 0 && eventRevision >= 0)
        require(seats.size in 1..3)
        require(seats.map { it.seatId }.distinct().size == seats.size)
        require(seats.all { it.seatId in 1..3 && it.playerName.isNotBlank() && it.pingColourRgb in 0..0xFFFFFF })
        require(seats.map { it.playerName.lowercase() }.distinct().size == seats.size)
        require(ownerSeatId in seats.map { it.seatId })
        require(seats.count { it.opponentIndex == null } == 1)
        require(seats.filter { it.opponentIndex != null }.map { it.opponentIndex }.distinct().size ==
            seats.count { it.opponentIndex != null })

        val root = Element("coopCheckpoint")
            .setAttribute("version", VERSION.toString())
            .setAttribute("gameId", gameId)
            .setAttribute("ownerSeatId", ownerSeatId.toString())
            .setAttribute("gameplayFingerprint", gameplayFingerprint)
            .setAttribute("committedRevision", committedRevision.toString())
            .setAttribute("encounterId", encounterId.toString())
            .setAttribute("nextCampaignBallotId", nextCampaignBallotId.toString())
            .setAttribute("eventRevision", eventRevision.toString())
        seats.sortedBy { it.seatId }.forEach { seat ->
            val seatElement = Element("seat")
                .setAttribute("id", seat.seatId.toString())
                .setAttribute("name", seat.playerName)
                .setAttribute("pingColour", seat.pingColourRgb.toString())
            seat.opponentIndex?.let { seatElement.setAttribute("opponentIndex", it.toString()) }
            root.addContent(seatElement)
        }
        initialEventSeed?.let { root.setAttribute("initialEventSeed", it.toString()) }
        root.addContent(gameStateDocument.rootElement.clone())
        val temp = file.resolveSibling("${file.fileName}.tmp")
        Files.createDirectories(file.toAbsolutePath().parent)
        try {
            Files.newBufferedWriter(temp, Charsets.UTF_8).use { writer ->
                XMLOutputter(Format.getCompactFormat()).output(Document(root), writer)
            }
            Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    fun load(content: GameContent): RestoredCheckpoint {
        val document = try {
            Files.newBufferedReader(file, Charsets.UTF_8).use { reader ->
                SAXBuilder().apply { setExpandEntities(false) }.build(reader)
            }
        } catch (exception: Exception) {
            throw CheckpointCompatibilityException("Checkpoint XML cannot be read: ${exception.message}", exception)
        }
        val root = document.rootElement
        if (root.name != "coopCheckpoint")
            throw CheckpointCompatibilityException("Invalid co-op checkpoint root element")
        if (root.getAttributeValue("version")?.toIntOrNull() != VERSION)
            throw CheckpointCompatibilityException("Unsupported co-op checkpoint version")
        val gameId = root.getAttributeValue("gameId")?.takeIf { it.matches(Regex("[A-Za-z0-9-]{1,64}")) }
            ?: throw CheckpointCompatibilityException("Invalid checkpoint game id")
        val ownerSeatId = root.getAttributeValue("ownerSeatId")?.toIntOrNull()
            ?.takeIf { it in 1..3 } ?: throw CheckpointCompatibilityException("Invalid checkpoint owner seat")
        if (root.getAttributeValue("gameplayFingerprint") != gameplayFingerprint)
            throw CheckpointCompatibilityException("Checkpoint gameplay content does not match")

        val committedRevision = root.getAttributeValue("committedRevision")?.toLongOrNull()
            ?.takeIf { it >= 0 } ?: throw CheckpointCompatibilityException("Invalid checkpoint revision")
        val encounterId = root.getAttributeValue("encounterId")?.toLongOrNull()
            ?.takeIf { it > 0 } ?: throw CheckpointCompatibilityException("Invalid checkpoint encounter")
        val nextCampaignBallotId = root.getAttributeValue("nextCampaignBallotId")?.toLongOrNull()
            ?.takeIf { it > 0 } ?: throw CheckpointCompatibilityException("Invalid checkpoint ballot id")
        val eventRevision = root.getAttributeValue("eventRevision")?.toLongOrNull()
            ?.takeIf { it >= 0 } ?: throw CheckpointCompatibilityException("Invalid checkpoint event revision")
        val initialEventSeed = root.getAttributeValue("initialEventSeed")?.toIntOrNull()
        val seats = root.getChildren("seat").map { elem ->
            val id = elem.getAttributeValue("id")?.toIntOrNull()
                ?.takeIf { it in 1..3 } ?: throw CheckpointCompatibilityException("Invalid checkpoint seat")
            val name = elem.getAttributeValue("name")?.takeIf(String::isNotBlank)
                ?: throw CheckpointCompatibilityException("Invalid checkpoint seat name")
            val opponentIndexText = elem.getAttributeValue("opponentIndex")
            val opponentIndex = when {
                opponentIndexText == null -> null
                else -> opponentIndexText.toIntOrNull()
                    ?.takeIf { it >= 0 }
                    ?: throw CheckpointCompatibilityException("Invalid checkpoint hull mapping")
            }
            val pingColourText = elem.getAttributeValue("pingColour")
            val pingColour = when {
                pingColourText == null -> DEFAULT_COOP_PING_RGB
                else -> pingColourText.toIntOrNull()?.takeIf { it in 0..0xFFFFFF }
                    ?: throw CheckpointCompatibilityException("Invalid checkpoint seat colour")
            }
            CheckpointSeat(id, name, opponentIndex, pingColour)
        }
        if (seats.isEmpty() || seats.size > 3 || seats.map { it.seatId }.distinct().size != seats.size ||
            seats.map { it.playerName.lowercase() }.distinct().size != seats.size ||
            seats.none { it.seatId == ownerSeatId } ||
            seats.count { it.opponentIndex == null } != 1 ||
            seats.mapNotNull { it.opponentIndex }.distinct().size != seats.count { it.opponentIndex != null })
            throw CheckpointCompatibilityException("Invalid checkpoint roster")

        val gameState = root.getChild("xftlSaveGame")
            ?: throw CheckpointCompatibilityException("Checkpoint has no game state")
        val game = try {
            InGameState.forHeadlessCoopCampaign(content, Document(gameState.clone()))
        } catch (exception: Exception) {
            throw CheckpointCompatibilityException("Checkpoint game state cannot be loaded: ${exception.message}")
        }
        return RestoredCheckpoint(
            gameId,
            ownerSeatId,
            game,
            seats,
            committedRevision,
            encounterId,
            nextCampaignBallotId,
            eventRevision,
            "Restored committed checkpoint at revision $committedRevision; later progress may be rolled back.",
            initialEventSeed,
        )
    }

    companion object {
        const val VERSION = 3
    }
}
