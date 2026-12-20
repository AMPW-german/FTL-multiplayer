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
import xyz.znix.xftl.coop.protocol.CAMPAIGN_WAIT_CHOICE_ID
import xyz.znix.xftl.coop.protocol.CoopCommandKind
import xyz.znix.xftl.coop.protocol.CampaignBallotKind
import xyz.znix.xftl.coop.protocol.CoopDifficulty
import xyz.znix.xftl.coop.protocol.COOP_PROTOCOL_VERSION
import xyz.znix.xftl.coop.protocol.CoopFrameCodec
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.GiftedBlueprint
import xyz.znix.xftl.coop.protocol.MAX_FRAME_BYTES
import xyz.znix.xftl.coop.protocol.SnapshotEnvironmentType
import xyz.znix.xftl.coop.protocol.SnapshotPowerLevel
import xyz.znix.xftl.coop.protocol.SnapshotShip
import xyz.znix.xftl.coop.protocol.StoreOfferKind
import xyz.znix.xftl.coop.protocol.StoreSaleSlot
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
import xyz.znix.xftl.game.StoreData
import xyz.znix.xftl.sector.Beacon
import xyz.znix.xftl.sector.Choice
import xyz.znix.xftl.sector.EventText
import xyz.znix.xftl.sector.IEvent
import xyz.znix.xftl.sector.GameMap
import xyz.znix.xftl.sector.Sector
import xyz.znix.xftl.systems.BackupBattery
import xyz.znix.xftl.systems.Drones
import xyz.znix.xftl.systems.MainSystem
import xyz.znix.xftl.systems.Shields
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint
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
    fun backupBatteryCommandActivatesServerPowerAndSnapshotsCooldown() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val runtime = loaded.createFleetRuntime(
                "backup-battery-command",
                listOf(
                    CoopSeatLoadout(1, "PLAYER_SHIP_ANAEROBIC"),
                    CoopSeatLoadout(2, loaded.defaultPlayerShipBlueprintId),
                ),
            )
            dismissHeadlessEvent(runtime)
            val ship = runtime.game.player
            val install = ship.systemSlots.firstOrNull { it.system.type == "battery" }
                ?: error("PLAYER_SHIP_ANAEROBIC has no backup battery slot")
            install.room.setSystem(install)
            val battery = ship.batterySystems.single()
            ship.systems.filterIsInstance<MainSystem>().forEach { it.setPowerLevelForCommand(0) }
            ship.updateAvailablePower()

            val initial = runtime.snapshot(1).ships.single { it.ownerSeatId == 1 }
            val initialBattery = initial.backupBatteries.single()
            assertNull(initialBattery.timeRemaining)

            val result = runtime.handleCommand(
                1,
                CoopMessage.Command(1, 1, initialBattery.systemId, 0, CoopCommandKind.ACTIVATE_BATTERY, 0),
            )
            assertTrue(result.accepted)
            assertNotNull(battery.timeRemaining)

            assertEquals(1, runtime.advance(1.0 / HeadlessBattleRuntime.TICKS_PER_SECOND))
            val active = runtime.snapshot(1).ships.single { it.ownerSeatId == 1 }
            assertNotNull(active.backupBatteries.single().timeRemaining)
            val batteryReserve = active.powerReserve.single { it.type == "battery" }.amount
            assertTrue("Expected unused battery power, got $batteryReserve in ${active.powerReserve}", batteryReserve >= BackupBattery.POWER_PER_LEVEL)

            battery.update(BackupBattery.DURATION + 1f)
            assertNull(battery.timeRemaining)
            assertTrue(battery.ionTimer > 0f)
            val expired = runtime.snapshot(1).ships.single { it.ownerSeatId == 1 }
            assertNull(expired.backupBatteries.single().timeRemaining)
            val room = expired.rooms.single { it.localRoomId == battery.room!!.id }
            assertTrue(room.systemDamage!!.ionTimer > 0f)
        }
    }

    @Test
    fun finalRunStartsAtPenultimateSectorWithRequestedLoadoutAndStores() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val runtime = loaded.createFleetRuntime(
                "final-run-loadout",
                listOf(
                    CoopSeatLoadout(1, loaded.defaultPlayerShipBlueprintId),
                    CoopSeatLoadout(2, loaded.defaultPlayerShipBlueprintId),
                    CoopSeatLoadout(3, loaded.defaultPlayerShipBlueprintId),
                ),
                finalRun = true,
            )

            assertEquals(GameMap.VANILLA_SECTOR_COUNT - 2, runtime.game.currentBeacon.sector.sectorNumber)
            val sector = runtime.game.currentBeacon.sector
            val stores = sector.beacons.filter { it.hasStore }
            assertTrue("Expected at least six stores, got ${stores.size}", stores.size >= 6)
            stores.forEach { store ->
                assertTrue("Store beacon has non-store event ${store.event.debugId}", store.event.isStore)
                val inventory = store.getStore(runtime.game)!!
                val itemCount = inventory.systems.size + inventory.weapons.size + inventory.drones.size +
                        inventory.augments.size + inventory.crew.size
                assertTrue(
                    "Store has only $itemCount item slots",
                    itemCount >= StoreData.VANILLA_ITEMS_PER_SECTION * 3,
                )
            }

            val ships = runtime.game.headlessCoopPlayerShips
            assertEquals(3, ships.size)
            ships.forEach { ship ->
                assertEquals(100_000, ship.scrap)
                val weaponSlots = ship.weaponSlots ?: ship.hardpoints.size
                assertEquals(
                    listOf("LASER_CHAINGUN_2", "SHOTGUN", "SHOTGUN"),
                    ship.hardpoints.take(weaponSlots).mapNotNull { it.weapon?.type?.name },
                )
            }
        }
    }

    @Test
    fun everyPersonalStockEventOpensIndependentWindows() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            for (eventId in HeadlessBattleRuntime.PERSONAL_EVENT_IDS) {
                val runtime = loaded.createFleetRuntime(
                    "personal-event-$eventId",
                    listOf(
                        CoopSeatLoadout(1, loaded.defaultPlayerShipBlueprintId),
                        CoopSeatLoadout(2, loaded.defaultPlayerShipBlueprintId),
                    ),
                )
                dismissHeadlessEvent(runtime)
                val event = runtime.game.eventManager.getOrNull(eventId)?.resolve()
                    ?: error("Missing stock event $eventId")
                runtime.game.showEventDialogue(event, 23)

                assertTrue("$eventId should be personal", runtime.isPersonalHeadlessEventActive())
                assertNotNull("$eventId host window", runtime.headlessEventState(1))
                assertNotNull("$eventId guest window", runtime.headlessEventState(2))
            }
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
    fun enemyEscapeOpensEventAndPublishesTimerAndJump() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use {
            val state = InGameState(
                null,
                it.content,
                it.content.blueprintManager.defaultPlayerShip,
                Difficulty.NORMAL,
                null,
            )
            val spec = state.eventManager.getShips().first { ship ->
                ship.escape != null && ship.gotaway != null
            }
            state.startHeadlessBattle(spec.name, 1, 1234)
            val runtime = HeadlessBattleRuntime(state)
            val enemy = state.enemy!!
            enemy.surrenderHealth = 0
            enemy.escapeHealth = enemy.health

            assertEquals(1, runtime.advance(1.0 / HeadlessBattleRuntime.TICKS_PER_SECOND))
            assertNotNull(runtime.headlessEventState())
            assertNotNull(enemy.escapeTimer)
            val enemySnapshot = runtime.snapshot(1).ships.single { ship -> ship.hostile }
            assertEquals(enemy.escapeTimer!!, enemySnapshot.escapeTimer!!, 0.001f)
            assertEquals(0, runtime.advance(0.0))

            var escapePages = 0
            while (runtime.headlessEventState() != null && escapePages++ < 8) {
                val escapeEvent = runtime.headlessEventState()!!.second
                assertTrue(runtime.chooseHeadlessEventOption(escapeEvent.choices.first { choice -> choice.enabled }.choiceId))
            }
            assertNull(runtime.headlessEventState())
            enemy.escapeTimer = 0.01f
            assertEquals(1, runtime.advance(1.0 / HeadlessBattleRuntime.TICKS_PER_SECOND))

            assertNull(state.opponentFor(enemy))
            assertEquals(listOf(enemySnapshot.id), runtime.drainJumpedShipIds())
            assertNotNull(runtime.headlessEventState())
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
            val systemCost = upgradeable.blueprint.upgradeCost[upgradeable.energyLevels - 1]
            val scrapBeforeSystemUpgrade = state.player.scrap
            val systemUpgrade = runtime.handleCommand(
                1,
                CoopMessage.Command(
                    5, 1, upgradeEntity, 1, CoopCommandKind.UPGRADE_SYSTEM, 1
                ),
            )
            assertTrue(systemUpgrade.accepted)
            assertEquals(targetLevel, upgradeable.energyLevels)
            assertEquals(scrapBeforeSystemUpgrade - systemCost, state.player.scrap)
            val upgradedSnapshot = runtime.snapshot(1).ships.first()
            assertEquals(1, upgradedSnapshot.systemUpgradeUndo.single { it.systemId == upgradeEntity }.count)

            val subsystem = state.player.systems.first {
                it !is MainSystem && it.energyLevels < it.blueprint.maxPower
            }
            val subsystemRoom = subsystem.room!!
            val subsystemEntity = upgradedSnapshot.rooms.single { it.localRoomId == subsystemRoom.id }.systemId!!
            val subsystemCost = subsystem.blueprint.upgradeCost[subsystem.energyLevels - 1]
            val subsystemTargetLevel = subsystem.energyLevels + 1
            val scrapBeforeSubsystemUpgrade = state.player.scrap
            val subsystemUpgrade = runtime.handleCommand(
                1,
                CoopMessage.Command(30, 1, subsystemEntity, 1, CoopCommandKind.UPGRADE_SYSTEM, 1),
            )
            assertTrue(subsystemUpgrade.accepted)
            assertEquals(subsystemTargetLevel, subsystem.energyLevels)
            assertEquals(scrapBeforeSubsystemUpgrade - subsystemCost, state.player.scrap)

            val undoSubsystem = runtime.handleCommand(
                1,
                CoopMessage.Command(31, 1, subsystemEntity, 1, CoopCommandKind.UNDO_SYSTEM_UPGRADE, 1),
            )
            assertTrue(undoSubsystem.accepted)
            assertEquals(subsystemTargetLevel - 1, subsystem.energyLevels)
            assertEquals(scrapBeforeSubsystemUpgrade, state.player.scrap)
            assertTrue(runtime.snapshot(1).ships.first().systemUpgradeUndo.none { it.systemId == subsystemEntity })

            val reactorBefore = state.player.purchasedReactorPower
            val reactorCost = if (reactorBefore < 5) 30 else (reactorBefore / 5) * 5 + 15
            val scrapBeforeReactorUpgrade = state.player.scrap
            val reactorUpgrade = runtime.handleCommand(
                1,
                CoopMessage.Command(6, 1, 0, 1, CoopCommandKind.UPGRADE_REACTOR, 1),
            )
            assertTrue(reactorUpgrade.accepted)
            assertEquals(reactorBefore + 1, state.player.purchasedReactorPower)
            assertEquals(scrapBeforeReactorUpgrade - reactorCost, state.player.scrap)
            assertEquals(1, runtime.snapshot(1).ships.first().reactorUpgradeUndo)

            val undoReactor = runtime.handleCommand(
                1,
                CoopMessage.Command(32, 1, 0, 1, CoopCommandKind.UNDO_REACTOR_UPGRADE, 1),
            )
            assertTrue(undoReactor.accepted)
            assertEquals(reactorBefore, state.player.purchasedReactorPower)
            assertEquals(scrapBeforeReactorUpgrade, state.player.scrap)
            assertEquals(0, runtime.snapshot(1).ships.first().reactorUpgradeUndo)

            assertEquals(25, state.player.maxReactorPower)
            val scrapBeforeCapTest = state.player.scrap
            state.player.scrap = 10_000
            state.player.purchasedReactorPower = state.player.maxReactorPower
            val cappedUpgrade = runtime.handleCommand(
                1,
                CoopMessage.Command(38, 1, 0, 1, CoopCommandKind.UPGRADE_REACTOR, 1),
            )
            assertFalse(cappedUpgrade.accepted)
            assertEquals(state.player.maxReactorPower, state.player.purchasedReactorPower)
            assertEquals(10_000, state.player.scrap)
            state.player.purchasedReactorPower = reactorBefore
            state.player.scrap = scrapBeforeCapTest
            state.player.updateAvailablePower()

            val commit = runtime.handleCommand(
                1,
                CoopMessage.Command(33, 1, 0, 1, CoopCommandKind.COMMIT_UPGRADES, 0),
            )
            assertTrue(commit.accepted)
            assertTrue(runtime.snapshot(1).ships.first().systemUpgradeUndo.isEmpty())
            val committedUndo = runtime.handleCommand(
                1,
                CoopMessage.Command(34, 1, upgradeEntity, 1, CoopCommandKind.UNDO_SYSTEM_UPGRADE, 1),
            )
            assertFalse(committedUndo.accepted)
            assertEquals(targetLevel, upgradeable.energyLevels)

            val originalSubsystemLevel = subsystem.energyLevels
            subsystem.energyLevels = subsystem.blueprint.maxPower
            val maxedUpgrade = runtime.handleCommand(
                1,
                CoopMessage.Command(35, 1, subsystemEntity, 1, CoopCommandKind.UPGRADE_SYSTEM, 1),
            )
            assertFalse(maxedUpgrade.accepted)
            subsystem.energyLevels = originalSubsystemLevel

            val scrapBeforeRejection = state.player.scrap
            state.player.scrap = 0
            val unaffordableUpgrade = runtime.handleCommand(
                1,
                CoopMessage.Command(36, 1, subsystemEntity, 1, CoopCommandKind.UPGRADE_SYSTEM, 1),
            )
            assertFalse(unaffordableUpgrade.accepted)
            assertEquals(subsystemTargetLevel - 1, subsystem.energyLevels)
            state.player.scrap = scrapBeforeRejection

            val invalidIncrement = runtime.handleCommand(
                1,
                CoopMessage.Command(37, 1, subsystemEntity, 1, CoopCommandKind.UPGRADE_SYSTEM, 2),
            )
            assertFalse(invalidIncrement.accepted)
            assertEquals(subsystemTargetLevel - 1, subsystem.energyLevels)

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
            val sector = runtime.game.currentBeacon.sector
            assertEquals(
                sector.dangerZoneCentre.x + Sector.DANGER_ZONE_RADIUS,
                snapshot.campaignMap.currentFleetZoneX,
            )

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

            val questBeacon = sector.beacons.first { it != runtime.game.currentBeacon && !it.isExit && !it.visited && !it.hasStore }
            questBeacon.hasQuest = true
            questBeacon.nebulaOverride = Beacon.EnvironmentType.ION_STORM
            val questIndex = sector.beacons.indexOf(questBeacon)
            val questBeaconSnapshot = runtime.snapshot(1).campaignMap.beacons[questIndex]
            assertTrue(questBeaconSnapshot.hasQuest)
            assertEquals(SnapshotEnvironmentType.ION_STORM, questBeaconSnapshot.nebulaType)
        }
    }

    @Test
    fun serverStartsBattlePublishesSnapshotAndRoutesOrders() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            var runtimeDifficulty: Difficulty? = null
            fun prepareRuntime(runtime: HeadlessBattleRuntime): HeadlessBattleRuntime {
                runtime.survivingSeatIds().forEach { seatId ->
                    runtime.shipForSeat(seatId)!!.ftlChargeProgress = 0f
                }
                return runtime
            }
            val runtimeFactory = object : CoopRuntimeFactory {
                override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                    prepareRuntime(
                        createTestBattleRuntime(
                            loaded,
                            gameId,
                            (1..seatCount).map { CoopSeatLoadout(it, loaded.defaultPlayerShipBlueprintId) },
                            Difficulty.NORMAL,
                        ),
                    )

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                ): HeadlessBattleRuntime = prepareRuntime(createTestBattleRuntime(loaded, gameId, seats, Difficulty.NORMAL))

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                    difficulty: CoopDifficulty,
                ): HeadlessBattleRuntime =
                    prepareRuntime(createTestBattleRuntime(loaded, gameId, seats, Difficulty.valueOf(difficulty.name))).also {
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
                        assertTrue(snapshot.environment!!.types.isNotEmpty())
                        val guestShip = snapshot.ships.first { it.ownerSeatId == 2 }
                        assertEquals(guestHull, guestShip.blueprintId)
                        val guestSystem = guestShip.systems.first()
                        host.send(
                            redistributionCommand(
                                1,
                                snapshot.encounterId,
                                started.revision,
                                guestShip,
                                guestSystem.id,
                                guestSystem.selectedPower,
                            ),
                        )
                        assertFalse(host.receive<CoopMessage.CommandResult>().accepted)
                        val hostShip = snapshot.ships.first { it.ownerSeatId == 1 }
                        val system = hostShip.systems.first()
                        host.send(
                            redistributionCommand(
                                2,
                                snapshot.encounterId,
                                started.revision,
                                hostShip,
                                system.id,
                                system.selectedPower,
                            ),
                        )
                        assertTrue(host.receive<CoopMessage.CommandResult>().accepted)
                        guest.send(
                            redistributionCommand(
                                1,
                                snapshot.encounterId,
                                started.revision + 1,
                                guestShip,
                                guestSystem.id,
                                guestSystem.selectedPower,
                            ),
                        )
                        val guestPowerResult = guest.receive<CoopMessage.CommandResult>()
                        assertTrue(guestPowerResult.accepted)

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
                    val shipB = snapshotB.ships.first { ship -> ship.systems.any { it.id !in systemIdsA } }
                    val systemB = shipB.systems.first { it.id !in systemIdsA }
                    peers[0].send(
                        redistributionCommand(
                            1,
                            snapshotB.encounterId,
                            snapshotA.revision,
                            shipB,
                            systemB.id,
                            systemB.selectedPower,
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
                val hostShip = created.shipForSeat(1)!!
                hostShip.scrap = 1000
                hostShip.cargoBlueprints[0] = loaded.content.blueprintManager.blueprints.values
                    .filterIsInstance<AbstractWeaponBlueprint>()
                    .first()
                hostShip.health = hostShip.maxHealth - 1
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

                        val hostShip = runtime!!.shipForSeat(1)!!
                        val cargoWeapon = hostShip.cargoBlueprints[0]!!
                        val scrapBeforeSale = hostShip.scrap
                        val storeRevision = results.first { it.accepted }.revision
                        host.send(CoopMessage.StoreSell(2, storeRevision, StoreSaleSlot.CARGO, 0, cargoWeapon.name))
                        val sale = host.receiveStoreTransactionResult()
                        assertTrue(sale.accepted)
                        assertEquals("SOLD", sale.reason)
                        assertEquals((cargoWeapon.cost ?: 0) / 2, sale.totalCost)
                        assertEquals(null, hostShip.cargoBlueprints[0])
                        assertEquals(scrapBeforeSale + sale.totalCost, hostShip.scrap)

                        val repairPrice = when (runtime!!.game.currentBeacon.sector.difficultySectorNumber) {
                            0, 1, 2 -> 2
                            3, 4, 5 -> 3
                            else -> 4
                        }
                        host.send(CoopMessage.StoreRepair(3, sale.revision, false))
                        val repair = host.receiveStoreTransactionResult()
                        assertTrue(repair.accepted)
                        assertEquals("REPAIRED", repair.reason)
                        assertEquals(repairPrice, repair.totalCost)
                        assertEquals(hostShip.maxHealth, hostShip.health)
                    }
                }
            }
        }
    }

    @Test
    fun loopbackStorePurchaseIsAllowedDuringNavigationBallot() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val runtimeFactory = safeCampaignRuntimeFactory(loaded) { created ->
                created.game.currentBeacon.hasStore = true
                created.storeAtCurrentBeacon()!!.availableResources[Resource.FUEL] = 1
                created.shipForSeat(1)!!.scrap = 1000
                created.survivingSeatIds().forEach { seatId ->
                    val ship = created.shipForSeat(seatId)!!
                    ship.ftlChargeProgress = 1f
                    ship.engineSystems.forEach { engines ->
                        while (engines.powerSelected < 1)
                            engines.increasePower()
                    }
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
                        val peers = listOf(host, guest)
                        peers.forEach {
                            it.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                            it.receive<CoopMessage.HelloAccepted>()
                        }
                        host.send(CoopMessage.CreateLobby("host"))
                        val lobby = host.receive<CoopMessage.LobbyCreated>()
                        host.receiveCampaignLobbyState()
                        guest.send(CoopMessage.JoinLobby(lobby.inviteCode, "guest"))
                        guest.receive<CoopMessage.LobbyJoined>()
                        peers.forEach { it.receiveCampaignLobbyState() }
                        guest.send(CoopMessage.SetReady(true))
                        peers.forEach { it.receiveCampaignLobbyState() }
                        host.send(CoopMessage.StartLobby)
                        peers.forEach {
                            it.receive<CoopMessage.GameStarted>()
                            it.receiveCampaignLobbyState()
                        }

                        val ballot = host.receiveCampaignBallot()
                        assertEquals(CampaignBallotKind.NAVIGATION, ballot.kind)
                        host.send(CoopMessage.RequestStoreInventory)
                        val inventory = host.receiveStoreInventory()
                        host.send(CoopMessage.StorePurchase(1, inventory.revision, StoreOfferKind.RESOURCE, 0, "FUEL"))

                        val result = host.receiveStoreTransactionResult()
                        assertTrue(result.accepted)
                        assertEquals("PURCHASED", result.reason)
                    }
                }
            }
        }
    }

    @Test
    fun loopbackFleetGiftIsAllowedDuringNavigationBallot() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val runtimeFactory = safeCampaignRuntimeFactory(loaded) { created ->
                created.survivingSeatIds().forEach { seatId ->
                    val ship = created.shipForSeat(seatId)!!
                    ship.ftlChargeProgress = 1f
                    ship.engineSystems.forEach { engines ->
                        while (engines.powerSelected < 1)
                            engines.increasePower()
                    }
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
                        val peers = listOf(host, guest)
                        peers.forEach {
                            it.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                            it.receive<CoopMessage.HelloAccepted>()
                        }
                        host.send(CoopMessage.CreateLobby("host"))
                        val lobby = host.receive<CoopMessage.LobbyCreated>()
                        host.receiveCampaignLobbyState()
                        guest.send(CoopMessage.JoinLobby(lobby.inviteCode, "guest"))
                        guest.receive<CoopMessage.LobbyJoined>()
                        peers.forEach { it.receiveCampaignLobbyState() }
                        guest.send(CoopMessage.SetReady(true))
                        peers.forEach { it.receiveCampaignLobbyState() }
                        host.send(CoopMessage.StartLobby)
                        peers.forEach {
                            it.receive<CoopMessage.GameStarted>()
                            it.receiveCampaignLobbyState()
                        }
                        val initialResources = host.receiveFleetResourcesState()
                        val initialHostFuel = initialResources.seats.first { it.seatId == 1 }.fuel
                        val initialGuestFuel = initialResources.seats.first { it.seatId == 2 }.fuel

                        val ballot = host.receiveCampaignBallot()
                        assertEquals(CampaignBallotKind.NAVIGATION, ballot.kind)
                        val ballotLobby = host.receiveCampaignLobbyState()
                        var snapshot = host.receiveBattleSnapshot()
                        while (snapshot.revision < ballotLobby.revision)
                            snapshot = host.receiveBattleSnapshot()
                        host.send(CoopMessage.FleetGift(1, snapshot.revision, 2, 1, 0, 0, 0, emptyList(), emptyList()))

                        val result = host.receiveStoreTransactionResult()
                        assertTrue(result.accepted)
                        assertEquals("GIFT_SENT", result.reason)
                        val updatedResources = host.receiveFleetResourcesState()
                        assertEquals(initialHostFuel - 1, updatedResources.seats.first { it.seatId == 1 }.fuel)
                        assertEquals(initialGuestFuel + 1, updatedResources.seats.first { it.seatId == 2 }.fuel)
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
    fun restorableCampaignsLoadLazilyAndOnlyActiveCampaignsConsumeCapacity() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val checkpointDirectory = temporary.root.toPath().resolve("lazy-checkpoints")
            listOf("campaign-a" to 11L, "campaign-b" to 29L).forEach { (gameId, revision) ->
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

            CoopServer(
                InetAddress.getLoopbackAddress(),
                0,
                "test-build",
                loaded.gameplayFingerprint,
                runtimeFactory = loaded.coopRuntimeFactory(),
                availableHullIds = loaded.playerShipBlueprintIds,
                defaultHullId = loaded.defaultPlayerShipBlueprintId,
                checkpointDirectory = checkpointDirectory,
                maxConnections = 4,
                maxSessions = 1,
            ).use { server ->
                server.start()
                val first = connect(server.localPort)
                val second = connect(server.localPort)
                try {
                    listOf(first, second).forEach {
                        it.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                        it.receive<CoopMessage.HelloAccepted>()
                    }

                    second.send(CoopMessage.RestoreSeatClaim("campaign-b", "wrong-name"))
                    assertEquals("RESTORE_REJECTED", second.receive<CoopMessage.Error>().code)

                    first.send(CoopMessage.RestoreSeatClaim("campaign-a", "campaign-a-host"))
                    assertEquals("campaign-a", first.receiveIgnoringSessionNoise<CoopMessage.SeatReclaimed>().gameId)
                    first.receiveIgnoringSessionNoise<CoopMessage.CheckpointNotice>()
                    first.receiveIgnoringSessionNoise<CoopMessage.GameStarted>()

                    second.send(CoopMessage.RestoreSeatClaim("campaign-b", "campaign-b-host"))
                    assertEquals("SERVER_FULL", second.receive<CoopMessage.Error>().code)

                    first.send(CoopMessage.LeaveGame)
                    val saved = first.receiveIgnoringSessionNoise<CoopMessage.LeaveGameResult>()
                    assertTrue(saved.accepted)
                    assertTrue(saved.hostSaved)

                    second.send(CoopMessage.RestoreSeatClaim("campaign-b", "campaign-b-host"))
                    assertEquals("campaign-b", second.receiveIgnoringSessionNoise<CoopMessage.SeatReclaimed>().gameId)
                } finally {
                    first.close()
                    second.close()
                }
            }
        }
    }

    @Test
    fun departedSeatsAreExcludedWhenTheHostSavesAndTheContinuationIsReclaimed() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            var runtime: HeadlessBattleRuntime? = null
            val runtimeFactory = safeCampaignRuntimeFactory(loaded) { runtime = it }
            val checkpointDirectory = temporary.root.toPath().resolve("leave-checkpoints")
            CoopServer(
                InetAddress.getLoopbackAddress(),
                0,
                "test-build",
                loaded.gameplayFingerprint,
                runtimeFactory = runtimeFactory,
                availableHullIds = loaded.playerShipBlueprintIds,
                defaultHullId = loaded.defaultPlayerShipBlueprintId,
                checkpointDirectory = checkpointDirectory,
                maxConnections = 6,
            ).use { server ->
                server.start()
                val host = connect(server.localPort)
                val second = connect(server.localPort)
                val third = connect(server.localPort)
                try {
                    listOf(host, second, third).forEach {
                        it.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                        it.receive<CoopMessage.HelloAccepted>()
                    }
                    host.send(CoopMessage.CreateLobby("host"))
                    val lobby = host.receive<CoopMessage.LobbyCreated>()
                    host.receiveCampaignLobbyState()
                    second.send(CoopMessage.JoinLobby(lobby.inviteCode, "second"))
                    second.receive<CoopMessage.LobbyJoined>()
                    host.receiveCampaignLobbyState()
                    second.receiveCampaignLobbyState()
                    third.send(CoopMessage.JoinLobby(lobby.inviteCode, "third"))
                    third.receive<CoopMessage.LobbyJoined>()
                    host.receiveCampaignLobbyState()
                    second.receiveCampaignLobbyState()
                    third.receiveCampaignLobbyState()
                    second.send(CoopMessage.SetReady(true))
                    listOf(host, second, third).forEach { it.receiveCampaignLobbyState() }
                    third.send(CoopMessage.SetReady(true))
                    listOf(host, second, third).forEach { it.receiveCampaignLobbyState() }
                    host.send(CoopMessage.StartLobby)
                    listOf(host, second, third).forEach {
                        it.receive<CoopMessage.GameStarted>()
                        it.receiveCampaignLobbyState()
                        it.receiveBattleSnapshot()
                    }

                    third.send(CoopMessage.LeaveGame)
                    val leaveResult = third.receiveIgnoringSessionNoise<CoopMessage.LeaveGameResult>()
                    assertTrue(leaveResult.accepted)
                    assertFalse(leaveResult.hostSaved)
                    assertEquals("LEFT_FLEET", leaveResult.reason)
                    assertEquals(3, host.receiveIgnoringSessionNoise<CoopMessage.SeatDeparted>().seatId)
                    assertEquals(3, second.receiveIgnoringSessionNoise<CoopMessage.SeatDeparted>().seatId)
                    assertNull(runtime!!.shipForSeat(3))

                    host.send(CoopMessage.LeaveGame)
                    val saveResult = host.receiveIgnoringSessionNoise<CoopMessage.LeaveGameResult>()
                    assertTrue(saveResult.accepted)
                    assertTrue(saveResult.hostSaved)
                    assertEquals(lobby.gameId, saveResult.continuationGameId)
                    assertEquals("FLEET_SAVED", saveResult.reason)
                    val ended = second.receiveIgnoringSessionNoise<CoopMessage.SessionEnded>()
                    assertEquals("HOST_LEFT", ended.reason)
                    assertEquals(lobby.gameId, ended.continuationGameId)
                    assertTrue(second.isClosed())

                    val checkpointPath = checkpointDirectory.resolve("${lobby.gameId}.coop.xml")
                    assertTrue(Files.isRegularFile(checkpointPath))
                    val saved = CoopCheckpointStore(checkpointPath, loaded.gameplayFingerprint).load(loaded.content)
                    assertEquals(listOf(1, 2), saved.seats.map { it.seatId })
                    assertEquals(1, saved.ownerSeatId)

                    host.send(CoopMessage.RestoreSeatClaim(saveResult.continuationGameId, "host"))
                    val hostSeat = host.receiveIgnoringSessionNoise<CoopMessage.SeatReclaimed>()
                    assertEquals(saveResult.continuationGameId, hostSeat.gameId)
                    assertEquals(1, hostSeat.seatId)
                    host.receiveIgnoringSessionNoise<CoopMessage.CheckpointNotice>()
                    host.receiveIgnoringSessionNoise<CoopMessage.GameStarted>()
                    val secondReclaim = connect(server.localPort)
                    secondReclaim.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                    secondReclaim.receive<CoopMessage.HelloAccepted>()
                    secondReclaim.send(CoopMessage.RestoreSeatClaim(saveResult.continuationGameId, "second"))
                    val secondSeat = secondReclaim.receiveIgnoringSessionNoise<CoopMessage.SeatReclaimed>()
                    assertEquals(2, secondSeat.seatId)
                    secondReclaim.receiveIgnoringSessionNoise<CoopMessage.CheckpointNotice>()
                    secondReclaim.receiveIgnoringSessionNoise<CoopMessage.GameStarted>()

                    third.send(CoopMessage.RestoreSeatClaim(saveResult.continuationGameId, "third"))
                    assertEquals("RESTORE_REJECTED", third.receiveIgnoringSessionNoise<CoopMessage.Error>().code)
                } finally {
                    listOf(host, second, third).forEach(TestPeer::close)
                }
            }
        }
    }

    @Test
    fun hostLeavingDuringAnEventSavesCurrentProgressAndRestoresTheOpenEvent() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val checkpointDirectory = temporary.root.toPath().resolve("event-leave-checkpoints")
            val delegate = loaded.coopRuntimeFactory()
            var openingRuntime: HeadlessBattleRuntime? = null
            val runtimeFactory = object : CoopRuntimeFactory {
                override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                    delegate.create(gameId, seatCount).also { openingRuntime = it }

                override fun createFleet(gameId: String, seats: List<CoopSeatLoadout>): HeadlessBattleRuntime =
                    delegate.createFleet(gameId, seats).also { openingRuntime = it }

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                    difficulty: CoopDifficulty,
                ): HeadlessBattleRuntime =
                    delegate.createFleet(gameId, seats, difficulty).also { openingRuntime = it }

                override fun restoreCheckpoint(file: Path, gameplayFingerprint: String): RestoredCheckpoint =
                    delegate.restoreCheckpoint(file, gameplayFingerprint)
            }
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
                        listOf(host, guest).forEach {
                            it.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                            it.receive<CoopMessage.HelloAccepted>()
                        }
                        host.send(CoopMessage.CreateLobby("host"))
                        val lobby = host.receive<CoopMessage.LobbyCreated>()
                        host.receiveCampaignLobbyState()
                        guest.send(CoopMessage.JoinLobby(lobby.inviteCode, "guest"))
                        guest.receive<CoopMessage.LobbyJoined>()
                        host.receiveCampaignLobbyState()
                        guest.receiveCampaignLobbyState()
                        guest.send(CoopMessage.SetReady(true))
                        host.receiveCampaignLobbyState()
                        guest.receiveCampaignLobbyState()
                        host.send(CoopMessage.StartLobby)
                        listOf(host, guest).forEach { it.receive<CoopMessage.GameStarted>() }
                        val startedRevision = host.receiveCampaignLobbyState().revision
                        guest.receiveCampaignLobbyState()
                        host.receiveBattleSnapshot()
                        guest.receiveBattleSnapshot()

                        val checkpointPath = checkpointDirectory.resolve("${lobby.gameId}.coop.xml")
                        assertTrue(Files.isRegularFile(checkpointPath))
                        val runtime = requireNotNull(openingRuntime)
                        val openEvent = requireNotNull(runtime.headlessEventState())
                        val scrapAfterAutosave = runtime.game.player.scrap + 19
                        runtime.game.player.scrap = scrapAfterAutosave

                        // Block the temporary file to prove an existing checkpoint isn't treated as a successful save.
                        Files.createDirectory(checkpointPath.resolveSibling("${checkpointPath.fileName}.tmp"))
                        host.send(CoopMessage.LeaveGame)
                        val failure = host.receiveIgnoringSessionNoise<CoopMessage.LeaveGameResult>()
                        assertFalse(failure.accepted)
                        assertEquals("CHECKPOINT_WRITE_FAILED", failure.reason)

                        host.send(CoopMessage.LeaveGame)
                        val result = host.receiveIgnoringSessionNoise<CoopMessage.LeaveGameResult>()
                        assertTrue(result.accepted)
                        assertTrue(result.hostSaved)
                        assertEquals(lobby.gameId, result.continuationGameId)
                        assertEquals("HOST_LEFT", guest.receiveIgnoringSessionNoise<CoopMessage.SessionEnded>().reason)

                        val saved = CoopCheckpointStore(checkpointPath, loaded.gameplayFingerprint).load(loaded.content)
                        assertTrue(saved.committedRevision >= startedRevision)
                        assertEquals(listOf(1, 2), saved.seats.map { it.seatId })
                        assertEquals(scrapAfterAutosave, saved.game.player.scrap)
                        assertEquals(openEvent, saved.createRuntime().headlessEventState())

                        host.send(CoopMessage.RestoreSeatClaim(result.continuationGameId, "host"))
                        val reclaimed = host.receiveIgnoringSessionNoise<CoopMessage.SeatReclaimed>()
                        assertEquals(result.continuationGameId, reclaimed.gameId)
                        assertEquals(1, reclaimed.seatId)
                        val notice = host.receiveIgnoringSessionNoise<CoopMessage.CheckpointNotice>()
                        assertEquals(saved.committedRevision, notice.committedRevision)
                        host.receiveIgnoringSessionNoise<CoopMessage.GameStarted>()
                        val restoredEvent = host.receiveIgnoringSessionNoise<CoopMessage.CampaignEventState>()
                        assertTrue(restoredEvent.presentation.open)
                    }
                }
            }
        }
    }

    @Test
    fun hostRestartReplacesTheRuntimeForEveryCaptainAndCheckpointsTheNewRun() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            var createdRuntimes = 0
            var firstRuntime: HeadlessBattleRuntime? = null
            var latestRuntime: HeadlessBattleRuntime? = null
            val runtimeFactory = safeCampaignRuntimeFactory(loaded) { created ->
                createdRuntimes++
                if (firstRuntime == null)
                    firstRuntime = created
                latestRuntime = created
            }
            val checkpointDirectory = temporary.root.toPath().resolve("restart-checkpoints")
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
                        listOf(host, guest).forEach {
                            it.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                            it.receive<CoopMessage.HelloAccepted>()
                        }
                        host.send(CoopMessage.CreateLobby("host"))
                        val lobby = host.receive<CoopMessage.LobbyCreated>()
                        host.receiveCampaignLobbyState()
                        guest.send(CoopMessage.JoinLobby(lobby.inviteCode, "guest"))
                        guest.receive<CoopMessage.LobbyJoined>()
                        host.receiveCampaignLobbyState()
                        guest.receiveCampaignLobbyState()
                        guest.send(CoopMessage.SetReady(true))
                        host.receiveCampaignLobbyState()
                        guest.receiveCampaignLobbyState()
                        host.send(CoopMessage.StartLobby)
                        listOf(host, guest).forEach {
                            it.receive<CoopMessage.GameStarted>()
                            it.receiveCampaignLobbyState()
                            it.receiveBattleSnapshot()
                        }

                        val checkpointPath = checkpointDirectory.resolve("${lobby.gameId}.coop.xml")
                        CoopCheckpointStore(checkpointPath, loaded.gameplayFingerprint).save(
                            firstRuntime!!,
                            lobby.gameId,
                            listOf(CheckpointSeat(1, "host"), CheckpointSeat(2, "guest")),
                            committedRevision = 1,
                        )
                        assertTrue(Files.isRegularFile(checkpointPath))

                        host.send(CoopMessage.RequestPause)
                        listOf(host, guest).forEach {
                            val paused = it.receiveIgnoringSessionNoiseWithin<CoopMessage.PauseState>(
                                TimeUnit.SECONDS.toNanos(1),
                            )
                            assertTrue(paused.tacticalPaused)
                            assertEquals(1, paused.ownerSeatId)
                        }

                        guest.send(CoopMessage.RestartGame)
                        assertEquals("NOT_LOBBY_OWNER", guest.receiveIgnoringSessionNoise<CoopMessage.Error>().code)
                        host.send(CoopMessage.RestartGame)
                        val restarted = host.receiveIgnoringSessionNoise<CoopMessage.GameRestarted>()
                        assertEquals(lobby.gameId, restarted.gameId)
                        assertEquals(restarted, guest.receiveIgnoringSessionNoise<CoopMessage.GameRestarted>())
                        listOf(host, guest).forEach {
                            val unpaused = it.receiveIgnoringSessionNoiseWithin<CoopMessage.PauseState>(
                                TimeUnit.SECONDS.toNanos(1),
                            )
                            assertFalse(unpaused.tacticalPaused)
                            assertNull(unpaused.ownerSeatId)
                            assertEquals(restarted.revision, unpaused.revision)
                        }
                        assertEquals(2, createdRuntimes)
                        assertNotSame(firstRuntime, latestRuntime)
                        val checkpointDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                        while (!Files.isRegularFile(checkpointPath) && System.nanoTime() < checkpointDeadline)
                            Thread.sleep(5)
                        assertTrue(Files.isRegularFile(checkpointPath))
                        val restartedCheckpoint = CoopCheckpointStore(checkpointPath, loaded.gameplayFingerprint)
                            .load(loaded.content)
                        assertEquals(restarted.revision, restartedCheckpoint.committedRevision)
                    }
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
                listOf(GiftedBlueprint(StoreSaleSlot.CARGO, 0, weapon.name)),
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
    fun safeBeaconGiftTransfersInstalledEquipmentAndAugmentsFromExactSlots() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val donorHull = "PLAYER_SHIP_CIRCLE"
            assertTrue(donorHull in loaded.playerShipBlueprintIds)
            val runtime = loaded.createFleetRuntime(
                "safe-equipment-gift",
                listOf(
                    CoopSeatLoadout(1, donorHull),
                    CoopSeatLoadout(2, loaded.defaultPlayerShipBlueprintId),
                ),
            )
            runtime.headlessEventState()?.second?.let { event ->
                check(runtime.chooseHeadlessEventOption(event.choices.single { it.enabled }.choiceId))
            }
            val donor = runtime.shipForSeat(1)!!
            val recipient = runtime.shipForSeat(2)!!

            val weaponIndex = donor.hardpoints.indexOfFirst { it.weapon != null }
            assertTrue(weaponIndex >= 0)
            val weapon = donor.hardpoints[weaponIndex].weapon!!.type

            val droneSlots = donor.droneSystems.flatMap { it.drones }
            val droneIndex = droneSlots.indexOfFirst { it != null }
            assertTrue(droneIndex >= 0)
            val drone = droneSlots[droneIndex]!!.type

            val blockedAugment = loaded.content.blueprintManager.blueprints.values
                .filterIsInstance<AugmentBlueprint>()
                .first {
                    !it.stackable &&
                        donor.augments.none { existing -> existing.name == it.name } &&
                        recipient.augments.none { existing -> existing.name == it.name }
                }
            assertTrue(recipient.addBlueprint(blockedAugment, false))
            assertTrue(donor.addBlueprint(blockedAugment, false))
            val blockedAugmentIndex = donor.augments.indexOf(blockedAugment)
            assertTrue(blockedAugmentIndex >= 0)
            assertEquals(
                "NO_CAPACITY",
                runtime.applyFleetGift(
                    1,
                    CoopMessage.FleetGift(
                        1,
                        0,
                        2,
                        0,
                        0,
                        0,
                        0,
                        listOf(GiftedBlueprint(StoreSaleSlot.AUGMENT, blockedAugmentIndex, blockedAugment.name)),
                        emptyList(),
                    ),
                ),
            )
            assertSame(blockedAugment, donor.augments[blockedAugmentIndex])

            val augment = loaded.content.blueprintManager.blueprints.values
                .filterIsInstance<AugmentBlueprint>()
                .first {
                    it.name != blockedAugment.name &&
                        donor.augments.none { existing -> existing.name == it.name } &&
                        recipient.augments.none { existing -> existing.name == it.name }
                }
            assertTrue(donor.addBlueprint(augment, false))
            val augmentIndex = donor.augments.indexOf(augment)
            assertTrue(augmentIndex >= 0)

            assertNull(
                runtime.applyFleetGift(
                    1,
                    CoopMessage.FleetGift(
                        2,
                        0,
                        2,
                        0,
                        0,
                        0,
                        0,
                        listOf(
                            GiftedBlueprint(StoreSaleSlot.WEAPON, weaponIndex, weapon.name),
                            GiftedBlueprint(StoreSaleSlot.DRONE, droneIndex, drone.name),
                            GiftedBlueprint(StoreSaleSlot.AUGMENT, augmentIndex, augment.name),
                        ),
                        emptyList(),
                    ),
                ),
            )

            assertNull(donor.hardpoints[weaponIndex].weapon)
            assertNull(donor.droneSystems.flatMap { it.drones }[droneIndex])
            assertFalse(donor.augments.any { it.name == augment.name })
            assertTrue(
                recipient.hardpoints.any { it.weapon?.type == weapon } ||
                    recipient.cargoBlueprints.any { it == weapon },
            )
            assertTrue(
                recipient.droneSystems.flatMap { it.drones }.any { it?.type == drone } ||
                    recipient.cargoBlueprints.any { it == drone },
            )
            assertTrue(recipient.augments.any { it.name == augment.name })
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
                runtimeFactory = battleRuntimeFactory(loaded, resetFtlCharge = true),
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
                                    redistributionCommand(
                                        1,
                                        snapshot.encounterId,
                                        revision,
                                        ship,
                                        system.id,
                                        system.selectedPower,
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
    fun invalidSnapshotClosesConnectionsWithoutStoppingTheListener() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)
        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            CoopServer(
                InetAddress.getLoopbackAddress(), 0, "test-build", loaded.gameplayFingerprint,
                runtimeFactory = safeCampaignRuntimeFactory(loaded) { runtime ->
                    runtime.setHold(SimulationHold.TACTICAL, true)
                    runtime.game.player.cloaking!!.timeRemaining = Float.NaN
                },
                availableHullIds = loaded.playerShipBlueprintIds,
                defaultHullId = "PLAYER_SHIP_STEALTH",
            ).use { server ->
                server.start()
                val hello = CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint)
                connect(server.localPort).use { host ->
                    connect(server.localPort).use { guest ->
                        listOf(host, guest).forEach {
                            it.send(hello)
                            it.receive<CoopMessage.HelloAccepted>()
                        }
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

                        for (peer in listOf(host, guest)) {
                            var started = false
                            while (true) {
                                val message = CoopFrameCodec.read(peer.input) ?: break
                                started = started || message is CoopMessage.GameStarted
                            }
                            assertTrue(started)
                        }
                    }
                }
                connect(server.localPort).use { nextHost ->
                    nextHost.send(hello)
                    nextHost.receive<CoopMessage.HelloAccepted>()
                    nextHost.send(CoopMessage.CreateLobby("next-host"))
                    nextHost.receive<CoopMessage.LobbyCreated>()
                }
            }
        }
    }

    @Test
    fun combatDroneIICanLaunchAndSurvivesACheckpointDuringBattle() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)
        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val runtime = createTestBattleRuntime(
                loaded, "combat-drone-checkpoint",
                listOf(CoopSeatLoadout(1, "PLAYER_SHIP_CIRCLE"), CoopSeatLoadout(2, loaded.defaultPlayerShipBlueprintId)),
                Difficulty.NORMAL,
            )
            dismissHeadlessEvent(runtime)
            val ship = runtime.game.player
            val droneSystem = ship.droneSystems.single()
            val blueprint = loaded.content.blueprintManager["COMBAT_2"] as DroneBlueprint
            droneSystem.drones[0] = Drones.DroneInfo(blueprint)
            droneSystem.energyLevels = maxOf(droneSystem.energyLevels, blueprint.power)
            ship.purchasedReactorPower = ship.mainSystems.sumOf { it.energyLevels }
            ship.updateAvailablePower()
            ship.dronesCount = 2

            val result = runtime.handleCommand(1, CoopMessage.Command(1, 1, 0, 0, CoopCommandKind.SET_DRONE_POWER, 1))
            assertTrue(result.reason, result.accepted)
            assertEquals(1, ship.dronesCount)
            assertTrue(runtime.snapshot(1).ships.flatMap { it.drones }.any { it.blueprintId == "COMBAT_2" })

            val store = CoopCheckpointStore(temporary.root.toPath().resolve("combat-drone.coop.xml"), loaded.gameplayFingerprint)
            store.save(runtime, "combat-drone-checkpoint", listOf(CheckpointSeat(1, "host"), CheckpointSeat(2, "guest")), 1)
            val restored = store.load(loaded.content).createRuntime()
            assertTrue(restored.hasHostileBattle())
            assertEquals(1, restored.game.player.dronesCount)
            assertTrue(restored.snapshot(1).ships.flatMap { it.drones }.any { it.blueprintId == "COMBAT_2" && it.powered })
        }
    }

    @Test
    fun pausedDronePowerDefersPartConsumptionUntilSimulationResumes() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val hull = loaded.playerShipBlueprintIds.first { hullId ->
                val blueprint = loaded.content.blueprintManager.getShip(hullId)
                blueprint.initialDrones.isNotEmpty() && blueprint.systems.any { it.systemName == "drones" }
            }
            val runtime = createTestBattleRuntime(
                loaded,
                "paused-drone-power",
                listOf(CoopSeatLoadout(1, hull)),
                Difficulty.NORMAL,
            )
            val ship = runtime.game.player
            val drones = ship.droneSystems.single()
            val slot = drones.drones.indexOfFirst { it != null }
            assertTrue(slot >= 0)
            val info = drones.drones[slot]!!
            ship.purchasedReactorPower = ship.mainSystems.sumOf { it.energyLevels }
            ship.updateAvailablePower()
            ship.dronesCount = 2
            if (info.powered) {
                assertTrue(drones.setDronePower(slot, false))
                assertFalse(info.powered)
            }
            assertTrue(info.liveCopies.isEmpty())

            runtime.setHold(SimulationHold.TACTICAL, true)
            val result = runtime.handleCommand(
                1,
                CoopMessage.Command(1, 1, slot.toLong(), 0, CoopCommandKind.SET_DRONE_POWER, 1),
            )
            assertTrue("Paused drone power order rejected: ${result.reason}", result.accepted)
            assertTrue(info.powered)
            assertTrue(info.liveCopies.isEmpty())
            assertEquals(2, ship.dronesCount)
            assertTrue(runtime.snapshot(1).ships.first().dronePower.first { it.slot == slot }.powered)

            assertEquals(0, runtime.advance(1.0))
            assertTrue(info.liveCopies.isEmpty())
            assertEquals(2, ship.dronesCount)

            runtime.setHold(SimulationHold.TACTICAL, false)
            assertTrue(runtime.advance(1.0 / HeadlessBattleRuntime.TICKS_PER_SECOND) > 0)
            assertTrue(info.powered)
            assertTrue(info.liveCopies.isNotEmpty())
            assertEquals(1, ship.dronesCount)
        }
    }

    @Test
    fun pausedDronePowerBroadcastsImmediatelyAndConsumesAPartAfterResume() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val droneHull = loaded.playerShipBlueprintIds.first { hullId ->
                val blueprint = loaded.content.blueprintManager.getShip(hullId)
                blueprint.initialDrones.isNotEmpty() && blueprint.systems.any { it.systemName == "drones" }
            }
            val delegate = battleRuntimeFactory(loaded)
            val runtimeFactory = object : CoopRuntimeFactory {
                override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                    delegate.create(gameId, seatCount)

                override fun createFleet(gameId: String, seats: List<CoopSeatLoadout>): HeadlessBattleRuntime =
                    delegate.createFleet(gameId, seats).also { runtime ->
                        val ship = runtime.shipForSeat(2) ?: return@also
                        ship.purchasedReactorPower = (ship.purchasedReactorPower + 4).coerceAtMost(ship.maxReactorPower)
                        ship.updateAvailablePower()
                        ship.dronesCount = ship.dronesCount.coerceAtLeast(2)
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
                        host.send(CoopMessage.CreateLobby("host"))
                        val lobby = host.receive<CoopMessage.LobbyCreated>()
                        host.receive<CoopMessage.LobbyState>()
                        guest.send(CoopMessage.JoinLobby(lobby.inviteCode, "guest"))
                        guest.receive<CoopMessage.LobbyJoined>()
                        host.receive<CoopMessage.LobbyState>()
                        guest.receive<CoopMessage.LobbyState>()
                        guest.send(CoopMessage.SelectHull(droneHull))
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
                        val initialResources = host.receiveIgnoringSnapshots<CoopMessage.FleetResourcesState>()
                        val snapshot = host.receiveBattleSnapshot()
                        guest.receiveBattleSnapshot()

                        host.send(CoopMessage.RequestPause)
                        val paused = host.receivePauseState()
                        guest.receivePauseState()
                        val guestShip = snapshot.ships.first { it.ownerSeatId == 2 }
                        val drone = guestShip.dronePower.firstOrNull { !it.powered }
                            ?: error("Expected an initially unpowered drone slot")
                        val initialDroneCount = snapshot.ships.sumOf { ship ->
                            ship.drones.count { it.ownerShipId == guestShip.id } +
                                    ship.interiorDrones.count { it.ownerShipId == guestShip.id }
                        }
                        val initialParts = initialResources.seats.first { it.seatId == 2 }.droneParts
                        guest.send(
                            CoopMessage.Command(
                                1,
                                snapshot.encounterId,
                                drone.slot.toLong(),
                                paused.revision,
                                CoopCommandKind.SET_DRONE_POWER,
                                1,
                            ),
                        )

                        val result = guest.receiveCommandResult()
                        assertTrue("Paused drone power order rejected: ${result.reason}", result.accepted)
                        val updated = guest.receiveBattleSnapshot()
                        assertEquals(result.revision, updated.revision)
                        val updatedShip = updated.ships.first { it.ownerSeatId == 2 }
                        assertTrue(updatedShip.dronePower.first { it.slot == drone.slot }.powered)
                        assertEquals(
                            initialDroneCount,
                            updated.ships.sumOf { ship ->
                                ship.drones.count { it.ownerShipId == guestShip.id } +
                                        ship.interiorDrones.count { it.ownerShipId == guestShip.id }
                            },
                        )
                        val hostUpdated = host.receiveBattleSnapshot()
                        assertTrue(
                            hostUpdated.ships.first { it.ownerSeatId == 2 }
                                .dronePower.first { it.slot == drone.slot }.powered,
                        )

                        host.send(CoopMessage.ReleasePause)
                        host.receivePauseState()
                        guest.receivePauseState()
                        val resources = guest.receiveFleetResourcesState()
                        assertEquals(initialParts - 1, resources.seats.first { it.seatId == 2 }.droneParts)
                        val resumed = guest.receiveBattleSnapshot()
                        val resumedShip = resumed.ships.first { it.ownerSeatId == 2 }
                        assertTrue(resumedShip.dronePower.first { it.slot == drone.slot }.powered)
                        assertTrue(
                            resumed.ships.sumOf { ship ->
                                ship.drones.count { it.ownerShipId == guestShip.id } +
                                        ship.interiorDrones.count { it.ownerShipId == guestShip.id }
                            } > initialDroneCount,
                        )
                    }
                }
            }
        }
    }

    @Test
    fun upgradeCommandsChargeAndRefundAuthoritativeScrapAndBroadcastUndoState() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val delegate = battleRuntimeFactory(loaded)
            var systemEntityId = 0L
            var systemRoomId = 0
            var initialLevel = 0
            var upgradeCost = 0
            val runtimeFactory = object : CoopRuntimeFactory {
                override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                    delegate.create(gameId, seatCount)

                override fun createFleet(gameId: String, seats: List<CoopSeatLoadout>): HeadlessBattleRuntime =
                    delegate.createFleet(gameId, seats).also { runtime ->
                        val ship = runtime.shipForSeat(2) ?: return@also
                        ship.scrap = 500
                        val system = ship.systems.first {
                            it !is MainSystem && it.energyLevels < it.blueprint.maxPower
                        }
                        systemEntityId = runtime.entityId(system)
                        systemRoomId = system.room!!.id
                        initialLevel = system.energyLevels
                        upgradeCost = system.blueprint.upgradeCost[initialLevel - 1]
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
                        val initialResources = guest.receiveFleetResourcesState()
                        val initialScrap = initialResources.seats.first { it.seatId == 2 }.scrap
                        val snapshot = guest.receiveBattleSnapshot()
                        assertTrue(systemEntityId != 0L)
                        host.send(CoopMessage.RequestPause)
                        host.receivePauseState()
                        val paused = guest.receivePauseState()

                        guest.send(
                            CoopMessage.Command(
                                1,
                                snapshot.encounterId,
                                systemEntityId,
                                paused.revision,
                                CoopCommandKind.UPGRADE_SYSTEM,
                                1,
                            ),
                        )
                        val upgradedResources = guest.receiveFleetResourcesState()
                        assertEquals(
                            initialScrap - upgradeCost,
                            upgradedResources.seats.first { it.seatId == 2 }.scrap,
                        )
                        val upgradeResult = guest.receiveCommandResult()
                        assertTrue("Upgrade order rejected: ${upgradeResult.reason}", upgradeResult.accepted)
                        var upgradedSnapshot = guest.receiveBattleSnapshot()
                        while (upgradedSnapshot.revision < upgradeResult.revision)
                            upgradedSnapshot = guest.receiveBattleSnapshot()
                        val upgradedShip = upgradedSnapshot.ships.first { it.ownerSeatId == 2 }
                        val upgradedRoom = upgradedShip.rooms.first { it.localRoomId == systemRoomId }
                        assertEquals(systemEntityId, upgradedRoom.systemId)
                        assertEquals(initialLevel + 1, upgradedRoom.systemDamage!!.energyLevels)
                        assertEquals(
                            1,
                            upgradedShip.systemUpgradeUndo.first { it.systemId == systemEntityId }.count,
                        )

                        guest.send(
                            CoopMessage.Command(
                                2,
                                snapshot.encounterId,
                                systemEntityId,
                                upgradeResult.revision,
                                CoopCommandKind.UNDO_SYSTEM_UPGRADE,
                                1,
                            ),
                        )
                        val refundedResources = guest.receiveFleetResourcesState()
                        assertEquals(initialScrap, refundedResources.seats.first { it.seatId == 2 }.scrap)
                        val undoResult = guest.receiveCommandResult()
                        assertTrue("Upgrade undo rejected: ${undoResult.reason}", undoResult.accepted)
                        var refundedSnapshot = guest.receiveBattleSnapshot()
                        while (refundedSnapshot.revision < undoResult.revision)
                            refundedSnapshot = guest.receiveBattleSnapshot()
                        val refundedShip = refundedSnapshot.ships.first { it.ownerSeatId == 2 }
                        assertEquals(
                            initialLevel,
                            refundedShip.rooms.first { it.localRoomId == systemRoomId }.systemDamage!!.energyLevels,
                        )
                        assertTrue(refundedShip.systemUpgradeUndo.none { it.systemId == systemEntityId })
                    }
                }
            }
        }
    }

    @Test
    fun pausedTargetingPowerAndDoorControlsCommitAndBroadcastImmediately() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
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
                        val snapshot = host.receiveBattleSnapshot()
                        guest.receiveBattleSnapshot()

                        host.send(CoopMessage.RequestPause)
                        val paused = host.receivePauseState()
                        guest.receivePauseState()
                        val guestShip = snapshot.ships.first { it.ownerSeatId == 2 }
                        val enemyRoom = snapshot.ships.first { it.hostile }.rooms.first()
                        val weapon = guestShip.weapons.firstOrNull { !it.powered }
                            ?: error("Expected an initially unpowered player weapon")
                        guest.send(
                            CoopMessage.Command(
                                1,
                                snapshot.encounterId,
                                weapon.slot.toLong(),
                                paused.revision,
                                CoopCommandKind.TARGET_ENEMY,
                                enemyRoom.id,
                            ),
                        )

                        val targetResult = guest.receiveCommandResult()
                        assertTrue("Paused target order rejected: ${targetResult.reason}", targetResult.accepted)
                        val targetUpdated = guest.receiveBattleSnapshot()
                        assertEquals(targetResult.revision, targetUpdated.revision)
                        assertEquals(
                            enemyRoom.id,
                            targetUpdated.ships.first { it.ownerSeatId == 2 }
                                .weapons.first { it.slot == weapon.slot }.targetRoomId,
                        )
                        val hostTargetUpdated = host.receiveBattleSnapshot()
                        assertEquals(
                            enemyRoom.id,
                            hostTargetUpdated.ships.first { it.ownerSeatId == 2 }
                                .weapons.first { it.slot == weapon.slot }.targetRoomId,
                        )

                        guest.send(
                            CoopMessage.Command(
                                2,
                                snapshot.encounterId,
                                weapon.slot.toLong(),
                                targetResult.revision,
                                CoopCommandKind.SET_WEAPON_AUTO_FIRE,
                                1,
                            ),
                        )

                        val autofireResult = guest.receiveCommandResult()
                        assertTrue("Paused autofire order rejected: ${autofireResult.reason}", autofireResult.accepted)
                        val autofireUpdated = guest.receiveBattleSnapshot()
                        assertEquals(autofireResult.revision, autofireUpdated.revision)
                        assertTrue(
                            autofireUpdated.ships.first { it.ownerSeatId == 2 }
                                .weapons.first { it.slot == weapon.slot }.autofire,
                        )
                        val hostAutofireUpdated = host.receiveBattleSnapshot()
                        assertTrue(
                            hostAutofireUpdated.ships.first { it.ownerSeatId == 2 }
                                .weapons.first { it.slot == weapon.slot }.autofire,
                        )

                        guest.send(
                            CoopMessage.Command(
                                3,
                                snapshot.encounterId,
                                weapon.slot.toLong(),
                                autofireResult.revision,
                                CoopCommandKind.SET_WEAPON_POWER,
                                1,
                            ),
                        )

                        val weaponResult = guest.receiveCommandResult()
                        assertTrue("Paused weapon power order rejected: ${weaponResult.reason}", weaponResult.accepted)
                        val weaponUpdated = guest.receiveBattleSnapshot()
                        assertEquals(weaponResult.revision, weaponUpdated.revision)
                        assertTrue(
                            weaponUpdated.ships.first { it.ownerSeatId == 2 }
                                .weapons.first { it.slot == weapon.slot }.powered,
                        )
                        val hostWeaponUpdated = host.receiveBattleSnapshot()
                        assertTrue(
                            hostWeaponUpdated.ships.first { it.ownerSeatId == 2 }
                                .weapons.first { it.slot == weapon.slot }.powered,
                        )

                        val poweredSystem = guestShip.systems.first { it.selectedPower > 0 }
                        guest.send(
                            redistributionCommand(
                                4,
                                snapshot.encounterId,
                                weaponResult.revision,
                                guestShip,
                                poweredSystem.id,
                                poweredSystem.selectedPower - 1,
                            ),
                        )

                        val result = guest.receiveCommandResult()
                        assertTrue("Paused system power order rejected: ${result.reason}", result.accepted)
                        val updated = guest.receiveBattleSnapshot()
                        assertEquals(result.revision, updated.revision)
                        val updatedSystem = updated.ships.first { it.ownerSeatId == 2 }
                            .systems.first { it.id == poweredSystem.id }
                        assertEquals(poweredSystem.selectedPower - 1, updatedSystem.selectedPower)
                        val hostUpdated = host.receiveBattleSnapshot()
                        val hostSystem = hostUpdated.ships.first { it.ownerSeatId == 2 }
                            .systems.first { it.id == poweredSystem.id }
                        assertEquals(poweredSystem.selectedPower - 1, hostSystem.selectedPower)

                        val door = guestShip.doors.first()
                        val doorOpen = !door.open
                        guest.send(
                            CoopMessage.Command(
                                5,
                                snapshot.encounterId,
                                door.id,
                                result.revision,
                                CoopCommandKind.SET_DOOR_OPEN,
                                if (doorOpen) 1L else 0L,
                            ),
                        )

                        val doorResult = guest.receiveCommandResult()
                        assertTrue("Paused door order rejected: ${doorResult.reason}", doorResult.accepted)
                        val doorUpdated = guest.receiveBattleSnapshot()
                        assertEquals(doorResult.revision, doorUpdated.revision)
                        assertEquals(
                            doorOpen,
                            doorUpdated.ships.first { it.ownerSeatId == 2 }
                                .doors.first { it.id == door.id }.open,
                        )
                        val hostDoorUpdated = host.receiveBattleSnapshot()
                        assertEquals(
                            doorOpen,
                            hostDoorUpdated.ships.first { it.ownerSeatId == 2 }
                                .doors.first { it.id == door.id }.open,
                        )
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
                val shipSnapshot = fleetSnapshot.ships.first { it.ownerSeatId == seatId }
                val engine = shipSnapshot.systems.first { it.name == "engines" }
                if (engine.selectedPower == 0) {
                    val powerLevels = shipSnapshot.systems.map { system ->
                        SnapshotPowerLevel(
                            system.id,
                            when {
                                system.id == engine.id -> 1
                                system.name != "engines" -> 0
                                else -> system.selectedPower
                            },
                        )
                    }
                    assertTrue(
                        runtime.handleCommand(
                            seatId,
                            CoopMessage.Command(
                                1,
                                1,
                                engine.id,
                                0,
                                CoopCommandKind.SET_SYSTEM_POWER,
                                0,
                                powerLevels,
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
            assertSame(originalBeacon, game.currentBeacon)
            fuelBefore.forEach { (ship, fuel) ->
                assertEquals(fuel - fuelCosts.getValue(ship), ship.fuelCount)
            }
            assertTrue(runtime.snapshot(1).ships.filter { it.ownerSeatId != null }.all { it.jumpAnimationProgress != null })
            assertFalse(runtime.isAtSafeBeacon())

            runtime.setHold(SimulationHold.TACTICAL, true)
            runtime.advance(1.0)
            assertSame(originalBeacon, game.currentBeacon)
            assertTrue(runtime.snapshot(1).ships.filter { it.ownerSeatId != null }.all { it.jumpAnimationProgress == 0f })
            runtime.setHold(SimulationHold.TACTICAL, false)

            finishPendingJumpOut(runtime)
            assertNotSame(originalBeacon, game.currentBeacon)
            fuelBefore.forEach { (ship, fuel) ->
                assertEquals(fuel - fuelCosts.getValue(ship), ship.fuelCount)
            }
            var postJumpShips = runtime.snapshot(1).ships.associateBy { it.ownerSeatId }
            assertEquals(1f, postJumpShips.getValue(1).jumpAnimationProgress!!, 0.001f)
            assertEquals(1f, postJumpShips.getValue(2).jumpAnimationProgress!!, 0.001f)
            assertTrue(postJumpShips.getValue(1).jumpAnimationArriving)
            assertTrue(postJumpShips.getValue(2).jumpAnimationArriving)

            runtime.advance(1.0)
            postJumpShips = runtime.snapshot(1).ships.associateBy { it.ownerSeatId }
            assertEquals(0.5f, postJumpShips.getValue(1).jumpAnimationProgress!!, 0.01f)
            assertEquals(0.5f, postJumpShips.getValue(2).jumpAnimationProgress!!, 0.01f)
            runtime.advance(1.0)
            postJumpShips = runtime.snapshot(1).ships.associateBy { it.ownerSeatId }
            assertNull(postJumpShips.getValue(1).jumpAnimationProgress)
            assertNull(postJumpShips.getValue(2).jumpAnimationProgress)
            assertFalse(postJumpShips.getValue(1).jumpAnimationArriving)
            assertFalse(postJumpShips.getValue(2).jumpAnimationArriving)
            assertTrue(runtime.consumeJumpArrivalCompleted())
        }
    }

    @Test
    fun retreatRouteCommitDuringBattleExcludesWaitingAndMovesAllHulls() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val runtime = createTestBattleRuntime(
                loaded,
                "campaign-retreat",
                listOf(
                    CoopSeatLoadout(1, loaded.defaultPlayerShipBlueprintId),
                    CoopSeatLoadout(2, loaded.defaultPlayerShipBlueprintId),
                ),
                Difficulty.NORMAL,
            )
            val game = runtime.game
            val fleet = runtime.survivingSeatIds().map { runtime.shipForSeat(it)!! }
            fleet.forEach { ship ->
                ship.fuelCount = maxOf(ship.fuelCount, ship.fuelPerJump)
                ship.engineSystems.forEach { engines ->
                    while (engines.powerSelected < 1)
                        engines.increasePower()
                }
                ship.ftlChargeProgress = 1f
            }
            assertTrue(runtime.hasHostileBattle())
            assertFalse(runtime.canOpenCampaignBallot())
            assertTrue(runtime.canOpenRetreatBallot())

            val choices = runtime.retreatChoices()
            assertTrue(choices.any { it.choiceId.startsWith("beacon:") })
            assertFalse(choices.any { it.choiceId == CAMPAIGN_WAIT_CHOICE_ID })
            val choice = choices.first { it.choiceId.startsWith("beacon:") }
            val originalBeacon = game.currentBeacon
            val fuelBefore = fleet.map { it.fuelCount }
            val fuelCosts = fleet.map { it.fuelPerJump }

            assertTrue(runtime.commitRetreatChoice(choice.choiceId))
            assertSame(originalBeacon, game.currentBeacon)
            finishPendingJump(runtime)
            assertNotSame(originalBeacon, game.currentBeacon)
            fleet.forEachIndexed { index, ship ->
                assertEquals(fuelBefore[index] - fuelCosts[index], ship.fuelCount)
                assertNull(ship.jumpAnimationProgress)
            }
        }
    }

    @Test
    fun campaignWaitCommitKeepsFleetAtBeaconAdvancesPursuitAndOpensFuelEvent() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val runtime = loaded.createFleetRuntime(
                "campaign-wait",
                listOf(
                    CoopSeatLoadout(1, loaded.defaultPlayerShipBlueprintId),
                    CoopSeatLoadout(2, loaded.defaultPlayerShipBlueprintId),
                ),
            )
            val game = runtime.game
            val guestShip = game.opponents.first { it.coopSeatId == 2 }.ship
            game.opponents.forEach { it.hostile = false }
            dismissHeadlessEvent(runtime)
            val ships = listOf(game.player, guestShip)
            ships.forEach { ship ->
                ship.ftlChargeProgress = 1f
                ship.coopFtlReadyOverride = true
                ship.fuelCount = maxOf(ship.fuelCount, ship.fuelPerJump)
            }
            assertTrue(guestShip.fuelPerJump > 0)
            guestShip.fuelCount = 0
            val originalBeacon = game.currentBeacon
            val sector = originalBeacon.sector
            val fleetXBefore = sector.dangerZoneCentre.x
            val fleetAdvance = sector.getFleetAdvanceFor(originalBeacon, game.player.type.shipSize)
            val fuelBefore = ships.map { it.fuelCount }

            val choices = runtime.campaignChoices()
            val waitChoice = choices.single()
            assertEquals(CAMPAIGN_WAIT_CHOICE_ID, waitChoice.choiceId)
            assertTrue(runtime.commitCampaignChoice(waitChoice.choiceId))

            assertSame(originalBeacon, game.currentBeacon)
            assertEquals(
                fleetXBefore + fleetAdvance,
                sector.dangerZoneCentre.x,
            )
            assertEquals(fuelBefore, ships.map { it.fuelCount })
            assertEquals(List(ships.size) { 0f }, ships.map { it.ftlChargeProgress })
            assertNotNull(runtime.headlessEventState())
        }
    }

    @Test
    fun exitBeaconOffersInSectorAndNextSectorRoutes() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val runtime = loaded.createBattleRuntime("campaign-exit-routes", 2)
            val game = runtime.game
            dismissHeadlessEvent(runtime)
            game.setHeadlessEventHandler(null)
            game.opponents.forEach { it.hostile = false }
            runtime.survivingSeatIds().map { runtime.shipForSeat(it)!! }.forEach { ship ->
                ship.ftlChargeProgress = 1f
                ship.coopFtlReadyOverride = true
                ship.fuelCount = maxOf(ship.fuelCount, ship.fuelPerJump * 3)
            }

            val exit = game.currentBeacon.sector.beacons.first { it.isExit }
            game.currentBeacon = exit
            val remoteBeacon = exit.sector.beacons.first { it != exit && it !in exit.neighbours }
            remoteBeacon.visited = true
            game.player.augments.add(game.blueprintManager[AugmentBlueprint.ADV_FTL_NAVIGATION] as AugmentBlueprint)
            game.player.cargoUpdated()
            val remoteBeaconIndex = exit.sector.beacons.indexOf(remoteBeacon)
            val remoteChoiceId = "beacon:${exit.sector.info.columnNumber}:${exit.sector.info.columnIndex}:$remoteBeaconIndex"

            val choices = runtime.campaignChoices()
            assertTrue(choices.any { it.choiceId.startsWith("beacon:") })
            assertTrue(choices.any { it.choiceId.startsWith("sector:") })
            assertTrue(choices.any { it.choiceId == remoteChoiceId })

            val mapSnapshot = runtime.snapshot(1).campaignMap
            assertTrue(mapSnapshot.beacons.any { it.choiceId?.startsWith("beacon:") == true })
            assertEquals(remoteChoiceId, mapSnapshot.beacons[remoteBeaconIndex].choiceId)
            assertTrue(mapSnapshot.sectorMap.isNotEmpty())
            assertTrue(mapSnapshot.currentSectorIndex in mapSnapshot.sectorMap.indices)
            val currentSectorSnapshot = mapSnapshot.sectorMap[mapSnapshot.currentSectorIndex]
            assertEquals(exit.sector.info.columnNumber, currentSectorSnapshot.columnNumber)
            assertEquals(exit.sector.info.columnIndex, currentSectorSnapshot.columnIndex)
            assertEquals(exit.sector.info.type.name, currentSectorSnapshot.typeName)

            val beaconChoice = choices.first { it.choiceId.startsWith("beacon:") }
            val beaconIndex = beaconChoice.choiceId.substringAfterLast(':').toInt()
            val beaconDestination = exit.sector.beacons[beaconIndex]
            assertTrue(runtime.commitCampaignChoice(beaconChoice.choiceId))
            finishPendingJump(runtime)
            assertSame(beaconDestination, game.currentBeacon)

            game.currentBeacon = exit
            val sectorChoice = runtime.campaignChoices().first { it.choiceId.startsWith("sector:") }
            val sectorParts = sectorChoice.choiceId.split(':')
            assertTrue(runtime.commitCampaignChoice(sectorChoice.choiceId))
            finishPendingJump(runtime)
            assertEquals(sectorParts[1].toInt(), game.currentBeacon.sector.info.columnNumber)
            assertEquals(sectorParts[2].toInt(), game.currentBeacon.sector.info.columnIndex)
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
            val augment = game.blueprintManager.blueprints.values
                .filterIsInstance<AugmentBlueprint>()
                .first { candidate ->
                    game.player.augments.none { it.name == candidate.name } &&
                            guest.augments.none { it.name == candidate.name }
                }
            val overflowAugment = game.blueprintManager.blueprints.values
                .filterIsInstance<AugmentBlueprint>()
                .first { candidate ->
                    candidate != augment &&
                            game.player.augments.none { it.name == candidate.name } &&
                            guest.augments.none { it.name == candidate.name }
                }
            game.player.overflowAugments.add(overflowAugment)
            guest.overflowAugments.add(overflowAugment)
            val resources = ResourceSet().apply {
                this[Resource.FUEL] = 5
                this[Resource.SCRAP] = -3
                items.add(augment)
                crew.add(generatedCrew)
            }
            val fuelBefore = listOf(game.player.fuelCount, guest.fuelCount)
            val scrapBefore = listOf(game.player.scrap, guest.scrap)

            game.giveHeadlessCoopEventResources(resources, event)

            assertEquals(fuelBefore.map { it + 5 }, listOf(game.player.fuelCount, guest.fuelCount))
            assertEquals(scrapBefore.map { it - 3 }, listOf(game.player.scrap, guest.scrap))
            assertTrue(game.player.augments.any { it.name == augment.name })
            assertTrue(guest.augments.any { it.name == augment.name })
            val snapshotShips = runtime.snapshot(1).ships
            assertTrue(snapshotShips.single { it.ownerSeatId == 1 }.augmentBlueprintIds.contains(augment.name))
            assertTrue(snapshotShips.single { it.ownerSeatId == 2 }.augmentBlueprintIds.contains(augment.name))
            assertTrue(snapshotShips.single { it.ownerSeatId == 1 }.overflowAugmentBlueprintIds.contains(overflowAugment.name))
            assertTrue(snapshotShips.single { it.ownerSeatId == 2 }.overflowAugmentBlueprintIds.contains(overflowAugment.name))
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
            var createdRuntime: HeadlessBattleRuntime? = null
            fun prepareRuntime(runtime: HeadlessBattleRuntime): HeadlessBattleRuntime =
                prepareCampaignRuntime(runtime, keepEventHandler = true).also { createdRuntime = it }
            val campaignFactory = object : CoopRuntimeFactory {
                override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                    prepareRuntime(delegate.create(gameId, seatCount))

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                ): HeadlessBattleRuntime = prepareRuntime(delegate.createFleet(gameId, seats))

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                    difficulty: CoopDifficulty,
                ): HeadlessBattleRuntime =
                    prepareRuntime(delegate.createFleet(gameId, seats, difficulty))
            }
            val checkpointDirectory = temporary.root.toPath().resolve("route-checkpoints")
            CoopServer(
                InetAddress.getLoopbackAddress(),
                0,
                "test-build",
                loaded.gameplayFingerprint,
                runtimeFactory = campaignFactory,
                availableHullIds = loaded.playerShipBlueprintIds,
                defaultHullId = loaded.defaultPlayerShipBlueprintId,
                checkpointDirectory = checkpointDirectory,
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
                        assertTrue(hostBallot.choices.any { it.choiceId.startsWith("beacon:") })
                        assertTrue(hostBallot.choices.any { it.choiceId == CAMPAIGN_WAIT_CHOICE_ID })
                        assertTrue(hostBallot.choices.any { it.choiceId.startsWith("sector:") })
                        host.receiveCampaignLobbyState()
                        guest.receiveCampaignLobbyState()
                        val choice = hostBallot.choices.first { it.choiceId.startsWith("beacon:") }
                        val targetIndex = choice.choiceId.split(":")[3].toInt()
                        val targetBeacon = createdRuntime!!.game.currentBeacon.sector.beacons[targetIndex]
                        targetBeacon.event = createdRuntime!!.game.eventManager["START_GAME"].resolve()
                        assertFalse(targetBeacon.visited)
                        targetBeacon.ship = null
                        targetBeacon.sectorHazards = emptyList()
                        targetBeacon.hunterEnvironment = null
                        targetBeacon.nebulaOverride = null
                        targetBeacon.clearEnvironment()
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
                        val jumpingSnapshot = host.receiveBattleSnapshot()
                        val encounterBeforeJump = jumpingSnapshot.encounterId
                        assertTrue(jumpingSnapshot.ships.filter { it.ownerSeatId != null }.all { it.jumpAnimationProgress != null })
                        assertTrue(guest.receiveBattleSnapshot().ships.filter { it.ownerSeatId != null }.all { it.jumpAnimationProgress != null })

                        var completedSnapshot = jumpingSnapshot
                        while (completedSnapshot.encounterId == encounterBeforeJump)
                            completedSnapshot = host.receiveBattleSnapshot()
                        assertTrue(completedSnapshot.encounterId > encounterBeforeJump)
                        assertTrue(completedSnapshot.ships.filter { it.ownerSeatId != null }.all {
                            it.jumpAnimationProgress != null && it.jumpAnimationArriving
                        })

                        var arrivalFinishedSnapshot = completedSnapshot
                        while (arrivalFinishedSnapshot.ships.filter { it.ownerSeatId != null }.any { it.jumpAnimationProgress != null })
                            arrivalFinishedSnapshot = host.receiveBattleSnapshot()
                        assertTrue(arrivalFinishedSnapshot.ships.filter { it.ownerSeatId != null }.all {
                            it.jumpAnimationProgress == null && !it.jumpAnimationArriving
                        })

                        val checkpointPath = checkpointDirectory.resolve("${lobby.gameId}.coop.xml")
                        val checkpointDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(2)
                        var savedCheckpoint: RestoredCheckpoint? = null
                        while (System.nanoTime() < checkpointDeadline) {
                            if (Files.isRegularFile(checkpointPath)) {
                                val checkpoint = CoopCheckpointStore(checkpointPath, loaded.gameplayFingerprint)
                                    .load(loaded.content)
                                if (checkpoint.encounterId == completedSnapshot.encounterId) {
                                    savedCheckpoint = checkpoint
                                    break
                                }
                            }
                            Thread.sleep(5)
                        }
                        assertNotNull(savedCheckpoint)
                        val restored = requireNotNull(savedCheckpoint).createRuntime()
                        assertNotNull(restored.headlessEventState())
                        assertEquals(targetIndex, restored.game.currentBeacon.sector.beacons.indexOf(restored.game.currentBeacon))
                    }
                }
            }
        }
    }

    @Test
    fun battleRetreatRequiresIdenticalVotesAndCommitsOnlyAfterSimulationResumes() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            var runtime: HeadlessBattleRuntime? = null

            fun prepareGame(game: InGameState) {
                game.setHeadlessEventHandler { _, _ -> }
                val sector = game.currentBeacon.sector
                val multiJumpBeacon = sector.beacons.firstOrNull { !it.isExit && it.neighbours.size >= 2 }
                game.currentBeacon = multiJumpBeacon ?: sector.beacons.first { it.isExit }
                game.setHeadlessEventHandler(null)
            }

            fun prepareRuntime(gameId: String, seats: List<CoopSeatLoadout>): HeadlessBattleRuntime =
                createTestBattleRuntime(
                    loaded,
                    gameId,
                    seats,
                    Difficulty.NORMAL,
                    ::prepareGame,
                ).also { created ->
                    created.survivingSeatIds().forEach { seatId ->
                        val ship = created.shipForSeat(seatId)!!
                        ship.fuelCount = maxOf(ship.fuelCount, ship.fuelPerJump)
                        ship.engineSystems.forEach { engines ->
                            while (engines.powerSelected < 1)
                                engines.increasePower()
                        }
                        ship.ftlChargeProgress = 1f
                        check(ship.isFtlReady && ship.canChargeFTL)
                    }
                    runtime = created
                }

            val runtimeFactory = object : CoopRuntimeFactory {
                override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                    prepareRuntime(gameId, (1..seatCount).map { CoopSeatLoadout(it, loaded.defaultPlayerShipBlueprintId) })

                override fun createFleet(gameId: String, seats: List<CoopSeatLoadout>): HeadlessBattleRuntime =
                    prepareRuntime(gameId, seats)

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                    difficulty: CoopDifficulty,
                ): HeadlessBattleRuntime = prepareRuntime(gameId, seats)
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
                        assertEquals(hostBallot, guest.receiveCampaignBallot())
                        assertEquals(CampaignBallotKind.NAVIGATION, hostBallot.kind)
                        assertTrue(hostBallot.choices.size >= 2)
                        assertFalse(hostBallot.choices.any { it.choiceId == CAMPAIGN_WAIT_CHOICE_ID })
                        val firstChoice = hostBallot.choices[0].choiceId
                        val secondChoice = hostBallot.choices[1].choiceId

                        host.send(CoopMessage.CampaignVote(hostBallot.ballotId, hostBallot.revision, firstChoice))
                        assertTrue(host.receiveCampaignVoteResult().accepted)
                        val firstVote = host.receiveCampaignBallot()
                        assertEquals(firstVote, guest.receiveCampaignBallot())
                        assertNull(firstVote.resolvedChoiceId)

                        guest.send(CoopMessage.CampaignVote(firstVote.ballotId, firstVote.revision, secondChoice))
                        val splitResult = guest.receiveCampaignVoteResult()
                        assertTrue(splitResult.accepted)
                        assertNull(splitResult.resolvedChoiceId)
                        val splitVote = guest.receiveCampaignBallot()
                        assertEquals(splitVote, host.receiveCampaignBallot())
                        assertNull(splitVote.resolvedChoiceId)

                        host.send(CoopMessage.RequestPause)
                        assertTrue(host.receivePauseState().tacticalPaused)
                        assertTrue(guest.receivePauseState().tacticalPaused)
                        val beaconBeforeVote = runtime!!.game.currentBeacon

                        guest.send(CoopMessage.CampaignVote(splitVote.ballotId, splitVote.revision, firstChoice))
                        val finalResult = guest.receiveCampaignVoteResult()
                        assertTrue(finalResult.accepted)
                        assertEquals(firstChoice, finalResult.resolvedChoiceId)
                        val resolved = guest.receiveCampaignBallot()
                        assertEquals(resolved, host.receiveCampaignBallot())
                        assertEquals(firstChoice, resolved.resolvedChoiceId)

                        Thread.sleep(150)
                        assertSame(beaconBeforeVote, runtime!!.game.currentBeacon)

                        host.send(CoopMessage.ReleasePause)
                        assertFalse(host.receivePauseState().tacticalPaused)
                        assertFalse(guest.receivePauseState().tacticalPaused)
                        var postJumpSnapshot = host.receiveBattleSnapshot()
                        while (postJumpSnapshot.encounterId == 1L)
                            postJumpSnapshot = host.receiveBattleSnapshot()
                        assertTrue(postJumpSnapshot.encounterId > 1L)
                        assertNotSame(beaconBeforeVote, runtime!!.game.currentBeacon)
                    }
                }
            }
        }
    }

    @Test
    fun serverClosesRetreatBallotWhenPostFightEventOpens() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val delegate = loaded.coopRuntimeFactory()
            fun prepareRuntime(runtime: HeadlessBattleRuntime): HeadlessBattleRuntime {
                dismissHeadlessEvent(runtime)
                val spec = runtime.game.eventManager.getShip("PIRATE")
                runtime.game.debugSpawnShip(spec, Difficulty.NORMAL, 1, 1234)
                runtime.game.debugSpawnWingmen()
                val fleet = runtime.survivingSeatIds().mapNotNull(runtime::shipForSeat)
                fleet.forEach { ship ->
                    ship.fuelCount = maxOf(ship.fuelCount, ship.fuelPerJump)
                    ship.engineSystems.forEach { engines ->
                        while (engines.powerSelected < 1)
                            engines.increasePower()
                    }
                    ship.ftlChargeProgress = 1f
                }
                val hostiles = runtime.game.opponents.filter { it.hostile }
                check(hostiles.isNotEmpty()) { "Test battle did not start" }
                hostiles.forEach { it.ship.health = 0 }
                return runtime
            }
            val runtimeFactory = object : CoopRuntimeFactory {
                override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                    prepareRuntime(delegate.create(gameId, seatCount))

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                ): HeadlessBattleRuntime = prepareRuntime(delegate.createFleet(gameId, seats))

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                    difficulty: CoopDifficulty,
                ): HeadlessBattleRuntime = prepareRuntime(delegate.createFleet(gameId, seats, difficulty))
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

                        val hostRetreatBallot = host.receiveCampaignBallot()
                        val guestRetreatBallot = guest.receiveCampaignBallot()
                        assertEquals(hostRetreatBallot, guestRetreatBallot)
                        assertEquals(CampaignBallotKind.NAVIGATION, hostRetreatBallot.kind)
                        assertFalse(hostRetreatBallot.choices.any { it.choiceId == CAMPAIGN_WAIT_CHOICE_ID })

                        val hostEventBallot = host.receiveCampaignBallotWithin(TimeUnit.SECONDS.toNanos(5))
                        val guestEventBallot = guest.receiveCampaignBallotWithin(TimeUnit.SECONDS.toNanos(5))
                        assertEquals(hostEventBallot, guestEventBallot)
                        assertEquals(CampaignBallotKind.EVENT, hostEventBallot.kind)
                        assertNotEquals(hostRetreatBallot.ballotId, hostEventBallot.ballotId)

                        val retreatChoice = hostRetreatBallot.choices.first()
                        host.send(
                            CoopMessage.CampaignVote(
                                hostRetreatBallot.ballotId,
                                hostRetreatBallot.revision,
                                retreatChoice.choiceId,
                            ),
                        )
                        val retreatVoteResult = host.receiveCampaignVoteResult()
                        assertFalse(retreatVoteResult.accepted)
                        assertEquals("NO_ACTIVE_BALLOT", retreatVoteResult.reason)

                        val eventChoice = hostEventBallot.choices.first()
                        host.send(
                            CoopMessage.CampaignVote(
                                hostEventBallot.ballotId,
                                hostEventBallot.revision,
                                eventChoice.choiceId,
                            ),
                        )
                        val hostVoteResult = host.receiveCampaignVoteResult()
                        assertTrue(hostVoteResult.accepted)
                        assertNull(hostVoteResult.resolvedChoiceId)
                        val updatedEventBallot = host.receiveCampaignBallot()
                        assertEquals(updatedEventBallot, guest.receiveCampaignBallot())

                        guest.send(
                            CoopMessage.CampaignVote(
                                updatedEventBallot.ballotId,
                                updatedEventBallot.revision,
                                eventChoice.choiceId,
                            ),
                        )
                        val guestVoteResult = guest.receiveCampaignVoteResult()
                        assertTrue(guestVoteResult.accepted)
                        assertEquals(eventChoice.choiceId, guestVoteResult.resolvedChoiceId)
                    }
                }
            }
        }
    }

    @Test
    fun serverBroadcastsFleetRewardsWhenLastEnemyEscapes() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val delegate = loaded.coopRuntimeFactory()
            var resourcesBefore = listOf<Int>()
            fun prepareRuntime(runtime: HeadlessBattleRuntime): HeadlessBattleRuntime {
                dismissHeadlessEvent(runtime)
                val spec = runtime.game.eventManager.getShip("PIRATE")
                runtime.game.debugSpawnShip(spec, Difficulty.NORMAL, 1, 1234)
                runtime.game.debugWingmanSpecs = listOf(spec)
                runtime.game.debugSpawnWingmen()
                runtime.game.debugWingmanSpecs = null
                val hostiles = runtime.game.opponents.filter { it.hostile }
                check(hostiles.size >= 2) { "Expected several hostiles, got ${hostiles.size}" }
                hostiles[0].ship.health = 0
                hostiles[1].ship.escapeTimer = 3f
                runtime.shipForSeat(1)!!.let { ship ->
                    resourcesBefore = listOf(ship.scrap, ship.fuelCount, ship.missilesCount, ship.dronesCount)
                }
                return runtime
            }
            val runtimeFactory = object : CoopRuntimeFactory {
                override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                    prepareRuntime(delegate.create(gameId, seatCount))

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                ): HeadlessBattleRuntime = prepareRuntime(delegate.createFleet(gameId, seats))

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                    difficulty: CoopDifficulty,
                ): HeadlessBattleRuntime = prepareRuntime(delegate.createFleet(gameId, seats, difficulty))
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

                        val deadlineNanos = TimeUnit.SECONDS.toNanos(8)
                        var rewardState: CoopMessage.FleetResourcesState? = null
                        val deadline = System.nanoTime() + deadlineNanos
                        while (rewardState == null && System.nanoTime() < deadline) {
                            val state = host.receiveFleetResourcesStateWithin(deadline - System.nanoTime())
                            val seat = state.seats.first { it.seatId == 1 }
                            val current = listOf(seat.scrap, seat.fuel, seat.missiles, seat.droneParts)
                            if (current.zip(resourcesBefore).any { it.first > it.second })
                                rewardState = state
                        }
                        assertNotNull(rewardState)
                    }
                }
            }
        }
    }

    @Test
    fun serverReplacesRetreatBallotWhenSurrenderEventOpensMidFight() {
        val path = Path.of(System.getenv("XFTL_DATAFILE") ?: "ftl.dat")
        assumeTrue("Set XFTL_DATAFILE to a compatible stock archive", path.toFile().isFile)

        HeadlessGameContent.load(path, enableAdvancedEdition = true).use { loaded ->
            val delegate = loaded.coopRuntimeFactory()
            var enemyShip: xyz.znix.xftl.Ship? = null
            fun prepareRuntime(runtime: HeadlessBattleRuntime): HeadlessBattleRuntime {
                dismissHeadlessEvent(runtime)
                val spec = runtime.game.eventManager.getShip("PIRATE")
                runtime.game.debugSpawnShip(spec, Difficulty.NORMAL, 1, 1234)
                runtime.game.debugSpawnWingmen()
                val fleet = runtime.survivingSeatIds().mapNotNull(runtime::shipForSeat)
                fleet.forEach { ship ->
                    ship.fuelCount = maxOf(ship.fuelCount, ship.fuelPerJump)
                    ship.engineSystems.forEach { engines ->
                        while (engines.powerSelected < 1)
                            engines.increasePower()
                    }
                    ship.ftlChargeProgress = 1f
                }
                enemyShip = runtime.game.opponents.firstOrNull { it.hostile }?.ship
                check(enemyShip != null) { "Test battle did not start" }
                return runtime
            }
            val runtimeFactory = object : CoopRuntimeFactory {
                override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                    prepareRuntime(delegate.create(gameId, seatCount))

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                ): HeadlessBattleRuntime = prepareRuntime(delegate.createFleet(gameId, seats))

                override fun createFleet(
                    gameId: String,
                    seats: List<CoopSeatLoadout>,
                    difficulty: CoopDifficulty,
                ): HeadlessBattleRuntime = prepareRuntime(delegate.createFleet(gameId, seats, difficulty))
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

                        val hostRetreatBallot = host.receiveCampaignBallot()
                        val guestRetreatBallot = guest.receiveCampaignBallot()
                        assertEquals(hostRetreatBallot, guestRetreatBallot)
                        assertEquals(CampaignBallotKind.NAVIGATION, hostRetreatBallot.kind)
                        assertTrue(hostRetreatBallot.choices.isNotEmpty())

                        val surrendering = enemyShip ?: error("Test battle did not start")
                        surrendering.surrenderHealth = surrendering.health

                        val hostEventBallot = host.receiveCampaignBallotWithin(TimeUnit.SECONDS.toNanos(5))
                        val guestEventBallot = guest.receiveCampaignBallotWithin(TimeUnit.SECONDS.toNanos(5))
                        assertEquals(hostEventBallot, guestEventBallot)
                        assertEquals(CampaignBallotKind.EVENT, hostEventBallot.kind)
                        assertNotEquals(hostRetreatBallot.ballotId, hostEventBallot.ballotId)
                        assertTrue(hostEventBallot.choices.size > 1)

                        val eventChoice = hostEventBallot.choices.first()
                        host.send(
                            CoopMessage.CampaignVote(
                                hostEventBallot.ballotId,
                                hostEventBallot.revision,
                                eventChoice.choiceId,
                            ),
                        )
                        val hostVoteResult = host.receiveCampaignVoteResult()
                        assertTrue(hostVoteResult.accepted)
                        assertNull(hostVoteResult.resolvedChoiceId)
                        val updatedEventBallot = host.receiveCampaignBallot()
                        assertEquals(updatedEventBallot, guest.receiveCampaignBallot())

                        guest.send(
                            CoopMessage.CampaignVote(
                                updatedEventBallot.ballotId,
                                updatedEventBallot.revision,
                                eventChoice.choiceId,
                            ),
                        )
                        val guestVoteResult = guest.receiveCampaignVoteResult()
                        assertTrue(guestVoteResult.accepted)
                        assertEquals(eventChoice.choiceId, guestVoteResult.resolvedChoiceId)
                    }
                }
            }
        }
    }

    @Test
    fun serverWaitsForEveryVoteBeforeResolvingStockEvent() {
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
                        connect(server.localPort).use { third ->
                            val peers = listOf(host, guest, third)
                            peers.forEach {
                                it.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", loaded.gameplayFingerprint))
                                it.receive<CoopMessage.HelloAccepted>()
                            }
                            host.send(CoopMessage.CreateLobby("host"))
                            val lobby = host.receive<CoopMessage.LobbyCreated>()
                            host.receive<CoopMessage.LobbyState>()
                            guest.send(CoopMessage.JoinLobby(lobby.inviteCode, "guest"))
                            guest.receive<CoopMessage.LobbyJoined>()
                            peers.take(2).forEach { it.receive<CoopMessage.LobbyState>() }
                            third.send(CoopMessage.JoinLobby(lobby.inviteCode, "third"))
                            third.receive<CoopMessage.LobbyJoined>()
                            peers.forEach { it.receive<CoopMessage.LobbyState>() }
                            listOf(guest, third).forEach { peer ->
                                peer.send(CoopMessage.SetReady(true))
                                peers.forEach { it.receive<CoopMessage.LobbyState>() }
                            }
                            host.send(CoopMessage.StartLobby)
                            peers.forEach { it.receive<CoopMessage.GameStarted>() }

                            val events = peers.map { it.receiveCampaignEvent() }
                            val hostEvent = events.first()
                            assertEquals(withoutRewardItems(hostEvent), withoutRewardItems(events[1]))
                            assertEquals(withoutRewardItems(hostEvent), withoutRewardItems(events[2]))
                            assertTrue(hostEvent.presentation.open)
                            val ballots = peers.map { it.receiveCampaignBallot() }
                            val hostBallot = ballots.first()
                            assertEquals(hostBallot, ballots[1])
                            assertEquals(hostBallot, ballots[2])
                            assertEquals(CampaignBallotKind.EVENT, hostBallot.kind)
                            assertEquals(listOf(1, 2, 3), hostBallot.eligibleSeatIds)
                            peers.forEach { it.receiveCampaignLobbyState() }
                            val validChoice = hostEvent.presentation.choices.first {
                                it.enabled && it.choiceId in hostBallot.choices.map { c -> c.choiceId }
                            }

                            host.send(CoopMessage.CampaignVote(hostBallot.ballotId, hostBallot.revision, validChoice.choiceId))
                            assertTrue(host.receive<CoopMessage.CampaignVoteResult>().accepted)
                            val firstUpdate = host.receiveCampaignBallot()
                            assertNull(firstUpdate.resolvedChoiceId)
                            assertEquals(firstUpdate, guest.receiveCampaignBallot())
                            assertEquals(firstUpdate, third.receiveCampaignBallot())

                            guest.send(CoopMessage.CampaignVote(firstUpdate.ballotId, firstUpdate.revision, validChoice.choiceId))
                            val guestVoteResult = guest.receiveCampaignVoteResult()
                            assertTrue(guestVoteResult.accepted)
                            assertNull(guestVoteResult.resolvedChoiceId)
                            val majorityUpdate = guest.receiveCampaignBallot()
                            assertNull(majorityUpdate.resolvedChoiceId)
                            assertEquals(2, majorityUpdate.votes.size)
                            assertEquals(majorityUpdate, host.receiveCampaignBallot())
                            assertEquals(majorityUpdate, third.receiveCampaignBallot())

                            third.send(CoopMessage.CampaignVote(majorityUpdate.ballotId, majorityUpdate.revision, validChoice.choiceId))
                            val thirdVoteResult = third.receiveCampaignVoteResult()
                            assertTrue(thirdVoteResult.accepted)
                            assertEquals(validChoice.choiceId, thirdVoteResult.resolvedChoiceId)
                            val resolved = third.receiveCampaignBallot()
                            assertEquals(validChoice.choiceId, resolved.resolvedChoiceId)
                            val nextEvent = third.receiveCampaignEvent()
                            assertTrue(nextEvent.presentation.revision > hostEvent.presentation.revision)
                            assertFalse(nextEvent.presentation.open)
                            assertEquals(resolved, host.receiveCampaignBallot())
                            assertEquals(resolved, guest.receiveCampaignBallot())

                            val navigationBallots = peers.map { peer ->
                                var ballot = peer.receiveCampaignBallot()
                                while (ballot.ballotId == resolved.ballotId)
                                    ballot = peer.receiveCampaignBallot()
                                ballot
                            }
                            val navigationBallot = navigationBallots.first()
                            assertEquals(CampaignBallotKind.NAVIGATION, navigationBallot.kind)
                            assertEquals(navigationBallot, navigationBallots[1])
                            assertEquals(navigationBallot, navigationBallots[2])

                            val battle = host.receiveBattleSnapshot()
                            val hostShip = battle.ships.first { it.ownerSeatId == 1 }
                            val poweredSystem = hostShip.systems.first { it.selectedPower > 0 }
                            fun sendPowerOrder(commandId: Long, revision: Long) {
                                host.send(
                                    redistributionCommand(
                                        commandId,
                                        battle.encounterId,
                                        revision,
                                        hostShip,
                                        poweredSystem.id,
                                        poweredSystem.selectedPower - 1,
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

    private fun prepareCampaignRuntime(runtime: HeadlessBattleRuntime, keepEventHandler: Boolean = false): HeadlessBattleRuntime {
        val game = runtime.game
        game.opponents.forEach { it.hostile = false }
        dismissHeadlessEvent(runtime)
        if (!keepEventHandler)
            game.setHeadlessEventHandler(null)
        val exit = game.currentBeacon.sector.beacons.first { it.isExit }
        if (keepEventHandler)
            exit.visited = true
        game.currentBeacon = exit
        runtime.advance(1.0 / 60.0)
        val snapshot = runtime.snapshot(1)
        runtime.survivingSeatIds().sorted().forEach { seatId ->
            val ship = if (seatId == 1) game.player else game.opponents.first { it.coopSeatId == seatId }.ship
            val systems = snapshot.ships.first { it.ownerSeatId == seatId }.systems
            val engines = systems.first { it.name == "engines" }
            if (engines.selectedPower == 0) {
                val powerLevels = systems.map { system ->
                    SnapshotPowerLevel(
                        system.id,
                        when {
                            system.id == engines.id -> 1
                            system.name != "engines" -> 0
                            else -> system.selectedPower
                        },
                    )
                }
                check(
                    runtime.handleCommand(
                        seatId,
                        CoopMessage.Command(
                            1,
                            1,
                            engines.id,
                            0,
                            CoopCommandKind.SET_SYSTEM_POWER,
                            0,
                            powerLevels,
                        ),
                    ).accepted,
                )
            }
            ship.ftlChargeProgress = 1f
        }
        return runtime
    }

    private fun redistributionCommand(
        commandId: Long,
        encounterId: Long,
        revision: Long,
        ship: SnapshotShip,
        systemId: Long,
        level: Int,
    ): CoopMessage.Command {
        val powerLevels = ship.systems.map { system ->
            SnapshotPowerLevel(system.id, if (system.id == systemId) level else system.selectedPower)
        }
        return CoopMessage.Command(
            commandId,
            encounterId,
            systemId,
            revision,
            CoopCommandKind.SET_SYSTEM_POWER,
            0,
            powerLevels,
        )
    }

    private fun battleRuntimeFactory(
        content: HeadlessGameContent,
        resetFtlCharge: Boolean = false,
    ): CoopRuntimeFactory {
        fun prepare(runtime: HeadlessBattleRuntime): HeadlessBattleRuntime {
            if (resetFtlCharge)
                runtime.survivingSeatIds().forEach { seatId ->
                    runtime.shipForSeat(seatId)!!.ftlChargeProgress = 0f
                }
            return runtime
        }

        return object : CoopRuntimeFactory {
            override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                prepare(
                    createTestBattleRuntime(
                        content,
                        gameId,
                        (1..seatCount).map { CoopSeatLoadout(it, content.defaultPlayerShipBlueprintId) },
                        Difficulty.NORMAL,
                    ),
                )

            override fun createFleet(gameId: String, seats: List<CoopSeatLoadout>): HeadlessBattleRuntime =
                prepare(createTestBattleRuntime(content, gameId, seats, Difficulty.NORMAL))

            override fun createFleet(
                gameId: String,
                seats: List<CoopSeatLoadout>,
                difficulty: CoopDifficulty,
            ): HeadlessBattleRuntime =
                prepare(createTestBattleRuntime(content, gameId, seats, Difficulty.valueOf(difficulty.name)))
        }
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

            override fun restoreCheckpoint(file: Path, gameplayFingerprint: String): RestoredCheckpoint =
                delegate.restoreCheckpoint(file, gameplayFingerprint)
        }
    }

    private fun createTestBattleRuntime(
        content: HeadlessGameContent,
        gameId: String,
        seats: List<CoopSeatLoadout>,
        difficulty: Difficulty,
        prepareGame: (InGameState) -> Unit = {},
    ): HeadlessBattleRuntime {
        val primary = seats.first { it.seatId == 1 }
        val game = InGameState.forHeadlessCoopCampaign(content.content, primary.shipBlueprintId, difficulty)
        prepareGame(game)
        val enemy = game.eventManager.getShips().sortedBy { it.name }.first()
        game.startHeadlessBattle(enemy.name, seats.size, gameId.hashCode())
        val ships = linkedMapOf(1 to game.player)
        seats.filter { it.seatId != 1 }.forEach { seat ->
            ships[seat.seatId] = game.addHeadlessCoopAlly(seat.seatId, seat.shipBlueprintId)
        }
        return HeadlessBattleRuntime(game, seatShips = ships)
    }

    private fun finishPendingJumpOut(runtime: HeadlessBattleRuntime) {
        check(runtime.navigationJumpVisualActive)
        repeat(100) {
            if (!runtime.navigationJumpVisualActive)
                return
            runtime.advance(0.1)
        }
        error("Pending navigation jump did not finish")
    }

    private fun finishJumpArrival(runtime: HeadlessBattleRuntime) {
        repeat(100) {
            val fleet = (1..3).mapNotNull(runtime::shipForSeat)
            if (fleet.all { it.jumpAnimationProgress == null })
                return
            runtime.advance(0.1)
        }
        error("Jump arrival animation did not finish")
    }

    private fun finishPendingJump(runtime: HeadlessBattleRuntime) {
        finishPendingJumpOut(runtime)
        finishJumpArrival(runtime)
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

    private fun withoutRewardItems(message: CoopMessage.CampaignEventState): CoopMessage.CampaignEventState {
        val presentation = message.presentation
        return message.copy(
            presentation = presentation.copy(
                rewards = presentation.rewards?.copy(itemBlueprintIds = emptyList()),
                choices = presentation.choices.map {
                    it.copy(rewards = it.rewards.copy(itemBlueprintIds = emptyList()))
                },
            ),
        )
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

        inline fun <reified T : CoopMessage> receiveIgnoringSessionNoise(): T {
            while (true) {
                val message = CoopFrameCodec.read(input) ?: error("Connection closed")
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

        inline fun <reified T : CoopMessage> receiveIgnoringSessionNoiseWithin(timeoutNanos: Long): T {
            val deadline = System.nanoTime() + timeoutNanos
            while (true) {
                if (System.nanoTime() > deadline)
                    error("Timed out waiting for ${T::class.simpleName}")
                val message = CoopFrameCodec.read(input) ?: error("Connection closed")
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

        fun receiveCampaignBallotWithin(timeoutNanos: Long): CoopMessage.CampaignBallotState {
            val deadline = System.nanoTime() + timeoutNanos
            while (true) {
                if (System.nanoTime() > deadline)
                    error("Timed out waiting for campaign ballot")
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

        fun receiveFleetResourcesState(): CoopMessage.FleetResourcesState {
            while (true) {
                when (val message = CoopFrameCodec.read(input) ?: error("Connection closed")) {
                    is CoopMessage.FleetResourcesState -> return message
                    is CoopMessage.BattleSnapshot,
                    is CoopMessage.CampaignBallotState,
                    is CoopMessage.CampaignEventState,
                    is CoopMessage.StoreInventoryState,
                    is CoopMessage.LobbyState -> Unit
                    else -> error("Expected fleet resources, got $message")
                }
            }
        }

        fun receiveFleetResourcesStateWithin(timeoutNanos: Long): CoopMessage.FleetResourcesState {
            val deadline = System.nanoTime() + timeoutNanos
            while (true) {
                if (System.nanoTime() > deadline)
                    error("Timed out waiting for fleet resources")
                when (val message = CoopFrameCodec.read(input) ?: error("Connection closed")) {
                    is CoopMessage.FleetResourcesState -> return message
                    is CoopMessage.BattleSnapshot,
                    is CoopMessage.CampaignBallotState,
                    is CoopMessage.CampaignEventState,
                    is CoopMessage.StoreInventoryState,
                    is CoopMessage.LobbyState,
                    is CoopMessage.ShipJumpedAway -> Unit
                    else -> error("Expected fleet resources, got $message")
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
                    is CoopMessage.LobbyState,
                    is CoopMessage.ShipJumpedAway -> Unit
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
                    is CoopMessage.BattleSnapshot,
                    is CoopMessage.FleetResourcesState -> Unit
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

        fun isClosed(): Boolean = try {
            while (input.read() >= 0) {
                // The server may send queued state before its final close.
            }
            true
        } catch (_: java.net.SocketTimeoutException) {
            false
        } catch (_: java.io.IOException) {
            true
        }

        override fun close() = socket.close()
    }
}
