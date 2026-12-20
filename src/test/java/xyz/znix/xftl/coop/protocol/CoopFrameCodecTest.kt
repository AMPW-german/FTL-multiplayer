package xyz.znix.xftl.coop.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test
import xyz.znix.xftl.coop.server.BoundedOutboundQueue
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException

class CoopFrameCodecTest {
    @Test
    fun roundTripsProtocolMessagesOverLengthFraming() {
        val messages = listOf(
            CoopMessage.Hello(COOP_PROTOCOL_VERSION, "build", "fingerprint"),
            CoopMessage.CreateLobby("captain", 0x35C7FF),
            CoopMessage.JoinLobby("invite", "guest", 0xFFB703),
            CoopMessage.SelectHull("PLAYER_SHIP_HARD"),
            CoopMessage.SetReady(true),
            CoopMessage.SetDifficulty(CoopDifficulty.HARD),
            CoopMessage.CampaignVote(12, 3, "beacon:1:0:4"),
            CoopMessage.SetDistressBeacon(true),
            CoopMessage.RequestStoreInventory,
            CoopMessage.StorePurchase(4, 8, StoreOfferKind.WEAPON, 2, "LASER_BURST_1"),
            CoopMessage.StoreSell(5, 8, StoreSaleSlot.CARGO, 1, "LASER_BURST_1"),
            CoopMessage.StoreRepair(6, 8, true),
            CoopMessage.RearrangeEquipment(StoreSaleSlot.WEAPON, 0, StoreSaleSlot.CARGO, 2),
            CoopMessage.RearrangeEquipment(StoreSaleSlot.OVERFLOW_ITEM, 1, StoreSaleSlot.OVERFLOW_AUGMENT, -1),
            CoopMessage.RearrangeEquipment(StoreSaleSlot.DRONE, 1, StoreSaleSlot.DRONE, 0, preserveState = true),
            CoopMessage.FleetGift(
                5,
                9,
                2,
                1,
                2,
                0,
                10,
                listOf(
                    GiftedBlueprint(StoreSaleSlot.WEAPON, 1, "LASER_BURST_1"),
                    GiftedBlueprint(StoreSaleSlot.DRONE, 0, "DRONE_COMBAT"),
                    GiftedBlueprint(StoreSaleSlot.CARGO, 3, "MISSILE_LETO"),
                    GiftedBlueprint(StoreSaleSlot.AUGMENT, 2, "AUTO_RELOAD"),
                ),
                listOf(27),
            ),
            CoopMessage.StartLobby,
            CoopMessage.Reconnect("game", 2, "credential"),
            CoopMessage.RestoreSeatClaim("game", "guest", 0x8CE99A),
            CoopMessage.LeaveGame,
            CoopMessage.RestartGame,
            CoopMessage.RequestPause,
            CoopMessage.ReleasePause,
            CoopMessage.PauseVote(true),
            CoopMessage.ReconnectVote(false),
            CoopMessage.Command(9, 4, 22, 7, CoopCommandKind.MOVE_CREW, -3),
            CoopMessage.Command(10, 4, 23, 7, CoopCommandKind.SET_DOOR_OPEN, 1),
            CoopMessage.Command(11, 4, 0, 7, CoopCommandKind.SAVE_CREW_POSITIONS, 0),
            CoopMessage.Command(12, 4, 0, 7, CoopCommandKind.RETURN_CREW_POSITIONS, 0),
            CoopMessage.Command(14, 4, 1, 7, CoopCommandKind.SET_DRONE_POWER, 1, droneTargetShipId = 44),
            CoopMessage.Command(18, 4, 33, 7, CoopCommandKind.UPGRADE_SYSTEM, 1),
            CoopMessage.Command(19, 4, 33, 7, CoopCommandKind.UNDO_SYSTEM_UPGRADE, 1),
            CoopMessage.Command(20, 4, 0, 7, CoopCommandKind.UPGRADE_REACTOR, 1),
            CoopMessage.Command(21, 4, 0, 7, CoopCommandKind.UNDO_REACTOR_UPGRADE, 1),
            CoopMessage.Command(22, 4, 0, 7, CoopCommandKind.COMMIT_UPGRADES, 0),
            CoopMessage.Command(16, 4, 31, 7, CoopCommandKind.TELEPORT_SEND, 0),
            CoopMessage.Command(17, 4, 32, 7, CoopCommandKind.TELEPORT_RETRIEVE, 0),
            CoopMessage.Command(23, 4, 9, 7, CoopCommandKind.TARGET_MIND_CONTROL, 7),
            CoopMessage.Command(24, 4, 11, 7, CoopCommandKind.TARGET_HACKING, 7),
            CoopMessage.Command(25, 4, 11, 7, CoopCommandKind.ACTIVATE_HACKING, 0),
            CoopMessage.Command(26, 4, 12, 7, CoopCommandKind.ACTIVATE_LOCKDOWN, 0),
            CoopMessage.Command(27, 4, 13, 7, CoopCommandKind.ACTIVATE_CLOAKING, 0),
            CoopMessage.Command(28, 4, 14, 7, CoopCommandKind.ACTIVATE_BATTERY, 0),
            CoopMessage.Command(29, 4, 22, 7, CoopCommandKind.DISMISS_CREW, 0),
            CoopMessage.Command(
                15, 4, 2, 7, CoopCommandKind.TARGET_BEAM, 3,
                beamTarget = BeamTarget(17, 23, 0.25f, 60),
            ),
            CoopMessage.Ping(CoopPingSurface.SHIP, 0.25f, 0.75f),
            CoopMessage.SetPingColour(0x33AA55),
            CoopMessage.PlayerPing(2, "guest", CoopPingSurface.SECTOR_MAP, 0.5f, 0.125f, 0xFF59BF),
            CoopMessage.PlayerColour(2, 0x123ABC),
            CoopMessage.Command(
                13, 4, 24, 7, CoopCommandKind.SET_SYSTEM_POWER, 0,
                listOf(SnapshotPowerLevel(24, 2), SnapshotPowerLevel(25, 0)),
            ),
            CoopMessage.HelloAccepted("server", "fingerprint"),
            CoopMessage.LobbyCreated("game", 1, "invite", "credential"),
            CoopMessage.LobbyJoined("game", 2, "credential"),
            CoopMessage.LobbyState(
                "game",
                true,
                1,
                12,
                listOf(
                    LobbySeat(1, "captain", true, "PLAYER_SHIP_HARD", colourRgb = 0x35C7FF),
                    LobbySeat(3, "guest", false, "PLAYER_SHIP_STEALTH", ready = true, colourRgb = 0xFFB703),
                ),
                CoopDifficulty.HARD,
            ),
            CoopMessage.GameStarted("game"),
            CoopMessage.BattleSnapshot(
                "game",
                4,
                60,
                9,
                "BATTLE",
                listOf(
                    SnapshotShip(
                        1,
                        "PLAYER_SHIP_HARD",
                        25f,
                        30f,
                        false,
                        true,
                        listOf(
                            SnapshotRoom(
                                2, 0, 3, 0.42f,
                                listOf(SnapshotCellEffect(3, 0.75f)),
                                listOf(SnapshotCellEffect(4, 0.5f)),
                                SnapshotSystemDamage(4, 2, 0.25f, 0.5f, 7.5f, 1),
                                visible = true,
                                lockdownTime = 12.5f,
                                lockdownDuration = 15f,
                            ),
                            SnapshotRoom(7, 1, null, 0.9f),
                            SnapshotRoom(
                                8, 2, null, 1f,
                                systemDamage = SnapshotSystemDamage(2, 0, 0f, 0f, 3f, null),
                            ),
                        ),
                        listOf(SnapshotDoor(6, 3, 2, true, 0, null, true, true)),
                        listOf(
                            SnapshotSystem(3, "weapons", 2, 4, 3),
                            SnapshotSystem(5, "shields", 2, 4, 3, 1, 1.25f),
                            SnapshotSystem(6, "artillery", 2, 4, 3, artilleryChargeProgress = 0.625f),
                            SnapshotSystem(9, "mind", 1, 3, 1, mindControlTimeRemaining = 12.5f),
                            SnapshotSystem(10, "mind", 1, 3, 1, mindControlPendingRoomId = 7),
                            SnapshotSystem(
                                11, "hacking", 1, 3, 1,
                                hackingProbeLaunched = true,
                                hackingProbeLanded = false,
                                hackingPendingRoomId = 7,
                                hackingPulseTimeRemaining = 4.5f,
                            ),
                            SnapshotSystem(
                                12, "weapons", 1, 3, 1,
                                hackedPoweredUp = true,
                                hackedActive = true,
                            ),
                            SnapshotSystem(
                                13, "cloaking", 1, 3, 1,
                                cloakTimeRemaining = 4.75f,
                                cloakAnimationTimer = 0.25f,
                            ),
                        ),
                        listOf(
                            SnapshotCrew(
                                4, 1, 0, "Crew", "human", 100f, false, 31.5f, 42.25f, 0, 1, 0,
                                listOf(0f, 0.1f, 0.2f, 0.4f, 0.6f, 0.8f, 0.99f, 1f),
                                crewAnimation(),
                                mindControlledBySystemId = 9,
                                lockdownCooldown = 37.5f,
                            ),
                        ),
                        reactorPower = 8,
                        powerReserve = listOf(SnapshotPowerSource("reactor", 3), SnapshotPowerSource("battery", 1)),
                        blockedReactorPower = 2,
                        weapons = listOf(SnapshotWeapon(0, "LASER_BURST_1", true, 0.5f, 3, 2, true, true, 0.25f, extraCharges = 2)),
                        dronePower = listOf(SnapshotDronePower(0, true), SnapshotDronePower(1, false)),
                        ownerSeatId = 1,
                        ftlChargeProgress = 0.45f,
                        ftlReady = false,
                        canChargeFtl = true,
                        jumpAnimationProgress = 0.35f,
                        jumpAnimationArriving = true,
                        backupBatteries = listOf(
                            SnapshotBackupBattery(14, 12.5f),
                            SnapshotBackupBattery(15, null),
                        ),
                        usesBossUi = true,
                        subsystems = listOf(
                            SnapshotSubSystem(16, "doors", 1, 1, hackedPoweredUp = true),
                        ),
                        projectiles = listOf(
                            SnapshotProjectile(
                                21,
                                SnapshotProjectileVisual.MISSILE,
                                "missile_1",
                                "img/asteroids/asteroid1.png",
                                10f,
                                20f,
                                30f,
                                40f,
                                50f,
                                60f,
                                0.7f,
                                2f,
                                true,
                                0.35f,
                                4,
                                weaponBlueprintId = "LASER_BURST_1",
                                sourceShipId = 1,
                                targetShipId = 2,
                            ),
                        ),
                        drones = listOf(
                            SnapshotDrone(
                                22, 1, "DRONE_COMBAT_1", 11f, 12f, 13f, 14f, 0.8f,
                                true, true, false, true, 0.4f, 0.6f, 0.2f,
                                SnapshotDronePathKind.COMBAT, 40f, 41f, 42f, 0.1f, 43f, 44f, 0.5f,
                            ),
                        ),
                        interiorDrones = listOf(
                            SnapshotInteriorDrone(
                                23, 1, "DRONE_BATTLE_1", "battle", 0, 125f, false,
                                24f, 25f, 0, 1, 1, true, true, 90f,
                                crewAnimation(),
                            ),
                        ),
                        floatingAnimations = listOf(SnapshotFloatingAnimation(24, "explosion1", 30, 31, 0.2f, 1.5f)),
                        damageTexts = listOf(SnapshotDamageText(25, "2", 32f, 33f, 0.4f, 255, 20, 10)),
                        beams = listOf(
                            SnapshotBeam(
                                26, "BEAM_1", 0, 22, 34, 35, 36, 37,
                                0.9f, 38, 0.5f, 0.6f, 0.7f, 0.8f, true,
                                sourceShipId = 1,
                            ),
                        ),
                        superShield = 3,
                        maxSuperShield = 5,
                        escapeTimer = 6.25f,
                        sensorPower = 2,
                        lifeformScanned = true,
                        systemUpgradeUndo = listOf(SnapshotUpgradeUndo(3, 2)),
                        reactorUpgradeUndo = 1,
                        clonebayQueue = listOf(
                            SnapshotCloningCrew(27, "Queued One", "human", 1),
                            SnapshotCloningCrew(28, "Queued Two", "engi", 2),
                        ),
                        clonebayProgress = 0.35f,
                        clonebayDyingProgress = 0.65f,
                        augmentBlueprintIds = listOf("ENERGY_SHIELD", "AUTO_COOLDOWN", "AUTO_COOLDOWN"),
                        overflowAugmentBlueprintIds = listOf("REPAIR_ARM"),
                        cargoBlueprintIds = listOf("LASER_BURST_1", "", "DRONE_COMBAT_1"),
                        droneBlueprintIds = listOf("DRONE_COMBAT_1", ""),
                        overflowItemBlueprintIds = listOf("ION_1"),
                    ),
                ),
                campaignMap = CampaignMapSnapshot(
                    0,
                    "NORMAL",
                    0,
                    listOf(
                        CampaignMapBeacon(0, 20, 40, CampaignBeaconState.VISITED_CLEAR, false, listOf(1), null),
                        CampaignMapBeacon(
                            1, 60, 70, CampaignBeaconState.UNVISITED, true, listOf(0), "beacon:0:0:1",
                            hasQuest = true,
                            hasStore = true,
                            nebulaType = SnapshotEnvironmentType.NEBULA,
                            basicInfoVisible = true,
                            advancedInfoVisible = true,
                            deceptive = true,
                            shipVisible = true,
                            hazardIcon = CampaignBeaconHazardIcon.CATASTROPHIC,
                            willBeOvertaken = true,
                            distressBeacon = true,
                            lastStandRepair = true,
                            isBase = true,
                            hasAntiShipBattery = true,
                            environmentTypes = listOf(
                                SnapshotEnvironmentType.NEBULA,
                                SnapshotEnvironmentType.ASTEROID,
                                SnapshotEnvironmentType.SUN,
                            ),
                            chorusHeld = true,
                        ),
                    ),
                    nextFleetZoneX = 220,
                    fleetCenterY = 140,
                    futureFleetCentersX = listOf(240, 260, 280),
                    currentFleetZoneX = 200,
                    sectorMap = listOf(
                        CampaignMapSector(0, 0, "NORMAL", CampaignSectorClass.CIVILIAN, listOf(1, 2), visited = true),
                        CampaignMapSector(1, 0, "HOSTILE", CampaignSectorClass.HOSTILE, listOf(2), visited = false),
                        CampaignMapSector(1, 1, "NEBULA", CampaignSectorClass.NEBULA, emptyList(), visited = false),
                    ),
                    currentSectorIndex = 0,
                    bosses = listOf(CampaignMapBoss(1, 0, true)),
                    fleetOutOfFuel = true,
                    distressBeaconOn = true,
                ),
                environment = SnapshotEnvironment(
                    types = listOf(
                        SnapshotEnvironmentType.NEBULA,
                        SnapshotEnvironmentType.ASTEROID,
                        SnapshotEnvironmentType.SUN,
                        SnapshotEnvironmentType.PULSAR,
                    ),
                    backgroundPath = "img/stars/bg_dullstars.png",
                    planetPath = "img/stars/planet1.png",
                    columnBackdropPath = "img/backdrops/colony_1_0.png",
                    fleetShips = listOf(
                        SnapshotEnvironmentShip("img/ship/fleet/fleet_1_small.png", 1, 2, 0.25f, 0.75f),
                    ),
                    asteroid = SnapshotAsteroidEnvironment(12.5f),
                    sun = SnapshotSunEnvironment(30f, 32f, 1f),
                    pulsar = SnapshotPulsarEnvironment(9f, 4f, 0.25f),
                    nebulaClouds = listOf(
                        SnapshotEnvironmentCloud(10, 20, 0.5f, 3.5f, true, false, 7f, 0.1f, 1.5f, 0.8f),
                    ),
                    antiShipBattery = SnapshotAntiShipBattery(SnapshotAntiShipBatteryTarget.ALL, 20f, true),
                ),
                musicTrackTitle = "Cosmos",
                musicDanger = true,
            ),
            CoopMessage.CampaignBallotState(
                12,
                CampaignBallotKind.NAVIGATION,
                3,
                listOf(1, 2),
                listOf(
                    CampaignChoice("beacon:1:0:4", "DISTRESS_FUEL", 80, 120),
                    CampaignChoice("sector:7:0", "FINAL", 7, 0),
                ),
                mapOf(1 to "beacon:1:0:4"),
                null,
                5000,
            ),
            CoopMessage.CampaignVoteResult(12, true, "VOTE_RECORDED", 4, null),
            CoopMessage.PersonalEventChoice(7, "choice-1"),
            CoopMessage.PersonalEventChoiceResult(true, "CHOICE_APPLIED", 8),
            CoopMessage.CampaignEventState(
                CampaignEventPresentation(
                    true,
                    7,
                    "DISTRESS_FUEL",
                    "A stranded ship requests fuel.",
                    "",
                    EventRewardSummary(
                        2,
                        0,
                        0,
                        5,
                        listOf("WEAPON_LASER_1"),
                        listOf(EventCrewReward("human", "Ada")),
                        emptyList(),
                        emptyList(),
                        listOf(EventDamageReward(-1, null, false, false)),
                        listOf(EventSystemUpgradeReward("engines", 1)),
                        -1,
                    ),
                    listOf(
                        EventChoicePresentation(
                            "choice-1",
                            "Give fuel",
                            true,
                            true,
                            EventRewardSummary(0, 0, 0, -5, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), 0),
                        ),
                    ),
                    perPlayer = true,
                ),
            ),
            CoopMessage.StoreInventoryState(
                "1:0:2",
                9,
                mapOf("FUEL" to 12, "MISSILES" to 8),
                mapOf(
                    StoreOfferKind.WEAPON to listOf("LASER_BURST_1", "", "ION_1"),
                    StoreOfferKind.CREW to listOf("human", ""),
                ),
                mapOf(0 to "DRONE_DEFENSE_1"),
                listOf(
                    StoreCrewOffer("human", "Ada", 2, List(xyz.znix.xftl.crew.Skill.entries.size) { 0.5f }),
                    null,
                ),
                listOf(StoreOfferKind.WEAPON, StoreOfferKind.CREW, StoreOfferKind.WEAPON),
                2,
            ),
            CoopMessage.StoreTransactionResult(4, true, "PURCHASED", 9, 50),
            CoopMessage.FleetResourcesState(
                9,
                listOf(SeatResources(1, 12, 8, 4, 67), SeatResources(2, 6, 2, 0, 12)),
            ),
            CoopMessage.SeatReserved(2, 1234),
            CoopMessage.SeatReclaimed("game", 2, "new-credential"),
            CoopMessage.CheckpointNotice(17, "Restored committed checkpoint; later progress may be rolled back."),
            CoopMessage.LeaveGameResult(true, true, "game", "FLEET_SAVED"),
            CoopMessage.SessionEnded("HOST_LEFT", "game"),
            CoopMessage.SeatDeparted(2, "guest"),
            CoopMessage.GameRestarted("game", 8, 19),
            CoopMessage.GameFinished(
                CoopGameOutcome.VICTORY,
                listOf(
                    CoopPlayerScore(1, "captain", 2450, 830, 1),
                    CoopPlayerScore(2, "guest", 2290, 720, 2),
                ),
            ),
            CoopMessage.ShipJumpedAway(8, 42),
            CoopMessage.PauseState(true, 1, false, 5),
            CoopMessage.ReconnectVoteState(listOf(1, 3), 1, 0, false, false, 5),
            CoopMessage.CommandResult(9, true, 8, 11, "accepted"),
            CoopMessage.Error("BAD_REQUEST", "nope"),
        )

        for (message in messages) {
            assertRoundTrips(message)
        }

        val snapshot = messages.filterIsInstance<CoopMessage.BattleSnapshot>().single()
        assertRoundTrips(snapshot.copy(ships = snapshot.ships.map { it.copy(escapeTimer = null) }))
    }

    private fun crewAnimation() = SnapshotCrewAnimation(
        SnapshotCrewAction.FIGHTING,
        "human_punch_right",
        loop = false,
        backwards = true,
        paused = true,
        speed = 1.25f,
        duration = 1.1f,
        revision = 17,
        punching = true,
        sharesHostileCell = true,
        fireSlot = 3,
        stunTime = 1.5f,
    )

    private fun assertRoundTrips(message: CoopMessage) {
        val bytes = ByteArrayOutputStream()
        CoopFrameCodec.write(DataOutputStream(bytes), message)
        assertEquals(message, CoopFrameCodec.read(DataInputStream(ByteArrayInputStream(bytes.toByteArray()))))
    }

    @Test
    fun rejectsOversizedAndTruncatedFrames() {
        assertReadFails(byteArrayOf(0, 1, 0, 1))
        assertReadFails(byteArrayOf(0, 0))
        assertReadFails(byteArrayOf(0, 0, 0, 1))
        assertReadFails(byteArrayOf(0, 0, 0, 1, 99))
        assertReadFails(byteArrayOf(0, 0, 0, 6, 41, 0, 1, 0xff.toByte(), 0, 0))
        assertNull(CoopFrameCodec.read(DataInputStream(ByteArrayInputStream(byteArrayOf()))))
    }

    @Test
    fun rejectsStringsLargerThanProtocolLimit() {
        try {
            CoopFrameCodec.encode(CoopMessage.Error("x", "a".repeat(4097)))
            fail("Expected an oversized string to be rejected")
        } catch (_: IOException) {
        }
    }

    @Test
    fun outboundQueueRemainsBoundedWhenAReceiverStopsReading() {
        val queue = BoundedOutboundQueue(1)
        assertEquals(true, queue.offer(CoopMessage.Error("ONE", "queued")))
        assertEquals(false, queue.offer(CoopMessage.Error("TWO", "must be rejected")))
        assertEquals(1, queue.size)
    }

    private fun assertReadFails(bytes: ByteArray) {
        try {
            CoopFrameCodec.read(DataInputStream(ByteArrayInputStream(bytes)))
            fail("Expected malformed frame to be rejected")
        } catch (_: IOException) {
        }
    }
}
