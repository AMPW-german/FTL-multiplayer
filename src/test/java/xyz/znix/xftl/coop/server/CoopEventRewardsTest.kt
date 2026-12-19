package xyz.znix.xftl.coop.server

import org.intellij.lang.annotations.Language
import org.jdom2.Element
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import xyz.znix.xftl.Ship
import xyz.znix.xftl.coop.protocol.COOP_PROTOCOL_VERSION
import xyz.znix.xftl.coop.protocol.CoopFrameCodec
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.game.BossRewards
import xyz.znix.xftl.game.DialogueWindow
import xyz.znix.xftl.game.Resource
import xyz.znix.xftl.game.ResourceSet
import xyz.znix.xftl.sector.Event
import xyz.znix.xftl.testkit.InGameTest
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicReference
import kotlin.random.Random

class CoopEventRewardsTest {
    @Test
    fun combatScrapIsSplitEvenlyWithRemaindersCarriedIntoLaterCombatRewards() {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        HeadlessBattleRuntime(kit.state, seatShips = mapOf(1 to kit.player, 2 to ally))
        val event = rewardEvent(kit, "TEST_FIXED_WEAPON_REWARD")
        val resources = ResourceSet().apply { this[Resource.SCRAP] = 11 }
        val scrapBefore = listOf(kit.player.scrap, ally.scrap)

        kit.state.giveHeadlessCoopCombatEventResources(resources, event)
        assertEquals(scrapBefore.map { it + 5 }, listOf(kit.player.scrap, ally.scrap))
        assertEquals(listOf(5, 5), listOf(kit.player.coopScrapCollected, ally.coopScrapCollected))

        kit.state.giveHeadlessCoopCombatEventResources(resources, event)
        assertEquals(scrapBefore.map { it + 11 }, listOf(kit.player.scrap, ally.scrap))
        assertEquals(listOf(11, 11), listOf(kit.player.coopScrapCollected, ally.coopScrapCollected))
    }

    @Test
    fun nonCombatScrapRewardsStillCopyToEachCoopHull() {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        HeadlessBattleRuntime(kit.state, seatShips = mapOf(1 to kit.player, 2 to ally))
        val event = rewardEvent(kit, "TEST_FIXED_WEAPON_REWARD")
        val resources = ResourceSet().apply { this[Resource.SCRAP] = 11 }
        val scrapBefore = listOf(kit.player.scrap, ally.scrap)

        kit.state.giveHeadlessCoopEventResources(resources, event)

        assertEquals(scrapBefore.map { it + 11 }, listOf(kit.player.scrap, ally.scrap))
        assertEquals(listOf(11, 11), listOf(kit.player.coopScrapCollected, ally.coopScrapCollected))
    }

    @Test
    fun combatRewardEventPreviewAndApplicationUseTheSplitScrapShare() {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        val runtime = HeadlessBattleRuntime(
            kit.state,
            seatShips = mapOf(1 to kit.player, 2 to ally),
        )
        val scrapBefore = listOf(kit.player.scrap, ally.scrap)

        kit.state.showCombatRewardEventDialogue(rewardEvent(kit, "TEST_SCRAP_REWARD"), 19)
        val snapshot = runtime.headlessEventState()?.second ?: error("No combat reward event is open")
        assertEquals(5, snapshot.rewards.resources[Resource.SCRAP.name])

        assertTrue(runtime.chooseHeadlessEventOption("continue"))
        assertEquals(scrapBefore.map { it + 5 }, listOf(kit.player.scrap, ally.scrap))
    }

    @Test
    fun randomWeaponEventRollsIndependentlyForEachCoopHull() {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        val event = rewardEvent(kit, "TEST_RANDOM_WEAPON_REWARD")

        for (seed in 0 until 256) {
            val resources = event.resolveResources(kit.state, Random(seed))
            val hostItems = resources.itemsForCoopShip(kit.state, kit.player).map { it.name }
            val allyItems = resources.itemsForCoopShip(kit.state, ally).map { it.name }
            assertEquals(1, hostItems.size)
            assertEquals(1, allyItems.size)
            if (hostItems == allyItems)
                continue

            kit.state.giveHeadlessCoopEventResources(resources, event)
            assertEquals(hostItems, inventoryItemNames(kit.player))
            assertEquals(allyItems, inventoryItemNames(ally))
            return
        }
        fail("No tested seed rolled different weapons for the two hulls")
    }

    @Test
    fun independentRandomRollsMayStillChooseTheSameItem() {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        val event = rewardEvent(kit, "TEST_RANDOM_WEAPON_REWARD")

        val foundDuplicate = (0 until 256).any { seed ->
            val resources = event.resolveResources(kit.state, Random(seed))
            resources.itemsForCoopShip(kit.state, kit.player).map { it.name } ==
                    resources.itemsForCoopShip(kit.state, ally).map { it.name }
        }
        assertTrue(foundDuplicate)
    }

    @Test
    fun copiedRewardSetsKeepTheirPerHullRolls() {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        val event = rewardEvent(kit, "TEST_RANDOM_WEAPON_REWARD")

        for (seed in 0 until 256) {
            val resources = event.resolveResources(kit.state, Random(seed))
            val copy = ResourceSet()
            copy.copyItemsFrom(resources)
            val hostItems = resources.itemsForCoopShip(kit.state, kit.player).map { it.name }
            val allyItems = resources.itemsForCoopShip(kit.state, ally).map { it.name }
            if (hostItems == allyItems)
                continue

            assertEquals(hostItems, copy.itemsForCoopShip(kit.state, kit.player).map { it.name })
            assertEquals(allyItems, copy.itemsForCoopShip(kit.state, ally).map { it.name })
            return
        }
        fail("No tested seed rolled different weapons for the two hulls")
    }

    @Test
    fun randomDroneAndAugmentEventsRollIndependentlyForEachCoopHull() {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)

        for (eventName in listOf("TEST_RANDOM_DRONE_REWARD", "TEST_RANDOM_AUGMENT_REWARD")) {
            val event = rewardEvent(kit, eventName)
            val foundDifferentRolls = (0 until 256).any { seed ->
                val resources = event.resolveResources(kit.state, Random(seed))
                resources.itemsForCoopShip(kit.state, kit.player).map { it.name } !=
                        resources.itemsForCoopShip(kit.state, ally).map { it.name }
            }
            assertTrue("No independent $eventName roll found", foundDifferentRolls)
        }
    }

    @Test
    fun blueprintListWeaponEventRollsIndependentlyForEachCoopHull() {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        val event = rewardEvent(kit, "TEST_LIST_WEAPON_REWARD")

        val foundDifferentRolls = (0 until 256).any { seed ->
            val resources = event.resolveResources(kit.state, Random(seed))
            resources.itemsForCoopShip(kit.state, kit.player).map { it.name } !=
                    resources.itemsForCoopShip(kit.state, ally).map { it.name }
        }
        assertTrue(foundDifferentRolls)
    }

    @Test
    fun fixedAndRandomItemsCanAppearInTheSameReward() {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        val event = rewardEvent(kit, "TEST_MIXED_WEAPON_REWARD")

        for (seed in 0 until 256) {
            val resources = event.resolveResources(kit.state, Random(seed))
            val hostItems = resources.itemsForCoopShip(kit.state, kit.player).map { it.name }
            val allyItems = resources.itemsForCoopShip(kit.state, ally).map { it.name }
            assertEquals(2, hostItems.size)
            assertEquals(2, allyItems.size)
            assertEquals("TEST_REWARD_WEAPON_1", hostItems[0])
            assertEquals("TEST_REWARD_WEAPON_1", allyItems[0])
            if (hostItems[1] != allyItems[1])
                return
        }
        fail("No tested seed rolled different random weapons for the two hulls")
    }

    @Test
    fun specifiedWeaponEventRemainsIdenticalForEveryCoopHull() {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        val event = rewardEvent(kit, "TEST_FIXED_WEAPON_REWARD")
        val resources = event.resolveResources(kit.state, Random(0))

        assertFalse(resources.hasRandomRewardItems)
        assertEquals(listOf("TEST_REWARD_WEAPON_1"), resources.items.map { it.name })

        kit.state.giveHeadlessCoopEventResources(resources, event)
        assertEquals(listOf("TEST_REWARD_WEAPON_1"), inventoryItemNames(kit.player))
        assertEquals(listOf("TEST_REWARD_WEAPON_1"), inventoryItemNames(ally))
    }

    @Test
    fun headlessEventSnapshotExposesEachSeatOwnRandomItems() {
        val kit = rewardTestKit()
        kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        val event = rewardEvent(kit, "TEST_RANDOM_WEAPON_REWARD")

        for (seed in 0 until 256) {
            val window = DialogueWindow.forHeadless(kit.state, kit.player, event, seed) {}
            val snapshot = window.headlessSnapshot() ?: continue
            val hostItems = snapshot.rewards.itemIdsBySeat[1]
            val allyItems = snapshot.rewards.itemIdsBySeat[2]
            assertTrue(hostItems != null)
            assertTrue(allyItems != null)
            if (hostItems == allyItems)
                continue

            return
        }
        fail("No tested seed produced different per-seat reward previews")
    }

    @Test
    fun autoRewardItemsAreRolledIndependentlyEvenWhenStandardRollsOne() {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        val event = rewardEvent(kit, "TEST_STANDARD_AUTO_REWARD")

        for (seed in 0 until 512) {
            val resources = event.resolveResources(kit.state, Random(seed))
            if (resources.items.isEmpty())
                continue
            assertTrue(resources.hasRandomRewardItems)

            val hostItems = resources.itemsForCoopShip(kit.state, kit.player).map { it.name }
            val allyItems = resources.itemsForCoopShip(kit.state, ally).map { it.name }
            if (hostItems != allyItems)
                return
        }
        fail("No tested seed produced different per-seat autoReward items")
    }

    @Test
    fun singleHullHeadlessEventsKeepTheirOriginalRandomItem() {
        val kit = rewardTestKit()
        val event = rewardEvent(kit, "TEST_RANDOM_WEAPON_REWARD")
        val resources = event.resolveResources(kit.state, Random(0))
        val canonical = resources.items.map { it.name }

        assertEquals(canonical, resources.itemsForCoopShip(kit.state, kit.player).map { it.name })
        kit.state.giveHeadlessCoopEventResources(resources, event)
        assertEquals(canonical, inventoryItemNames(kit.player))
    }

    @Test
    fun choiceRewardPreviewMatchesTheLoadedEventPerSeat() {
        val kit = rewardTestKit()
        kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        val event = rewardEvent(kit, "TEST_RANDOM_WEAPON_CHOICE")

        for (seed in 0 until 256) {
            val window = DialogueWindow.forHeadless(kit.state, kit.player, event, seed) {}
            val initial = window.headlessSnapshot() ?: continue
            val choice = initial.choices.firstOrNull { it.choiceId != "continue" } ?: continue
            val preview = choice.rewards.itemIdsBySeat
            if (preview.values.distinct().size < 2)
                continue

            assertTrue(window.headlessChoose(choice.choiceId))
            val loaded = window.headlessSnapshot() ?: error("The choice did not load its event")
            assertEquals(preview, loaded.rewards.itemIdsBySeat)
            return
        }
        fail("No tested seed produced different per-seat choice rewards")
    }

    @Test
    fun bossRewardAugmentsDoNotDuplicateWithinOneHull() {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        val elem = Element("xftlBossReward").setAttribute("tier", "4")
        val resources = ResourceSet()
        BossRewards(elem).addTo(resources, kit.state, Random(0))
        resources.prepareCoopItems(kit.state, listOf(kit.player, ally), Random(0))

        for (ship in listOf(kit.player, ally)) {
            val augments = resources.itemsForCoopShip(kit.state, ship)
                .map { it.name }
                .filter { it.startsWith("TEST_BOSS_AUG_") }
            assertEquals(2, augments.size)
            assertEquals(augments.size, augments.distinct().size)
        }
    }

    @Test
    fun applyingHeadlessEventGivesEachHullItsDisplayedItem() {
        val runtime = createRuntime(findDifferingRewardSeed())
        val snapshot = runtime.headlessEventState()?.second ?: error("No headless event is open")
        val hostItems = snapshot.rewards.itemIdsBySeat.getValue(1)
        val allyItems = snapshot.rewards.itemIdsBySeat.getValue(2)
        assertNotEquals(hostItems, allyItems)

        assertTrue(runtime.chooseHeadlessEventOption("continue"))
        val ally = runtime.game.opponents.first { it.coopSeatId == 2 }.ship
        assertEquals(hostItems, inventoryItemNames(runtime.game.player))
        assertEquals(allyItems, inventoryItemNames(ally))
    }

    @Test
    fun serverSendsEachSeatItsOwnRandomEventReward() {
        val seed = findDifferingRewardSeed()
        val runtimeReference = AtomicReference<HeadlessBattleRuntime>()
        val factory = object : CoopRuntimeFactory {
            override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                throw UnsupportedOperationException("This test uses per-seat hulls")

            override fun createFleet(gameId: String, seats: List<CoopSeatLoadout>): HeadlessBattleRuntime {
                require(seats.map { it.seatId } == listOf(1, 2))
                return createRuntime(seed).also(runtimeReference::set)
            }
        }

        CoopServer(
            InetAddress.getLoopbackAddress(),
            0,
            "test-build",
            "test-fingerprint",
            runtimeFactory = factory,
            availableHullIds = setOf(REWARD_SHIP),
            defaultHullId = REWARD_SHIP,
        ).use { server ->
            server.start()
            TestPeer(server.localPort).use { host ->
                TestPeer(server.localPort).use { guest ->
                    host.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", "test-fingerprint"))
                    guest.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", "test-fingerprint"))
                    host.receiveSkipping<CoopMessage.HelloAccepted>()
                    guest.receiveSkipping<CoopMessage.HelloAccepted>()
                    host.send(CoopMessage.CreateLobby("host"))
                    val lobby = host.receiveSkipping<CoopMessage.LobbyCreated>()
                    guest.send(CoopMessage.JoinLobby(lobby.inviteCode, "guest"))
                    guest.receiveSkipping<CoopMessage.LobbyJoined>()
                    guest.send(CoopMessage.SetReady(true))
                    host.send(CoopMessage.StartLobby)
                    host.receiveSkipping<CoopMessage.GameStarted>()
                    guest.receiveSkipping<CoopMessage.GameStarted>()

                    val hostEvent = host.receiveOpenCampaignEvent()
                    val guestEvent = guest.receiveOpenCampaignEvent()
                    val hostItems = hostEvent.presentation.rewards?.itemBlueprintIds
                    val guestItems = guestEvent.presentation.rewards?.itemBlueprintIds
                    assertTrue(hostItems != null)
                    assertTrue(guestItems != null)
                    assertNotEquals(hostItems, guestItems)

                    val runtime = runtimeReference.get()
                    val snapshot = runtime.headlessEventState()?.second
                    assertEquals(snapshot?.rewards?.itemIdsBySeat?.get(1), hostItems)
                    assertEquals(snapshot?.rewards?.itemIdsBySeat?.get(2), guestItems)
                }
            }
        }
    }


    @Test
    fun personalTransactionEventAppliesOnlyToChoosingHull() {
        val runtime = createPersonalTransactionRuntime()
        val host = runtime.game.player
        val ally = runtime.game.opponents.first { it.coopSeatId == 2 }.ship
        host.scrap = 100
        ally.scrap = 0
        val hostFuelBefore = host.fuelCount
        val allyFuelBefore = ally.fuelCount

        val hostEvent = runtime.headlessEventState(1)?.second ?: error("No host personal event")
        val allyEvent = runtime.headlessEventState(2)?.second ?: error("No ally personal event")
        assertTrue(runtime.isPersonalHeadlessEventActive())
        assertEquals(2, hostEvent.choices.size)
        assertEquals(2, allyEvent.choices.size)
        assertTrue(hostEvent.choices[0].enabled)
        assertFalse(allyEvent.choices[0].enabled)

        assertTrue(runtime.choosePersonalHeadlessEventOption(1, hostEvent.choices[0].choiceId))
        assertEquals(100, host.scrap)
        assertEquals(hostFuelBefore, host.fuelCount)
        assertNotNull(runtime.headlessEventState(1))
        assertNotNull(runtime.headlessEventState(2))

        assertTrue(runtime.choosePersonalHeadlessEventOption(1, "continue"))
        assertEquals(90, host.scrap)
        assertEquals(hostFuelBefore + 2, host.fuelCount)
        assertEquals(0, ally.scrap)
        assertEquals(allyFuelBefore, ally.fuelCount)
        assertNull(runtime.headlessEventState(1))
        assertNotNull(runtime.headlessEventState(2))
        assertTrue(runtime.isPersonalHeadlessEventActive())

        assertTrue(runtime.choosePersonalHeadlessEventOption(2, allyEvent.choices[1].choiceId))
        assertEquals(0, ally.scrap)
        assertEquals(allyFuelBefore, ally.fuelCount)
        assertFalse(runtime.hasActiveHeadlessEvent())
    }


    @Test
    fun personalCrewHireAppliesOnlyToChoosingHull() {
        val runtime = createPersonalTransactionRuntime("TAVERN_HIRE")
        val host = runtime.game.player
        val ally = runtime.game.opponents.first { it.coopSeatId == 2 }.ship
        ally.scrap = 100
        val hostCrewBefore = host.crew.size
        val allyCrewBefore = ally.crew.size
        val hostEvent = runtime.headlessEventState(1)?.second ?: error("No host personal event")
        val allyEvent = runtime.headlessEventState(2)?.second ?: error("No ally personal event")
        assertTrue(hostEvent.choices[0].enabled)
        assertTrue(allyEvent.choices[0].enabled)

        assertTrue(runtime.choosePersonalHeadlessEventOption(1, hostEvent.choices[0].choiceId))
        assertTrue(runtime.choosePersonalHeadlessEventOption(1, "continue"))

        assertEquals(hostCrewBefore + 1, host.crew.size)
        assertEquals(allyCrewBefore, ally.crew.size)
        assertEquals(90, host.scrap)
        assertEquals(100, ally.scrap)
        assertTrue(runtime.choosePersonalHeadlessEventOption(2, allyEvent.choices[1].choiceId))
        assertEquals(allyCrewBefore, ally.crew.size)
    }

    @Test
    fun personalRepairAppliesOnlyToChoosingHull() {
        val runtime = createPersonalTransactionRuntime("REPAIR_STATION")
        val host = runtime.game.player
        val ally = runtime.game.opponents.first { it.coopSeatId == 2 }.ship
        host.health = host.maxHealth - 10
        ally.health = ally.maxHealth - 10
        val hostHealthBefore = host.health
        val allyHealthBefore = ally.health
        val hostEvent = runtime.headlessEventState(1)?.second ?: error("No host personal event")
        assertTrue(hostEvent.choices[0].enabled)

        assertTrue(runtime.choosePersonalHeadlessEventOption(1, hostEvent.choices[0].choiceId))
        assertTrue(runtime.choosePersonalHeadlessEventOption(1, "continue"))

        assertEquals(hostHealthBefore + 5, host.health)
        assertEquals(allyHealthBefore, ally.health)
        assertEquals(90, host.scrap)
    }


    @Test
    fun personalEventSnapshotExposesTheChoosingHullRandomItem() {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        val event = rewardEvent(kit, "TEST_RANDOM_WEAPON_REWARD")
        val before = inventoryItemNames(ally)
        val window = DialogueWindow.forHeadless(kit.state, ally, event, 19, personalCoop = true) {}
        val snapshot = window.headlessSnapshot() ?: error("No personal event snapshot")

        assertTrue(window.headlessChoose("continue"))
        val gained = inventoryItemNames(ally) - before
        assertEquals(gained, snapshot.rewards.itemIdsBySeat[2])
    }

    @Test
    fun peacefulNoFuelRefugeeEventIsPersonal() {
        val runtime = createPersonalTransactionRuntime("NO_FUEL_REFUGEE_DAMAGED")
        assertTrue(runtime.isPersonalHeadlessEventActive())
        assertNotNull(runtime.headlessEventState(1))
        assertNotNull(runtime.headlessEventState(2))
    }

    @Test
    fun mixedNoFuelEventRemainsShared() {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        val runtime = HeadlessBattleRuntime(
            kit.state,
            seatShips = mapOf(1 to kit.player, 2 to ally),
        )
        kit.state.showEventDialogue(rewardEvent(kit, "FUEL_SELLER_DISTRESS"), 19)

        assertFalse(runtime.isPersonalHeadlessEventActive())
        assertNotNull(runtime.headlessEventState())
        assertNotNull(runtime.headlessEventState(1))
        assertNotNull(runtime.headlessEventState(2))
    }

    @Test
    fun serverResolvesPersonalEventChoicesIndependently() {
        val runtimeReference = AtomicReference<HeadlessBattleRuntime>()
        val factory = object : CoopRuntimeFactory {
            override fun create(gameId: String, seatCount: Int): HeadlessBattleRuntime =
                throw UnsupportedOperationException("This test uses per-seat hulls")

            override fun createFleet(gameId: String, seats: List<CoopSeatLoadout>): HeadlessBattleRuntime {
                require(seats.map { it.seatId } == listOf(1, 2))
                return createPersonalTransactionRuntime().also(runtimeReference::set)
            }
        }

        CoopServer(
            InetAddress.getLoopbackAddress(),
            0,
            "test-build",
            "test-fingerprint",
            runtimeFactory = factory,
            availableHullIds = setOf(REWARD_SHIP),
            defaultHullId = REWARD_SHIP,
        ).use { server ->
            server.start()
            TestPeer(server.localPort).use { hostPeer ->
                TestPeer(server.localPort).use { guestPeer ->
                    hostPeer.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", "test-fingerprint"))
                    guestPeer.send(CoopMessage.Hello(COOP_PROTOCOL_VERSION, "test-build", "test-fingerprint"))
                    hostPeer.receiveSkipping<CoopMessage.HelloAccepted>()
                    guestPeer.receiveSkipping<CoopMessage.HelloAccepted>()
                    hostPeer.send(CoopMessage.CreateLobby("host"))
                    val lobby = hostPeer.receiveSkipping<CoopMessage.LobbyCreated>()
                    guestPeer.send(CoopMessage.JoinLobby(lobby.inviteCode, "guest"))
                    guestPeer.receiveSkipping<CoopMessage.LobbyJoined>()
                    guestPeer.send(CoopMessage.SetReady(true))
                    hostPeer.send(CoopMessage.StartLobby)
                    hostPeer.receiveSkipping<CoopMessage.GameStarted>()
                    guestPeer.receiveSkipping<CoopMessage.GameStarted>()

                    val hostEvent = hostPeer.receiveOpenCampaignEvent()
                    val guestEvent = guestPeer.receiveOpenCampaignEvent()
                    assertTrue(hostEvent.presentation.perPlayer)
                    assertTrue(guestEvent.presentation.perPlayer)
                    assertNotEquals(hostEvent.presentation.revision, guestEvent.presentation.revision)
                    val hostBuy = hostEvent.presentation.choices[0]
                    val guestLeave = guestEvent.presentation.choices[1]

                    hostPeer.send(CoopMessage.PersonalEventChoice(hostEvent.presentation.revision, hostBuy.choiceId))
                    assertTrue(hostPeer.receiveSkipping<CoopMessage.PersonalEventChoiceResult>().accepted)
                    val hostContinuation = hostPeer.receiveOpenCampaignEvent()
                    assertTrue(hostContinuation.presentation.perPlayer)
                    hostPeer.send(CoopMessage.PersonalEventChoice(hostContinuation.presentation.revision, "continue"))
                    assertTrue(hostPeer.receiveSkipping<CoopMessage.PersonalEventChoiceResult>().accepted)

                    guestPeer.send(CoopMessage.PersonalEventChoice(guestEvent.presentation.revision, guestLeave.choiceId))
                    assertTrue(guestPeer.receiveSkipping<CoopMessage.PersonalEventChoiceResult>().accepted)

                    val runtime = runtimeReference.get()
                    val host = runtime.game.player
                    val ally = runtime.game.opponents.first { it.coopSeatId == 2 }.ship
                    assertEquals(90, host.scrap)
                    assertEquals(0, ally.scrap)
                }
            }
        }
    }

    private fun rewardTestKit() = InGameTest(
        extraBlueprints = listOf(REWARD_BLUEPRINTS),
        extraEvents = listOf(REWARD_EVENTS),
        playerShip = REWARD_SHIP,
    )

    private fun rewardEvent(kit: InGameTest, name: String) =
        kit.state.eventManager[name] as Event

    private fun createRuntime(seed: Int): HeadlessBattleRuntime {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        val runtime = HeadlessBattleRuntime(
            kit.state,
            seatShips = mapOf(1 to kit.player, 2 to ally),
        )
        kit.state.showEventDialogue(rewardEvent(kit, "TEST_RANDOM_WEAPON_REWARD"), seed)
        check(runtime.headlessEventState() != null)
        return runtime
    }


    private fun createPersonalTransactionRuntime(eventName: String = "REFUEL_STATION"): HeadlessBattleRuntime {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        kit.player.scrap = 100
        ally.scrap = 0
        val runtime = HeadlessBattleRuntime(
            kit.state,
            seatShips = mapOf(1 to kit.player, 2 to ally),
        )
        kit.state.showEventDialogue(rewardEvent(kit, eventName), 19)
        check(runtime.isPersonalHeadlessEventActive())
        return runtime
    }

    private fun findDifferingRewardSeed(): Int {
        val kit = rewardTestKit()
        val ally = kit.state.addHeadlessCoopAlly(2, REWARD_SHIP)
        val event = rewardEvent(kit, "TEST_RANDOM_WEAPON_REWARD")
        for (seed in 0 until 256) {
            val resources = event.resolveResources(kit.state, Random(seed))
            val hostItems = resources.itemsForCoopShip(kit.state, kit.player).map { it.name }
            val allyItems = resources.itemsForCoopShip(kit.state, ally).map { it.name }
            if (hostItems != allyItems)
                return seed
        }
        throw AssertionError("No tested seed rolled different weapons for the two hulls")
    }

    private fun inventoryItemNames(ship: Ship): List<String> =
        ship.hardpoints.mapNotNull { it.weapon?.type?.name } +
                ship.cargoBlueprints.filterNotNull().map { it.name } +
                ship.overflowItems.map { it.name } +
                ship.augments.map { it.name }

    private class TestPeer(port: Int) : AutoCloseable {
        private val socket = Socket(InetAddress.getLoopbackAddress(), port).apply { soTimeout = 5000 }
        private val input = DataInputStream(socket.getInputStream())
        private val output = DataOutputStream(socket.getOutputStream())

        fun send(message: CoopMessage) = CoopFrameCodec.write(output, message)

        inline fun <reified T : CoopMessage> receiveSkipping(): T {
            while (true) {
                val message = CoopFrameCodec.read(input) ?: error("Connection closed")
                if (message is T)
                    return message
            }
        }

        fun receiveOpenCampaignEvent(): CoopMessage.CampaignEventState {
            while (true) {
                val message = CoopFrameCodec.read(input) ?: error("Connection closed")
                if (message is CoopMessage.CampaignEventState && message.presentation.open)
                    return message
            }
        }

        override fun close() = socket.close()
    }

    companion object {
        private const val REWARD_SHIP = "PLAYER_SHIP_REWARD_TEST"

        @Language("XML")
        private val REWARD_BLUEPRINTS = "<FTL>" + (1..12).joinToString("") {
            "<weaponBlueprint name=\"TEST_REWARD_WEAPON_$it\"><type>LASER</type><power>1</power>" +
                    "<rarity>1</rarity><weaponArt>generic_test_weapon</weaponArt><iconImage>dummy_anim</iconImage></weaponBlueprint>"
        } + (1..6).joinToString("") {
            "<droneBlueprint name=\"TEST_REWARD_DRONE_$it\"><type>COMBAT</type><power>1</power><rarity>1</rarity></droneBlueprint>"
        } + (1..8).joinToString("") {
            "<augBlueprint name=\"TEST_REWARD_AUG_$it\"><cost>10</cost><rarity>1</rarity><stackable>false</stackable></augBlueprint>"
        } + (1..3).joinToString("") {
            "<augBlueprint name=\"TEST_BOSS_AUG_$it\"><cost>10</cost><rarity>4</rarity><stackable>false</stackable></augBlueprint>"
        } + """
    <shipBlueprint name="PLAYER_SHIP_REWARD_TEST" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="1" room="1"/>
            <engines power="1" max="1" room="2"/>
            <weapons power="1" max="1" room="3"/>
        </systemList>
    </shipBlueprint>
    <blueprintList name="TEST_REWARD_WEAPON_LIST">
        <name>TEST_REWARD_WEAPON_1</name>
        <name>TEST_REWARD_WEAPON_2</name>
        <name>TEST_REWARD_WEAPON_3</name>
    </blueprintList>
</FTL>"""

        @Language("XML")
        private const val REWARD_EVENTS = """
<FTL>

    <event name="REFUEL_STATION">
        <text>A small refuelling station offers to sell fuel.</text>
        <choice>
            <text>Buy two fuel.</text>
            <event>
                <text>The transfer is complete.</text>
                <item_modify>
                    <item type="fuel" min="2" max="2"/>
                    <item type="scrap" min="-10" max="-10"/>
                </item_modify>
            </event>
        </choice>
        <choice>
            <text>Leave.</text>
            <event/>
        </choice>
    </event>

    <event name="TAVERN_HIRE">
        <text>A crewmember offers their services.</text>
        <choice>
            <text>Hire them.</text>
            <event>
                <text>They come aboard.</text>
                <item_modify>
                    <item type="scrap" min="-10" max="-10"/>
                </item_modify>
                <crewMember amount="1" class="human"/>
            </event>
        </choice>
        <choice>
            <text>Decline.</text>
            <event/>
        </choice>
    </event>
    <event name="REPAIR_STATION">
        <text>A station offers hull repairs.</text>
        <choice>
            <text>Repair five hull.</text>
            <event>
                <text>The repairs are complete.</text>
                <item_modify>
                    <item type="scrap" min="-10" max="-10"/>
                </item_modify>
                <damage amount="-5"/>
            </event>
        </choice>
        <choice>
            <text>Leave.</text>
            <event/>
        </choice>
    </event>

    <event name="NO_FUEL_REFUGEE_DAMAGED">
        <text>A damaged refugee ship offers fuel for scrap.</text>
        <choice>
            <text>Trade.</text>
            <event>
                <text>The trade is complete.</text>
                <item_modify>
                    <item type="fuel" min="3" max="3"/>
                    <item type="scrap" min="-10" max="-10"/>
                </item_modify>
            </event>
        </choice>
        <choice>
            <text>Decline.</text>
            <event/>
        </choice>
    </event>
    <event name="FUEL_SELLER_DISTRESS">
        <text>An automated seller offers fuel.</text>
        <choice>
            <text>Buy fuel.</text>
            <event/>
        </choice>
        <choice>
            <text>Attack it.</text>
            <event/>
        </choice>
    </event>
    <event name="TEST_RANDOM_WEAPON_REWARD">
        <text>You find a weapon.</text>
        <weapon name="RANDOM"/>
    </event>
    <event name="TEST_FIXED_WEAPON_REWARD">
        <text>You find a specified weapon.</text>
        <weapon name="TEST_REWARD_WEAPON_1"/>
    </event>
    <event name="TEST_SCRAP_REWARD">
        <text>You strip the wreck for scrap.</text>
        <item_modify><item type="scrap" min="11" max="11"/></item_modify>
    </event>
    <event name="TEST_LIST_WEAPON_REWARD">
        <text>You find a weapon from the list.</text>
        <weapon name="TEST_REWARD_WEAPON_LIST"/>
    </event>
    <event name="TEST_RANDOM_DRONE_REWARD">
        <text>You find a drone.</text>
        <drone name="RANDOM"/>
    </event>
    <event name="TEST_RANDOM_AUGMENT_REWARD">
        <text>You find an augment.</text>
        <augment name="RANDOM"/>
    </event>
    <event name="TEST_MIXED_WEAPON_REWARD">
        <text>You find two weapons.</text>
        <weapon name="TEST_REWARD_WEAPON_1"/>
        <weapon name="RANDOM"/>
    </event>
    <event name="TEST_STANDARD_AUTO_REWARD">
        <text>You search the wreck.</text>
        <autoReward level="low">standard</autoReward>
    </event>
    <event name="TEST_RANDOM_WEAPON_CHOICE">
        <text>You can search the wreck.</text>
        <choice>
            <text>Take the weapon.</text>
            <event>
                <text>You find a weapon.</text>
                <weapon name="RANDOM"/>
            </event>
        </choice>
    </event>
</FTL>
"""
    }
}
