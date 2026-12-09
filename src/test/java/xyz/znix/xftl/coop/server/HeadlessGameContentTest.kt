package xyz.znix.xftl.coop.server

import org.jdom2.Element
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import xyz.znix.xftl.LazyShipBlueprint
import xyz.znix.xftl.coop.protocol.CoopCommandKind
import xyz.znix.xftl.coop.protocol.CampaignBallotKind
import xyz.znix.xftl.coop.protocol.CoopDifficulty
import xyz.znix.xftl.coop.protocol.COOP_PROTOCOL_VERSION
import xyz.znix.xftl.coop.protocol.CoopFrameCodec
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.GiftedBlueprint
import xyz.znix.xftl.coop.protocol.MAX_FRAME_BYTES
import xyz.znix.xftl.coop.protocol.StoreOfferKind
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.DialogueWindow
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.BlueOptions
import xyz.znix.xftl.game.Resource
import xyz.znix.xftl.game.ResourceSet
import xyz.znix.xftl.game.SilentSoundManager
import xyz.znix.xftl.sector.Beacon
import xyz.znix.xftl.sector.Choice
import xyz.znix.xftl.sector.EventText
import xyz.znix.xftl.sector.IEvent
import xyz.znix.xftl.sector.GameMap
import xyz.znix.xftl.systems.MainSystem
import xyz.znix.xftl.systems.Shields
import xyz.znix.xftl.weapons.IRoomTargetingWeapon
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class HeadlessGameContentTest {
    @get:Rule
    val temporary = TemporaryFolder()

    @Test
    fun everyStockPlayerHullVariantIsAvailableWithoutProfileFiltering() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val allPlayerVariants = loaded.content.blueprintManager.blueprints.values
                .filterIsInstance<LazyShipBlueprint>()
                .map { it.name }
                .filter { it.startsWith("PLAYER_SHIP_") }
                .toSortedSet()

            assertTrue(allPlayerVariants.size > 1)
            assertEquals(allPlayerVariants, loaded.playerShipBlueprintIds)
        }
    }

    @Test
    fun headlessBlueOptionIsEligibleWhenAnyPlayerHullMeetsItsRequirement() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val guestHull = loaded.playerShipBlueprintIds.first {
                it != loaded.defaultPlayerShipBlueprintId
            }
            val runtime = loaded.createFleetRuntime(
                "fleet-blue-option",
                listOf(
                    CoopSeatLoadout(1, loaded.defaultPlayerShipBlueprintId),
                    CoopSeatLoadout(2, guestHull),
                ),
            )
            val game = runtime.game
            val guest = game.opponents.first { it.coopSeatId == 2 }.ship
            val augment = game.blueprintManager.blueprints.values
                .filterIsInstance<AugmentBlueprint>()
                .first { candidate ->
                    game.player.augments.none { it.name == candidate.name } &&
                            guest.augments.none { it.name == candidate.name }
                }
            guest.augments.add(augment)
            assertFalse(game.player.augments.any { it.name == augment.name })
            assertTrue(game.getHeadlessCoopPlayerShips().contains(guest))
            assertTrue(BlueOptions.meets(guest, game.blueprintManager, augment.name, null, null))

            val event = game.eventManager.eventNames.asSequence()
                .sorted()
                .mapNotNull { game.eventManager.getOrNull(it)?.resolve() }
                .first { it.text != null }
            val window = DialogueWindow.forHeadless(game, game.player, event, 17) {}
            assertTrue(game.getHeadlessCoopPlayerShips().contains(guest))
            val branch: IEvent = event
            val choice = Choice(
                EventText("Test blue option"),
                lazyOf(branch),
                Element("choice").setAttribute("req", augment.name),
                "test-blue-option",
            )

            assertEquals(augment.name, choice.req)
            assertTrue(window.checkReq(choice))
        }
    }

    @Test
    fun loadsVanillaContentAndBuildsAHeadlessGameWithoutMediaDevices() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            assertTrue(loaded.gameplayFingerprint.matches(Regex("[0-9a-f]{64}")))
            assertTrue(loaded.content.sounds is SilentSoundManager)
            assertTrue(loaded.content.enableAdvancedEdition)
            assertEquals("PLAYER_SHIP_HARD", loaded.content.blueprintManager.defaultPlayerShip)

            val state = InGameState(
                null,
                loaded.content,
                loaded.content.blueprintManager.defaultPlayerShip,
                Difficulty.NORMAL,
                null,
            )
            assertEquals(GameMap.SECTOR_COUNT, state.gameMap.sectors.size)
            assertNotNull(state.player)
            assertNull(state.shipUI)

            val enemySpec = state.eventManager.getShips().sortedBy { it.name }.first()
            state.startHeadlessBattle(enemySpec.name, 3, 1234)
            val generatedEnemyIds = state.opponents.map { it.ship.type.name }
            val secondState = InGameState(
                null,
                loaded.content,
                loaded.content.blueprintManager.defaultPlayerShip,
                Difficulty.NORMAL,
                null,
            )
            secondState.startHeadlessBattle(enemySpec.name, 3, 1234)
            assertEquals(generatedEnemyIds, secondState.opponents.map { it.ship.type.name })

            val runtime = HeadlessBattleRuntime(state)
            val initial = runtime.snapshot(encounterId = 1)
            assertEquals("BATTLE", initial.phase)
            assertEquals(4, initial.ships.size)
            assertEquals(4, initial.ships.map { it.id }.toSet().size)
            state.player.rooms.first().oxygen = 0.37f
            assertEquals(
                0.37f,
                runtime.snapshot(1).ships.first().rooms.first { it.localRoomId == state.player.rooms.first().id }.oxygen,
                0.001f,
            )

            val player = initial.ships.first()
            val enemy = initial.ships[1]
            val weaponIndex = state.player.hardpoints.indexOfFirst {
                it.weapon is IRoomTargetingWeapon
            }
            assertTrue(weaponIndex >= 0)
            val weapon = state.player.hardpoints[weaponIndex].weapon!!
            val weaponPowerOff = runtime.handleCommand(
                1,
                CoopMessage.Command(7, 1, weaponIndex.toLong(), 0, CoopCommandKind.SET_WEAPON_POWER, 0),
            )
            assertTrue(weaponPowerOff.accepted)
            assertFalse(weapon.isPowered)
            val weaponPowerOn = runtime.handleCommand(
                1,
                CoopMessage.Command(8, 1, weaponIndex.toLong(), 0, CoopCommandKind.SET_WEAPON_POWER, 1),
            )
            assertTrue(weaponPowerOn.accepted)
            assertTrue(weapon.isPowered)
            val legalTarget = runtime.handleCommand(
                1,
                CoopMessage.Command(
                    1, 1, weaponIndex.toLong(), 0, CoopCommandKind.TARGET_ENEMY, enemy.rooms.first().id
                ),
            )
            assertTrue(legalTarget.accepted)
            val friendlyTarget = runtime.handleCommand(
                1,
                CoopMessage.Command(
                    2, 1, weaponIndex.toLong(), 1, CoopCommandKind.TARGET_ENEMY, player.rooms.first().id
                ),
            )
            assertEquals("INVALID_OR_UNSUPPORTED_ORDER", friendlyTarget.reason)
            assertTrue(player.weapons.isNotEmpty())
            assertTrue(player.reactorPower > 0)

            state.player.scrap = 500
            val upgradeIndex = state.player.systems.filterIsInstance<MainSystem>()
                .indexOfFirst { it.energyLevels < it.blueprint.maxPower }
            assertTrue(upgradeIndex >= 0)
            val upgradeable = state.player.systems.filterIsInstance<MainSystem>()[upgradeIndex]
            val upgradeEntity = player.systems[upgradeIndex].id
            val targetLevel = upgradeable.energyLevels + 1
            val systemUpgrade = runtime.handleCommand(
                1,
                CoopMessage.Command(
                    5, 1, upgradeEntity, 1, CoopCommandKind.UPGRADE_SYSTEM, targetLevel.toLong()
                ),
            )
            assertTrue(systemUpgrade.accepted)
            assertEquals(targetLevel, upgradeable.energyLevels)
            val reactorBefore = state.player.purchasedReactorPower
            val reactorUpgrade = runtime.handleCommand(
                1,
                CoopMessage.Command(6, 1, 0, 1, CoopCommandKind.UPGRADE_REACTOR, 1),
            )
            assertTrue(reactorUpgrade.accepted)
            assertEquals(reactorBefore + 1, state.player.purchasedReactorPower)

            val doorIndex = state.player.doors.indexOfFirst { it.isControllable }
            assertTrue(doorIndex >= 0)
            val door = state.player.doors[doorIndex]
            val doorEntity = player.doors[doorIndex].id
            val targetDoorOpen = !door.isSetOpen
            val doorCommand = runtime.handleCommand(
                1,
                CoopMessage.Command(
                    9, 1, doorEntity, 1, CoopCommandKind.SET_DOOR_OPEN,
                    if (targetDoorOpen) 1L else 0L,
                ),
            )
            assertTrue(doorCommand.accepted)
            assertEquals(targetDoorOpen, door.isSetOpen)
            assertEquals(targetDoorOpen, runtime.snapshot(1).ships.first().doors[doorIndex].open)
            enemy.doors.firstOrNull()?.let { enemyDoor ->
                val unauthorizedDoor = runtime.handleCommand(
                    1,
                    CoopMessage.Command(
                        10, 1, enemyDoor.id, 1, CoopCommandKind.SET_DOOR_OPEN,
                        if (enemyDoor.open) 0L else 1L,
                    ),
                )
                assertFalse(unauthorizedDoor.accepted)
            }

            val playerCrewList = state.player.crew.filterIsInstance<LivingCrew>()
            val stationCrew = playerCrewList.first { it.ownerShip === state.player }
            val saveStations = runtime.handleCommand(
                1,
                CoopMessage.Command(11, 1, 0, 1, CoopCommandKind.SAVE_CREW_POSITIONS, 0),
            )
            assertTrue(saveStations.accepted)
            val savedPosition = stationCrew.savedPosition
            assertNotNull(savedPosition)

            val playerCrew = player.crew[playerCrewList.indexOf(stationCrew)]
            val moveRoom = player.rooms.first { it.localRoomId != playerCrew.roomId }
            val move = runtime.handleCommand(
                1,
                CoopMessage.Command(
                    3, 1, playerCrew.id, 1, CoopCommandKind.MOVE_CREW, moveRoom.id
                ),
            )
            assertTrue(move.accepted)
            val movingCrew = runtime.snapshot(1).ships.first().crew.first { it.id == playerCrew.id }
            assertEquals(moveRoom.localRoomId, movingCrew.targetRoomId)
            enemy.crew.firstOrNull()?.let { enemyCrew ->
                val unauthorizedMove = runtime.handleCommand(
                    1,
                    CoopMessage.Command(
                        4, 1, enemyCrew.id, 2, CoopCommandKind.MOVE_CREW, player.rooms.first().id
                    ),
                )
                assertFalse(unauthorizedMove.accepted)
            }
            assertEquals(1, runtime.advance(1.0 / 60.0))
            val tickAfterMove = runtime.tick
            val returnStations = runtime.handleCommand(
                1,
                CoopMessage.Command(12, 1, 0, 2, CoopCommandKind.RETURN_CREW_POSITIONS, 0),
            )
            assertTrue(returnStations.accepted)
            assertEquals(savedPosition, stationCrew.pathingTarget?.shipPoint)

            assertEquals(4, runtime.advance(1.0))
            assertEquals(tickAfterMove + 4, runtime.tick)
            runtime.setHold(SimulationHold.EVENT, true)
            runtime.setHold(SimulationHold.TACTICAL, true)
            runtime.setHold(SimulationHold.EVENT, false)
            assertEquals(0, runtime.advance(1.0))
            assertEquals(tickAfterMove + 4, runtime.tick)
            runtime.setHold(SimulationHold.TACTICAL, false)
            assertEquals(1, runtime.advance(1.0 / 60.0))
            assertEquals(tickAfterMove + 5, runtime.tick)
        }
    }

    @Test
    fun coOpCampaignStartsAtTheEmptyStockBeacon() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val runtime = loaded.createBattleRuntime("campaign-start", 2)
            val snapshot = runtime.snapshot(1)

            assertNull(runtime.game.currentBeacon.ship)
            assertFalse(runtime.game.opponents.any { it.hostile })
            assertEquals(2, snapshot.ships.size)
            assertEquals(setOf(1, 2), snapshot.ships.mapNotNull { it.ownerSeatId }.toSet())
            assertTrue(snapshot.phase == "EVENT" || snapshot.phase == "CAMPAIGN")

            val guest = runtime.shipForSeat(2)!!
            val primaryPower = runtime.game.player.systems.filterIsInstance<MainSystem>()
                .associate { it.codename to it.powerSelected }
            val guestPower = guest.systems.filterIsInstance<MainSystem>()
                .associate { it.codename to it.powerSelected }
            assertEquals(primaryPower, guestPower)

            val guestShields = guest.systems.filterIsInstance<Shields>().single()
            assertTrue(guestShields.selectedShieldBars > 0)
            guestShields.activeShields = 0
            runtime.setHold(SimulationHold.EVENT, false)
            repeat(130) {
                runtime.advance(1.0 / HeadlessBattleRuntime.TICKS_PER_SECOND)
            }
            assertTrue(runtime.tick > 0)
            assertTrue(guestShields.activeShields > 0)
        }
    }

    @Test
    fun serverStartsBattlePublishesSnapshotAndRoutesOrders() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            var runtimeDifficulty: Difficulty? = null
            val runtimeFactory = object : CoopRuntimeFactory {
                override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                    createTestBattleRuntime(
                        loaded,
                        gameId,
                        (1..seatCount).map { CoopSeatLoadout(it, loaded.defaultPlayerShipBlueprintId) },
                        Difficulty.NORMAL,
                    )

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                ): HeadlessBattleRuntime = createTestBattleRuntime(loaded, gameId, seats, Difficulty.NORMAL)

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                    difficulty: CoopDifficulty,
                ): HeadlessBattleRuntime =
                    createTestBattleRuntime(loaded, gameId, seats, Difficulty.valueOf(difficulty.name)).also {
                        runtimeDifficulty = it.game.difficulty
                    }
            }
            CoopServer(
                InetAddress.getLoopbackAddress(),
                0,
                "test-build",
                loaded.gameplayFingerprint,
                runtimeFactory = runtimeFactory,
                availableHullIds = loaded.playerShipBlueprintIds,
                defaultHullId = loaded.defaultPlayerShipBlueprintId,
            ).use { server ->
                server.start()
                connect(server.localPort).use { host ->
                    connect(server.localPort).use { guest ->
                        host.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                        guest.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                        host.receive<CoopMessage.HelloAccepted>()
                        guest.receive<CoopMessage.HelloAccepted>()

                        host.send(CoopMessage.CreateLobby("captain"))
                        val lobby = host.receive<CoopMessage.LobbyCreated>()
                        host.receive<CoopMessage.LobbyState>()
                        host.send(CoopMessage.SetDifficulty(CoopDifficulty.HARD))
                        assertEquals(CoopDifficulty.HARD, host.receive<CoopMessage.LobbyState>().difficulty)
                        guest.send(CoopMessage.JoinLobby(lobby.inviteCode, "guest"))
                        guest.receive<CoopMessage.LobbyJoined>()
                        host.receive<CoopMessage.LobbyState>()
                        guest.receive<CoopMessage.LobbyState>()
                        val guestHull = loaded.playerShipBlueprintIds.first {
                            it != loaded.defaultPlayerShipBlueprintId
                        }
                        guest.send(CoopMessage.SelectHull(guestHull))
                        host.receive<CoopMessage.LobbyState>()
                        guest.receive<CoopMessage.LobbyState>()
                        guest.send(CoopMessage.SetReady(true))
                        host.receive<CoopMessage.LobbyState>()
                        guest.receive<CoopMessage.LobbyState>()

                        host.send(CoopMessage.StartLobby)
                        host.receive<CoopMessage.GameStarted>()
                        guest.receive<CoopMessage.GameStarted>()
                        val started = host.receive<CoopMessage.LobbyState>()
                        guest.receive<CoopMessage.LobbyState>()
                        assertEquals(CoopDifficulty.HARD, started.difficulty)
                        assertEquals(Difficulty.HARD, runtimeDifficulty)
                        val snapshot = host.receiveBattleSnapshot()
                        guest.receiveBattleSnapshot()

                        assertEquals(4, snapshot.ships.size)
                        assertEquals("BATTLE", snapshot.phase)
                        val guestShip = snapshot.ships.first { it.ownerSeatId == 2 }
                        assertEquals(guestHull, guestShip.blueprintId)
                        val guestSystem = guestShip.systems.first()
                        host.send(
                            CoopMessage.Command(
                                1,
                                snapshot.encounterId,
                                guestSystem.id,
                                started.revision,
                                CoopCommandKind.SET_SYSTEM_POWER,
                                guestSystem.selectedPower.toLong(),
                            ),
                        )
                        assertFalse(host.receive<CoopMessage.CommandResult>().accepted)
                        val system = snapshot.ships.first { it.ownerSeatId == 1 }.systems.first()
                        host.send(
                            CoopMessage.Command(
                                2,
                                snapshot.encounterId,
                                system.id,
                                started.revision,
                                CoopCommandKind.SET_SYSTEM_POWER,
                                system.selectedPower.toLong(),
                            ),
                        )
                        assertTrue(host.receive<CoopMessage.CommandResult>().accepted)
                        guest.send(
                            CoopMessage.Command(
                                1,
                                snapshot.encounterId,
                                guestSystem.id,
                                started.revision + 1,
                                CoopCommandKind.SET_SYSTEM_POWER,
                                guestSystem.selectedPower.toLong(),
                            ),
                        )
                        val guestPowerResult = guest.receive<CoopMessage.CommandResult>()
                        assertTrue(guestPowerResult.accepted)

                        val hostShip = snapshot.ships.first { it.ownerSeatId == 1 }
                        val door = hostShip.doors.first()
                        host.send(
                            CoopMessage.Command(
                                3,
                                snapshot.encounterId,
                                door.id,
                                guestPowerResult.revision,
                                CoopCommandKind.SET_DOOR_OPEN,
                                if (door.open) 0L else 1L,
                            ),
                        )
                        val doorResult = host.receive<CoopMessage.CommandResult>()
                        assertTrue(doorResult.accepted)
                        var updatedSnapshot = host.receiveBattleSnapshot()
                        while (updatedSnapshot.revision < doorResult.revision)
                            updatedSnapshot = host.receiveBattleSnapshot()
                        val updatedDoor = updatedSnapshot.ships.first { it.ownerSeatId == 1 }
                            .doors.first { it.id == door.id }
                        assertEquals(!door.open, updatedDoor.open)
                    }
                }
            }
        }
    }

    @Test
    fun pausingOneRunningSessionDoesNotStopAnotherAndCrossSessionClaimsAreRejected() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val runtimes = ConcurrentHashMap<String, HeadlessBattleRuntime>()
            val delegate = battleRuntimeFactory(loaded)
            val factory = object : CoopRuntimeFactory {
                override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                    delegate.create(gameId, seatCount).also { runtimes[gameId] = it }

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                ): HeadlessBattleRuntime = delegate.createFleet(gameId, seats).also { runtimes[gameId] = it }

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                    difficulty: CoopDifficulty,
                ): HeadlessBattleRuntime =
                    delegate.createFleet(gameId, seats, difficulty).also { runtimes[gameId] = it }
            }
            CoopServer(
                InetAddress.getLoopbackAddress(),
                0,
                "test-build",
                loaded.gameplayFingerprint,
                runtimeFactory = factory,
                availableHullIds = loaded.playerShipBlueprintIds,
                defaultHullId = loaded.defaultPlayerShipBlueprintId,
                maxConnections = 5,
                maxSessions = 2,
                reconnectGraceMillis = 100,
            ).use { server ->
                server.start()
                val peers = List(5) { connect(server.localPort) }
                try {
                    peers.forEach {
                        it.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                        it.receive<CoopMessage.HelloAccepted>()
                    }

                    fun createStartedLobby(
                        host: TestPeer,
                        guest: TestPeer,
                        name: String,
                        hostHull: String? = null,
                    ): Pair<String, CoopMessage.BattleSnapshot> {
                        host.send(CoopMessage.CreateLobby("$name-host"))
                        val lobby = host.receive<CoopMessage.LobbyCreated>()
                        host.receive<CoopMessage.LobbyState>()
                        guest.send(CoopMessage.JoinLobby(lobby.inviteCode, "$name-guest"))
                        guest.receive<CoopMessage.LobbyJoined>()
                        host.receive<CoopMessage.LobbyState>()
                        guest.receive<CoopMessage.LobbyState>()
                        hostHull?.let {
                            host.send(CoopMessage.SelectHull(it))
                            host.receive<CoopMessage.LobbyState>()
                            guest.receive<CoopMessage.LobbyState>()
                        }
                        guest.send(CoopMessage.SetReady(true))
                        host.receive<CoopMessage.LobbyState>()
                        guest.receive<CoopMessage.LobbyState>()
                        host.send(CoopMessage.StartLobby)
                        host.receive<CoopMessage.GameStarted>()
                        guest.receive<CoopMessage.GameStarted>()
                        host.receive<CoopMessage.LobbyState>()
                        guest.receive<CoopMessage.LobbyState>()
                        val snapshot = host.receiveBattleSnapshot()
                        guest.receiveBattleSnapshot()
                        return lobby.gameId to snapshot
                    }

                    val (gameA, snapshotA) = createStartedLobby(peers[0], peers[1], "session-a")
                    val differentHull = loaded.playerShipBlueprintIds.first {
                        it != loaded.defaultPlayerShipBlueprintId
                    }
                    val (gameB, snapshotB) =
                        createStartedLobby(peers[2], peers[3], "session-b", differentHull)
                    assertFalse(gameA == gameB)

                    val runtimeA = runtimes[gameA] ?: error("Session A runtime was not created")
                    val runtimeB = runtimes[gameB] ?: error("Session B runtime was not created")
                    assertEquals("BATTLE", runtimeA.snapshot(1).phase)
                    assertEquals("BATTLE", runtimeB.snapshot(1).phase)

                    peers[4].send(CoopMessage.RestoreSeatClaim(gameB, "session-b-host"))
                    assertEquals("RESTORE_REJECTED", peers[4].receive<CoopMessage.Error>().code)

                    val systemIdsA = snapshotA.ships.flatMap { it.systems }.map { it.id }.toSet()
                    val systemB = snapshotB.ships.flatMap { it.systems }.first { it.id !in systemIdsA }
                    peers[0].send(
                        CoopMessage.Command(
                            1,
                            snapshotB.encounterId,
                            systemB.id,
                            snapshotA.revision,
                            CoopCommandKind.SET_SYSTEM_POWER,
                            systemB.selectedPower.toLong(),
                        ),
                    )
                    assertFalse(peers[0].receiveCommandResult().accepted)

                    peers[0].send(CoopMessage.RequestPause)
                    peers[0].receivePauseState()
                    peers[1].receivePauseState()
                    val pausedTick = runtimeA.tick
                    val otherTick = runtimeB.tick
                    Thread.sleep(250)
                    assertEquals(pausedTick, runtimeA.tick)
                    assertTrue(runtimeB.tick > otherTick)

                    peers[1].close()
                    val openedVote = peers[0].receiveReconnectVoteState()
                    assertFalse(openedVote.resolved)
                    peers[0].send(CoopMessage.ReconnectVote(resume = false))
                    assertTrue(peers[0].receiveReconnectVoteState().ended)
                    peers[0].receiveSessionEnded()
                    val tickBeforeEndCheck = runtimeB.tick
                    Thread.sleep(200)
                    assertTrue(runtimeB.tick > tickBeforeEndCheck)
                } finally {
                    peers.forEach(TestPeer::close)
                }
            }
        }
    }

    @Test
    fun lobbyRejectsDuplicateNamesCaseInsensitively() {
        CoopServer(InetAddress.getLoopbackAddress(), 0, "test-build", "test-fingerprint").use { server ->
            server.start()
            connect(server.localPort).use { host ->
                connect(server.localPort).use { guest ->
                    listOf(host, guest).forEach {
                        it.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", "test-fingerprint"))
                        it.receive<CoopMessage.HelloAccepted>()
                    }
                    host.send(CoopMessage.CreateLobby("Captain"))
                    val lobby = host.receive<CoopMessage.LobbyCreated>()
                    host.receive<CoopMessage.LobbyState>()
                    guest.send(CoopMessage.JoinLobby(lobby.inviteCode, "captain"))
                    assertEquals("NAME_TAKEN", guest.receive<CoopMessage.Error>().code)
                }
            }
        }
    }

    @Test
    fun loopbackStorePurchaseChargesOnlyTheFirstBuyerForTheLastResource() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            var runtime: HeadlessBattleRuntime? = null
            val runtimeFactory = safeCampaignRuntimeFactory(loaded) { created ->
                created.game.currentBeacon.hasStore = true
                created.storeAtCurrentBeacon()!!.availableResources[Resource.FUEL] = 1
                created.shipForSeat(1)!!.scrap = 1000
                created.shipForSeat(2)!!.scrap = 1000
                runtime = created
            }
            val checkpointDirectory = temporary.root.toPath().resolve("purchase-checkpoints")
            CoopServer(
                InetAddress.getLoopbackAddress(),
                0,
                "test-build",
                loaded.gameplayFingerprint,
                runtimeFactory = runtimeFactory,
                availableHullIds = loaded.playerShipBlueprintIds,
                defaultHullId = loaded.defaultPlayerShipBlueprintId,
                checkpointDirectory = checkpointDirectory,
            ).use { server ->
                server.start()
                connect(server.localPort).use { host ->
                    connect(server.localPort).use { guest ->
                        val peers = listOf(host, guest)
                        peers.forEach {
                            it.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                            it.receive<CoopMessage.HelloAccepted>()
                        }
                        host.send(CoopMessage.CreateLobby("host"))
                        val lobby = host.receive<CoopMessage.LobbyCreated>()
                        host.receive<CoopMessage.LobbyState>()
                        guest.send(CoopMessage.JoinLobby(lobby.inviteCode, "guest"))
                        guest.receive<CoopMessage.LobbyJoined>()
                        peers.forEach { it.receiveCampaignLobbyState() }
                        guest.send(CoopMessage.SetReady(true))
                        peers.forEach { it.receiveCampaignLobbyState() }
                        host.send(CoopMessage.StartLobby)
                        peers.forEach {
                            it.receive<CoopMessage.GameStarted>()
                            it.receiveCampaignLobbyState()
                            it.receiveBattleSnapshot()
                        }

                        host.send(CoopMessage.RequestStoreInventory)
                        val inventory = host.receiveStoreInventory()
                        assertEquals(1, inventory.resources["FUEL"])
                        val revision = inventory.revision
                        val hostFuel = runtime!!.shipForSeat(1)!!.fuelCount
                        val guestFuel = runtime!!.shipForSeat(2)!!.fuelCount
                        val hostScrap = runtime!!.shipForSeat(1)!!.scrap
                        val guestScrap = runtime!!.shipForSeat(2)!!.scrap
                        host.send(CoopMessage.StorePurchase(1, revision, StoreOfferKind.RESOURCE, 0, "FUEL"))
                        guest.send(CoopMessage.StorePurchase(1, revision, StoreOfferKind.RESOURCE, 0, "FUEL"))

                        val results = peers.map { it.receiveStoreTransactionResult() }
                        assertEquals(1, results.count { it.accepted })
                        assertEquals(1, results.count { !it.accepted && it.reason == "STALE_REVISION" })
                        assertEquals(0, runtime!!.storeAtCurrentBeacon()!!.availableResources[Resource.FUEL] ?: 0)
                        assertEquals(1, listOf(1, 2).sumOf { seatId ->
                            runtime!!.shipForSeat(seatId)!!.fuelCount -
                                if (seatId == 1) hostFuel else guestFuel
                        })
                        assertEquals(
                            hostScrap + guestScrap -
                                Resource.FUEL.getBlueprint(runtime!!.game)!!.cost,
                            listOf(1, 2).sumOf { runtime!!.shipForSeat(it)!!.scrap },
                        )
                        val checkpointPath = checkpointDirectory.resolve("${lobby.gameId}.coop.xml")
                        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                        while (!Files.exists(checkpointPath) && System.nanoTime() < deadline)
                            Thread.sleep(5)
                        assertTrue(Files.exists(checkpointPath))
                        val saved = CoopCheckpointStore(checkpointPath, loaded.gameplayFingerprint).load(loaded.content)
                        assertEquals(results.first { it.accepted }.revision, saved.committedRevision)
                        assertEquals(
                            0,
                            saved.createRuntime().storeAtCurrentBeacon()!!.availableResources[Resource.FUEL] ?: 0,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun restoredServerReclaimsUniqueNamesWithFreshCredentialsAndRollbackNotice() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val gameId = "checkpoint-restart"
            val runtime = loaded.createFleetRuntime(
                gameId,
                listOf(
                    CoopSeatLoadout(1, loaded.defaultPlayerShipBlueprintId),
                    CoopSeatLoadout(2, loaded.defaultPlayerShipBlueprintId),
                ),
            )
            runtime.headlessEventState()?.second?.let { event ->
                check(runtime.chooseHeadlessEventOption(event.choices.first { it.enabled }.choiceId))
            }
            runtime.game.player.fuelCount = 2
            val checkpointDirectory = temporary.root.toPath().resolve("checkpoints")
            CoopCheckpointStore(
                checkpointDirectory.resolve("$gameId.coop.xml"),
                loaded.gameplayFingerprint,
            ).save(
                runtime,
                gameId,
                listOf(CheckpointSeat(1, "Captain"), CheckpointSeat(2, "Guest")),
                committedRevision = 44,
            )
            CoopServer(
                InetAddress.getLoopbackAddress(),
                0,
                "test-build",
                loaded.gameplayFingerprint,
                runtimeFactory = loaded.coopRuntimeFactory(),
                availableHullIds = loaded.playerShipBlueprintIds,
                defaultHullId = loaded.defaultPlayerShipBlueprintId,
                checkpointDirectory = checkpointDirectory,
            ).use { server ->
                server.start()
                connect(server.localPort).use { host ->
                    connect(server.localPort).use { guest ->
                        listOf(host, guest).forEach {
                            it.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                            it.receive<CoopMessage.HelloAccepted>()
                        }
                        host.send(CoopMessage.RestoreSeatClaim(gameId, "captain"))
                        val hostSeat = host.receive<CoopMessage.SeatReclaimed>()
                        val hostNotice = host.receive<CoopMessage.CheckpointNotice>()
                        assertEquals(1, hostSeat.seatId)
                        assertEquals(44, hostNotice.committedRevision)
                        assertTrue(hostNotice.notice.contains("revision 44"))
                        host.receive<CoopMessage.GameStarted>()

                        guest.send(CoopMessage.RestoreSeatClaim(gameId, "GUEST"))
                        val guestSeat = guest.receive<CoopMessage.SeatReclaimed>()
                        val guestNotice = guest.receive<CoopMessage.CheckpointNotice>()
                        assertEquals(2, guestSeat.seatId)
                        assertEquals(44, guestNotice.committedRevision)
                        assertTrue(hostSeat.reconnectCredential.isNotBlank())
                        assertTrue(guestSeat.reconnectCredential.isNotBlank())
                        assertTrue(hostSeat.reconnectCredential != guestSeat.reconnectCredential)

                        connect(server.localPort).use { impostor ->
                            impostor.send(
                                CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint),
                            )
                            impostor.receive<CoopMessage.HelloAccepted>()
                            impostor.send(CoopMessage.RestoreSeatClaim(gameId, "captain"))
                            assertEquals("RESTORE_REJECTED", impostor.receive<CoopMessage.Error>().code)
                        }
                    }
                }
            }
        }
    }

    @Test
    fun serverRestoresAndReclaimsMultipleCampaignsIndependently() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val checkpointDirectory = temporary.root.toPath().resolve("multi-checkpoints")
            listOf("campaign-a" to 11L, "campaign-b" to 29L, "campaign-ended" to 37L)
                .forEach { (gameId, revision) ->
                    val runtime = loaded.createFleetRuntime(
                        gameId,
                        listOf(
                            CoopSeatLoadout(1, loaded.defaultPlayerShipBlueprintId),
                            CoopSeatLoadout(2, loaded.defaultPlayerShipBlueprintId),
                        ),
                    )
                    runtime.headlessEventState()?.second?.let { event ->
                        check(runtime.chooseHeadlessEventOption(event.choices.first { it.enabled }.choiceId))
                    }
                    CoopCheckpointStore(
                        checkpointDirectory.resolve("$gameId.coop.xml"),
                        loaded.gameplayFingerprint,
                    ).save(
                        runtime,
                        gameId,
                        listOf(CheckpointSeat(1, "$gameId-host"), CheckpointSeat(2, "$gameId-guest")),
                        committedRevision = revision,
                    )
                }
            Files.writeString(checkpointDirectory.resolve("campaign-ended.ended"), "ended\n")

            CoopServer(
                InetAddress.getLoopbackAddress(),
                0,
                "test-build",
                loaded.gameplayFingerprint,
                runtimeFactory = loaded.coopRuntimeFactory(),
                availableHullIds = loaded.playerShipBlueprintIds,
                defaultHullId = loaded.defaultPlayerShipBlueprintId,
                checkpointDirectory = checkpointDirectory,
                maxConnections = 6,
            ).use { server ->
                server.start()
                val peers = List(5) { connect(server.localPort) }
                try {
                    peers.forEach {
                        it.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                        it.receive<CoopMessage.HelloAccepted>()
                    }
                    val claims = listOf(
                        Triple(0, "campaign-a", "campaign-a-host"),
                        Triple(1, "campaign-a", "campaign-a-guest"),
                        Triple(2, "campaign-b", "campaign-b-host"),
                        Triple(3, "campaign-b", "campaign-b-guest"),
                    )
                    claims.forEach { (peerIndex, gameId, name) ->
                        val peer = peers[peerIndex]
                        peer.send(CoopMessage.RestoreSeatClaim(gameId, name))
                        peer.receive<CoopMessage.SeatReclaimed>()
                        val notice = peer.receive<CoopMessage.CheckpointNotice>()
                        peer.receive<CoopMessage.GameStarted>()
                        assertEquals(if (gameId == "campaign-a") 11L else 29L, notice.committedRevision)
                    }
                    peers[4].send(CoopMessage.RestoreSeatClaim("campaign-ended", "campaign-ended-host"))
                    assertEquals("RESTORE_REJECTED", peers[4].receive<CoopMessage.Error>().code)
                } finally {
                    peers.forEach(TestPeer::close)
                }
            }
        }
    }

    @Test
    fun safeBeaconGiftIsAtomicAndTransfersCrewOwnershipOnlyOnCommit() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val runtime = loaded.createFleetRuntime(
                "safe-gift",
                listOf(
                    CoopSeatLoadout(1, loaded.defaultPlayerShipBlueprintId),
                    CoopSeatLoadout(2, loaded.defaultPlayerShipBlueprintId),
                ),
            )
            runtime.headlessEventState()?.second?.let { event ->
                check(runtime.chooseHeadlessEventOption(event.choices.single { it.enabled }.choiceId))
            }
            val donor = runtime.shipForSeat(1)!!
            val recipient = runtime.shipForSeat(2)!!
            val crew = donor.crew.filterIsInstance<LivingCrew>().first { it.ownerShip === donor }
            val crewId = runtime.snapshot(1).ships.first { it.ownerSeatId == 1 }
                .crew.first { it.name == crew.info.name }.id
            val weapon = loaded.content.blueprintManager.blueprints.values
                .filterIsInstance<xyz.znix.xftl.weapons.AbstractWeaponBlueprint>()
                .first()
            donor.cargoBlueprints[0] = weapon
            donor.fuelCount = 5
            donor.scrap = 20
            val recipientFuel = recipient.fuelCount
            val recipientScrap = recipient.scrap
            val gift = CoopMessage.FleetGift(
                1,
                0,
                2,
                1,
                0,
                0,
                3,
                listOf(GiftedBlueprint(0, weapon.name)),
                listOf(crewId),
            )

            assertEquals(
                "INVALID_CREW",
                runtime.applyFleetGift(
                    1,
                    gift.copy(crewEntityIds = listOf(Long.MAX_VALUE)),
                ),
            )
            assertEquals(5, donor.fuelCount)
            assertEquals(20, donor.scrap)
            assertSame(weapon, donor.cargoBlueprints[0])
            assertSame(donor, crew.ownerShip)

            assertNull(runtime.applyFleetGift(1, gift))
            assertEquals(4, donor.fuelCount)
            assertEquals(recipientFuel + 1, recipient.fuelCount)
            assertEquals(17, donor.scrap)
            assertEquals(recipientScrap + 3, recipient.scrap)
            assertNull(donor.cargoBlueprints[0])
            assertTrue(
                recipient.cargoBlueprints.any { it === weapon } ||
                    recipient.hardpoints.any { it.weapon?.type === weapon },
            )
            assertSame(recipient, crew.ownerShip)
            assertSame(recipient, crew.room.ship)
        }
    }

    @Test
    fun loopbackCompetingSafeBeaconGiftsCommitOnlyOneTransaction() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            var runtime: HeadlessBattleRuntime? = null
            val runtimeFactory = safeCampaignRuntimeFactory(loaded) { runtime = it }
            CoopServer(
                InetAddress.getLoopbackAddress(),
                0,
                "test-build",
                loaded.gameplayFingerprint,
                runtimeFactory = runtimeFactory,
                availableHullIds = loaded.playerShipBlueprintIds,
                defaultHullId = loaded.defaultPlayerShipBlueprintId,
            ).use { server ->
                server.start()
                connect(server.localPort).use { host ->
                    connect(server.localPort).use { guest ->
                        val peers = listOf(host, guest)
                        peers.forEach {
                            it.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                            it.receive<CoopMessage.HelloAccepted>()
                        }
                        host.send(CoopMessage.CreateLobby("host"))
                        val lobby = host.receive<CoopMessage.LobbyCreated>()
                        host.receive<CoopMessage.LobbyState>()
                        guest.send(CoopMessage.JoinLobby(lobby.inviteCode, "guest"))
                        guest.receive<CoopMessage.LobbyJoined>()
                        peers.forEach { it.receiveCampaignLobbyState() }
                        guest.send(CoopMessage.SetReady(true))
                        peers.forEach { it.receiveCampaignLobbyState() }
                        host.send(CoopMessage.StartLobby)
                        peers.forEach { it.receive<CoopMessage.GameStarted>() }
                        val started = host.receiveCampaignLobbyState()
                        guest.receiveCampaignLobbyState()
                        peers.forEach { it.receiveBattleSnapshot() }
                        val revision = started.revision
                        val hostFuel = runtime!!.shipForSeat(1)!!.fuelCount
                        val guestFuel = runtime!!.shipForSeat(2)!!.fuelCount
                        val requests = listOf(
                            CoopMessage.FleetGift(1, revision, 2, 1, 0, 0, 0, emptyList(), emptyList()),
                            CoopMessage.FleetGift(1, revision, 1, 1, 0, 0, 0, emptyList(), emptyList()),
                        )
                        peers.forEachIndexed { index, peer -> peer.send(requests[index]) }

                        val results = peers.map { it.receiveStoreTransactionResult() }
                        assertEquals(1, results.count { it.accepted })
                        assertEquals(1, results.count { !it.accepted && it.reason == "STALE_REVISION" })
                        val acceptedPeer = results.indexOfFirst { it.accepted }
                        peers[acceptedPeer].send(requests[acceptedPeer])
                        assertTrue(peers[acceptedPeer].receiveStoreTransactionResult().accepted)
                        assertEquals(hostFuel + guestFuel, runtime!!.shipForSeat(1)!!.fuelCount +
                            runtime!!.shipForSeat(2)!!.fuelCount)
                    }
                }
            }
        }
    }

    @Test
    fun absentGuestIsRemovedWhenHostResumesAndCannotRejoinOrBeReplaced() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            CoopServer(
                InetAddress.getLoopbackAddress(),
                0,
                "test-build",
                loaded.gameplayFingerprint,
                runtimeFactory = loaded.coopRuntimeFactory(),
                availableHullIds = loaded.playerShipBlueprintIds,
                defaultHullId = loaded.defaultPlayerShipBlueprintId,
                reconnectGraceMillis = 100,
            ).use { server ->
                server.start()
                connect(server.localPort).use { host ->
                    host.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                    host.receive<CoopMessage.HelloAccepted>()
                    host.send(CoopMessage.CreateLobby("host"))
                    val lobby = host.receive<CoopMessage.LobbyCreated>()
                    host.receive<CoopMessage.LobbyState>()

                    val guest = connect(server.localPort)
                    guest.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                    guest.receive<CoopMessage.HelloAccepted>()
                    guest.send(CoopMessage.JoinLobby(lobby.inviteCode, "guest"))
                    val joined = guest.receive<CoopMessage.LobbyJoined>()
                    host.receive<CoopMessage.LobbyState>()
                    guest.receive<CoopMessage.LobbyState>()
                    guest.send(CoopMessage.SetReady(true))
                    host.receive<CoopMessage.LobbyState>()
                    guest.receive<CoopMessage.LobbyState>()

                    host.send(CoopMessage.StartLobby)
                    host.receive<CoopMessage.GameStarted>()
                    guest.receive<CoopMessage.GameStarted>()
                    host.receive<CoopMessage.LobbyState>()
                    guest.receive<CoopMessage.LobbyState>()
                    val initialSnapshot = host.receiveBattleSnapshot()
                    guest.receiveBattleSnapshot()
                    assertEquals(setOf(1, 2), initialSnapshot.ships.mapNotNull { it.ownerSeatId }.toSet())

                    guest.close()
                    host.receiveIgnoringSnapshots<CoopMessage.SeatReserved>()
                    assertTrue(host.receiveIgnoringSnapshots<CoopMessage.PauseState>().reconnectHold)
                    host.receiveIgnoringSnapshots<CoopMessage.LobbyState>()
                    host.receiveIgnoringSnapshots<CoopMessage.ReconnectVoteState>()
                    host.send(CoopMessage.ReconnectVote(resume = true))
                    assertTrue(host.receiveIgnoringSnapshots<CoopMessage.ReconnectVoteState>().resolved)
                    assertFalse(host.receiveIgnoringSnapshots<CoopMessage.PauseState>().reconnectHold)
                    val resumed = host.receiveIgnoringSnapshots<CoopMessage.LobbyState>()
                    assertEquals(listOf(1), resumed.seats.map { it.seatId })
                    var snapshot: CoopMessage.BattleSnapshot
                    do {
                        snapshot = host.receiveBattleSnapshot()
                    } while (snapshot.ships.any { it.ownerSeatId == 2 })
                    assertEquals(setOf(1), snapshot.ships.mapNotNull { it.ownerSeatId }.toSet())

                    connect(server.localPort).use { returning ->
                        returning.send(
                            CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint),
                        )
                        returning.receive<CoopMessage.HelloAccepted>()
                        returning.send(
                            CoopMessage.Reconnect(lobby.gameId, joined.seatId, joined.reconnectCredential),
                        )
                        assertEquals("RECONNECT_REJECTED", returning.receive<CoopMessage.Error>().code)
                    }
                    connect(server.localPort).use { late ->
                        late.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                        late.receive<CoopMessage.HelloAccepted>()
                        late.send(CoopMessage.JoinLobby(lobby.inviteCode, "late"))
                        assertEquals("LOBBY_UNAVAILABLE", late.receive<CoopMessage.Error>().code)
                    }
                }
            }
        }
    }

    @Test
    fun threeSelectedHullsFightThreeEnemiesAndEachSeatControlsOnlyItsHull() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val hullIds = (listOf(loaded.defaultPlayerShipBlueprintId) +
                    loaded.playerShipBlueprintIds.filterNot { it == loaded.defaultPlayerShipBlueprintId }.sorted())
                .take(3)
            assertEquals(3, hullIds.distinct().size)
            CoopServer(
                InetAddress.getLoopbackAddress(),
                0,
                "test-build",
                loaded.gameplayFingerprint,
                runtimeFactory = battleRuntimeFactory(loaded),
                availableHullIds = loaded.playerShipBlueprintIds,
                defaultHullId = loaded.defaultPlayerShipBlueprintId,
            ).use { server ->
                server.start()
                connect(server.localPort).use { host ->
                    connect(server.localPort).use { second ->
                        connect(server.localPort).use { third ->
                            val peers = listOf(host, second, third)
                            peers.forEach {
                                it.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                                it.receive<CoopMessage.HelloAccepted>()
                            }

                            host.send(CoopMessage.CreateLobby("host"))
                            val lobby = host.receive<CoopMessage.LobbyCreated>()
                            host.receive<CoopMessage.LobbyState>()
                            second.send(CoopMessage.JoinLobby(lobby.inviteCode, "second"))
                            second.receive<CoopMessage.LobbyJoined>()
                            peers.take(2).forEach { it.receive<CoopMessage.LobbyState>() }
                            third.send(CoopMessage.JoinLobby(lobby.inviteCode, "third"))
                            third.receive<CoopMessage.LobbyJoined>()
                            peers.forEach { it.receive<CoopMessage.LobbyState>() }

                            listOf(second to hullIds[1], third to hullIds[2]).forEach { (peer, hullId) ->
                                peer.send(CoopMessage.SelectHull(hullId))
                                peers.forEach { it.receive<CoopMessage.LobbyState>() }
                            }
                            listOf(second, third).forEach { peer ->
                                peer.send(CoopMessage.SetReady(true))
                                peers.forEach { it.receive<CoopMessage.LobbyState>() }
                            }

                            host.send(CoopMessage.StartLobby)
                            peers.forEach {
                                it.receive<CoopMessage.GameStarted>()
                                it.receive<CoopMessage.LobbyState>()
                            }
                            val snapshot = host.receiveBattleSnapshot()
                            peers.drop(1).forEach { it.receiveBattleSnapshot() }

                            assertEquals(6, snapshot.ships.size)
                            assertEquals(setOf(1, 2, 3), snapshot.ships.mapNotNull { it.ownerSeatId }.toSet())
                            assertEquals(
                                hullIds.toSet(),
                                snapshot.ships.filter { it.ownerSeatId != null }.map { it.blueprintId }.toSet(),
                            )
                            assertTrue(CoopFrameCodec.encode(snapshot).size < MAX_FRAME_BYTES)

                            var revision = snapshot.revision
                            peers.forEachIndexed { index, peer ->
                                val ship = snapshot.ships.first { it.ownerSeatId == index + 1 }
                                val system = ship.systems.first()
                                peer.send(
                                    CoopMessage.Command(
                                        1,
                                        snapshot.encounterId,
                                        system.id,
                                        revision,
                                        CoopCommandKind.SET_SYSTEM_POWER,
                                        system.selectedPower.toLong(),
                                    ),
                                )
                                assertTrue(peer.receive<CoopMessage.CommandResult>().accepted)
                                revision++
                            }
                        }
                    }
                }
            }
        }
    }

    @Test
    fun ownerCanRecallGuestCrewAtASafeBeaconWithoutChangingOwnership() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val guestHull = loaded.playerShipBlueprintIds.first {
                it != loaded.defaultPlayerShipBlueprintId
            }
            val runtime = loaded.createFleetRuntime(
                "crew-recall",
                listOf(
                    CoopSeatLoadout(1, loaded.defaultPlayerShipBlueprintId),
                    CoopSeatLoadout(2, guestHull),
                ),
            )
            val game = runtime.game
            val home = game.player
            runtime.advance(1.0 / 60.0)
            val guestHullShip = game.opponents.first { it.coopSeatId == 2 }.ship
            game.opponents.forEach { it.hostile = false }
            assertFalse(game.isInDanger)
            runtime.advance(1.0 / 60.0)
            assertSame(guestHullShip, game.opponents.first { it.coopSeatId == 2 }.ship)

            val crew = home.crew.filterIsInstance<LivingCrew>().first()
            crew.teleportInstantlyTo(guestHullShip.rooms.first(), updateVisuals = false)
            val snapshot = runtime.snapshot(1)
            val homeSnapshot = snapshot.ships.first { it.ownerSeatId == 1 }
            val crewId = snapshot.ships.first { it.ownerSeatId == 2 }.crew
                .first { it.ownerShipId == homeSnapshot.id }.id

            val unauthorized = runtime.handleCommand(
                2,
                CoopMessage.Command(1, 1, crewId, 0, CoopCommandKind.RECALL_GUEST, 0),
            )
            assertFalse(unauthorized.accepted)
            val recalled = runtime.handleCommand(
                1,
                CoopMessage.Command(1, 1, crewId, 0, CoopCommandKind.RECALL_GUEST, 0),
            )
            assertTrue(recalled.accepted)
            assertTrue(crew.ownerShip === home)
            assertTrue(crew.room.ship === home)
        }
    }

    @Test
    fun removingDisconnectedSeatsRemovesTheirHullAndCanPromoteAnotherHull() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val hulls = (listOf(loaded.defaultPlayerShipBlueprintId) +
                    loaded.playerShipBlueprintIds.filterNot { it == loaded.defaultPlayerShipBlueprintId }.sorted())
                .take(3)
            val runtime = loaded.createFleetRuntime(
                "seat-removal",
                hulls.mapIndexed { index, hull -> CoopSeatLoadout(index + 1, hull) },
            )
            val game = runtime.game
            assertEquals(8, game.gameMap.sectors.size)
            assertFalse(game.gameMap.sectors.flatten().any { it.type.isMidpoint })
            val seatThreeShip = game.opponents.first { it.coopSeatId == 3 }.ship

            runtime.removeSeat(2)
            assertTrue(runtime.snapshot(1).ships.none { it.ownerSeatId == 2 })
            assertFalse(game.opponents.any { it.coopSeatId == 2 })
            assertEquals(
                "INVALID_SEAT",
                runtime.handleCommand(
                    2,
                    CoopMessage.Command(1, 1, 1, 0, CoopCommandKind.SET_SYSTEM_POWER, 0),
                ).reason,
            )

            runtime.removeSeat(1)
            assertSame(seatThreeShip, game.player)
            val remaining = runtime.snapshot(1).ships.mapNotNull { it.ownerSeatId }.toSet()
            assertEquals(setOf(3), remaining)
        }
    }

    @Test
    fun campaignRouteCommitMovesAllHullsAndChargesEachHullsFuelAtomically() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val guestHull = loaded.playerShipBlueprintIds.first {
                it != loaded.defaultPlayerShipBlueprintId
            }
            val runtime = loaded.createFleetRuntime(
                "campaign-route",
                listOf(
                    CoopSeatLoadout(1, loaded.defaultPlayerShipBlueprintId),
                    CoopSeatLoadout(2, guestHull),
                ),
            )
            val game = runtime.game
            val guestShip = game.opponents.first { it.coopSeatId == 2 }.ship
            game.opponents.forEach { it.hostile = false }
            dismissHeadlessEvent(runtime)
            game.setHeadlessEventHandler(null)
            runtime.advance(1.0 / 60.0)
            val fleetSnapshot = runtime.snapshot(1)
            listOf(1 to game.player, 2 to guestShip).forEach { (seatId, ship) ->
                val engine = fleetSnapshot.ships.first { it.ownerSeatId == seatId }.systems.first {
                    it.name == "engines"
                }
                if (engine.selectedPower == 0) {
                    var commandId = 1L
                    fleetSnapshot.ships.first { it.ownerSeatId == seatId }.systems
                        .filter { it.name != "engines" && it.selectedPower > 0 }
                        .forEach { other ->
                            assertTrue(
                                runtime.handleCommand(
                                    seatId,
                                    CoopMessage.Command(
                                        commandId++,
                                        1,
                                        other.id,
                                        0,
                                        CoopCommandKind.SET_SYSTEM_POWER,
                                        0,
                                    ),
                                ).accepted,
                            )
                        }
                    assertTrue(
                        runtime.handleCommand(
                            seatId,
                            CoopMessage.Command(
                                commandId,
                                1,
                                engine.id,
                                0,
                                CoopCommandKind.SET_SYSTEM_POWER,
                                1,
                            ),
                        ).accepted,
                    )
                }
                ship.ftlChargeProgress = 1f
            }
            val fuelBefore = mapOf(
                game.player to game.player.fuelCount,
                guestShip to guestShip.fuelCount,
            )
            val fuelCosts = mapOf(
                game.player to game.player.fuelPerJump,
                guestShip to guestShip.fuelPerJump,
            )
            val originalBeacon = game.currentBeacon
            val choice = runtime.campaignChoices().first()

            assertTrue(runtime.commitCampaignChoice(choice.choiceId))
            assertNotSame(originalBeacon, game.currentBeacon)
            fuelBefore.forEach { (ship, fuel) ->
                assertEquals(fuel - fuelCosts.getValue(ship), ship.fuelCount)
            }
            val postJumpShips = runtime.snapshot(1).ships.associateBy { it.ownerSeatId }
            assertEquals(0f, postJumpShips.getValue(1).ftlChargeProgress)
            assertEquals(0f, postJumpShips.getValue(2).ftlChargeProgress)
        }
    }

    @Test
    fun safeBeaconInstantlyChargesEveryPlayerShip() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val runtime = loaded.createFleetRuntime(
                "safe-ftl-charge",
                listOf(
                    CoopSeatLoadout(1, loaded.defaultPlayerShipBlueprintId),
                    CoopSeatLoadout(2, loaded.defaultPlayerShipBlueprintId),
                ),
            )
            val game = runtime.game
            dismissHeadlessEvent(runtime)
            game.opponents.forEach { it.hostile = false }
            game.currentBeacon.nebulaOverride = Beacon.EnvironmentType.NORMAL
            game.currentBeacon.sectorHazards = emptyList()
            game.currentBeacon.hunterEnvironment = null
            game.currentBeacon.hazardsEased = false
            game.currentBeacon.clearEnvironment()
            assertFalse(game.isInDanger)
            val ships = runtime.survivingSeatIds().map { runtime.shipForSeat(it)!! }
            ships.forEach { it.ftlChargeProgress = 0f }

            runtime.advance(1.0 / 60.0)

            ships.forEach { assertEquals(1f, it.ftlChargeProgress) }
        }
    }

    @Test
    fun eventPauseFreezesFtlChargeForEveryPlayerShip() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val runtime = loaded.createFleetRuntime(
                "event-ftl-hold",
                listOf(
                    CoopSeatLoadout(1, loaded.defaultPlayerShipBlueprintId),
                    CoopSeatLoadout(2, loaded.defaultPlayerShipBlueprintId),
                ),
            )
            assertNotNull(runtime.headlessEventState())
            assertTrue(runtime.snapshot(1).ships.none { it.canChargeFtl })
            val ships = runtime.survivingSeatIds().map { runtime.shipForSeat(it)!! }
            ships.forEach { it.ftlChargeProgress = 0.5f }

            val tickBefore = runtime.tick
            assertEquals(0, runtime.advance(1.0))
            assertEquals(tickBefore, runtime.tick)
            ships.forEach { assertEquals(0.5f, it.ftlChargeProgress) }
        }
    }

    @Test
    fun headlessDialoguePresentsAndResolvesAStockEventWithoutGraphics() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val runtime = loaded.createBattleRuntime("event-window", 2)
            val game = runtime.game
            val event = game.eventManager.eventNames.asSequence()
                .sorted()
                .mapNotNull { game.eventManager.getOrNull(it)?.resolve() }
                .first { it.text != null && it.choices.isNotEmpty() && it.unlockShip == null }
            val window = DialogueWindow.forHeadless(game, game.player, event, 1234) {}
            val presentation = window.headlessSnapshot()

            assertNotNull(presentation)
            assertEquals(event.deserialisationId, presentation!!.eventId)
            assertTrue(presentation.choices.isNotEmpty())
            assertFalse(window.headlessChoose("not-a-choice"))
            val choice = presentation.choices.first { it.enabled }
            assertTrue(window.headlessChoose(choice.choiceId))
            assertFalse(window.headlessChoose("not-a-choice"))
        }
    }

    @Test
    fun headlessCoopEventResourcesAndRandomCrewAreCopiedToEveryHull() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val guestHull = loaded.playerShipBlueprintIds.first {
                it != loaded.defaultPlayerShipBlueprintId
            }
            val runtime = loaded.createFleetRuntime(
                "fleet-event-effects",
                listOf(
                    CoopSeatLoadout(1, loaded.defaultPlayerShipBlueprintId),
                    CoopSeatLoadout(2, guestHull),
                ),
            )
            val game = runtime.game
            val guest = game.opponents.first { it.coopSeatId == 2 }.ship
            val event = game.eventManager.eventNames.asSequence()
                .sorted()
                .mapNotNull { game.eventManager.getOrNull(it)?.resolve() }
                .first { it.addedCrew.isEmpty() }
            val race = game.player.crew.filterIsInstance<LivingCrew>().first().blueprint
            val generatedCrew = LivingCrewInfo.generateRandom(race, game)
            val resources = ResourceSet().apply {
                this[Resource.FUEL] = 5
                this[Resource.SCRAP] = -3
                crew.add(generatedCrew)
            }
            val fuelBefore = listOf(game.player.fuelCount, guest.fuelCount)
            val scrapBefore = listOf(game.player.scrap, guest.scrap)

            game.giveHeadlessCoopEventResources(resources, event)

            assertEquals(fuelBefore.map { it + 5 }, listOf(game.player.fuelCount, guest.fuelCount))
            assertEquals(scrapBefore.map { it - 3 }, listOf(game.player.scrap, guest.scrap))
            val primaryCrew = game.player.crew.filterIsInstance<LivingCrew>().last()
            val guestCrew = guest.crew.filterIsInstance<LivingCrew>().last()
            assertEquals(primaryCrew.blueprint.name, guestCrew.blueprint.name)
            assertNotEquals(primaryCrew.info.name, guestCrew.info.name)
            assertNotEquals(primaryCrew.info.colour, guestCrew.info.colour)

            val primaryFuelBeforeRemovalReward = game.player.fuelCount
            val guestFuelBeforeRemovalReward = guest.fuelCount
            runtime.removeSeat(2)
            game.giveHeadlessCoopEventResources(
                ResourceSet().apply { this[Resource.FUEL] = 2 },
                event,
            )
            assertEquals(primaryFuelBeforeRemovalReward + 2, game.player.fuelCount)
            assertEquals(guestFuelBeforeRemovalReward, guest.fuelCount)
        }
    }

    @Test
    fun serverOpensStrictMajorityRouteBallotAndCommitsTheWinningRoute() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val delegate = loaded.coopRuntimeFactory()
            val campaignFactory = object : CoopRuntimeFactory {
                override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                    prepareCampaignRuntime(delegate.create(gameId, seatCount))

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                ): HeadlessBattleRuntime = prepareCampaignRuntime(delegate.createFleet(gameId, seats))

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                    difficulty: CoopDifficulty,
                ): HeadlessBattleRuntime =
                    prepareCampaignRuntime(delegate.createFleet(gameId, seats, difficulty))
            }
            CoopServer(
                InetAddress.getLoopbackAddress(),
                0,
                "test-build",
                loaded.gameplayFingerprint,
                runtimeFactory = campaignFactory,
                availableHullIds = loaded.playerShipBlueprintIds,
                defaultHullId = loaded.defaultPlayerShipBlueprintId,
            ).use { server ->
                server.start()
                connect(server.localPort).use { host ->
                    connect(server.localPort).use { guest ->
                        host.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                        guest.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                        host.receive<CoopMessage.HelloAccepted>()
                        guest.receive<CoopMessage.HelloAccepted>()
                        host.send(CoopMessage.CreateLobby("host"))
                        val lobby = host.receive<CoopMessage.LobbyCreated>()
                        host.receive<CoopMessage.LobbyState>()
                        guest.send(CoopMessage.JoinLobby(lobby.inviteCode, "guest"))
                        guest.receive<CoopMessage.LobbyJoined>()
                        host.receive<CoopMessage.LobbyState>()
                        guest.receive<CoopMessage.LobbyState>()
                        guest.send(CoopMessage.SetReady(true))
                        host.receive<CoopMessage.LobbyState>()
                        guest.receive<CoopMessage.LobbyState>()

                        host.send(CoopMessage.StartLobby)
                        host.receive<CoopMessage.GameStarted>()
                        guest.receive<CoopMessage.GameStarted>()
                        host.receive<CoopMessage.LobbyState>()
                        guest.receive<CoopMessage.LobbyState>()
                        val hostBallot = host.receiveCampaignBallot()
                        val guestBallot = guest.receiveCampaignBallot()
                        assertEquals(hostBallot, guestBallot)
                        assertEquals(listOf(1, 2), hostBallot.eligibleSeatIds)
                        assertTrue(hostBallot.choices.isNotEmpty())
                        host.receiveCampaignLobbyState()
                        guest.receiveCampaignLobbyState()
                        val choice = hostBallot.choices.first()
                        host.send(CoopMessage.CampaignVote(hostBallot.ballotId, hostBallot.revision, choice.choiceId))
                        assertTrue(host.receive<CoopMessage.CampaignVoteResult>().accepted)
                        val updated = host.receive<CoopMessage.CampaignBallotState>()
                        assertEquals(updated, guest.receive<CoopMessage.CampaignBallotState>())
                        assertNull(updated.resolvedChoiceId)

                        guest.send(CoopMessage.CampaignVote(updated.ballotId, updated.revision, choice.choiceId))
                        assertTrue(guest.receive<CoopMessage.CampaignVoteResult>().accepted)
                        val resolved = guest.receive<CoopMessage.CampaignBallotState>()
                        assertEquals(choice.choiceId, resolved.resolvedChoiceId)
                        host.receive<CoopMessage.CampaignBallotState>()
                        host.receive<CoopMessage.CampaignBallotState>()
                        guest.receive<CoopMessage.CampaignBallotState>()
                        host.receiveCampaignLobbyState()
                        guest.receiveCampaignLobbyState()
                        assertEquals(2, host.receiveBattleSnapshot().encounterId)
                        guest.receiveBattleSnapshot()
                    }
                }
            }
        }
    }

    @Test
    fun serverResolvesStockEventAfterStrictMajorityVote() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val delegate = loaded.coopRuntimeFactory()
            val eventFactory = object : CoopRuntimeFactory {
                override fun create(gameId: String, seatCount: Int) =
                    prepareEventRuntime(delegate.create(gameId, seatCount))

                override fun createFleet(gameId: String, seats: List<CoopSeatLoadout>) =
                    prepareEventRuntime(delegate.createFleet(gameId, seats))

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                    difficulty: CoopDifficulty,
                ) = prepareEventRuntime(delegate.createFleet(gameId, seats, difficulty))
            }
            CoopServer(
                InetAddress.getLoopbackAddress(),
                0,
                "test-build",
                loaded.gameplayFingerprint,
                runtimeFactory = eventFactory,
                availableHullIds = loaded.playerShipBlueprintIds,
                defaultHullId = loaded.defaultPlayerShipBlueprintId,
            ).use { server ->
                server.start()
                connect(server.localPort).use { host ->
                    connect(server.localPort).use { guest ->
                        host.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                        guest.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                        host.receive<CoopMessage.HelloAccepted>()
                        guest.receive<CoopMessage.HelloAccepted>()
                        host.send(CoopMessage.CreateLobby("host"))
                        val lobby = host.receive<CoopMessage.LobbyCreated>()
                        host.receive<CoopMessage.LobbyState>()
                        guest.send(CoopMessage.JoinLobby(lobby.inviteCode, "guest"))
                        guest.receive<CoopMessage.LobbyJoined>()
                        host.receive<CoopMessage.LobbyState>()
                        guest.receive<CoopMessage.LobbyState>()
                        guest.send(CoopMessage.SetReady(true))
                        host.receive<CoopMessage.LobbyState>()
                        guest.receive<CoopMessage.LobbyState>()
                        host.send(CoopMessage.StartLobby)
                        host.receive<CoopMessage.GameStarted>()
                        guest.receive<CoopMessage.GameStarted>()
                        val hostEvent = host.receiveCampaignEvent()
                        val guestEvent = guest.receiveCampaignEvent()
                        assertEquals(hostEvent, guestEvent)
                        assertTrue(hostEvent.presentation.open)
                        val hostBallot = host.receiveCampaignBallot()
                        val guestBallot = guest.receiveCampaignBallot()
                        assertEquals(hostBallot, guestBallot)
                        assertEquals(CampaignBallotKind.EVENT, hostBallot.kind)
                        host.receiveCampaignLobbyState()
                        guest.receiveCampaignLobbyState()
                        val validChoice = hostEvent.presentation.choices.first {
                            it.enabled && it.choiceId in hostBallot.choices.map { c -> c.choiceId }
                        }

                        host.send(CoopMessage.CampaignVote(hostBallot.ballotId, hostBallot.revision, validChoice.choiceId))
                        assertTrue(host.receive<CoopMessage.CampaignVoteResult>().accepted)
                        val updated = host.receiveCampaignBallot()
                        guest.receiveCampaignBallot()
                        guest.send(CoopMessage.CampaignVote(updated.ballotId, updated.revision, validChoice.choiceId))
                        assertTrue(guest.receive<CoopMessage.CampaignVoteResult>().accepted)
                        val resolved = guest.receiveCampaignBallot()
                        assertEquals(validChoice.choiceId, resolved.resolvedChoiceId)
                        val nextEvent = guest.receiveCampaignEvent()
                        assertTrue(nextEvent.presentation.revision > hostEvent.presentation.revision)
                        assertFalse(nextEvent.presentation.open)
                        assertEquals(resolved, host.receiveCampaignBallot())
                        var navigationBallot = host.receiveCampaignBallot()
                        while (navigationBallot.ballotId == resolved.ballotId)
                            navigationBallot = host.receiveCampaignBallot()
                        assertEquals(CampaignBallotKind.NAVIGATION, navigationBallot.kind)
                        var guestNavigationBallot = guest.receiveCampaignBallot()
                        while (guestNavigationBallot.ballotId == resolved.ballotId)
                            guestNavigationBallot = guest.receiveCampaignBallot()
                        assertEquals(navigationBallot, guestNavigationBallot)
                        val battle = host.receiveBattleSnapshot()
                        val hostShip = battle.ships.first { it.ownerSeatId == 1 }
                        val poweredSystem = hostShip.systems.first { it.selectedPower > 0 }
                        fun sendPowerOrder(commandId: Long, revision: Long) {
                            host.send(
                                CoopMessage.Command(
                                    commandId,
                                    battle.encounterId,
                                    poweredSystem.id,
                                    revision,
                                    CoopCommandKind.SET_SYSTEM_POWER,
                                    (poweredSystem.selectedPower - 1).toLong(),
                                )
                            )
                        }
                        sendPowerOrder(1, battle.revision)
                        var powerResult = host.receiveIgnoringSnapshots<CoopMessage.CommandResult>()
                        if (powerResult.reason == "STALE_REVISION") {
                            sendPowerOrder(2, powerResult.revision)
                            powerResult = host.receiveIgnoringSnapshots()
                        }
                        assertTrue("Power order rejected: ${powerResult.reason}", powerResult.accepted)
                        host.send(CoopMessage.CampaignVote(hostBallot.ballotId, hostBallot.revision, validChoice.choiceId))
                        val duplicate = host.receiveCampaignVoteResult()
                        assertFalse(duplicate.accepted)
                        assertEquals("NO_ACTIVE_BALLOT", duplicate.reason)
                    }
                }
            }
        }
    }

    @Test
    fun onlyTheCrewOwnerCanSendCrewThroughAnAlliedTeleporter() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val teleporterHull = loaded.playerShipBlueprintIds.first { id ->
                loaded.content.blueprintManager.getShip(id).systems.any {
                    it.systemName == "teleporter" && it.availableByDefault
                }
            }
            val runtime = loaded.createFleetRuntime(
                "crew-teleport",
                listOf(
                    CoopSeatLoadout(1, teleporterHull),
                    CoopSeatLoadout(2, loaded.defaultPlayerShipBlueprintId),
                ),
            )
            val home = runtime.game.player
            val target = runtime.game.opponents.first { it.coopSeatId == 2 }.ship
            val teleporter = home.teleporterSystems.first()
            assertTrue(teleporter.setPowerLevelForCommand(1))

            val room = teleporter.room!!
            runtime.advance(1.0 / 60.0)
            val template = home.crew.filterIsInstance<LivingCrew>().first()
            val crew = home.addCrewMember(template.info, false, false, room)
            assertTrue(crew.room === room && room.isCrewAssigned(crew))
            assertTrue(crew.health > 0f && !crew.isTeleporting)
            assertTrue(teleporter.powerSelected > 0 && !teleporter.isPowerLocked)
            assertTrue(runtime.game.isShipPresent(target))
            assertTrue(runtime.game.isAlly(target))

            val snapshot = runtime.snapshot(1)
            val crewId = snapshot.ships.first { it.ownerSeatId == 1 }.crew
                .first { it.name == crew.info.name && it.roomId == room.id }.id
            val command = CoopMessage.Command(
                1, 1, crewId, 0, CoopCommandKind.TELEPORT_GUEST, 2,
            )
            assertFalse(runtime.handleCommand(2, command).accepted)
            assertTrue(runtime.handleCommand(1, command).accepted)
            assertTrue(crew.ownerShip === home)
            assertTrue(crew.isTeleporting)
            assertEquals(2, runtime.game.opponentFor(target)?.coopSeatId)
        }
    }

    private fun prepareCampaignRuntime(runtime: HeadlessBattleRuntime): HeadlessBattleRuntime {
        val game = runtime.game
        game.opponents.forEach { it.hostile = false }
        dismissHeadlessEvent(runtime)
        game.setHeadlessEventHandler(null)
        runtime.advance(1.0 / 60.0)
        val snapshot = runtime.snapshot(1)
        runtime.survivingSeatIds().sorted().forEach { seatId ->
            val ship = if (seatId == 1) game.player else game.opponents.first { it.coopSeatId == seatId }.ship
            val systems = snapshot.ships.first { it.ownerSeatId == seatId }.systems
            val engines = systems.first { it.name == "engines" }
            if (engines.selectedPower == 0) {
                var commandId = 1L
                systems.filter { it.name != "engines" && it.selectedPower > 0 }.forEach { system ->
                    check(
                        runtime.handleCommand(
                            seatId,
                            CoopMessage.Command(
                                commandId++,
                                1,
                                system.id,
                                0,
                                CoopCommandKind.SET_SYSTEM_POWER,
                                0,
                            ),
                        ).accepted,
                    )
                }
                check(
                    runtime.handleCommand(
                        seatId,
                        CoopMessage.Command(
                            commandId,
                            1,
                            engines.id,
                            0,
                            CoopCommandKind.SET_SYSTEM_POWER,
                            1,
                        ),
                    ).accepted,
                )
            }
            ship.ftlChargeProgress = 1f
        }
        return runtime
    }

    private fun battleRuntimeFactory(content: HeadlessGameContent) = object : CoopRuntimeFactory {
        override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
            createTestBattleRuntime(
                content,
                gameId,
                (1..seatCount).map { CoopSeatLoadout(it, content.defaultPlayerShipBlueprintId) },
                Difficulty.NORMAL,
            )

        override fun createFleet(gameId: String, seats: List<CoopSeatLoadout>): HeadlessBattleRuntime =
            createTestBattleRuntime(content, gameId, seats, Difficulty.NORMAL)

        override fun createFleet(
            gameId: String,
            seats: List<CoopSeatLoadout>,
            difficulty: CoopDifficulty,
        ): HeadlessBattleRuntime =
            createTestBattleRuntime(content, gameId, seats, Difficulty.valueOf(difficulty.name))
    }

    private fun safeCampaignRuntimeFactory(
        content: HeadlessGameContent,
        configure: (HeadlessBattleRuntime) -> Unit = {},
    ): CoopRuntimeFactory {
        val delegate = content.coopRuntimeFactory()
        fun prepare(runtime: HeadlessBattleRuntime): HeadlessBattleRuntime {
            runtime.headlessEventState()?.second?.let { event ->
                check(runtime.chooseHeadlessEventOption(event.choices.first { it.enabled }.choiceId))
            }
            runtime.survivingSeatIds().forEach { seatId ->
                val ship = runtime.shipForSeat(seatId)!!
                ship.ftlChargeProgress = 0f
                ship.engineSystems.forEach { engines ->
                    while (engines.powerSelected > 0)
                        engines.decreasePower()
                }
            }
            configure(runtime)
            return runtime
        }
        return object : CoopRuntimeFactory {
            override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                prepare(delegate.create(gameId, seatCount))

            override fun createFleet(gameId: String, seats: List<CoopSeatLoadout>): HeadlessBattleRuntime =
                prepare(delegate.createFleet(gameId, seats))

            override fun createFleet(
                gameId: String,
                seats: List<CoopSeatLoadout>,
                difficulty: CoopDifficulty,
            ): HeadlessBattleRuntime = prepare(delegate.createFleet(gameId, seats, difficulty))
        }
    }

    private fun createTestBattleRuntime(
        content: HeadlessGameContent,
        gameId: String,
        seats: List<CoopSeatLoadout>,
        difficulty: Difficulty,
    ): HeadlessBattleRuntime {
        val primary = seats.first { it.seatId == 1 }
        val game = InGameState.forHeadlessCoopCampaign(content.content, primary.shipBlueprintId, difficulty)
        val enemy = game.eventManager.getShips().sortedBy { it.name }.first()
        game.startHeadlessBattle(enemy.name, seats.size, gameId.hashCode())
        val ships = linkedMapOf(1 to game.player)
        seats.filter { it.seatId != 1 }.forEach { seat ->
            ships[seat.seatId] = game.addHeadlessCoopAlly(seat.seatId, seat.shipBlueprintId)
        }
        return HeadlessBattleRuntime(game, seatShips = ships)
    }

    private fun dismissHeadlessEvent(runtime: HeadlessBattleRuntime) {
        repeat(32) {
            val event = runtime.headlessEventState()?.second ?: return
            val choice = event.choices.firstOrNull { it.choiceId == "continue" && it.enabled }
                ?: event.choices.firstOrNull { it.enabled }
                ?: error("Stock event has no legal choice")
            check(runtime.chooseHeadlessEventOption(choice.choiceId))
        }
        error("Stock event chain did not close")
    }

    private fun prepareEventRuntime(runtime: HeadlessBattleRuntime): HeadlessBattleRuntime {
        check(runtime.headlessEventState() != null) { "Stock starting beacon did not open its event" }
        return runtime
    }

    private fun connect(port: Int): TestPeer =
        TestPeer(Socket(InetAddress.getLoopbackAddress(), port).apply { soTimeout = 5000 })

    private class TestPeer(private val socket: Socket) : AutoCloseable {
        @PublishedApi
        internal val input = DataInputStream(socket.getInputStream())
        private val output = DataOutputStream(socket.getOutputStream())

        fun send(message: CoopMessage) = CoopFrameCodec.write(output, message)

        inline fun <reified T : CoopMessage> receive(): T {
            val message = CoopFrameCodec.read(input)
            if (message !is T)
                error("Expected ${T::class.simpleName}, got $message")
            return message
        }

        inline fun <reified T : CoopMessage> receiveIgnoringSnapshots(): T {
            while (true) {
                val message = CoopFrameCodec.read(input) ?: error("Connection closed")
                if (message is T)
                    return message
                if (message !is CoopMessage.BattleSnapshot &&
                    message !is CoopMessage.FleetResourcesState &&
                    message !is CoopMessage.StoreInventoryState)
                    error("Expected ${T::class.simpleName}, got $message")
            }
        }

        fun receiveCampaignBallot(): CoopMessage.CampaignBallotState {
            while (true) {
                when (val message = CoopFrameCodec.read(input) ?: error("Connection closed")) {
                    is CoopMessage.CampaignBallotState -> return message
                    is CoopMessage.BattleSnapshot,
                    is CoopMessage.CampaignEventState,
                    is CoopMessage.LobbyState,
                    is CoopMessage.FleetResourcesState,
                    is CoopMessage.StoreInventoryState -> Unit
                    else -> error("Expected campaign ballot, got $message")
                }
            }
        }

        fun receiveCampaignLobbyState(): CoopMessage.LobbyState {
            while (true) {
                when (val message = CoopFrameCodec.read(input) ?: error("Connection closed")) {
                    is CoopMessage.LobbyState -> return message
                    is CoopMessage.BattleSnapshot,
                    is CoopMessage.CampaignEventState,
                    is CoopMessage.FleetResourcesState,
                    is CoopMessage.StoreInventoryState -> Unit
                    else -> error("Expected campaign lobby state, got $message")
                }
            }
        }

        fun receiveCampaignEvent(): CoopMessage.CampaignEventState {
            while (true) {
                when (val message = CoopFrameCodec.read(input) ?: error("Connection closed")) {
                    is CoopMessage.CampaignEventState -> return message
                    is CoopMessage.BattleSnapshot,
                    is CoopMessage.CampaignBallotState,
                    is CoopMessage.LobbyState,
                    is CoopMessage.FleetResourcesState,
                    is CoopMessage.StoreInventoryState -> Unit
                    else -> error("Expected campaign event state, got $message")
                }
            }
        }

        fun receiveCampaignVoteResult(): CoopMessage.CampaignVoteResult {
            while (true) {
                when (val message = CoopFrameCodec.read(input) ?: error("Connection closed")) {
                    is CoopMessage.CampaignVoteResult -> return message
                    is CoopMessage.BattleSnapshot,
                    is CoopMessage.CampaignBallotState,
                    is CoopMessage.CampaignEventState,
                    is CoopMessage.FleetResourcesState,
                    is CoopMessage.LobbyState,
                    is CoopMessage.StoreInventoryState -> Unit
                    else -> error("Expected campaign vote result, got $message")
                }
            }
        }

        fun receiveStoreInventory(): CoopMessage.StoreInventoryState {
            while (true) {
                when (val message = CoopFrameCodec.read(input) ?: error("Connection closed")) {
                    is CoopMessage.StoreInventoryState -> return message
                    is CoopMessage.BattleSnapshot,
                    is CoopMessage.CampaignBallotState,
                    is CoopMessage.CampaignEventState,
                    is CoopMessage.FleetResourcesState,
                    is CoopMessage.LobbyState -> Unit
                    else -> error("Expected store inventory, got $message")
                }
            }
        }

        fun receiveStoreTransactionResult(): CoopMessage.StoreTransactionResult {
            while (true) {
                when (val message = CoopFrameCodec.read(input) ?: error("Connection closed")) {
                    is CoopMessage.StoreTransactionResult -> return message
                    is CoopMessage.BattleSnapshot,
                    is CoopMessage.CampaignBallotState,
                    is CoopMessage.CampaignEventState,
                    is CoopMessage.FleetResourcesState,
                    is CoopMessage.LobbyState,
                    is CoopMessage.StoreInventoryState -> Unit
                    else -> error("Expected store transaction result, got $message")
                }
            }
        }

        fun receiveBattleSnapshot(): CoopMessage.BattleSnapshot {
            while (true) {
                when (val message = CoopFrameCodec.read(input) ?: error("Connection closed")) {
                    is CoopMessage.BattleSnapshot -> return message
                    is CoopMessage.CampaignBallotState,
                    is CoopMessage.CampaignEventState,
                    is CoopMessage.FleetResourcesState,
                    is CoopMessage.StoreInventoryState,
                    is CoopMessage.LobbyState -> Unit
                    else -> error("Expected battle snapshot, got $message")
                }
            }
        }

        fun receivePauseState(): CoopMessage.PauseState {
            while (true) {
                when (val message = CoopFrameCodec.read(input) ?: error("Connection closed")) {
                    is CoopMessage.PauseState -> return message
                    is CoopMessage.BattleSnapshot,
                    is CoopMessage.CampaignBallotState,
                    is CoopMessage.CampaignEventState,
                    is CoopMessage.FleetResourcesState,
                    is CoopMessage.StoreInventoryState,
                    is CoopMessage.LobbyState -> Unit
                    else -> error("Expected pause state, got $message")
                }
            }
        }

        fun receiveCommandResult(): CoopMessage.CommandResult {
            while (true) {
                when (val message = CoopFrameCodec.read(input) ?: error("Connection closed")) {
                    is CoopMessage.CommandResult -> return message
                    is CoopMessage.BattleSnapshot -> Unit
                    else -> error("Expected command result, got $message")
                }
            }
        }

        fun receiveReconnectVoteState(): CoopMessage.ReconnectVoteState {
            while (true) {
                when (val message = CoopFrameCodec.read(input) ?: error("Connection closed")) {
                    is CoopMessage.ReconnectVoteState -> return message
                    is CoopMessage.SeatReserved,
                    is CoopMessage.PauseState,
                    is CoopMessage.BattleSnapshot,
                    is CoopMessage.LobbyState -> Unit
                    else -> error("Expected reconnect vote state, got $message")
                }
            }
        }

        fun receiveSessionEnded() {
            while (true) {
                when (val message = CoopFrameCodec.read(input) ?: error("Connection closed")) {
                    is CoopMessage.Error -> {
                        assertEquals("SESSION_ENDED", message.code)
                        return
                    }
                    is CoopMessage.PauseState,
                    is CoopMessage.LobbyState,
                    is CoopMessage.BattleSnapshot -> Unit
                    else -> error("Expected session-ended error, got $message")
                }
            }
        }

        override fun close() = socket.close()
    }
}
