package xyz.znix.xftl.coop.server

import xyz.znix.xftl.coop.protocol.COOP_PROTOCOL_VERSION
import xyz.znix.xftl.coop.protocol.CampaignChoice
import xyz.znix.xftl.coop.protocol.CampaignBallotKind
import xyz.znix.xftl.coop.protocol.CampaignEventPresentation
import xyz.znix.xftl.coop.protocol.EventChoicePresentation
import xyz.znix.xftl.coop.protocol.EventCrewReward
import xyz.znix.xftl.coop.protocol.EventDamageReward
import xyz.znix.xftl.coop.protocol.EventRewardSummary
import xyz.znix.xftl.coop.protocol.EventSystemUpgradeReward
import xyz.znix.xftl.coop.protocol.CoopCommandKind
import xyz.znix.xftl.coop.protocol.CoopDifficulty
import xyz.znix.xftl.coop.protocol.CoopFrameCodec
import xyz.znix.xftl.coop.protocol.CoopGameOutcome
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.DEFAULT_COOP_PING_RGB
import xyz.znix.xftl.coop.protocol.LobbySeat
import xyz.znix.xftl.coop.protocol.SnapshotCrew
import xyz.znix.xftl.coop.protocol.SnapshotDoor
import xyz.znix.xftl.coop.protocol.SeatResources
import xyz.znix.xftl.coop.protocol.SnapshotDronePower
import xyz.znix.xftl.coop.protocol.SnapshotRoom
import xyz.znix.xftl.coop.protocol.SnapshotShip
import xyz.znix.xftl.coop.protocol.SnapshotSystem
import xyz.znix.xftl.coop.protocol.SnapshotWeapon
import xyz.znix.xftl.Ship
import xyz.znix.xftl.game.GameOverWindow
import xyz.znix.xftl.game.StoreData
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.MessageDigest
import java.security.SecureRandom
import java.nio.file.Path
import java.util.UUID
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

private fun hashCredential(credential: String): String =
    MessageDigest.getInstance("SHA-256").digest(credential.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

internal const val DEFAULT_COOP_MAX_CONNECTIONS = 12
internal const val DEFAULT_COOP_MAX_SESSIONS = 4

fun interface CoopCommandHandler {
    fun handle(gameId: String, seatId: Int, command: CoopMessage.Command): CoopMessage.CommandResult
}

fun interface CoopRuntimeFactory {
    fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime

    fun createFleet(gameId: String, seats: List<CoopSeatLoadout>): HeadlessBattleRuntime =
        throw UnsupportedOperationException("Runtime factory must support per-seat hulls")

    fun createFleet(
        gameId: String,
        seats: List<CoopSeatLoadout>,
        difficulty: CoopDifficulty,
    ): HeadlessBattleRuntime {
        require(difficulty == CoopDifficulty.NORMAL) {
            "Runtime factory must support host-selected difficulty"
        }
        return createFleet(gameId, seats)
    }

    fun restoreCheckpoint(file: Path, gameplayFingerprint: String): RestoredCheckpoint =
        throw UnsupportedOperationException("Runtime factory does not support checkpoint restore")
}

data class CoopSeatLoadout(val seatId: Int, val shipBlueprintId: String)

internal class BoundedOutboundQueue(capacity: Int) {
    private val queue = ArrayBlockingQueue<CoopMessage>(capacity.also { require(it > 0) })

    fun offer(message: CoopMessage): Boolean = queue.offer(message)
    fun poll(timeout: Long, unit: TimeUnit): CoopMessage? = queue.poll(timeout, unit)
    val size: Int get() = queue.size
}

/**
 * Headless TCP control plane. Socket readers submit decoded messages to one
 * bounded session-writer queue; socket writers only drain bounded outbound queues.
 */
class CoopServer(
    private val bindAddress: InetAddress,
    private val port: Int,
    private val buildVersion: String,
    private val gameplayFingerprint: String,
    private val commandHandler: CoopCommandHandler = CoopCommandHandler { _, _, command ->
        CoopMessage.CommandResult(command.commandId, false, 0, 0, "ENGINE_NOT_ATTACHED")
    },
    private val maxConnections: Int = DEFAULT_COOP_MAX_CONNECTIONS,
    private val maxSessions: Int = DEFAULT_COOP_MAX_SESSIONS,
    private val outboundQueueCapacity: Int = 32,
    private val stateQueueCapacity: Int = 128,
    private val pendingOrderCapacity: Int = 128,
    private val inviteLifetimeMillis: Long = TimeUnit.MINUTES.toMillis(5),
    private val reconnectGraceMillis: Long = TimeUnit.SECONDS.toMillis(30),
    private val commandHistorySize: Int = 256,
    private val runtimeFactory: CoopRuntimeFactory? = null,
    private val availableHullIds: Set<String> = setOf("PLAYER_SHIP_HARD"),
    private val defaultHullId: String = "PLAYER_SHIP_HARD",
    private val campaignBallotTimeoutMillis: Long = TimeUnit.SECONDS.toMillis(30),
    private val checkpointDirectory: Path? = null,
) : AutoCloseable {
    init {
        require(maxConnections > 0)
        require(maxSessions > 0)
        require(outboundQueueCapacity > 0)
        require(stateQueueCapacity > 0)
        require(pendingOrderCapacity > 0)
        require(inviteLifetimeMillis > 0)
        require(reconnectGraceMillis > 0)
        require(commandHistorySize > 0)
        require(campaignBallotTimeoutMillis > 0)
        require(availableHullIds.isNotEmpty() && defaultHullId in availableHullIds)
    }

    private val running = AtomicBoolean(false)
    private val connectionCount = AtomicInteger(0)
    private val peers = ConcurrentHashMap.newKeySet<Peer>()
    private val random = SecureRandom()
    private val readerPool = Executors.newFixedThreadPool(maxConnections) { task ->
        Thread(task, "coop-client-reader").apply { isDaemon = true }
    }
    private val deadlines: ScheduledExecutorService = Executors.newSingleThreadScheduledExecutor { task ->
        Thread(task, "coop-deadlines").apply { isDaemon = true }
    }
    private val stateWriter = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(stateQueueCapacity),
        { task -> Thread(task, "coop-session-writer").apply { isDaemon = true } },
        ThreadPoolExecutor.AbortPolicy(),
    )
    private var serverSocket: ServerSocket? = null
    private var acceptThread: Thread? = null
    private val lobbies = ConcurrentHashMap<String, Lobby>()

    private fun hasSessionCapacity(): Boolean = synchronized(lobbies) {
        lobbies.size < maxSessions
    }

    private fun tryAddLobbyWithinCapacity(game: Lobby): Boolean = synchronized(lobbies) {
        lobbies.size < maxSessions && lobbies.putIfAbsent(game.id, game) == null
    }

    val localPort: Int
        get() = serverSocket?.localPort ?: error("Server has not started")

    fun start() {
        check(running.compareAndSet(false, true)) { "Server is already running" }
        try {
            serverSocket = ServerSocket().apply {
                reuseAddress = true
                bind(InetSocketAddress(bindAddress, port), maxConnections)
            }
        } catch (exception: Exception) {
            running.set(false)
            throw exception
        }
        acceptThread = Thread(::acceptClients, "coop-accept").apply {
            isDaemon = true
            start()
        }
        deadlines.scheduleAtFixedRate(::expireReconnects, 100, 100, TimeUnit.MILLISECONDS)
        deadlines.scheduleAtFixedRate(::advanceRuntime, 16_666_667, 16_666_667, TimeUnit.NANOSECONDS)
    }

    private fun checkpointFileForGame(gameId: String): Path? {
        val directory = checkpointDirectory ?: return null
        if (!gameId.matches(Regex("[A-Za-z0-9-]{1,64}")))
            return null
        if (java.nio.file.Files.exists(directory.resolve("$gameId.ended")))
            return null
        val file = directory.resolve("$gameId.coop.xml")
        return file.takeIf { java.nio.file.Files.isRegularFile(it) }
    }

    private fun restoreCheckpoint(file: Path): Lobby? {
        val factory = runtimeFactory ?: run {
            System.err.println("[WARN] Checkpoint restore requires a headless runtime factory")
            return null
        }
        val restored = try {
            factory.restoreCheckpoint(file, gameplayFingerprint)
        } catch (exception: Exception) {
            System.err.println("[WARN] Skipping incompatible co-op checkpoint ${file.fileName}: ${exception.message}")
            return null
        }
        val restoredRuntime = try {
            restored.createRuntime()
        } catch (exception: Exception) {
            System.err.println("[WARN] Skipping incompatible co-op checkpoint ${file.fileName}: ${exception.message}")
            return null
        }
        val game = Lobby(
            id = restored.gameId,
            inviteCode = randomInviteCode(),
            inviteDeadline = System.currentTimeMillis(),
            ownerSeatId = restored.ownerSeatId,
        )
        game.started = true
        game.revision = restored.committedRevision
        game.encounterId = restored.encounterId
        game.nextCampaignBallotId = restored.nextCampaignBallotId
        game.difficulty = CoopDifficulty.valueOf(restored.game.difficulty.name)
        game.reconnectHold = true
        game.restoredFromCheckpoint = true
        game.rollbackNotice = restored.rollbackNotice
        game.checkpointRevision = restored.committedRevision
        restored.seats.forEach { savedSeat ->
            val ship = restoredRuntime.shipForSeat(savedSeat.seatId)
                ?: error("Checkpoint has no runtime hull for seat ${savedSeat.seatId}")
            val seat = Seat(savedSeat.seatId, savedSeat.playerName, randomToken(), null, ship.type.name, savedSeat.pingColourRgb)
            // Saved sessions wait indefinitely for their captains. The short
            // reconnect deadline only applies to an unexpected disconnect
            // from a live session, not to a campaign deliberately saved for later.
            seat.reconnectDeadline = 0
            game.seats[seat.id] = seat
        }
        restoredRuntime.setHold(SimulationHold.RECONNECT, true)
        game.runtime = restoredRuntime
        game.storeTransactions = CoopStoreTransactions(restoredRuntime.game)
        return game
    }

    private fun acceptClients() {
        while (running.get()) {
            val socket = try {
                serverSocket!!.accept()
            } catch (_: IOException) {
                if (running.get())
                    System.err.println("Co-op listener stopped accepting connections")
                return
            }
            if (connectionCount.incrementAndGet() > maxConnections) {
                connectionCount.decrementAndGet()
                socket.close()
                continue
            }
            socket.tcpNoDelay = true
            socket.keepAlive = true
            socket.soTimeout = 30_000
            val peer = Peer(socket)
            peers += peer
            readerPool.execute { serve(peer) }
        }
    }

    private fun serve(peer: Peer) {
        try {
            val first = CoopFrameCodec.read(peer.input)
            if (first !is CoopMessage.Hello) {
                peer.writeDirect(CoopMessage.Error("HANDSHAKE_REQUIRED", "Send Hello as the first message"))
                return
            }
            if (first.protocolVersion != COOP_PROTOCOL_VERSION) {
                peer.writeDirect(CoopMessage.Error("PROTOCOL_MISMATCH", "Unsupported protocol version"))
                return
            }
            if (first.buildVersion != buildVersion) {
                peer.writeDirect(CoopMessage.Error("BUILD_MISMATCH", "Server and client builds differ"))
                return
            }
            if (first.gameplayFingerprint != gameplayFingerprint) {
                peer.writeDirect(CoopMessage.Error("CONTENT_MISMATCH", "Gameplay content differs"))
                return
            }
            peer.writeDirect(CoopMessage.HelloAccepted(buildVersion, gameplayFingerprint))
            peer.socket.soTimeout = 0
            peer.startWriter()

            while (running.get() && !peer.isClosed) {
                val message = CoopFrameCodec.read(peer.input) ?: break
                if (!submitPeerState(peer, message) { handle(peer, message) }) {
                    peer.send(CoopMessage.Error("SERVER_BUSY", "Server command queue is full"))
                    peer.close()
                    break
                }
            }
        } catch (exception: IOException) {
            if (!peer.isClosed && running.get())
                peer.send(CoopMessage.Error("CONNECTION_ERROR", exception.message ?: "Connection failed"))
        } finally {
            peer.close()
            while (running.get() && !submitPeerState(peer, null) { disconnect(peer) }) {
                try {
                    Thread.sleep(10)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    break
                }
            }
            peers -= peer
            connectionCount.decrementAndGet()
        }
    }

    private fun handle(peer: Peer, message: CoopMessage) {
        if (peer.seat != null && !ownsSeat(peer)) {
            peer.send(CoopMessage.Error("STALE_CONNECTION", "This connection no longer owns its seat"))
            return
        }
        when (message) {
            is CoopMessage.Hello -> peer.send(CoopMessage.Error("ALREADY_AUTHENTICATED", "Hello is only valid once"))
            is CoopMessage.CreateLobby -> createLobby(peer, message)
            is CoopMessage.JoinLobby -> joinLobby(peer, message)
            is CoopMessage.RestoreSeatClaim -> restoreSeatClaim(peer, message)
            CoopMessage.LeaveGame -> leaveGame(peer)
            CoopMessage.RestartGame -> restartGame(peer)
            is CoopMessage.SelectHull -> selectHull(peer, message.shipBlueprintId)
            is CoopMessage.SetReady -> setReady(peer, message.ready)
            is CoopMessage.SetDifficulty -> setDifficulty(peer, message.difficulty)
            is CoopMessage.SetDistressBeacon -> setDistressBeacon(peer, message)
            is CoopMessage.CampaignVote -> campaignVote(peer, message)
            is CoopMessage.PersonalEventChoice -> personalEventChoice(peer, message)
            CoopMessage.RequestStoreInventory -> requestStoreInventory(peer)
            is CoopMessage.StorePurchase -> storePurchase(peer, message)
            is CoopMessage.StoreSell -> storeSell(peer, message)
            is CoopMessage.StoreRepair -> storeRepair(peer, message)
            is CoopMessage.FleetGift -> fleetGift(peer, message)
            is CoopMessage.RearrangeEquipment -> rearrangeEquipment(peer, message)
            is CoopMessage.StartLobby -> startLobby(peer)
            is CoopMessage.Reconnect -> reconnect(peer, message)
            is CoopMessage.RequestPause -> requestPause(peer)
            is CoopMessage.ReleasePause -> releasePause(peer)
            is CoopMessage.PauseVote -> votePause(peer, message.release)
            is CoopMessage.ReconnectVote -> voteReconnect(peer, message.resume)
            is CoopMessage.Command -> command(peer, message)
            is CoopMessage.Ping -> ping(peer, message)
            is CoopMessage.SetPingColour -> setPingColour(peer, message)
            else -> peer.send(CoopMessage.Error("UNEXPECTED_MESSAGE", "Message is not valid in this direction"))
        }
    }

    private fun createLobby(peer: Peer, message: CoopMessage.CreateLobby) {
        if (peer.seat != null) {
            peer.send(CoopMessage.Error("ALREADY_SEATED", "Connection already owns a seat"))
            return
        }
        if (!hasSessionCapacity()) {
            peer.send(CoopMessage.Error("SERVER_FULL", "The server has reached its session capacity"))
            return
        }
        val name = normalizeName(message.playerName) ?: run {
            peer.send(CoopMessage.Error("INVALID_NAME", "Player name must contain 1-40 characters"))
            return
        }
        val now = System.currentTimeMillis()
        val game = Lobby(
            id = UUID.randomUUID().toString(),
            inviteCode = randomInviteCode(),
            inviteDeadline = now + inviteLifetimeMillis,
            ownerSeatId = 1,
        )
        val credential = randomToken()
        val seat = Seat(1, name, credential, peer, defaultHullId, message.colourRgb)
        game.seats[seat.id] = seat
        if (!tryAddLobbyWithinCapacity(game)) {
            peer.send(CoopMessage.Error("SERVER_FULL", "The server has reached its session capacity"))
            return
        }
        peer.seat = seat
        peer.send(CoopMessage.LobbyCreated(game.id, seat.id, game.inviteCode, credential))
        peer.lobbyId = game.id
        broadcastLobby(game)
    }

    private fun joinLobby(peer: Peer, message: CoopMessage.JoinLobby) {
        if (peer.seat != null) {
            peer.send(CoopMessage.Error("ALREADY_SEATED", "Connection already owns a seat"))
            return
        }
        val game = lobbies.values.firstOrNull {
            constantTimeEquals(it.inviteCode, message.inviteCode)
        }
        if (game == null) {
            peer.send(CoopMessage.Error("INVITE_INVALID", "Invite is invalid or expired"))
            return
        }
        if (game.started) {
            peer.send(CoopMessage.Error("LOBBY_UNAVAILABLE", "No joinable lobby is available"))
            return
        }
        if (System.currentTimeMillis() > game.inviteDeadline) {
            peer.send(CoopMessage.Error("INVITE_INVALID", "Invite is invalid or expired"))
            return
        }
        val name = normalizeName(message.playerName) ?: run {
            peer.send(CoopMessage.Error("INVALID_NAME", "Player name must contain 1-40 characters"))
            return
        }
        if (game.seats.values.any { it.name.equals(name, ignoreCase = true) }) {
            peer.send(CoopMessage.Error("NAME_TAKEN", "Player name is already in use in this campaign"))
            return
        }
        val seatId = (1..3).firstOrNull { it !in game.seats }
        if (seatId == null) {
            peer.send(CoopMessage.Error("LOBBY_FULL", "All player seats are occupied"))
            return
        }
        val credential = randomToken()
        val seat = Seat(seatId, name, credential, peer, defaultHullId, message.colourRgb)
        game.seats[seatId] = seat
        peer.seat = seat
        peer.lobbyId = game.id
        game.revision++
        peer.send(CoopMessage.LobbyJoined(game.id, seat.id, credential))
        broadcastLobby(game)
    }

    private fun restoreSeatClaim(peer: Peer, message: CoopMessage.RestoreSeatClaim) {
        if (peer.seat != null) {
            peer.send(CoopMessage.Error("ALREADY_SEATED", "Connection already owns a seat"))
            return
        }
        val name = normalizeName(message.playerName)
        if (name == null) {
            peer.send(CoopMessage.Error("RESTORE_REJECTED", "Player name must contain 1-40 characters"))
            return
        }
        var game = lobbies[message.gameId]
        var newlyRestoredGame: Lobby? = null
        if (game == null) {
            val checkpointFile = checkpointFileForGame(message.gameId)
            if (checkpointFile != null) {
                if (!hasSessionCapacity()) {
                    peer.send(CoopMessage.Error("SERVER_FULL", "The server has reached its session capacity"))
                    return
                }
                val restoredGame = restoreCheckpoint(checkpointFile)
                if (restoredGame != null && restoredGame.id != message.gameId) {
                    System.err.println(
                        "[WARN] Skipping co-op checkpoint ${checkpointFile.fileName}: checkpoint game id does not match its filename",
                    )
                } else if (restoredGame != null) {
                    val claimable = restoredGame.seats.values.any {
                        it.name.equals(name, ignoreCase = true) && it.connection == null
                    }
                    if (claimable) {
                        game = restoredGame
                        newlyRestoredGame = restoredGame
                    }
                }
            }
        }
        val seat = game?.takeIf { it.id == message.gameId && !it.ended }
            ?.seats?.values?.firstOrNull { it.name.equals(name, ignoreCase = true) }
        val reclaimOpen = seat != null &&
            (seat.reconnectDeadline == 0L || seat.reconnectDeadline > System.currentTimeMillis())
        if (game == null || seat == null || seat.connection != null || !reclaimOpen) {
            peer.send(CoopMessage.Error("RESTORE_REJECTED", "No unclaimed seat in this game matches this player name"))
            return
        }
        val newCredential = randomToken()
        seat.credentialHash = hashCredential(newCredential)
        seat.connection = peer
        seat.reconnectDeadline = 0
        seat.pingColourRgb = message.colourRgb
        peer.seat = seat
        peer.lobbyId = game.id
        game.reconnectHold = game.seats.values.any { it.connection == null }
        if (!game.reconnectHold) {
            game.reconnectVoteOpen = false
            game.resumeVotes.clear()
            game.endVotes.clear()
        }
        game.runtime?.setHold(SimulationHold.RECONNECT, game.reconnectHold)
        game.revision++
        if (newlyRestoredGame != null && !tryAddLobbyWithinCapacity(newlyRestoredGame)) {
            seat.connection = null
            peer.seat = null
            peer.lobbyId = null
            peer.send(CoopMessage.Error("SERVER_FULL", "The server has reached its session capacity"))
            return
        }
        peer.send(CoopMessage.SeatReclaimed(game.id, seat.id, newCredential))
        if (game.restoredFromCheckpoint) {
            peer.send(
                CoopMessage.CheckpointNotice(
                    game.checkpointRevision ?: game.revision,
                    game.rollbackNotice ?: "Restored checkpoint; later progress may be rolled back.",
                ),
            )
        }
        peer.send(CoopMessage.GameStarted(game.id))
        game.gameFinished?.let(peer::send)
        sendPauseState(game)
        if (game.reconnectVoteOpen)
            broadcastReconnectVote(game)
        broadcastLobby(game)
        refreshCampaignEligibility(game)
        game.runtime?.let {
            broadcastCampaignEvent(game, it, force = true)
            broadcastFleetResources(game, it)
            broadcastBattleSnapshot(game)
        }
        if (game.campaignBallot != null)
            broadcastCampaignBallot(game)
    }

    private fun startLobby(peer: Peer) {
        val game = lobbyFor(peer) ?: return
        if (peer.seat!!.id != game.ownerSeatId) {
            peer.send(CoopMessage.Error("NOT_LOBBY_OWNER", "Only the lobby creator can start"))
            return
        }
        if (game.seats.values.count { it.connection != null } < 2) {
            peer.send(CoopMessage.Error("NOT_ENOUGH_PLAYERS", "At least two connected players are required"))
            return
        }
        if (game.started) {
            peer.send(CoopMessage.Error("ALREADY_STARTED", "The session has already started"))
            return
        }
        if (game.seats.values.any { it.id != game.ownerSeatId && !it.ready }) {
            peer.send(CoopMessage.Error("GUESTS_NOT_READY", "Every joined guest must be ready"))
            return
        }
        val activeSeats = game.seats.values.filter { it.connection != null }
        val newRuntime = try {
            runtimeFactory?.createFleet(
                game.id,
                activeSeats.map { CoopSeatLoadout(it.id, it.shipBlueprintId) },
                game.difficulty,
            )
        } catch (exception: Exception) {
            peer.send(CoopMessage.Error("GAME_START_FAILED", exception.message ?: "Could not create game"))
            return
        }
        game.runtime = newRuntime
        game.storeTransactions = newRuntime?.let { CoopStoreTransactions(it.game) }
        game.started = true
        game.revision++
        game.seats.values.forEach { it.connection?.send(CoopMessage.GameStarted(game.id)) }
        broadcastLobby(game)
        newRuntime?.let { broadcastFleetResources(game, it) }
        broadcastBattleSnapshot(game)
        newRuntime?.let { persistSessionStartCheckpoint(game, it) }
    }

    private fun selectHull(peer: Peer, shipBlueprintId: String) {
        val game = lobbyFor(peer) ?: return
        if (game.started) {
            peer.send(CoopMessage.Error("LOBBY_STARTED", "Hull selection is locked after the session starts"))
            return
        }
        if (shipBlueprintId !in availableHullIds) {
            peer.send(CoopMessage.Error("INVALID_HULL", "The selected player ship is not available"))
            return
        }
        val seat = peer.seat!!
        if (seat.shipBlueprintId != shipBlueprintId) {
            seat.shipBlueprintId = shipBlueprintId
            if (seat.id != game.ownerSeatId)
                seat.ready = false
            game.revision++
        }
        broadcastLobby(game)
    }

    private fun setReady(peer: Peer, ready: Boolean) {
        val game = lobbyFor(peer) ?: return
        if (game.started) {
            peer.send(CoopMessage.Error("LOBBY_STARTED", "Ready state is locked after the session starts"))
            return
        }
        val seat = peer.seat!!
        if (seat.id == game.ownerSeatId) {
            peer.send(CoopMessage.Error("HOST_READY_NOT_REQUIRED", "The host starts the game"))
            return
        }
        if (seat.ready != ready) {
            seat.ready = ready
            game.revision++
        }
        broadcastLobby(game)
    }

    private fun setDifficulty(peer: Peer, difficulty: CoopDifficulty) {
        val game = lobbyFor(peer) ?: return
        if (peer.seat!!.id != game.ownerSeatId) {
            peer.send(CoopMessage.Error("NOT_LOBBY_OWNER", "Only the lobby creator can set difficulty"))
            return
        }
        if (game.started) {
            peer.send(CoopMessage.Error("LOBBY_STARTED", "Difficulty is locked after the session starts"))
            return
        }
        if (game.difficulty != difficulty) {
            game.difficulty = difficulty
            game.seats.values.filter { it.id != game.ownerSeatId }.forEach { it.ready = false }
            game.revision++
        }
        broadcastLobby(game)
    }

    private fun setDistressBeacon(peer: Peer, message: CoopMessage.SetDistressBeacon) {
        val game = lobbyFor(peer) ?: return
        if (peer.seat!!.id != game.ownerSeatId) {
            peer.send(CoopMessage.Error("NOT_LOBBY_OWNER", "Only the host can toggle the distress beacon"))
            return
        }
        val runtime = game.runtime
        if (!game.started || runtime == null) {
            peer.send(CoopMessage.Error("NOT_STARTED", "The campaign has not started"))
            return
        }
        if (!runtime.fleetOutOfFuel()) {
            peer.send(CoopMessage.Error("FLEET_HAS_FUEL", "The distress beacon is only available when the fleet is out of fuel"))
            return
        }
        if (runtime.game.fuelDistressOn != message.on) {
            runtime.game.fuelDistressOn = message.on
            game.revision++
        }
        broadcastBattleSnapshot(game)
    }

    private fun leaveGame(peer: Peer) {
        val game = lobbyFor(peer) ?: return
        val seat = peer.seat!!
        if (!game.started) {
            leaveLobby(peer, game, seat)
            return
        }
        if (game.ended) {
            peer.send(CoopMessage.LeaveGameResult(false, false, "", "SESSION_ENDED"))
            return
        }
        if (seat.id != game.ownerSeatId) {
            removeVoluntarySeat(game, seat)
            peer.send(CoopMessage.LeaveGameResult(true, false, "", "LEFT_FLEET"))
            peer.seat = null
            peer.lobbyId = null
            return
        }
        saveHostAndEndSession(peer, game)
    }

    private fun leaveLobby(peer: Peer, game: Lobby, seat: Seat) {
        peer.send(CoopMessage.LeaveGameResult(true, false, "", "LEFT_LOBBY"))
        peer.seat = null
        peer.lobbyId = null
        if (seat.id == game.ownerSeatId) {
            lobbies.remove(game.id)
            game.seats.values.mapNotNull { it.connection }.distinct().forEach {
                it.seat = null
                it.lobbyId = null
                if (it !== peer)
                    it.sendAndClose(CoopMessage.SessionEnded("HOST_LEFT_LOBBY", ""))
            }
            game.seats.clear()
            game.closeWriter()
        } else {
            game.seats.remove(seat.id)
            game.revision++
            game.seats.values.mapNotNull { it.connection }.forEach {
                it.send(CoopMessage.SeatDeparted(seat.id, seat.name))
            }
            broadcastLobby(game)
        }
    }

    private fun removeVoluntarySeat(game: Lobby, seat: Seat) {
        seat.credentialHash = hashCredential(randomToken())
        seat.connection = null
        game.runtime?.removeSeat(seat.id)
        game.seats.remove(seat.id)
        game.pendingOrders.entries.removeIf { it.value.seatId == seat.id }
        game.releaseVotes -= seat.id
        game.resumeVotes -= seat.id
        game.endVotes -= seat.id
        if (game.pauseOwner == seat.id) {
            game.pauseOwner = null
            game.runtime?.setHold(SimulationHold.TACTICAL, false)
        }
        if (game.ownerSeatId !in game.seats)
            game.ownerSeatId = game.seats.keys.minOrNull() ?: game.ownerSeatId
        game.revision++
        game.seats.values.mapNotNull { it.connection }.forEach {
            it.send(CoopMessage.SeatDeparted(seat.id, seat.name))
        }
        sendPauseState(game)
        broadcastLobby(game)
        refreshCampaignEligibility(game)
        broadcastBattleSnapshot(game)
        game.runtime?.let { persistCheckpointIfStable(game, it) }
    }

    private fun saveHostAndEndSession(peer: Peer, game: Lobby) {
        val directory = checkpointDirectory
        val file = directory?.resolve("${game.id}.coop.xml")
        val activeRuntime = game.runtime
        var saved = false
        if (file != null && activeRuntime != null && activeRuntime.isAtSafeBeacon()) {
            saved = try {
                java.nio.file.Files.createDirectories(directory)
                java.nio.file.Files.deleteIfExists(directory.resolve("${game.id}.ended"))
                CoopCheckpointStore(file, gameplayFingerprint).save(
                    activeRuntime,
                    game.id,
                    game.seats.values.map { CheckpointSeat(it.id, it.name, pingColourRgb = it.pingColourRgb) },
                    game.revision,
                    game.ownerSeatId,
                    game.encounterId,
                    game.nextCampaignBallotId,
                )
                true
            } catch (exception: Exception) {
                System.err.println("Could not save co-op checkpoint for ${game.id}: ${exception.message}")
                false
            }
        }
        // Away from a stable beacon the already committed checkpoint is the
        // save. This deliberately rolls back unsafe combat/event progress.
        if (!saved)
            saved = file != null && java.nio.file.Files.isRegularFile(file)
        if (!saved || file == null) {
            peer.send(CoopMessage.LeaveGameResult(false, false, "", "NO_COMMITTED_CHECKPOINT"))
            return
        }

        peer.send(CoopMessage.LeaveGameResult(true, true, game.id, "FLEET_SAVED"))
        game.seats.values.mapNotNull { it.connection }.distinct().forEach {
            if (it !== peer)
                it.sendAndClose(CoopMessage.SessionEnded("HOST_LEFT", game.id))
            it.seat = null
            it.lobbyId = null
        }
        peer.seat = null
        peer.lobbyId = null
        game.seats.clear()
        game.runtime = null
        game.storeTransactions = null
        lobbies.remove(game.id)
        game.closeWriter()
    }

    private fun restartGame(peer: Peer) {
        val game = lobbyFor(peer) ?: return
        if (peer.seat!!.id != game.ownerSeatId) {
            peer.send(CoopMessage.Error("NOT_LOBBY_OWNER", "Only the host can restart the fleet"))
            return
        }
        if (!game.started) {
            peer.send(CoopMessage.Error("NOT_STARTED", "The campaign has not started"))
            return
        }
        if (game.reconnectHold || game.reconnectVoteOpen || game.seats.values.any { it.connection == null }) {
            peer.send(CoopMessage.Error("RECONNECT_HOLD", "Every captain must be connected to restart"))
            return
        }
        val factory = runtimeFactory
        if (factory == null) {
            peer.send(CoopMessage.Error("RUNTIME_UNAVAILABLE", "This server cannot restart the campaign"))
            return
        }
        val newRuntime = try {
            factory.createFleet(
                game.id,
                game.seats.values.map { CoopSeatLoadout(it.id, it.shipBlueprintId) },
                game.difficulty,
            )
        } catch (exception: Exception) {
            peer.send(CoopMessage.Error("RESTART_FAILED", exception.message ?: "Could not restart game"))
            return
        }

        clearCheckpoint(game.id)
        game.runtime = newRuntime
        game.gameFinished = null
        game.storeTransactions = CoopStoreTransactions(newRuntime.game)
        game.encounterId++
        game.revision++
        game.pauseOwner = null
        game.reconnectHold = false
        game.reconnectVoteOpen = false
        game.releaseVotes.clear()
        game.resumeVotes.clear()
        game.endVotes.clear()
        game.pendingOrders.clear()
        game.campaignBallot = null
        game.campaignBallotKind = CampaignBallotKind.NAVIGATION
        game.campaignBallotRetreat = false
        game.campaignChoices = emptyList()
        game.nextCampaignBallotId = 1L
        game.lastEventRevisions.clear()
        game.lastEventOpenBySeat.clear()
        game.restoredFromCheckpoint = false
        game.rollbackNotice = null
        game.checkpointRevision = null
        game.seats.values.mapNotNull { it.connection }.forEach {
            it.send(CoopMessage.GameRestarted(game.id, game.encounterId, game.revision))
        }
        sendPauseState(game)
        broadcastCampaignEvent(game, newRuntime, force = true)
        broadcastLobby(game)
        broadcastFleetResources(game, newRuntime)
        broadcastBattleSnapshot(game)
        persistSessionStartCheckpoint(game, newRuntime)
    }

    private fun clearCheckpoint(gameId: String) {
        val directory = checkpointDirectory ?: return
        try {
            java.nio.file.Files.deleteIfExists(directory.resolve("$gameId.coop.xml"))
            java.nio.file.Files.deleteIfExists(directory.resolve("$gameId.ended"))
        } catch (exception: Exception) {
            System.err.println("Could not clear replaced co-op checkpoint for $gameId: ${exception.message}")
        }
    }

    private fun campaignVote(peer: Peer, message: CoopMessage.CampaignVote) {
        val game = lobbyFor(peer) ?: return
        if (game.reconnectHold || game.reconnectVoteOpen) {
            peer.send(CoopMessage.CampaignVoteResult(message.ballotId, false, "RECONNECT_HOLD", 0, null))
            return
        }
        val ballot = game.campaignBallot
        if (ballot == null || ballot.ballotId != message.ballotId) {
            peer.send(CoopMessage.CampaignVoteResult(message.ballotId, false, "NO_ACTIVE_BALLOT", 0, null))
            return
        }

        val result = ballot.vote(peer.seat!!.id, message.choiceId, message.expectedRevision)
        peer.send(
            CoopMessage.CampaignVoteResult(
                ballot.ballotId,
                result.accepted,
                result.reason,
                result.snapshot.revision,
                result.snapshot.resolvedChoiceId,
            ),
        )
        if (!result.accepted)
            return
        broadcastCampaignBallot(game)
        result.snapshot.resolvedChoiceId?.let {
            if (!game.campaignBallotRetreat)
                resolveCampaignBallot(game, it)
        }
    }

    private fun personalEventChoice(peer: Peer, message: CoopMessage.PersonalEventChoice) {
        val game = lobbyFor(peer) ?: return
        val seat = peer.seat!!
        val activeRuntime = game.runtime
        fun reject(reason: String, revision: Long? = null) {
            peer.send(
                CoopMessage.PersonalEventChoiceResult(
                    false,
                    reason,
                    revision ?: activeRuntime?.currentEventRevision() ?: 0,
                ),
            )
        }

        if (!game.started || activeRuntime == null) {
            reject("GAME_NOT_STARTED")
            return
        }
        if (game.reconnectHold || game.reconnectVoteOpen) {
            reject("RECONNECT_HOLD")
            return
        }
        if (!activeRuntime.isPersonalHeadlessEventActive()) {
            reject("NO_PERSONAL_EVENT")
            return
        }
        val current = activeRuntime.headlessEventState(seat.id)
        if (current == null) {
            reject("EVENT_CLOSED")
            return
        }
        if (message.expectedRevision != current.first) {
            reject("STALE_REVISION", current.first)
            return
        }
        if (!activeRuntime.choosePersonalHeadlessEventOption(seat.id, message.choiceId)) {
            reject("INVALID_CHOICE")
            return
        }

        game.revision++
        peer.send(CoopMessage.PersonalEventChoiceResult(true, "CHOICE_APPLIED", activeRuntime.currentEventRevision()))
        broadcastCampaignEvent(game, activeRuntime)
        broadcastFleetResources(game, activeRuntime)
        broadcastLobby(game)
        broadcastBattleSnapshot(game)
        persistCheckpointIfStable(game, activeRuntime)
    }

    private fun requestStoreInventory(peer: Peer) {
        val game = lobbyFor(peer) ?: return
        val activeRuntime = game.runtime
        if (!game.started || activeRuntime == null) {
            peer.send(CoopMessage.Error("GAME_NOT_STARTED", "The campaign has not started"))
            return
        }
        if (!activeRuntime.isAtSafeBeacon()) {
            peer.send(CoopMessage.Error("UNSAFE_BEACON", "Store inventory is only available at a safe beacon"))
            return
        }
        val state = activeRuntime.storeInventory(game.revision)
        if (state == null) {
            peer.send(CoopMessage.Error("NO_STORE", "There is no store at the current beacon"))
            return
        }
        peer.send(state)
    }

    private fun storePurchase(peer: Peer, message: CoopMessage.StorePurchase) {
        performStoreTransaction(peer, message.actionId, message.expectedRevision) { transactions, store, buyer ->
            transactions.purchase(store, buyer, message.kind, message.slot, message.itemId, message.units)
        }
    }

    private fun storeSell(peer: Peer, message: CoopMessage.StoreSell) {
        performStoreTransaction(peer, message.actionId, message.expectedRevision) { transactions, _, seller ->
            transactions.sell(seller, message.saleSlot, message.slot, message.itemId)
        }
    }

    private fun storeRepair(peer: Peer, message: CoopMessage.StoreRepair) {
        performStoreTransaction(peer, message.actionId, message.expectedRevision) { transactions, _, ship ->
            transactions.repair(ship, message.repairAll)
        }
    }

    private fun performStoreTransaction(
        peer: Peer,
        actionId: Long,
        expectedRevision: Long,
        operation: (CoopStoreTransactions, StoreData, Ship) -> StorePurchaseResult,
    ) {
        val game = lobbyFor(peer) ?: return
        val seat = peer.seat!!
        val activeRuntime = game.runtime
        if (!game.started || activeRuntime == null) {
            peer.send(CoopMessage.StoreTransactionResult(actionId, false, "GAME_NOT_STARTED", game.revision, 0))
            return
        }
        seat.transactionResults[actionId]?.let {
            peer.send(it)
            return
        }
        if (actionId <= seat.lastTransactionActionId) {
            peer.send(CoopMessage.StoreTransactionResult(actionId, false, "DUPLICATE_ACTION", game.revision, 0))
            return
        }
        seat.lastTransactionActionId = actionId
        val reason = when {
            game.reconnectHold || game.reconnectVoteOpen -> "RECONNECT_HOLD"
            game.campaignBallot != null && game.campaignBallotKind == CampaignBallotKind.EVENT -> "CAMPAIGN_HOLD"
            expectedRevision != game.revision -> "STALE_REVISION"
            !activeRuntime.isAtSafeBeacon() -> "UNSAFE_BEACON"
            else -> null
        }
        if (reason != null) {
            sendTransactionResult(seat, actionId, false, reason, game)
            return
        }
        val store = activeRuntime.storeAtCurrentBeacon()
        if (store == null) {
            sendTransactionResult(seat, actionId, false, "NO_STORE", game)
            return
        }
        val buyer = activeRuntime.shipForSeat(seat.id)
        if (buyer == null) {
            sendTransactionResult(seat, actionId, false, "INVALID_SEAT", game)
            return
        }
        val transactions = game.storeTransactions
        if (transactions == null) {
            sendTransactionResult(seat, actionId, false, "RUNTIME_UNAVAILABLE", game)
            return
        }
        val result = operation(transactions, store, buyer)
        if (result.accepted)
            game.revision++
        sendTransactionResult(seat, actionId, result.accepted, result.reason, game, result.totalCost)
        if (result.accepted) {
            broadcastStoreInventory(game, activeRuntime)
            broadcastFleetResources(game, activeRuntime)
            broadcastLobby(game)
            broadcastBattleSnapshot(game)
            persistCheckpointIfStable(game, activeRuntime)
        }
    }

    private fun fleetGift(peer: Peer, message: CoopMessage.FleetGift) {
        val game = lobbyFor(peer) ?: return
        val seat = peer.seat!!
        val activeRuntime = game.runtime
        if (!game.started || activeRuntime == null) {
            peer.send(CoopMessage.StoreTransactionResult(message.actionId, false, "GAME_NOT_STARTED", game.revision, 0))
            return
        }
        seat.transactionResults[message.actionId]?.let {
            peer.send(it)
            return
        }
        if (message.actionId <= seat.lastTransactionActionId) {
            peer.send(CoopMessage.StoreTransactionResult(message.actionId, false, "DUPLICATE_ACTION", game.revision, 0))
            return
        }
        seat.lastTransactionActionId = message.actionId
        val reason = when {
            game.reconnectHold || game.reconnectVoteOpen -> "RECONNECT_HOLD"
            game.campaignBallot != null && game.campaignBallotKind == CampaignBallotKind.EVENT -> "CAMPAIGN_HOLD"
            message.expectedRevision != game.revision -> "STALE_REVISION"
            else -> null
        }
        if (reason != null) {
            sendTransactionResult(seat, message.actionId, false, reason, game)
            return
        }
        val failure = activeRuntime.applyFleetGift(seat.id, message)
        if (failure != null) {
            sendTransactionResult(seat, message.actionId, false, failure, game)
            return
        }
        game.revision++
        sendTransactionResult(seat, message.actionId, true, "GIFT_SENT", game)
        broadcastFleetResources(game, activeRuntime)
        broadcastLobby(game)
        broadcastBattleSnapshot(game)
        persistCheckpointIfStable(game, activeRuntime)
    }

    private fun rearrangeEquipment(peer: Peer, message: CoopMessage.RearrangeEquipment) {
        val game = lobbyFor(peer) ?: return
        val seat = peer.seat!!
        val activeRuntime = game.runtime
        if (!game.started || activeRuntime == null)
            return
        val failure = activeRuntime.applyRearrangeEquipment(seat.id, message)
        if (failure != null) {
            System.err.println("[WARN] Rejected equipment rearrangement from seat ${seat.id}: $failure")
            return
        }
        game.revision++
        broadcastBattleSnapshot(game)
        persistCheckpointIfStable(game, activeRuntime)
    }

    private fun sendTransactionResult(
        seat: Seat,
        actionId: Long,
        accepted: Boolean,
        reason: String,
        game: Lobby,
        totalCost: Int = 0,
    ) {
        val result = CoopMessage.StoreTransactionResult(actionId, accepted, reason, game.revision, totalCost)
        seat.transactionResults[actionId] = result
        while (seat.transactionResults.size > 32)
            seat.transactionResults.remove(seat.transactionResults.keys.first())
        seat.connection?.send(result)
    }

    private fun broadcastFleetResources(game: Lobby, activeRuntime: HeadlessBattleRuntime) {
        val counts = activeRuntime.resourceCounts()
        game.lastBroadcastResources = counts
        val state = CoopMessage.FleetResourcesState(game.revision, counts.values.toList())
        game.seats.values.mapNotNull { it.connection }.forEach { it.send(state) }
    }

    private fun broadcastStoreInventory(game: Lobby, activeRuntime: HeadlessBattleRuntime) {
        val state = activeRuntime.storeInventory(game.revision) ?: CoopMessage.StoreInventoryState(
            "none",
            game.revision,
            emptyMap(),
            emptyMap(),
            emptyMap(),
        )
        game.seats.values.mapNotNull { it.connection }.forEach { it.send(state) }
    }

    /**
     * A new campaign has no earlier stable checkpoint. Persist the state captured
     * before its opening event so host-save rollback can return to that boundary.
     */
    private fun persistSessionStartCheckpoint(game: Lobby, activeRuntime: HeadlessBattleRuntime) {
        val directory = checkpointDirectory ?: return
        if (!game.started || game.ended)
            return
        val store = CoopCheckpointStore(directory.resolve("${game.id}.coop.xml"), gameplayFingerprint)
        try {
            if (activeRuntime.initialCheckpointDocument != null && activeRuntime.initialCheckpointEventSeed != null) {
                store.saveInitial(
                    activeRuntime,
                    game.id,
                    game.seats.values.map { CheckpointSeat(it.id, it.name, pingColourRgb = it.pingColourRgb) },
                    game.revision,
                    game.ownerSeatId,
                    game.encounterId,
                    game.nextCampaignBallotId,
                )
            } else {
                persistCheckpointIfStable(game, activeRuntime)
            }
        } catch (exception: Exception) {
            System.err.println("Could not save initial co-op checkpoint for ${game.id}: ${exception.message}")
        }
    }

    private fun persistCheckpointIfStable(game: Lobby, activeRuntime: HeadlessBattleRuntime) {
        val directory = checkpointDirectory ?: return
        if (!game.started || game.ended || game.reconnectHold || game.reconnectVoteOpen ||
            game.pauseOwner != null || game.campaignBallot != null ||
            activeRuntime.hasActiveHeadlessEvent() || !activeRuntime.isAtSafeBeacon())
            return
        try {
            CoopCheckpointStore(directory.resolve("${game.id}.coop.xml"), gameplayFingerprint).save(
                activeRuntime,
                game.id,
                game.seats.values.map { CheckpointSeat(it.id, it.name, pingColourRgb = it.pingColourRgb) },
                game.revision,
                game.ownerSeatId,
                game.encounterId,
                game.nextCampaignBallotId,
            )
        } catch (exception: Exception) {
            System.err.println("Could not save co-op checkpoint for ${game.id}: ${exception.message}")
        }
    }

    private fun refreshCampaignEligibility(game: Lobby) {
        val ballot = game.campaignBallot ?: return
        val activeRuntime = game.runtime ?: return
        val eligible = game.seats.values
            .filter { it.connection != null && it.id in activeRuntime.survivingSeatIds() }
            .map { it.id }
            .toSet()
        if (eligible.isEmpty())
            return
        val before = ballot.snapshot()
        val after = ballot.updateEligibleSeats(eligible)
        if (after != before) {
            broadcastCampaignBallot(game)
            after.resolvedChoiceId?.let {
                if (!game.campaignBallotRetreat)
                    resolveCampaignBallot(game, it)
            }
        }
    }

    private fun openCampaignBallot(game: Lobby, activeRuntime: HeadlessBattleRuntime) {
        if (game.campaignBallot != null || game.reconnectHold || game.reconnectVoteOpen || game.pauseOwner != null)
            return

        val retreat = activeRuntime.hasHostileBattle()
        val choices = if (retreat) {
            activeRuntime.retreatChoices()
        } else {
            if (!activeRuntime.canOpenCampaignBallot())
                return
            activeRuntime.campaignChoices()
        }
        if (choices.isEmpty())
            return
        beginCampaignBallot(game, activeRuntime, CampaignBallotKind.NAVIGATION, choices, retreat)
    }

    private fun openEventBallot(game: Lobby, activeRuntime: HeadlessBattleRuntime) {
        if ((game.campaignBallot != null && game.campaignBallotKind == CampaignBallotKind.EVENT) ||
            game.reconnectHold || game.reconnectVoteOpen || game.pauseOwner != null)
            return
        val (_, event) = activeRuntime.headlessEventState() ?: return
        val choices = event.choices.filter { it.enabled }.map {
            CampaignChoice(it.choiceId, it.text, 0, 0)
        }
        if (choices.isEmpty())
            return
        beginCampaignBallot(game, activeRuntime, CampaignBallotKind.EVENT, choices)
    }

    private fun beginCampaignBallot(
        game: Lobby,
        activeRuntime: HeadlessBattleRuntime,
        kind: CampaignBallotKind,
        choices: List<CampaignChoice>,
        retreat: Boolean = false,
    ) {
        val survivingSeats = activeRuntime.survivingSeatIds()
        val eligible = game.seats.values.filter { it.connection != null && it.id in survivingSeats }
            .map { it.id }.toSet()
        if (eligible.isEmpty())
            return

        val ballotId = game.nextCampaignBallotId++
        val now = System.currentTimeMillis()
        game.campaignChoices = choices
        game.campaignBallot = CampaignBallot(
            ballotId,
            eligible,
            choices.map { it.choiceId },
            now,
            campaignBallotTimeoutMillis,
            allVotesRequired = true,
            unanimous = retreat,
        )
        game.campaignBallotKind = kind
        game.campaignBallotRetreat = retreat
        if (kind == CampaignBallotKind.EVENT)
            activeRuntime.setHold(SimulationHold.EVENT, true)
        game.revision++
        broadcastCampaignEvent(game, activeRuntime)
        broadcastCampaignBallot(game)
        broadcastLobby(game)
    }

    private fun resolveCampaignBallot(game: Lobby, choiceId: String) {
        val ballot = game.campaignBallot ?: return
        if (ballot.snapshot().resolvedChoiceId != choiceId || game.reconnectHold || game.reconnectVoteOpen)
            return
        val activeRuntime = game.runtime ?: return
        val kind = game.campaignBallotKind
        val committed = when (kind) {
            CampaignBallotKind.NAVIGATION -> if (game.campaignBallotRetreat)
                activeRuntime.commitRetreatChoice(choiceId)
            else
                activeRuntime.commitCampaignChoice(choiceId)
            CampaignBallotKind.EVENT -> activeRuntime.chooseHeadlessEventOption(choiceId)
        }
        if (!committed) {
            if (kind == CampaignBallotKind.NAVIGATION)
                activeRuntime.setHold(SimulationHold.CAMPAIGN, false)
            game.campaignBallot = null
            game.campaignBallotRetreat = false
            game.campaignChoices = emptyList()
            game.revision++
            broadcastCampaignEvent(game, activeRuntime)
            broadcastLobby(game)
            broadcastBattleSnapshot(game)
            return
        }

        broadcastCampaignBallot(game)
        game.campaignBallot = null
        game.campaignBallotRetreat = false
        game.campaignChoices = emptyList()
        if (!activeRuntime.navigationJumpVisualActive)
            game.encounterId++
        game.revision++
        if (kind == CampaignBallotKind.NAVIGATION)
            activeRuntime.setHold(SimulationHold.CAMPAIGN, false)
        broadcastCampaignEvent(game, activeRuntime)
        broadcastStoreInventory(game, activeRuntime)
        broadcastFleetResources(game, activeRuntime)
        broadcastLobby(game)
        broadcastBattleSnapshot(game)
        persistCheckpointIfStable(game, activeRuntime)
    }

    private fun broadcastCampaignBallot(game: Lobby) {
        val ballot = game.campaignBallot ?: return
        val state = ballot.snapshot()
        val message = CoopMessage.CampaignBallotState(
            state.ballotId,
            game.campaignBallotKind,
            state.revision,
            state.eligibleSeatIds.sorted(),
            game.campaignChoices,
            state.votes,
            state.resolvedChoiceId,
            state.deadlineMillis,
        )
        game.seats.values.mapNotNull { it.connection }.forEach { it.send(message) }
    }

    private fun broadcastCampaignEvent(
        game: Lobby,
        activeRuntime: HeadlessBattleRuntime,
        force: Boolean = false,
    ) {
        val personal = activeRuntime.isPersonalHeadlessEventActive()
        for (seat in game.seats.values) {
            val current = activeRuntime.headlessEventState(seat.id)
            val wasOpen = game.lastEventOpenBySeat[seat.id] == true
            val lastRevision = game.lastEventRevisions[seat.id] ?: -1L
            val revision: Long
            if (current != null) {
                if (!force && wasOpen && lastRevision == current.first)
                    continue
                revision = current.first
                game.lastEventOpenBySeat[seat.id] = true
                game.lastEventRevisions[seat.id] = revision
            } else {
                if (!force && !wasOpen)
                    continue
                revision = activeRuntime.currentEventRevision()
                game.lastEventOpenBySeat[seat.id] = false
                game.lastEventRevisions[seat.id] = revision
            }

            val connection = seat.connection ?: continue
            val presentation = if (current != null) {
                val event = current.second
                CampaignEventPresentation(
                    true,
                    revision,
                    event.eventId,
                    event.text,
                    event.extraText,
                    event.rewards.toProtocol(seat.id),
                    event.choices.map { choice ->
                        EventChoicePresentation(
                            choice.choiceId,
                            choice.text,
                            choice.blue,
                            choice.enabled,
                            choice.rewards.toProtocol(seat.id),
                        )
                    },
                    perPlayer = personal,
                )
            } else {
                CampaignEventPresentation(false, revision, "", "", "", null, emptyList())
            }
            connection.send(CoopMessage.CampaignEventState(presentation))
        }
    }

    private fun xyz.znix.xftl.game.EventRewardSnapshot.toProtocol(seatId: Int) = EventRewardSummary(
        resources["FUEL"] ?: 0,
        resources["MISSILES"] ?: 0,
        resources["DRONES"] ?: 0,
        resources["SCRAP"] ?: 0,
        itemIdsBySeat[seatId] ?: itemIds,
        crew.map { EventCrewReward(it.first, it.second) },
        lostCrewNames,
        intruders.map { EventCrewReward(it.first, it.second) },
        damage.map { (amount, system, effects) ->
            EventDamageReward(amount, system, effects.first, effects.second)
        },
        upgrades.map { (system, amount) -> EventSystemUpgradeReward(system, amount) },
        pursuitChange,
    )

    private fun reconnect(peer: Peer, message: CoopMessage.Reconnect) {
        if (peer.seat != null) {
            peer.send(CoopMessage.Error("ALREADY_SEATED", "Connection already owns a seat"))
            return
        }
        val game = lobbies[message.gameId]
        val seat = game?.takeIf { it.id == message.gameId }?.seats?.get(message.seatId)
        if (game == null || seat == null || seat.connection != null ||
            seat.reconnectDeadline <= System.currentTimeMillis() ||
            !constantTimeEquals(seat.credentialHash, hashCredential(message.credential))
        ) {
            peer.send(CoopMessage.Error("RECONNECT_REJECTED", "Seat is unavailable or credentials are invalid"))
            return
        }
        val newCredential = randomToken()
        seat.credentialHash = hashCredential(newCredential)
        seat.connection = peer
        seat.reconnectDeadline = 0
        peer.seat = seat
        peer.lobbyId = game.id
        game.reconnectHold = game.seats.values.any { it.connection == null && it.reconnectDeadline > 0 }
        if (!game.reconnectHold) {
            game.reconnectVoteOpen = false
            game.resumeVotes.clear()
            game.endVotes.clear()
        }
        game.runtime?.setHold(SimulationHold.RECONNECT, game.reconnectHold)
        game.revision++
        peer.send(CoopMessage.SeatReclaimed(game.id, seat.id, newCredential))
        peer.send(CoopMessage.GameStarted(game.id))
        game.gameFinished?.let(peer::send)
        sendPauseState(game)
        broadcastLobby(game)
        refreshCampaignEligibility(game)
        game.runtime?.let {
            broadcastCampaignEvent(game, it, force = true)
            broadcastBattleSnapshot(game)
        }
        if (game.campaignBallot != null)
            broadcastCampaignBallot(game)
        drainPendingOrders(game)
    }

    private fun requestPause(peer: Peer) {
        val game = lobbyFor(peer) ?: return
        if (!game.started) {
            peer.send(CoopMessage.Error("NOT_STARTED", "Tactical pause is only available after start"))
            return
        }
        if (game.reconnectHold) {
            peer.send(CoopMessage.Error("RECONNECT_HOLD", "A disconnected seat is holding the session"))
            return
        }
        if (game.runtime?.game?.isFinished == true) {
            peer.send(CoopMessage.Error("GAME_FINISHED", "Tactical pause is unavailable after the campaign ends"))
            return
        }
        if (game.runtime?.hasActiveHeadlessEvent() == true) {
            peer.send(CoopMessage.Error("EVENT_HOLD", "Tactical pause is unavailable during an event"))
            return
        }
        if (game.pauseOwner == null) {
            game.pauseOwner = peer.seat!!.id
            game.releaseVotes.clear()
            game.revision++
            game.runtime?.setHold(SimulationHold.TACTICAL, true)
        }
        sendPauseState(game)
    }

    private fun releasePause(peer: Peer) {
        val game = lobbyFor(peer) ?: return
        if (game.pauseOwner == peer.seat!!.id) {
            game.pauseOwner = null
            game.releaseVotes.clear()
            game.revision++
            game.runtime?.setHold(SimulationHold.TACTICAL, false)
            sendPauseState(game)
            drainPendingOrders(game)
        } else {
            peer.send(CoopMessage.Error("NOT_PAUSE_OWNER", "Only the pause owner can release directly"))
        }
    }

    private fun votePause(peer: Peer, release: Boolean) {
        val game = lobbyFor(peer) ?: return
        if (game.pauseOwner == null) {
            peer.send(CoopMessage.Error("NOT_PAUSED", "There is no tactical pause to vote on"))
            return
        }
        val seatId = peer.seat!!.id
        val ownerIsConnected = game.seats[game.pauseOwner]?.connection != null
        if (seatId != game.pauseOwner && ownerIsConnected) {
            peer.send(CoopMessage.Error("PAUSE_OWNER_CONNECTED", "The pause owner is still connected"))
            return
        }
        if (release)
            game.releaseVotes += seatId
        else
            game.releaseVotes -= seatId
        val eligible = game.seats.values.count { it.connection != null }
        if (game.releaseVotes.size > eligible / 2) {
            game.pauseOwner = null
            game.releaseVotes.clear()
            game.revision++
            game.runtime?.setHold(SimulationHold.TACTICAL, false)
        }
        sendPauseState(game)
        if (game.pauseOwner == null)
            drainPendingOrders(game)
    }

    private fun voteReconnect(peer: Peer, resume: Boolean) {
        val game = lobbyFor(peer) ?: return
        if (!game.reconnectVoteOpen || !game.reconnectHold) {
            peer.send(CoopMessage.Error("NO_RECONNECT_VOTE", "No reconnect-timeout vote is open"))
            return
        }
        val seatId = peer.seat!!.id
        if (resume) {
            game.endVotes -= seatId
            game.resumeVotes += seatId
        } else {
            game.resumeVotes -= seatId
            game.endVotes += seatId
        }

        val eligible = game.seats.values.filter { it.connection != null }.map { it.id }
        val majority = eligible.size / 2
        var resolved = false
        when {
            game.resumeVotes.size > majority -> {
                val departed = game.seats.values.filter { it.connection == null }.toList()
                departed.forEach { seat ->
                    game.runtime?.removeSeat(seat.id)
                    game.seats.remove(seat.id)
                    game.pendingOrders.entries.removeIf { it.value.seatId == seat.id }
                }
                if (game.ownerSeatId !in game.seats)
                    game.ownerSeatId = game.seats.keys.minOrNull() ?: game.ownerSeatId
                game.reconnectHold = false
                game.reconnectVoteOpen = false
                game.revision++
                game.runtime?.setHold(SimulationHold.RECONNECT, false)
                resolved = true
            }
            game.endVotes.size > majority -> {
                game.ended = true
                game.reconnectHold = false
                game.reconnectVoteOpen = false
                game.revision++
                game.runtime?.setHold(SimulationHold.RECONNECT, false)
                resolved = true
            }
        }
        broadcastReconnectVote(game)
        sendPauseState(game)
        broadcastLobby(game)
        if (resolved && !game.ended)
            refreshCampaignEligibility(game)
        if (resolved) {
            drainPendingOrders(game)
            if (!game.ended)
                broadcastBattleSnapshot(game)
            else {
                markCheckpointEnded(game)
                game.seats.values.mapNotNull { it.connection }.forEach {
                    it.send(CoopMessage.Error("SESSION_ENDED", "The captains ended this campaign"))
                    it.seat = null
                    it.lobbyId = null
                }
                game.seats.clear()
                game.runtime = null
                game.storeTransactions = null
                lobbies.remove(game.id)
                game.closeWriter()
            }
            if (!game.ended)
                game.runtime?.let { persistCheckpointIfStable(game, it) }
        }
    }

    private fun markCheckpointEnded(game: Lobby) {
        val directory = checkpointDirectory ?: return
        try {
            java.nio.file.Files.createDirectories(directory)
            java.nio.file.Files.writeString(directory.resolve("${game.id}.ended"), "ended\n")
        } catch (exception: Exception) {
            System.err.println("Could not mark co-op checkpoint ended for ${game.id}: ${exception.message}")
        }
    }

    private fun ping(peer: Peer, message: CoopMessage.Ping) {
        val game = lobbyFor(peer) ?: return
        if (!game.started || game.ended)
            return
        val seat = peer.seat!!
        val ping = CoopMessage.PlayerPing(seat.id, seat.name, message.surface, message.x, message.y, seat.pingColourRgb)
        game.seats.values.mapNotNull { it.connection }.forEach { it.send(ping) }
    }

    private fun setPingColour(peer: Peer, message: CoopMessage.SetPingColour) {
        val game = lobbyFor(peer) ?: return
        val seat = peer.seat!!
        if (seat.pingColourRgb == message.colourRgb)
            return
        seat.pingColourRgb = message.colourRgb
        val update = CoopMessage.PlayerColour(seat.id, seat.pingColourRgb)
        game.seats.values.mapNotNull { it.connection }.forEach { it.send(update) }
    }

    private fun command(peer: Peer, message: CoopMessage.Command) {
        val game = lobbyFor(peer) ?: return
        val seat = peer.seat!!
        if (game.ended) {
            peer.send(CoopMessage.CommandResult(message.commandId, false, 0, game.revision, "SESSION_ENDED"))
            return
        }
        if (!game.started) {
            peer.send(CoopMessage.CommandResult(message.commandId, false, 0, game.revision, "NOT_STARTED"))
            return
        }
        val previous = seat.commandResults[message.commandId]
        if (previous != null) {
            peer.send(previous)
            return
        }
        if (message.commandId <= seat.lastCommandId) {
            peer.send(CoopMessage.CommandResult(message.commandId, false, 0, game.revision, "STALE_COMMAND_ID"))
            return
        }
        if (message.commandId <= 0) {
            val result = CoopMessage.CommandResult(message.commandId, false, 0, game.revision, "INVALID_COMMAND_ID")
            rememberResult(seat, result)
            peer.send(result)
            return
        }
        if (message.expectedRevision != game.revision) {
            val result = CoopMessage.CommandResult(message.commandId, false, 0, game.revision, "STALE_REVISION")
            rememberResult(seat, result)
            peer.send(result)
            return
        }
        if (message.encounterId != game.encounterId) {
            val result = CoopMessage.CommandResult(message.commandId, false, 0, game.revision, "STALE_ENCOUNTER")
            rememberResult(seat, result)
            peer.send(result)
            return
        }
        if ((game.campaignBallot != null && game.campaignBallotKind == CampaignBallotKind.EVENT) ||
            game.runtime?.hasActiveHeadlessEvent() == true
        ) {
            val result = CoopMessage.CommandResult(message.commandId, false, 0, game.revision, "CAMPAIGN_BALLOT_OPEN")
            rememberResult(seat, result)
            peer.send(result)
            return
        }
        val gameplayHeld = game.pauseOwner != null || game.reconnectHold
        val weaponTargetCancellation = message.kind == CoopCommandKind.CANCEL_ORDER &&
                (message.value == CoopCommandKind.TARGET_ENEMY.ordinal.toLong() ||
                    message.value == CoopCommandKind.TARGET_BEAM.ordinal.toLong())
        val immediateHeldOrder = message.kind == CoopCommandKind.TARGET_ENEMY ||
                message.kind == CoopCommandKind.TARGET_BEAM ||
                weaponTargetCancellation ||
                message.kind == CoopCommandKind.TARGET_MIND_CONTROL ||
                message.kind == CoopCommandKind.TARGET_HACKING ||
                message.kind == CoopCommandKind.ACTIVATE_HACKING ||
                message.kind == CoopCommandKind.ACTIVATE_LOCKDOWN ||
                message.kind == CoopCommandKind.ACTIVATE_BATTERY ||
                message.kind == CoopCommandKind.MOVE_CREW ||
                message.kind == CoopCommandKind.SET_SYSTEM_POWER ||
                message.kind == CoopCommandKind.SET_WEAPON_POWER ||
                message.kind == CoopCommandKind.SET_WEAPON_AUTO_FIRE ||
                message.kind == CoopCommandKind.SET_DOOR_OPEN ||
                message.kind == CoopCommandKind.SET_DRONE_POWER ||
                isShipUpgradeCommand(message.kind)
        val result = if (gameplayHeld && !immediateHeldOrder)
            queueOrder(game, seat, message)
        else
            executeCommand(game, seat, message)
        rememberResult(seat, result)
        peer.send(result)
        if (gameplayHeld && result.accepted && immediateHeldOrder && !isShipUpgradeCommand(message.kind))
            broadcastBattleSnapshot(game)
    }

    private fun isShipUpgradeCommand(kind: CoopCommandKind): Boolean =
        kind == CoopCommandKind.UPGRADE_SYSTEM ||
                kind == CoopCommandKind.UPGRADE_REACTOR ||
                kind == CoopCommandKind.UNDO_SYSTEM_UPGRADE ||
                kind == CoopCommandKind.UNDO_REACTOR_UPGRADE ||
                kind == CoopCommandKind.COMMIT_UPGRADES

    private fun queueOrder(game: Lobby, seat: Seat, command: CoopMessage.Command): CoopMessage.CommandResult {
        if (command.kind == CoopCommandKind.CANCEL_ORDER) {
            val kind = command.value
                .takeIf { it in 0..CoopCommandKind.entries.lastIndex.toLong() }
                ?.toInt()
                ?.let(CoopCommandKind.entries::getOrNull)
                ?.takeUnless { it == CoopCommandKind.CANCEL_ORDER }
                ?: return CoopMessage.CommandResult(command.commandId, false, 0, game.revision, "INVALID_ORDER_KIND")
            val key = OrderKey(seat.id, command.encounterId, kind, command.entityId)
            val pending = game.pendingOrders.remove(key)
            if (pending != null)
                completePending(game, pending, accepted = false, reason = "CANCELLED")
            return CoopMessage.CommandResult(
                command.commandId,
                true,
                0,
                game.revision,
                if (pending == null) "NO_PENDING_ORDER" else "CANCELLED",
            )
        }

        val key = OrderKey(seat.id, command.encounterId, command.kind, command.entityId)
        val replaced = game.pendingOrders.remove(key)
        if (replaced != null)
            completePending(game, replaced, accepted = false, reason = "REPLACED")
        if (game.pendingOrders.size >= pendingOrderCapacity)
            return CoopMessage.CommandResult(command.commandId, false, 0, game.revision, "PENDING_QUEUE_FULL")

        game.pendingOrders[key] = PendingOrder(seat.id, command)
        return CoopMessage.CommandResult(command.commandId, true, 0, game.revision, "QUEUED_PAUSED")
    }

    private fun drainPendingOrders(game: Lobby) {
        if (game.pauseOwner != null || game.reconnectHold || game.ended)
            return
        val pending = game.pendingOrders.values.toList()
        game.pendingOrders.clear()
        for (order in pending) {
            val seat = game.seats[order.seatId] ?: continue
            val result = if (order.command.encounterId != game.encounterId) {
                CoopMessage.CommandResult(order.command.commandId, false, 0, game.revision, "STALE_ENCOUNTER")
            } else {
                executeCommand(game, seat, order.command.copy(expectedRevision = game.revision))
            }
            rememberResult(seat, result)
            seat.connection?.send(result)
        }
    }

    private fun completePending(
        game: Lobby,
        pending: PendingOrder,
        accepted: Boolean,
        reason: String,
    ) {
        val seat = game.seats[pending.seatId] ?: return
        val result = CoopMessage.CommandResult(
            pending.command.commandId, accepted, 0, game.revision, reason
        )
        rememberResult(seat, result)
        seat.connection?.send(result)
    }

    private fun executeCommand(
        game: Lobby,
        seat: Seat,
        command: CoopMessage.Command,
    ): CoopMessage.CommandResult = try {
        val handled = game.runtime?.handleCommand(seat.id, command)
            ?: commandHandler.handle(game.id, seat.id, command)
        when {
            handled.commandId != command.commandId ->
                CoopMessage.CommandResult(command.commandId, false, 0, game.revision, "INVALID_HANDLER_RESULT")
            handled.accepted && handled.revision < game.revision ->
                CoopMessage.CommandResult(command.commandId, false, 0, game.revision, "INVALID_HANDLER_RESULT")
            else -> {
                if (handled.accepted) {
                    game.revision = handled.revision
                    if (isShipUpgradeCommand(command.kind)) {
                        game.runtime?.let { runtime ->
                            if (command.kind != CoopCommandKind.COMMIT_UPGRADES)
                                broadcastFleetResources(game, runtime)
                            broadcastBattleSnapshot(game)
                        }
                    }
                }
                handled.copy(revision = game.revision)
            }
        }
    } catch (exception: Exception) {
        CoopMessage.CommandResult(command.commandId, false, 0, game.revision, "COMMAND_HANDLER_ERROR")
    }

    private fun rememberResult(seat: Seat, result: CoopMessage.CommandResult) {
        seat.commandResults[result.commandId] = result
        seat.lastCommandId = maxOf(seat.lastCommandId, result.commandId)
        while (seat.commandResults.size > commandHistorySize) {
            val oldest = seat.commandResults.keys.first()
            seat.commandResults.remove(oldest)
        }
    }

    private fun lobbyFor(peer: Peer): Lobby? {
        val game = peer.lobbyId?.let(lobbies::get)
        if (game == null || peer.seat == null || !ownsSeat(peer)) {
            peer.send(CoopMessage.Error("NOT_SEATED", "Connection does not own a lobby seat"))
            return null
        }
        return game
    }

    private fun ownsSeat(peer: Peer): Boolean = peer.seat?.connection === peer

    private fun broadcastLobby(game: Lobby) {
        val state = CoopMessage.LobbyState(
            game.id,
            game.started,
            game.ownerSeatId,
            game.revision,
            game.seats.values.map {
                LobbySeat(it.id, it.name, it.connection != null, it.shipBlueprintId, it.ready, it.pingColourRgb)
            },
            game.difficulty,
        )
        game.seats.values.mapNotNull { it.connection }.forEach { it.send(state) }
    }

    private fun sendPauseState(game: Lobby) {
        val state = CoopMessage.PauseState(game.pauseOwner != null, game.pauseOwner, game.reconnectHold, game.revision)
        game.seats.values.mapNotNull { it.connection }.forEach { it.send(state) }
    }

    private fun broadcastReconnectVote(game: Lobby) {
        val eligible = game.seats.values.filter { it.connection != null }.map { it.id }.sorted()
        val state = CoopMessage.ReconnectVoteState(
            eligible,
            game.resumeVotes.size,
            game.endVotes.size,
            !game.reconnectVoteOpen,
            game.ended,
            game.revision,
        )
        game.seats.values.mapNotNull { it.connection }.forEach { it.send(state) }
    }

    private fun expireReconnects() {
        val now = System.currentTimeMillis()
        lobbies.values.forEach { game ->
            game.submit {
                if (!game.started || !game.reconnectHold)
                    return@submit
                val disconnected = game.seats.values.filter { it.connection == null }
                if (disconnected.none { it.reconnectDeadline in 1..now })
                    return@submit
                if (game.seats.values.none { it.connection != null }) {
                    if (disconnected.all { it.reconnectDeadline in 1..now })
                        endAbandonedSession(game)
                    return@submit
                }
                if (game.reconnectVoteOpen)
                    return@submit
                game.reconnectVoteOpen = true
                game.resumeVotes.clear()
                game.endVotes.clear()
                broadcastReconnectVote(game)
            }
        }
    }

    private fun endAbandonedSession(game: Lobby) {
        game.ended = true
        game.reconnectHold = false
        game.reconnectVoteOpen = false
        markCheckpointEnded(game)
        game.seats.clear()
        game.runtime = null
        game.storeTransactions = null
        lobbies.remove(game.id)
        game.closeWriter()
    }

    private fun disconnect(peer: Peer) {
        val seat = peer.seat ?: return
        if (seat.connection !== peer)
            return
        val game = peer.lobbyId?.let(lobbies::get) ?: return
        seat.connection = null
        if (!game.started) {
            if (seat.id == game.ownerSeatId) {
                lobbies.remove(game.id)
                game.seats.values.mapNotNull { it.connection }.forEach {
                    it.seat = null
                    it.lobbyId = null
                    it.send(CoopMessage.Error("LOBBY_CLOSED", "The host disconnected before the game started"))
                }
                game.closeWriter()
            } else {
                game.seats.remove(seat.id)
                game.revision++
                broadcastLobby(game)
            }
            return
        }
        seat.reconnectDeadline = System.currentTimeMillis() + reconnectGraceMillis
        game.reconnectHold = true
        game.runtime?.setHold(SimulationHold.RECONNECT, true)
        game.releaseVotes.clear()
        game.resumeVotes.clear()
        game.endVotes.clear()
        game.revision++
        val notice = CoopMessage.SeatReserved(seat.id, seat.reconnectDeadline)
        game.seats.values.mapNotNull { it.connection }.forEach { it.send(notice) }
        sendPauseState(game)
        if (game.reconnectVoteOpen)
            broadcastReconnectVote(game)
        broadcastLobby(game)
    }

    private fun submitState(action: () -> Unit): Boolean {
        if (!running.get())
            return false
        return try {
            stateWriter.execute(action)
            true
        } catch (_: RejectedExecutionException) {
            false
        }
    }

    private fun submitPeerState(peer: Peer, message: CoopMessage?, action: () -> Unit): Boolean {
        val game = peer.lobbyId?.let(lobbies::get) ?: when (message) {
            is CoopMessage.JoinLobby -> lobbies.values.firstOrNull {
                constantTimeEquals(it.inviteCode, message.inviteCode)
            }
            is CoopMessage.Reconnect -> lobbies[message.gameId]
            is CoopMessage.RestoreSeatClaim -> lobbies[message.gameId]
            else -> null
        }
        return if (game == null) submitState(action) else game.submit(action)
    }

    private fun advanceRuntime() {
        val now = System.nanoTime()
        lobbies.values.forEach { game ->
            if (!game.tickQueued.compareAndSet(false, true))
                return@forEach
            val accepted = game.submit {
                try {
                val elapsed = (now - game.lastRuntimeNanos).coerceAtLeast(0L) / 1_000_000_000.0
                game.lastRuntimeNanos = now
                val activeRuntime = game.runtime ?: return@submit
                if (!game.started || game.ended)
                    return@submit
                broadcastGameFinishedIfNeeded(game, activeRuntime)
                val advanced = activeRuntime.advance(elapsed)
                val navigationJumpCompleted = activeRuntime.consumeNavigationJumpCompleted()
                val jumpArrivalCompleted = activeRuntime.consumeJumpArrivalCompleted()
                if (navigationJumpCompleted) {
                    game.encounterId++
                    game.revision++
                    broadcastStoreInventory(game, activeRuntime)
                    broadcastFleetResources(game, activeRuntime)
                    broadcastLobby(game)
                }
                val musicChanged = activeRuntime.consumeMusicTrackChanged()
                activeRuntime.drainJumpedShipIds().forEach { shipId ->
                    val message = CoopMessage.ShipJumpedAway(game.encounterId, shipId)
                    game.seats.values.mapNotNull { it.connection }.forEach { it.send(message) }
                }
                val snapshotRequired = musicChanged || navigationJumpCompleted || jumpArrivalCompleted
                // Commands can consume drone parts between simulation steps, so compare
                // with the last broadcast rather than only across advance().
                if (activeRuntime.resourceCounts() != game.lastBroadcastResources)
                    broadcastFleetResources(game, activeRuntime)
                if (advanced > 0) {
                    if (activeRuntime.tick % 4L == 0L || snapshotRequired)
                        broadcastBattleSnapshot(game)
                } else if (snapshotRequired) {
                    broadcastBattleSnapshot(game)
                }
                if (navigationJumpCompleted)
                    persistCheckpointIfStable(game, activeRuntime)
                broadcastGameFinishedIfNeeded(game, activeRuntime)
                advanceCampaign(game, activeRuntime, advanced > 0)
                } finally {
                    game.tickQueued.set(false)
                }
            }
            if (!accepted)
                game.tickQueued.set(false)
        }
    }

    private fun advanceCampaign(game: Lobby, activeRuntime: HeadlessBattleRuntime, simulationAdvanced: Boolean) {
        if (game.campaignBallotRetreat && !activeRuntime.hasHostileBattle()) {
            game.campaignBallot = null
            game.campaignBallotRetreat = false
            game.campaignChoices = emptyList()
            game.revision++
        }
        broadcastCampaignEvent(game, activeRuntime)
        if (activeRuntime.hasActiveHeadlessEvent()) {
            if (!activeRuntime.isPersonalHeadlessEventActive()) {
                val ballot = game.campaignBallot
                if (ballot == null || game.campaignBallotKind != CampaignBallotKind.EVENT) {
                    openEventBallot(game, activeRuntime)
                } else {
                    advanceCampaignBallot(game, ballot, simulationAdvanced)
                }
            }
            return
        }
        val ballot = game.campaignBallot
        if (ballot == null) {
            openCampaignBallot(game, activeRuntime)
            return
        }
        advanceCampaignBallot(game, ballot, simulationAdvanced)
    }

    private fun advanceCampaignBallot(game: Lobby, ballot: CampaignBallot, simulationAdvanced: Boolean) {
        if (game.reconnectHold || game.reconnectVoteOpen)
            return

        val resolved = ballot.snapshot().resolvedChoiceId
        if (resolved != null) {
            if (!game.campaignBallotRetreat || simulationAdvanced)
                resolveCampaignBallot(game, resolved)
        } else if (ballot.reopenAfterTimeout(System.currentTimeMillis())) {
            broadcastCampaignBallot(game)
        }
    }

    private fun broadcastGameFinishedIfNeeded(game: Lobby, activeRuntime: HeadlessBattleRuntime) {
        if (game.gameFinished != null || !activeRuntime.game.isFinished)
            return
        val outcome = when (activeRuntime.game.finishedOutcome) {
            GameOverWindow.Outcome.WIN -> CoopGameOutcome.VICTORY
            GameOverWindow.Outcome.LOOSE_HULL -> CoopGameOutcome.HULL_DESTROYED
            GameOverWindow.Outcome.LOOSE_CREW -> CoopGameOutcome.CREW_LOST
            GameOverWindow.Outcome.LOOSE_BASE_DESTROYED -> CoopGameOutcome.BASE_DESTROYED
            null -> return
        }
        val message = CoopMessage.GameFinished(
            outcome,
            activeRuntime.playerScores(outcome).map { score ->
                score.copy(playerName = game.seats[score.seatId]?.name ?: "Seat ${score.seatId}")
            },
        )
        game.gameFinished = message
        game.seats.values.mapNotNull { it.connection }.forEach { it.send(message) }
    }

    private fun broadcastBattleSnapshot(game: Lobby) {
        val state = game.runtime?.snapshot(game.encounterId) ?: return
        val message = CoopMessage.BattleSnapshot(
            game.id,
            state.encounterId,
            state.tick,
            game.revision,
            state.phase,
            state.ships.map { ship ->
                SnapshotShip(
                    ship.id,
                    ship.blueprintId,
                    ship.hull,
                    ship.maxHull,
                    ship.hostile,
                    ship.ally,
                    ship.rooms.map {
                        SnapshotRoom(
                            it.id, it.localRoomId, it.systemId, it.oxygen, it.fires, it.breaches, it.systemDamage,
                            visible = it.visible,
                            lockdownTime = it.lockdownTime,
                            lockdownDuration = it.lockdownDuration,
                        )
                    },
                    ship.doors.map {
                        SnapshotDoor(
                            it.id, it.x, it.y, it.vertical,
                            it.leftLocalRoomId, it.rightLocalRoomId, it.open, it.crewOpenDemand,
                        )
                    },
                    ship.systems.map {
                        SnapshotSystem(
                            it.id, it.name, it.selectedPower, it.maximumPower, it.usablePower,
                            it.activeShieldLayers, it.shieldRechargeTimer, it.artilleryChargeProgress,
                            it.mindControlTimeRemaining, it.mindControlPendingRoomId,
                            it.hackingProbeLaunched, it.hackingProbeLanded, it.hackingPendingRoomId,
                            it.hackingPulseTimeRemaining, it.hackedPoweredUp, it.hackedActive,
                            it.cloakTimeRemaining, it.cloakAnimationTimer,
                        )
                    },
                    ship.crew.map {
                        SnapshotCrew(
                            it.id, it.ownerShipId, it.roomId, it.name, it.race, it.health, it.isDead,
                            it.pixelX, it.pixelY, it.targetRoomId, it.targetX, it.targetY, it.skillProgress,
                            it.animation, it.mindControlledBySystemId, it.lockdownCooldown,
                        )
                    },
                    ship.reactorPower,
                    ship.powerReserve,
                    ship.blockedReactorPower,
                    ship.weapons.map {
                        SnapshotWeapon(
                            it.slot, it.blueprintId, it.powered, it.chargeProgress, it.chainCount,
                            it.targetRoomId, it.autofire, it.firing, it.firingProgress, it.extraCharges,
                        )
                    },
                    ship.ownerSeatId,
                    ship.ftlChargeProgress,
                    ship.ftlReady,
                    ship.canChargeFtl,
                    ship.projectiles,
                    ship.drones,
                    ship.interiorDrones,
                    ship.floatingAnimations,
                    ship.damageTexts,
                    ship.beams,
                    ship.superShield,
                    ship.maxSuperShield,
                    ship.shieldFlash,
                    dronePower = ship.dronePower.map { SnapshotDronePower(it.slot, it.powered) },
                    escapeTimer = ship.escapeTimer,
                    sensorPower = ship.sensorPower,
                    lifeformScanned = ship.lifeformScanned,
                    systemUpgradeUndo = ship.systemUpgradeUndo,
                    reactorUpgradeUndo = ship.reactorUpgradeUndo,
                    clonebayQueue = ship.clonebayQueue,
                    clonebayProgress = ship.clonebayProgress,
                    clonebayDyingProgress = ship.clonebayDyingProgress,
                    augmentBlueprintIds = ship.augmentBlueprintIds,
                    overflowAugmentBlueprintIds = ship.overflowAugmentBlueprintIds,
                    cargoBlueprintIds = ship.cargoBlueprintIds,
                    droneBlueprintIds = ship.droneBlueprintIds,
                    overflowItemBlueprintIds = ship.overflowItemBlueprintIds,
                    jumpAnimationProgress = ship.jumpAnimationProgress,
                    jumpAnimationArriving = ship.jumpAnimationArriving,
                    backupBatteries = ship.backupBatteries,
                    usesBossUi = ship.usesBossUi,
                    subsystems = ship.subsystems,
                )
            },
            state.campaignMap,
            environment = state.environment,
            musicTrackTitle = state.musicTrackTitle,
            musicDanger = state.musicDanger,
        )
        game.seats.values.mapNotNull { it.connection }.forEach { it.sendSnapshot(message) }
    }

    private fun normalizeName(name: String): String? =
        name.trim().takeIf { it.isNotEmpty() && it.length <= 40 && it.none(Char::isISOControl) }

    private fun randomToken(): String = ByteArray(24).also(random::nextBytes)
        .joinToString("") { "%02x".format(it) }

    /** Lobby invites are short enough to read aloud and type: eight uppercase hex digits. */
    private fun randomInviteCode(): String {
        while (true) {
            val code = "%08X".format(random.nextInt())
            if (lobbies.values.none { constantTimeEquals(it.inviteCode, code) })
                return code
        }
    }

    private fun constantTimeEquals(left: String, right: String): Boolean =
        MessageDigest.isEqual(left.toByteArray(Charsets.UTF_8), right.toByteArray(Charsets.UTF_8))

    override fun close() {
        if (!running.compareAndSet(true, false))
            return
        serverSocket?.close()
        peers.forEach(Peer::close)
        deadlines.shutdownNow()
        stateWriter.shutdownNow()
        lobbies.values.forEach(Lobby::closeWriter)
        readerPool.shutdownNow()
        acceptThread?.join(1000)
    }

    private inner class Peer(val socket: Socket) {
        val input = DataInputStream(socket.getInputStream())
        private val output = DataOutputStream(socket.getOutputStream())
        private val outbound = BoundedOutboundQueue(outboundQueueCapacity)
        private val latestSnapshot = AtomicReference<CoopMessage.BattleSnapshot?>()
        private val closed = AtomicBoolean(false)
        private val closeWhenDrained = AtomicBoolean(false)
        @Volatile var seat: Seat? = null
        @Volatile var lobbyId: String? = null

        val isClosed: Boolean get() = closed.get()

        fun writeDirect(message: CoopMessage) = CoopFrameCodec.write(output, message)

        fun startWriter() {
            Thread({
                while (!closed.get()) {
                    try {
                        val next = outbound.poll(50, TimeUnit.MILLISECONDS)
                            ?: latestSnapshot.getAndSet(null)
                        if (next != null)
                            CoopFrameCodec.write(output, next)
                        if (closeWhenDrained.get() && outbound.size == 0)
                            close()
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    } catch (_: IOException) {
                        close()
                    }
                }
            }, "coop-client-writer").apply {
                isDaemon = true
                start()
            }
        }

        fun send(message: CoopMessage) {
            if (closed.get())
                return
            if (!outbound.offer(message))
                close()
        }

        fun sendAndClose(message: CoopMessage) {
            if (closed.get())
                return
            latestSnapshot.set(null)
            if (!outbound.offer(message)) {
                close()
                return
            }
            closeWhenDrained.set(true)
        }

        fun sendSnapshot(message: CoopMessage.BattleSnapshot) {
            if (!closed.get())
                latestSnapshot.set(message)
        }

        fun close() {
            if (closed.compareAndSet(false, true)) {
                try {
                    socket.close()
                } catch (_: IOException) {
                }
            }
        }
    }

    private inner class Lobby(
        val id: String,
        val inviteCode: String,
        val inviteDeadline: Long,
        var ownerSeatId: Int,
    ) {
        val seats = linkedMapOf<Int, Seat>()
        var started = false
        var revision = 0L
        var difficulty = CoopDifficulty.NORMAL
        var encounterId = 1L
        var pauseOwner: Int? = null
        var reconnectHold = false
        var reconnectVoteOpen = false
        var ended = false
        val resumeVotes = mutableSetOf<Int>()
        val endVotes = mutableSetOf<Int>()
        val releaseVotes = mutableSetOf<Int>()
        val pendingOrders = LinkedHashMap<OrderKey, PendingOrder>()
        var campaignBallot: CampaignBallot? = null
        var campaignBallotKind = CampaignBallotKind.NAVIGATION
        var campaignBallotRetreat = false
        var campaignChoices = emptyList<CampaignChoice>()
        var nextCampaignBallotId = 1L
        val lastEventRevisions = mutableMapOf<Int, Long>()
        val lastEventOpenBySeat = mutableMapOf<Int, Boolean>()
        var restoredFromCheckpoint = false
        var rollbackNotice: String? = null
        var checkpointRevision: Long? = null
        var runtime: HeadlessBattleRuntime? = null
        var gameFinished: CoopMessage.GameFinished? = null
        var lastBroadcastResources: Map<Int, SeatResources>? = null
        var storeTransactions: CoopStoreTransactions? = null
        var lastRuntimeNanos = System.nanoTime()
        val tickQueued = AtomicBoolean(false)
        private val writer = ThreadPoolExecutor(
            1,
            1,
            0L,
            TimeUnit.MILLISECONDS,
            ArrayBlockingQueue(stateQueueCapacity),
            { task -> Thread(task, "coop-session-$id").apply { isDaemon = true } },
            ThreadPoolExecutor.AbortPolicy(),
        )

        fun submit(action: () -> Unit): Boolean = try {
            writer.execute(action)
            true
        } catch (_: RejectedExecutionException) {
            false
        }

        fun closeWriter() = writer.shutdownNow()
    }

    private inner class Seat(
        val id: Int,
        val name: String,
        credential: String,
        connection: Peer?,
        var shipBlueprintId: String,
        var pingColourRgb: Int = DEFAULT_COOP_PING_RGB,
    ) {
        var credentialHash: String = hashCredential(credential)
        var connection: Peer? = connection
        var ready = false
        var reconnectDeadline = 0L
        var lastCommandId = 0L
        val commandResults = LinkedHashMap<Long, CoopMessage.CommandResult>()
        var lastTransactionActionId = 0L
        val transactionResults = LinkedHashMap<Long, CoopMessage.StoreTransactionResult>()
    }

    private data class OrderKey(
        val seatId: Int,
        val encounterId: Long,
        val kind: CoopCommandKind,
        val entityId: Long,
    )

    private data class PendingOrder(val seatId: Int, val command: CoopMessage.Command)
}
