package xyz.znix.xftl.coop.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xyz.znix.xftl.coop.protocol.COOP_PROTOCOL_VERSION
import xyz.znix.xftl.coop.protocol.CoopDifficulty
import xyz.znix.xftl.coop.protocol.MAX_FRAME_BYTES
import xyz.znix.xftl.coop.protocol.CoopCommandKind
import xyz.znix.xftl.coop.protocol.CoopFrameCodec
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.CoopPingSurface
import xyz.znix.xftl.coop.protocol.DEFAULT_COOP_PING_RGB
import xyz.znix.xftl.coop.client.CoopClient
import xyz.znix.xftl.testkit.InGameTest
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.io.IOException
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicInteger

class CoopServerTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun lobbyInviteCodesAreEightUppercaseHexDigits() {
        withServer { server ->
            val first = create(connect(server))
            val second = create(connect(server))
            assertTrue(first.inviteCode.matches(Regex("[0-9A-F]{8}")))
            assertTrue(second.inviteCode.matches(Regex("[0-9A-F]{8}")))
            assertNotEquals(first.inviteCode, second.inviteCode)
        }
    }

    @Test
    fun clientTransportCanQueueLobbyCreationBeforeHandshakeCompletes() {
        withServer { server ->
            CoopClient("127.0.0.1", server.localPort, "build", "fingerprint").use { client ->
                client.start()
                client.send(CoopMessage.CreateLobby("captain"))
                val deadline = System.currentTimeMillis() + 3000
                var created: CoopMessage.LobbyCreated? = null
                var lobbyState: CoopMessage.LobbyState? = null
                while (System.currentTimeMillis() < deadline && (created == null || lobbyState == null)) {
                    client.drainMessages { message ->
                        when (message) {
                            is CoopMessage.LobbyCreated -> created = message
                            is CoopMessage.LobbyState -> lobbyState = message
                            else -> Unit
                        }
                    }
                    Thread.sleep(10)
                }
                assertTrue("client transport failed: ${client.failure}", created != null)
                assertTrue("lobby state missing", lobbyState != null)
            }
        }
    }

    @Test
    fun pingsAreAttributedAndRelayedToEveryConnectedCaptain() {
        withServer { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode, colourRgb = 0x33AA55)
            host.receive<CoopMessage.LobbyState>()
            start(host, guest)

            guest.send(CoopMessage.Ping(CoopPingSurface.NAVIGATION_MAP, 0.4f, 0.6f))

            val hostPing = host.receive<CoopMessage.PlayerPing>()
            val guestPing = guest.receive<CoopMessage.PlayerPing>()
            assertEquals(hostPing, guestPing)
            assertEquals(2, hostPing.seatId)
            assertEquals("guest", hostPing.playerName)
            assertEquals(CoopPingSurface.NAVIGATION_MAP, hostPing.surface)
            assertEquals(0x33AA55, hostPing.colourRgb)
            assertEquals(0.4f, hostPing.x)
            assertEquals(0.6f, hostPing.y)
        }
    }

    @Test
    fun pingColourChangesAreBroadcastWithoutChangingTheGameRevision() {
        withServer { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()

            guest.send(CoopMessage.SetPingColour(0x123ABC))

            val hostUpdate = host.receive<CoopMessage.PlayerColour>()
            val guestUpdate = guest.receive<CoopMessage.PlayerColour>()
            assertEquals(hostUpdate, guestUpdate)
            assertEquals(2, hostUpdate.seatId)
            assertEquals(0x123ABC, hostUpdate.colourRgb)
        }
    }

    @Test
    fun threeSeatsStartPauseVoteAndReconnectWithoutDuplicatingASeat() {
        withServer { server ->
            val host = connect(server)
            val lobby = create(host)
            val second = connect(server)
            val secondSeat = join(second, lobby.inviteCode, "guest2")
            host.receive<CoopMessage.LobbyState>()
            val third = connect(server)
            val thirdSeat = join(third, lobby.inviteCode, "guest3")
            host.receive<CoopMessage.LobbyState>()
            second.receive<CoopMessage.LobbyState>()
            assertEquals(2, secondSeat.seatId)
            assertEquals(3, thirdSeat.seatId)

            second.send(CoopMessage.SetReady(true))
            listOf(host, second, third).forEach { it.receive<CoopMessage.LobbyState>() }
            third.send(CoopMessage.SetReady(true))
            listOf(host, second, third).forEach { it.receive<CoopMessage.LobbyState>() }
            host.send(CoopMessage.StartLobby)
            for (peer in listOf(host, second, third)) {
                assertEquals(lobby.gameId, peer.receive<CoopMessage.GameStarted>().gameId)
                val state = peer.receive<CoopMessage.LobbyState>()
                assertEquals(listOf(1, 2, 3), state.connectedSeats)
                assertEquals(listOf("captain", "guest2", "guest3"), state.seats.map { it.playerName })
            }
        }
    }

    @Test
    fun sessionsCanStartAndPauseIndependentlyUpToConfiguredCapacity() {
        withServer(maxConnections = 6, maxSessions = 2) { server ->
            val hostA = connect(server)
            val lobbyA = create(hostA)
            val hostB = connect(server)
            val lobbyB = create(hostB)
            assertNotEquals(lobbyA.gameId, lobbyB.gameId)

            val guestA = connect(server)
            join(guestA, lobbyA.inviteCode)
            hostA.receive<CoopMessage.LobbyState>()
            val guestB = connect(server)
            join(guestB, lobbyB.inviteCode)
            hostB.receive<CoopMessage.LobbyState>()

            start(hostA, guestA)
            start(hostB, guestB)

            hostA.send(CoopMessage.RequestPause)
            assertTrue(hostA.receive<CoopMessage.PauseState>().tacticalPaused)
            assertTrue(guestA.receive<CoopMessage.PauseState>().tacticalPaused)
            hostB.send(CoopMessage.RequestPause)
            assertTrue(hostB.receive<CoopMessage.PauseState>().tacticalPaused)
            assertTrue(guestB.receive<CoopMessage.PauseState>().tacticalPaused)
            assertFalse(hostA.hasData())
            assertFalse(guestA.hasData())

            guestA.close()
            hostA.receive<CoopMessage.SeatReserved>()
            hostA.receive<CoopMessage.PauseState>()
            hostA.receive<CoopMessage.LobbyState>()
            assertFalse(hostA.receive<CoopMessage.ReconnectVoteState>().resolved)
            hostA.send(CoopMessage.ReconnectVote(resume = false))
            assertTrue(hostA.receive<CoopMessage.ReconnectVoteState>().ended)
            hostA.receive<CoopMessage.PauseState>()
            hostA.receive<CoopMessage.LobbyState>()
            assertEquals("SESSION_ENDED", hostA.receive<CoopMessage.Error>().code)

            val overflow = connect(server)
            overflow.send(CoopMessage.CreateLobby("third-host"))
            assertTrue(overflow.receive<CoopMessage.LobbyCreated>().gameId.isNotBlank())

            hostB.send(CoopMessage.ReleasePause)
            assertFalse(hostB.receive<CoopMessage.PauseState>().tacticalPaused)
            assertFalse(guestB.receive<CoopMessage.PauseState>().tacticalPaused)
        }
    }

    @Test
    fun checkpointFilesDoNotCountTowardActiveSessionCapacity() {
        val checkpointDirectory = temporary.root.toPath().resolve("checkpoints")
        Files.createDirectories(checkpointDirectory)
        repeat(5) { index ->
            Files.writeString(checkpointDirectory.resolve("campaign-$index.coop.xml"), "")
        }

        CoopServer(
            InetAddress.getLoopbackAddress(),
            0,
            "build",
            "fingerprint",
            maxSessions = 4,
            checkpointDirectory = checkpointDirectory,
        ).use { server ->
            server.start()
            val hosts = List(4) { connect(server) }
            try {
                hosts.forEach { assertTrue(create(it).gameId.isNotBlank()) }
                val overflow = connect(server)
                overflow.send(CoopMessage.CreateLobby("overflow"))
                assertEquals("SERVER_FULL", overflow.receive<CoopMessage.Error>().code)
            } finally {
                hosts.forEach(TestPeer::close)
            }
        }
    }

    @Test
    fun handshakeRejectsProtocolBuildAndContentMismatches() {
        withServer { server ->
            val wrongProtocol = rawConnect(server)
            wrongProtocol.send(CoopMessage.Hello(999, "build", "fingerprint"))
            assertEquals("PROTOCOL_MISMATCH", wrongProtocol.receive<CoopMessage.Error>().code)
            wrongProtocol.close()

            val wrongBuild = rawConnect(server)
            wrongBuild.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "old", "fingerprint"))
            assertEquals("BUILD_MISMATCH", wrongBuild.receive<CoopMessage.Error>().code)
            wrongBuild.close()

            val wrongContent = rawConnect(server)
            wrongContent.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "build", "different"))
            assertEquals("CONTENT_MISMATCH", wrongContent.receive<CoopMessage.Error>().code)
            wrongContent.close()
        }
    }

    @Test
    fun bindsAndAcceptsHandshakeOnConfiguredPrivateInterface() {
        val bindAddressText = System.getenv("COOP_TEST_BIND_ADDRESS")
        assumeTrue("Set COOP_TEST_BIND_ADDRESS to a local private interface address", bindAddressText != null)
        val bindAddress = InetAddress.getByName(bindAddressText)
        CoopServer(bindAddress, 0, "build", "fingerprint").use { server ->
            server.start()
            TestPeer(Socket(bindAddress, server.localPort).apply { soTimeout = 2000 }).use { peer ->
                peer.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "build", "fingerprint"))
                assertEquals(CoopMessage.HelloAccepted("build", "fingerprint"), peer.receive())
            }
        }
    }

    @Test
    fun requiresHandshakeAndClosesMalformedOversizedPeerFrames() {
        withServer { server ->
            val unauthenticated = rawConnect(server)
            unauthenticated.send(CoopMessage.CreateLobby("intruder"))
            assertEquals("HANDSHAKE_REQUIRED", unauthenticated.receive<CoopMessage.Error>().code)
            unauthenticated.close()

            val malformed = connect(server)
            malformed.sendRawLength(MAX_FRAME_BYTES + 1)
            assertTrue(malformed.isClosed())
        }
    }

    @Test
    fun hullSelectionIsValidatedRevisionedAndBroadcastToTheLobby() {
        withServer(
            availableHullIds = setOf("PLAYER_SHIP_HARD", "PLAYER_SHIP_STEALTH"),
        ) { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            val joined = host.receive<CoopMessage.LobbyState>()

            guest.send(CoopMessage.SelectHull("NOT_A_PLAYER_SHIP"))
            assertEquals("INVALID_HULL", guest.receive<CoopMessage.Error>().code)

            guest.send(CoopMessage.SelectHull("PLAYER_SHIP_STEALTH"))
            val hostSelected = host.receive<CoopMessage.LobbyState>()
            val guestSelected = guest.receive<CoopMessage.LobbyState>()
            assertEquals(joined.revision + 1, hostSelected.revision)
            assertEquals(hostSelected, guestSelected)
            assertEquals("PLAYER_SHIP_STEALTH", hostSelected.seats.first { it.seatId == 2 }.shipBlueprintId)

            guest.send(CoopMessage.SetReady(true))
            host.receive<CoopMessage.LobbyState>()
            guest.receive<CoopMessage.LobbyState>()
            guest.send(CoopMessage.SelectHull("PLAYER_SHIP_HARD"))
            val selectionChanged = host.receive<CoopMessage.LobbyState>()
            assertEquals(selectionChanged, guest.receive<CoopMessage.LobbyState>())
            assertFalse(selectionChanged.seats.first { it.seatId == 2 }.ready)
        }
    }

    @Test
    fun onlyGuestsReadyHostSetsDifficultyAndStartRequiresFinalReadyState() {
        withServer(availableHullIds = setOf("PLAYER_SHIP_HARD", "PLAYER_SHIP_STEALTH")) { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()

            host.send(CoopMessage.SetReady(true))
            assertEquals("HOST_READY_NOT_REQUIRED", host.receive<CoopMessage.Error>().code)
            guest.send(CoopMessage.SetDifficulty(CoopDifficulty.HARD))
            assertEquals("NOT_LOBBY_OWNER", guest.receive<CoopMessage.Error>().code)

            host.send(CoopMessage.SetDifficulty(CoopDifficulty.HARD))
            val hardState = host.receive<CoopMessage.LobbyState>()
            assertEquals(hardState, guest.receive<CoopMessage.LobbyState>())
            assertEquals(CoopDifficulty.HARD, hardState.difficulty)

            guest.send(CoopMessage.SetReady(true))
            val readyState = host.receive<CoopMessage.LobbyState>()
            assertEquals(readyState, guest.receive<CoopMessage.LobbyState>())
            assertTrue(readyState.seats.first { it.seatId == 2 }.ready)

            host.send(CoopMessage.SetDifficulty(CoopDifficulty.EASY))
            val changedDifficulty = host.receive<CoopMessage.LobbyState>()
            assertEquals(changedDifficulty, guest.receive<CoopMessage.LobbyState>())
            assertEquals(CoopDifficulty.EASY, changedDifficulty.difficulty)
            assertFalse(changedDifficulty.seats.first { it.seatId == 2 }.ready)

            host.send(CoopMessage.StartLobby)
            assertEquals("GUESTS_NOT_READY", host.receive<CoopMessage.Error>().code)
            guest.send(CoopMessage.SetReady(true))
            host.receive<CoopMessage.LobbyState>()
            guest.receive<CoopMessage.LobbyState>()
            host.send(CoopMessage.StartLobby)
            host.receive<CoopMessage.GameStarted>()
            guest.receive<CoopMessage.GameStarted>()
            val started = host.receive<CoopMessage.LobbyState>()
            assertEquals(started, guest.receive<CoopMessage.LobbyState>())
            assertEquals(CoopDifficulty.EASY, started.difficulty)

            val lateGuest = connect(server)
            lateGuest.send(CoopMessage.JoinLobby(lobby.inviteCode, "late"))
            assertEquals("LOBBY_UNAVAILABLE", lateGuest.receive<CoopMessage.Error>().code)
        }
    }

    @Test
    fun preStartGuestDisconnectImmediatelyExpiresItsSeat() {
        withServer { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            val joined = join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()

            guest.close()
            val updated = host.receive<CoopMessage.LobbyState>()
            assertEquals(listOf(1), updated.seats.map { it.seatId })
            val replacement = connect(server)
            join(replacement, lobby.inviteCode)
            assertEquals(2, host.receive<CoopMessage.LobbyState>().seats.last().seatId)

            val staleReconnect = connect(server)
            staleReconnect.send(CoopMessage.Reconnect(lobby.gameId, joined.seatId, joined.reconnectCredential))
            assertEquals("RECONNECT_REJECTED", staleReconnect.receive<CoopMessage.Error>().code)
        }
    }

    @Test
    fun preStartHostDisconnectClosesTheUnownedLobby() {
        withServer { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()

            host.close()
            assertEquals("LOBBY_CLOSED", guest.receive<CoopMessage.Error>().code)
            guest.send(CoopMessage.CreateLobby("new-host"))
            assertNotEquals(lobby.gameId, guest.receive<CoopMessage.LobbyCreated>().gameId)
        }
    }


    @Test
    fun startedSessionKeepsItsSeatsAndCapacityEvenWhenEveryoneDisconnects() {
        withServer(maxConnections = 4, maxSessions = 1) { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            val joined = join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()
            start(host, guest)
            guest.close()
            assertEquals(CoopMessage.SeatReserved(joined.seatId, 0), host.receive())
            assertTrue(host.receive<CoopMessage.PauseState>().reconnectHold)
            host.receive<CoopMessage.LobbyState>()
            host.receive<CoopMessage.ReconnectVoteState>()
            host.close()

            val returningGuest = connect(server)
            returningGuest.send(CoopMessage.CreateLobby("replacement"))
            assertEquals("SERVER_FULL", returningGuest.receive<CoopMessage.Error>().code)
            returningGuest.send(CoopMessage.Reconnect(lobby.gameId, joined.seatId, joined.reconnectCredential))
            assertEquals(joined.seatId, returningGuest.receive<CoopMessage.SeatReclaimed>().seatId)
            returningGuest.receive<CoopMessage.GameStarted>()
            val guestIsHeld = returningGuest.receive<CoopMessage.PauseState>().reconnectHold
            returningGuest.receive<CoopMessage.LobbyState>()
            if (!guestIsHeld) {
                assertEquals(CoopMessage.SeatReserved(lobby.seatId, 0), returningGuest.receive())
                assertTrue(returningGuest.receive<CoopMessage.PauseState>().reconnectHold)
                returningGuest.receive<CoopMessage.LobbyState>()
            }
            assertEquals(listOf(joined.seatId), returningGuest.receive<CoopMessage.ReconnectVoteState>().eligibleSeatIds)

            val returningHost = connect(server)
            returningHost.send(CoopMessage.Reconnect(lobby.gameId, lobby.seatId, lobby.reconnectCredential))
            assertEquals(lobby.seatId, returningHost.receive<CoopMessage.SeatReclaimed>().seatId)
            returningHost.receive<CoopMessage.GameStarted>()
            assertFalse(returningHost.receive<CoopMessage.PauseState>().reconnectHold)
            assertEquals(listOf(1, 2), returningHost.receive<CoopMessage.LobbyState>().connectedSeats)
        }
    }

    @Test
    fun voluntaryGuestLeaveRemovesTheSeatAndFreesItsConnection() {
        withServer { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()
            start(host, guest)

            guest.send(CoopMessage.LeaveGame)
            val result = guest.receive<CoopMessage.LeaveGameResult>()
            assertTrue(result.accepted)
            assertFalse(result.hostSaved)
            assertEquals("", result.continuationGameId)
            assertEquals("LEFT_FLEET", result.reason)

            val departed = host.receive<CoopMessage.SeatDeparted>()
            assertEquals(2, departed.seatId)
            assertEquals("guest", departed.playerName)
            host.receive<CoopMessage.PauseState>()
            val updated = host.receive<CoopMessage.LobbyState>()
            assertEquals(listOf(1), updated.seats.map { it.seatId })
            assertEquals(listOf(1), updated.connectedSeats)

            guest.send(CoopMessage.CreateLobby("next-captain"))
            assertTrue(guest.receive<CoopMessage.LobbyCreated>().gameId.isNotBlank())
        }
    }

    @Test
    fun explicitPreStartLeavesReleaseGuestsAndDisconnectOwnerLobbies() {
        withServer { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()

            guest.send(CoopMessage.LeaveGame)
            val guestResult = guest.receive<CoopMessage.LeaveGameResult>()
            assertTrue(guestResult.accepted)
            assertEquals("LEFT_LOBBY", guestResult.reason)
            assertEquals(2, host.receive<CoopMessage.SeatDeparted>().seatId)
            assertEquals(listOf(1), host.receive<CoopMessage.LobbyState>().seats.map { it.seatId })

            host.send(CoopMessage.LeaveGame)
            val hostResult = host.receive<CoopMessage.LeaveGameResult>()
            assertTrue(hostResult.accepted)
            assertEquals("LEFT_LOBBY", hostResult.reason)

            guest.send(CoopMessage.CreateLobby("new-host"))
            assertNotEquals(lobby.gameId, guest.receive<CoopMessage.LobbyCreated>().gameId)
        }

        withServer { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()

            host.send(CoopMessage.LeaveGame)
            val result = host.receive<CoopMessage.LeaveGameResult>()
            assertTrue(result.accepted)
            assertEquals("LEFT_LOBBY", result.reason)
            val ended = guest.receive<CoopMessage.SessionEnded>()
            assertEquals("HOST_LEFT_LOBBY", ended.reason)

            assertTrue(guest.isClosed())
        }
    }

    @Test
    fun restartRequiresTheOwnerAndAnAttachedRuntime() {
        withServer { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()
            start(host, guest)

            guest.send(CoopMessage.RestartGame)
            assertEquals("NOT_LOBBY_OWNER", guest.receive<CoopMessage.Error>().code)
            host.send(CoopMessage.RestartGame)
            assertEquals("RUNTIME_UNAVAILABLE", host.receive<CoopMessage.Error>().code)
        }
    }

    @Test
    fun distressBeaconToggleIsHostOnlyAndReplicatedToTheFleet() {
        var runtime: HeadlessBattleRuntime? = null
        val runtimeFactory = object : CoopRuntimeFactory {
            override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                error("Per-seat hulls are required")

            override fun createFleet(gameId: String, seats: List<CoopSeatLoadout>): HeadlessBattleRuntime =
                createFleet(gameId, seats, CoopDifficulty.NORMAL)

            override fun createFleet(
                gameId: String,
                seats: List<CoopSeatLoadout>,
                difficulty: CoopDifficulty,
            ): HeadlessBattleRuntime {
                val kit = InGameTest(
                    extraBlueprints = listOf(DISTRESS_SHIP_XML),
                    extraEvents = listOf(DISTRESS_EVENT_XML),
                    playerShip = DISTRESS_PLAYER_SHIP,
                )
                kit.player.coopFtlReadyOverride = true
                val seatShips = mutableMapOf(1 to kit.player)
                seats.filter { it.seatId != 1 }.forEach { loadout ->
                    val ally = kit.state.addHeadlessCoopAlly(loadout.seatId, DISTRESS_PLAYER_SHIP)
                    ally.coopFtlReadyOverride = true
                    seatShips[loadout.seatId] = ally
                }
                return HeadlessBattleRuntime(kit.state, seatShips = seatShips).also { runtime = it }
            }
        }

        withServer(
            runtimeFactory = runtimeFactory,
            availableHullIds = setOf(DISTRESS_PLAYER_SHIP),
            defaultHullId = DISTRESS_PLAYER_SHIP,
        ) { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()

            guest.send(CoopMessage.SetReady(true))
            host.receiveIgnoringSessionNoise<CoopMessage.LobbyState>()
            host.send(CoopMessage.StartLobby)
            host.receiveIgnoringSessionNoise<CoopMessage.GameStarted>()
            guest.receiveIgnoringSessionNoise<CoopMessage.GameStarted>()
            val activeRuntime = runtime ?: error("Runtime was not created")
            activeRuntime.survivingSeatIds().forEach { seatId ->
                activeRuntime.shipForSeat(seatId)!!.fuelCount = 99
            }

            host.send(CoopMessage.SetDistressBeacon(true))
            assertEquals("FLEET_HAS_FUEL", host.receiveIgnoringSessionNoise<CoopMessage.Error>().code)

            activeRuntime.survivingSeatIds().forEach { seatId ->
                activeRuntime.shipForSeat(seatId)!!.fuelCount = 0
            }
            guest.send(CoopMessage.SetDistressBeacon(true))
            assertEquals("NOT_LOBBY_OWNER", guest.receiveIgnoringSessionNoise<CoopMessage.Error>().code)
            assertFalse(activeRuntime.game.fuelDistressOn)

            host.send(CoopMessage.SetDistressBeacon(true))
            val hostOn = host.receiveBattleSnapshot { snapshot ->
                val map = snapshot.campaignMap
                map?.fleetOutOfFuel == true && map.distressBeaconOn
            }
            val guestOn = guest.receiveBattleSnapshot { snapshot ->
                val map = snapshot.campaignMap
                map?.fleetOutOfFuel == true && map.distressBeaconOn
            }
            assertTrue(activeRuntime.game.fuelDistressOn)
            assertEquals(hostOn.campaignMap, guestOn.campaignMap)

            host.send(CoopMessage.SetDistressBeacon(false))
            host.receiveBattleSnapshot { snapshot ->
                val map = snapshot.campaignMap
                map?.fleetOutOfFuel == true && !map.distressBeaconOn && snapshot.revision > hostOn.revision
            }
            guest.receiveBattleSnapshot { snapshot ->
                val map = snapshot.campaignMap
                map?.fleetOutOfFuel == true && !map.distressBeaconOn && snapshot.revision > guestOn.revision
            }
            assertFalse(activeRuntime.game.fuelDistressOn)
        }
    }

    @Test
    fun resourceCountsChangedByCommandsAreReplicatedWithoutWaitingForAJump() {
        var runtime: HeadlessBattleRuntime? = null
        val runtimeFactory = object : CoopRuntimeFactory {
            override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                error("Per-seat hulls are required")

            override fun createFleet(gameId: String, seats: List<CoopSeatLoadout>): HeadlessBattleRuntime =
                createFleet(gameId, seats, CoopDifficulty.NORMAL)

            override fun createFleet(
                gameId: String,
                seats: List<CoopSeatLoadout>,
                difficulty: CoopDifficulty,
            ): HeadlessBattleRuntime {
                val kit = InGameTest(
                    extraBlueprints = listOf(RESOURCE_SYNC_SHIP_XML),
                    playerShip = RESOURCE_SYNC_PLAYER_SHIP,
                )
                kit.powerUpAll()
                val seatShips = mutableMapOf(1 to kit.player)
                seats.filter { it.seatId != 1 }.forEach { loadout ->
                    seatShips[loadout.seatId] = kit.state.addHeadlessCoopAlly(loadout.seatId, RESOURCE_SYNC_PLAYER_SHIP)
                }
                return HeadlessBattleRuntime(kit.state, seatShips = seatShips).also { runtime = it }
            }
        }

        withServer(
            runtimeFactory = runtimeFactory,
            availableHullIds = setOf(RESOURCE_SYNC_PLAYER_SHIP),
            defaultHullId = RESOURCE_SYNC_PLAYER_SHIP,
        ) { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()
            val revision = start(host, guest)

            val activeRuntime = runtime ?: error("Runtime was not created")
            val hostShip = activeRuntime.shipForSeat(1) ?: error("Host ship missing")
            assertEquals(2, hostShip.dronesCount)
            assertEquals(
                2,
                host.receiveIgnoringSessionNoiseWithin<CoopMessage.FleetResourcesState>()
                    .seats.single { it.seatId == 1 }.droneParts,
            )
            assertEquals(
                2,
                guest.receiveIgnoringSessionNoiseWithin<CoopMessage.FleetResourcesState>()
                    .seats.single { it.seatId == 1 }.droneParts,
            )

            var commandId = 1L
            var commandRevision = revision
            var result: CoopMessage.CommandResult
            do {
                host.send(CoopMessage.Command(commandId, 1, 0, commandRevision, CoopCommandKind.SET_DRONE_POWER, 1))
                result = host.receiveIgnoringSessionNoiseWithin()
                if (result.reason == "STALE_REVISION") {
                    commandRevision = result.revision
                    commandId++
                }
            } while (result.reason == "STALE_REVISION" && commandId < 10)
            assertTrue(result.reason, result.accepted)
            assertEquals(1, hostShip.dronesCount)

            assertEquals(
                1,
                host.receiveIgnoringSessionNoiseWithin<CoopMessage.FleetResourcesState>()
                    .seats.single { it.seatId == 1 }.droneParts,
            )
            assertEquals(
                1,
                guest.receiveIgnoringSessionNoiseWithin<CoopMessage.FleetResourcesState>()
                    .seats.single { it.seatId == 1 }.droneParts,
            )
        }
    }

    @Test
    fun duplicateCommandsReturnOneAuthoritativeResultAndOldIdsAreRejected() {
        val handled = AtomicInteger()
        withServer(commandHandler = { _, _, command ->
            handled.incrementAndGet()
            CoopMessage.CommandResult(
                command.commandId, true, command.commandId, command.expectedRevision + 1, "accepted"
            )
        }, commandHistorySize = 2) { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()
            val revision = start(host, guest)

            val command = CoopMessage.Command(1, 1, 17, revision, CoopCommandKind.TARGET_ENEMY, 5)
            host.send(command)
            val first = host.receive<CoopMessage.CommandResult>()
            host.send(command)
            assertEquals(first, host.receive<CoopMessage.CommandResult>())
            assertEquals(1, handled.get())

            var currentRevision = first.revision
            for (id in 2L..3L) {
                host.send(command.copy(commandId = id, expectedRevision = currentRevision))
                val result = host.receive<CoopMessage.CommandResult>()
                assertTrue(result.accepted)
                currentRevision = result.revision
            }
            host.send(command)
            val stale = host.receive<CoopMessage.CommandResult>()
            assertFalse(stale.accepted)
            assertEquals("STALE_COMMAND_ID", stale.reason)
            assertEquals(3, handled.get())
        }
    }

    @Test
    fun commandRevisionIsCheckedAndRejectionsAreIdempotent() {
        val handled = AtomicInteger()
        withServer(commandHandler = { _, _, command ->
            handled.incrementAndGet()
            CoopMessage.CommandResult(command.commandId, true, 2, command.expectedRevision + 1, "accepted")
        }) { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()
            val revision = start(host, guest)

            val stale = CoopMessage.Command(1, 1, 9, revision - 1, CoopCommandKind.MOVE_CREW, 1)
            host.send(stale)
            val rejected = host.receive<CoopMessage.CommandResult>()
            assertFalse(rejected.accepted)
            assertEquals("STALE_REVISION", rejected.reason)
            host.send(stale)
            assertEquals(rejected, host.receive<CoopMessage.CommandResult>())
            assertEquals(0, handled.get())

            host.send(stale.copy(commandId = 2, expectedRevision = revision))
            assertTrue(host.receive<CoopMessage.CommandResult>().accepted)
            assertEquals(1, handled.get())
        }
    }

    @Test
    fun pausedTargetingAndPowerOrdersApplyImmediatelyWhileOtherOrdersWaitForResume() {
        val handled = AtomicInteger()
        withServer(commandHandler = { _, _, command ->
            handled.incrementAndGet()
            CoopMessage.CommandResult(
                command.commandId, true, 9, command.expectedRevision + 1, "applied"
            )
        }) { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()
            val revision = start(host, guest)

            host.send(CoopMessage.RequestPause)
            val paused = host.receive<CoopMessage.PauseState>()
            guest.receive<CoopMessage.PauseState>()
            host.send(CoopMessage.Command(1, 1, 17, paused.revision, CoopCommandKind.TARGET_ENEMY, 5))
            val targetResult = host.receive<CoopMessage.CommandResult>()
            assertTrue(targetResult.accepted)
            assertEquals("applied", targetResult.reason)
            assertEquals(paused.revision + 1, targetResult.revision)
            assertEquals(1, handled.get())

            val move = CoopMessage.Command(2, 1, 9, targetResult.revision, CoopCommandKind.MOVE_CREW, 3)
            host.send(move)
            val moveResult = host.receive<CoopMessage.CommandResult>()
            assertTrue(moveResult.accepted)
            assertEquals("applied", moveResult.reason)
            assertEquals(targetResult.revision + 1, moveResult.revision)
            assertEquals(2, handled.get())

            val queued = CoopMessage.Command(3, 1, 9, moveResult.revision, CoopCommandKind.ACTIVATE_CLOAKING, 1)
            host.send(queued)
            assertEquals("QUEUED_PAUSED", host.receive<CoopMessage.CommandResult>().reason)
            assertEquals(2, handled.get())

            host.send(queued.copy(commandId = 4, value = 0))
            assertEquals("REPLACED", host.receive<CoopMessage.CommandResult>().reason)
            assertEquals("QUEUED_PAUSED", host.receive<CoopMessage.CommandResult>().reason)

            host.send(
                CoopMessage.Command(
                    5, 1, 9, moveResult.revision, CoopCommandKind.CANCEL_ORDER,
                    CoopCommandKind.ACTIVATE_CLOAKING.ordinal.toLong(),
                )
            )
            assertEquals("CANCELLED", host.receive<CoopMessage.CommandResult>().reason)
            assertEquals("CANCELLED", host.receive<CoopMessage.CommandResult>().reason)

            val drainQueued = CoopMessage.Command(6, 1, 9, moveResult.revision, CoopCommandKind.ACTIVATE_CLOAKING, 1)
            host.send(drainQueued)
            assertEquals("QUEUED_PAUSED", host.receive<CoopMessage.CommandResult>().reason)
            host.send(CoopMessage.Command(7, 1, 7, moveResult.revision, CoopCommandKind.SET_SYSTEM_POWER, 2))
            val powerResult = host.receive<CoopMessage.CommandResult>()
            assertTrue(powerResult.accepted)
            assertEquals("applied", powerResult.reason)
            assertEquals(moveResult.revision + 1, powerResult.revision)
            assertEquals(3, handled.get())
            host.send(CoopMessage.Command(8, 1, 0, powerResult.revision, CoopCommandKind.SET_WEAPON_POWER, 1))
            val weaponResult = host.receive<CoopMessage.CommandResult>()
            assertTrue(weaponResult.accepted)
            assertEquals("applied", weaponResult.reason)
            assertEquals(powerResult.revision + 1, weaponResult.revision)
            assertEquals(4, handled.get())
            host.send(CoopMessage.Command(9, 1, 0, weaponResult.revision, CoopCommandKind.SET_DRONE_POWER, 1))
            val droneResult = host.receive<CoopMessage.CommandResult>()
            assertTrue(droneResult.accepted)
            assertEquals("applied", droneResult.reason)
            assertEquals(weaponResult.revision + 1, droneResult.revision)
            assertEquals(5, handled.get())
            host.send(CoopMessage.Command(10, 1, 7, droneResult.revision, CoopCommandKind.TARGET_MIND_CONTROL, 5))
            val mindResult = host.receive<CoopMessage.CommandResult>()
            assertTrue(mindResult.accepted)
            assertEquals("applied", mindResult.reason)
            assertEquals(droneResult.revision + 1, mindResult.revision)
            assertEquals(6, handled.get())
            host.send(CoopMessage.Command(11, 1, 8, mindResult.revision, CoopCommandKind.ACTIVATE_BATTERY, 0))
            val batteryResult = host.receive<CoopMessage.CommandResult>()
            assertTrue(batteryResult.accepted)
            assertEquals("applied", batteryResult.reason)
            assertEquals(mindResult.revision + 1, batteryResult.revision)
            assertEquals(7, handled.get())
            host.send(CoopMessage.ReleasePause)
            val resumed = host.receive<CoopMessage.PauseState>()
            assertEquals(revision + 9, resumed.revision)
            val applied = host.receive<CoopMessage.CommandResult>()
            assertEquals(6L, applied.commandId)
            assertTrue(applied.accepted)
            assertEquals("applied", applied.reason)
            assertEquals(8, handled.get())
        }
    }

    @Test
    fun pausedWeaponTargetCancellationAppliesImmediately() {
        val handled = AtomicInteger()
        withServer(commandHandler = { _, _, command ->
            handled.incrementAndGet()
            CoopMessage.CommandResult(
                command.commandId, true, 9, command.expectedRevision + 1, "applied"
            )
        }) { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()
            start(host, guest)

            host.send(CoopMessage.RequestPause)
            val paused = host.receive<CoopMessage.PauseState>()
            guest.receive<CoopMessage.PauseState>()

            host.send(
                CoopMessage.Command(
                    1, 1, 0, paused.revision, CoopCommandKind.CANCEL_ORDER,
                    CoopCommandKind.TARGET_ENEMY.ordinal.toLong(),
                )
            )
            val cancelResult = host.receive<CoopMessage.CommandResult>()
            assertTrue(cancelResult.accepted)
            assertEquals("applied", cancelResult.reason)
            assertEquals(1, handled.get())

            host.send(
                CoopMessage.Command(
                    2, 1, 0, cancelResult.revision, CoopCommandKind.CANCEL_ORDER,
                    CoopCommandKind.TARGET_BEAM.ordinal.toLong(),
                )
            )
            val beamCancelResult = host.receive<CoopMessage.CommandResult>()
            assertTrue(beamCancelResult.accepted)
            assertEquals("applied", beamCancelResult.reason)
            assertEquals(2, handled.get())
        }
    }

    @Test
    fun slowReceiverIsDisconnectedWithoutBlockingOtherSeats() {
        val largeReason = "x".repeat(4000)
        // Fit the normal disconnect notification burst while keeping the queue easy to saturate.
        withServer(maxConnections = 6, maxSessions = 2, outboundQueueCapacity = 4, commandHandler = { _, _, command ->
            CoopMessage.CommandResult(command.commandId, true, command.commandId, command.expectedRevision + 1, largeReason)
        }) { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()
            var revision = start(host, guest)

            val otherHost = connect(server)
            otherHost.send(CoopMessage.CreateLobby("other-host"))
            val otherLobby = otherHost.receive<CoopMessage.LobbyCreated>()
            otherHost.receive<CoopMessage.LobbyState>()
            val otherGuest = connect(server)
            join(otherGuest, otherLobby.inviteCode, "other-guest")
            otherHost.receive<CoopMessage.LobbyState>()
            start(otherHost, otherGuest)

            val sent = host.sendUntilClosed { id ->
                val command = CoopMessage.Command(id, 1, 5, revision, CoopCommandKind.CANCEL_ORDER, 1)
                revision++
                command
            }
            assertTrue("Expected a full outbound queue to close its slow peer", sent < 5000)
            assertTrue(host.isClosed())

            assertEquals(1, guest.receive<CoopMessage.SeatReserved>().seatId)
            val pause = guest.receive<CoopMessage.PauseState>()
            assertTrue(pause.reconnectHold)
            assertEquals(listOf(2), guest.receive<CoopMessage.LobbyState>().connectedSeats)
            assertEquals(listOf(2), guest.receive<CoopMessage.ReconnectVoteState>().eligibleSeatIds)

            otherHost.send(CoopMessage.RequestPause)
            assertTrue(otherHost.receive<CoopMessage.PauseState>().tacticalPaused)
            assertTrue(otherGuest.receive<CoopMessage.PauseState>().tacticalPaused)
        }
    }

    @Test
    fun pauseOwnerCanReleaseAndOtherCaptainsCanVoteToResume() {
        withServer { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()
            val startRevision = start(host, guest)

            host.send(CoopMessage.RequestPause)
            assertEquals(CoopMessage.PauseState(true, 1, false, startRevision + 1), host.receive())
            assertEquals(CoopMessage.PauseState(true, 1, false, startRevision + 1), guest.receive())

            guest.send(CoopMessage.ReleasePause)
            assertEquals("NOT_PAUSE_OWNER", guest.receive<CoopMessage.Error>().code)
            guest.send(CoopMessage.PauseVote(true))
            assertEquals("PAUSE_OWNER_CONNECTED", guest.receive<CoopMessage.Error>().code)
            host.send(CoopMessage.ReleasePause)
            assertEquals(CoopMessage.PauseState(false, null, false, startRevision + 2), host.receive())
            guest.receive<CoopMessage.PauseState>()

            host.send(CoopMessage.RequestPause)
            host.receive<CoopMessage.PauseState>()
            guest.receive<CoopMessage.PauseState>()
            host.close()
            assertEquals(1, guest.receive<CoopMessage.SeatReserved>().seatId)
            val held = guest.receive<CoopMessage.PauseState>()
            assertTrue(held.tacticalPaused)
            assertTrue(held.reconnectHold)
            guest.receive<CoopMessage.LobbyState>()
            guest.receive<CoopMessage.ReconnectVoteState>()

            guest.send(CoopMessage.PauseVote(true))
            val released = guest.receive<CoopMessage.PauseState>()
            assertFalse(released.tacticalPaused)
            assertTrue(released.reconnectHold)
        }
    }

    @Test
    fun reconnectRotatesCredentialAndReservesTheSameSeat() {
        withServer { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            val joined = join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()
            start(host, guest)

            guest.close()
            assertEquals(2, host.receive<CoopMessage.SeatReserved>().seatId)
            host.receive<CoopMessage.PauseState>()
            host.receive<CoopMessage.LobbyState>()
            host.receive<CoopMessage.ReconnectVoteState>()

            val returning = connect(server)
            returning.send(CoopMessage.Reconnect(lobby.gameId, joined.seatId, joined.reconnectCredential))
            val reclaimed = returning.receive<CoopMessage.SeatReclaimed>()
            assertEquals(joined.seatId, reclaimed.seatId)
            assertNotEquals(joined.reconnectCredential, reclaimed.reconnectCredential)
            assertEquals(lobby.gameId, returning.receive<CoopMessage.GameStarted>().gameId)
            returning.receive<CoopMessage.PauseState>()
            returning.receive<CoopMessage.LobbyState>()
            host.receive<CoopMessage.PauseState>()
            val state = host.receive<CoopMessage.LobbyState>()
            assertEquals(listOf(1, 2), state.connectedSeats)

            val staleAttempt = connect(server)
            staleAttempt.send(CoopMessage.Reconnect(lobby.gameId, joined.seatId, joined.reconnectCredential))
            assertEquals("RECONNECT_REJECTED", staleAttempt.receive<CoopMessage.Error>().code)
        }
    }

    @Test
    fun roomIdReclaimReturnsADisconnectedCaptainToTheStartedGame() {
        withServer(maxConnections = 4) { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            val joined = join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()
            start(host, guest)

            guest.close()
            assertEquals(CoopMessage.SeatReserved(joined.seatId, 0), host.receive())
            host.receive<CoopMessage.PauseState>()
            host.receive<CoopMessage.LobbyState>()

            val returning = connect(server)
            returning.send(CoopMessage.RestoreSeatClaim(lobby.gameId, "guest"))
            val reclaimed = returning.receive<CoopMessage.SeatReclaimed>()
            assertEquals(joined.seatId, reclaimed.seatId)
            assertEquals(lobby.gameId, returning.receive<CoopMessage.GameStarted>().gameId)
            assertFalse(returning.receive<CoopMessage.PauseState>().reconnectHold)
            assertEquals(listOf(1, 2), returning.receive<CoopMessage.LobbyState>().connectedSeats)
        }
    }

    @Test
    fun rejectsBadInvitesAndAFullLobby() {
        withServer(maxConnections = 4) { server ->
            val host = connect(server)
            val lobby = create(host)
            val badInvite = connect(server)
            badInvite.send(CoopMessage.JoinLobby("not-the-invite", "bad"))
            assertEquals("INVITE_INVALID", badInvite.receive<CoopMessage.Error>().code)
            badInvite.close()

            val second = connect(server)
            join(second, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()
            val third = connect(server)
            join(third, lobby.inviteCode, "guest2")
            host.receive<CoopMessage.LobbyState>()
            second.receive<CoopMessage.LobbyState>()
            val fourth = connect(server)
            fourth.send(CoopMessage.JoinLobby(lobby.inviteCode, "fourth"))
            assertEquals("LOBBY_FULL", fourth.receive<CoopMessage.Error>().code)
        }
    }

    @Test
    fun invitationsExpireAndOnlyCreatorCanStart() {
        withServer(inviteLifetimeMillis = 100) { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            Thread.sleep(150)
            guest.send(CoopMessage.JoinLobby(lobby.inviteCode, "guest"))
            assertEquals("INVITE_INVALID", guest.receive<CoopMessage.Error>().code)
        }

        withServer { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()
            guest.send(CoopMessage.StartLobby)
            assertEquals("NOT_LOBBY_OWNER", guest.receive<CoopMessage.Error>().code)
            start(host, guest)
        }
    }

    @Test
    fun remainingCaptainsCanVoteToResumeOrEndInsteadOfWaiting() {
        withServer { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            val joined = join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()
            val startRevision = start(host, guest)
            guest.close()
            host.receive<CoopMessage.SeatReserved>()
            host.receive<CoopMessage.PauseState>()
            host.receive<CoopMessage.LobbyState>()

            val opened = host.receive<CoopMessage.ReconnectVoteState>()
            assertFalse(opened.resolved)
            assertEquals(listOf(1), opened.eligibleSeatIds)
            host.send(CoopMessage.ReconnectVote(resume = true))
            val result = host.receive<CoopMessage.ReconnectVoteState>()
            assertTrue(result.resolved)
            assertFalse(result.ended)
            assertEquals(1, result.resumeVotes)
            assertEquals(CoopMessage.PauseState(false, null, false, startRevision + 2), host.receive())
            val resumedLobby = host.receive<CoopMessage.LobbyState>()
            assertEquals(listOf(1), resumedLobby.seats.map { it.seatId })

            val reconnect = connect(server)
            reconnect.send(CoopMessage.Reconnect(lobby.gameId, joined.seatId, joined.reconnectCredential))
            assertEquals("RECONNECT_REJECTED", reconnect.receive<CoopMessage.Error>().code)
        }

        withServer { server ->
            val host = connect(server)
            val lobby = create(host)
            val guest = connect(server)
            join(guest, lobby.inviteCode)
            host.receive<CoopMessage.LobbyState>()
            val startRevision = start(host, guest)
            guest.close()
            host.receive<CoopMessage.SeatReserved>()
            host.receive<CoopMessage.PauseState>()
            host.receive<CoopMessage.LobbyState>()
            host.receive<CoopMessage.ReconnectVoteState>()
            host.send(CoopMessage.ReconnectVote(resume = false))
            val result = host.receive<CoopMessage.ReconnectVoteState>()
            assertTrue(result.resolved)
            assertTrue(result.ended)
            assertEquals(CoopMessage.PauseState(false, null, false, startRevision + 2), host.receive())
        }
    }

    private fun start(host: TestPeer, guest: TestPeer): Long {
        guest.send(CoopMessage.SetReady(true))
        val hostReady = host.receive<CoopMessage.LobbyState>()
        val guestReady = guest.receive<CoopMessage.LobbyState>()
        assertTrue(hostReady.seats.first { it.seatId == 2 }.ready)
        assertEquals(hostReady, guestReady)
        host.send(CoopMessage.StartLobby)
        host.receive<CoopMessage.GameStarted>()
        guest.receive<CoopMessage.GameStarted>()
        val state = host.receive<CoopMessage.LobbyState>()
        guest.receive<CoopMessage.LobbyState>()
        return state.revision
    }

    private fun create(peer: TestPeer): CoopMessage.LobbyCreated {
        peer.send(CoopMessage.CreateLobby("captain"))
        val created = peer.receive<CoopMessage.LobbyCreated>()
        peer.receive<CoopMessage.LobbyState>()
        return created
    }

    private fun join(
        peer: TestPeer,
        invite: String,
        name: String = "guest",
        colourRgb: Int = DEFAULT_COOP_PING_RGB,
    ): CoopMessage.LobbyJoined {
        peer.send(CoopMessage.JoinLobby(invite, name, colourRgb))
        val joined = peer.receive<CoopMessage.LobbyJoined>()
        peer.receive<CoopMessage.LobbyState>()
        return joined
    }

    private fun connect(server: CoopServer): TestPeer {
        val peer = rawConnect(server)
        peer.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "build", "fingerprint"))
        assertEquals(CoopMessage.HelloAccepted("build", "fingerprint"), peer.receive())
        return peer
    }

    private fun rawConnect(server: CoopServer): TestPeer =
        TestPeer(Socket(InetAddress.getLoopbackAddress(), server.localPort).apply { soTimeout = 2000 })

    private fun withServer(
        maxConnections: Int = 3,
        maxSessions: Int = 4,
        commandHistorySize: Int = 256,
        inviteLifetimeMillis: Long = 5 * 60_000,
        outboundQueueCapacity: Int = 32,
        availableHullIds: Set<String> = setOf("PLAYER_SHIP_HARD"),
        defaultHullId: String = "PLAYER_SHIP_HARD",
        commandHandler: (String, Int, CoopMessage.Command) -> CoopMessage.CommandResult =
            { _, _, command -> CoopMessage.CommandResult(command.commandId, true, 1, 1, "accepted") },
        runtimeFactory: CoopRuntimeFactory? = null,
        block: (CoopServer) -> Unit,
    ) {
        val server = CoopServer(
            InetAddress.getLoopbackAddress(),
            0,
            "build",
            "fingerprint",
            CoopCommandHandler(commandHandler),
            maxConnections = maxConnections,
            maxSessions = maxSessions,
            outboundQueueCapacity = outboundQueueCapacity,
            inviteLifetimeMillis = inviteLifetimeMillis,
            commandHistorySize = commandHistorySize,
            runtimeFactory = runtimeFactory,
            availableHullIds = availableHullIds,
            defaultHullId = defaultHullId,
        )
        server.start()
        try {
            block(server)
        } finally {
            server.close()
        }
    }

    private class TestPeer(private val socket: Socket) : AutoCloseable {
        private val input = DataInputStream(socket.getInputStream())
        private val output = DataOutputStream(socket.getOutputStream())

        fun send(message: CoopMessage) = CoopFrameCodec.write(output, message)

        fun sendUntilClosed(makeMessage: (Long) -> CoopMessage.Command): Int {
            var sent = 0
            try {
                while (sent < 5000) {
                    send(makeMessage((sent + 1).toLong()))
                    sent++
                }
            } catch (_: IOException) {
            }
            return sent
        }

        fun sendRawLength(length: Int) {
            output.writeInt(length)
            output.flush()
        }

        fun isClosed(): Boolean = try {
            while (input.read() >= 0) {
                // The server may send a final protocol error before closing.
            }
            true
        } catch (_: SocketTimeoutException) {
            false
        } catch (_: java.io.IOException) {
            true
        }

        fun hasData(): Boolean = input.available() > 0

        @Suppress("UNCHECKED_CAST")
        fun <T : CoopMessage> receive(): T =
            requireNotNull(CoopFrameCodec.read(input)) { "Server closed the connection" } as T

        inline fun <reified T : CoopMessage> receiveIgnoringSessionNoiseWithin(timeoutMillis: Long = 2_000): T {
            val deadline = System.currentTimeMillis() + timeoutMillis
            while (System.currentTimeMillis() < deadline) {
                val message = receive<CoopMessage>()
                if (message is T)
                    return message
                if (message !is CoopMessage.BattleSnapshot &&
                    message !is CoopMessage.CampaignBallotState &&
                    message !is CoopMessage.CampaignEventState &&
                    message !is CoopMessage.FleetResourcesState &&
                    message !is CoopMessage.LobbyState &&
                    message !is CoopMessage.PauseState &&
                    message !is CoopMessage.StoreInventoryState)
                    error("Expected ${T::class.simpleName}, got $message")
            }
            throw AssertionError("Timed out waiting for ${T::class.simpleName}")
        }

        inline fun <reified T : CoopMessage> receiveIgnoringSessionNoise(): T {
            while (true) {
                val message = receive<CoopMessage>()
                if (message is T)
                    return message
                if (message !is CoopMessage.BattleSnapshot &&
                    message !is CoopMessage.CampaignBallotState &&
                    message !is CoopMessage.CampaignEventState &&
                    message !is CoopMessage.FleetResourcesState &&
                    message !is CoopMessage.LobbyState &&
                    message !is CoopMessage.PauseState &&
                    message !is CoopMessage.StoreInventoryState)
                    error("Expected ${T::class.simpleName}, got $message")
            }
        }

        fun receiveBattleSnapshot(predicate: (CoopMessage.BattleSnapshot) -> Boolean): CoopMessage.BattleSnapshot {
            while (true) {
                when (val message = receive<CoopMessage>()) {
                    is CoopMessage.BattleSnapshot -> if (predicate(message)) return message
                    is CoopMessage.Error -> error("Unexpected server error: ${message.code}")
                    else -> Unit
                }
            }
        }

        override fun close() = socket.close()
    }
}

internal const val RESOURCE_SYNC_PLAYER_SHIP = "PLAYER_SHIP_RESOURCE_SYNC_TEST"

internal const val RESOURCE_SYNC_SHIP_XML = """
<FTL>
    <systemBlueprint name="drones">
        <type>drones</type>
        <startPower>1</startPower>
        <maxPower>1</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>
    <droneBlueprint name="TEST_RESOURCE_SYNC_REPAIR">
        <type>SHIP_REPAIR</type>
        <power>1</power>
        <speed>5</speed>
        <droneImage>test_ship_repair</droneImage>
    </droneBlueprint>
    <shipBlueprint name="PLAYER_SHIP_RESOURCE_SYNC_TEST" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="1" room="1"/>
            <engines power="1" max="1" room="2"/>
            <weapons power="1" max="1" room="3"/>
            <drones power="1" max="1" room="4"/>
        </systemList>
        <droneList count="1" drones="2">
            <drone name="TEST_RESOURCE_SYNC_REPAIR"/>
        </droneList>
    </shipBlueprint>
</FTL>
"""
