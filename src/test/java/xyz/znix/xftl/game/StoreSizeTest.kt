package xyz.znix.xftl.game

import org.intellij.lang.annotations.Language
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.crew.CrewBlueprint
import xyz.znix.xftl.systems.SystemBlueprint
import xyz.znix.xftl.testkit.InGameTest
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint
import kotlin.random.Random

class StoreSizeTest {
    @Test
    fun retailStoresUseVanillaSectionAndShelfSizes() {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINT_XML, RETAIL_STOCK_XML),
            extraAnimations = listOf(RETAIL_ANIMATIONS_XML),
            playerShip = "PLAYER_SHIP_RETAIL_TEST",
        )
        val seenSections = HashSet<StoreData.Section>()

        for (seed in 0 until 100) {
            val store = StoreData()
            store.generateRetailRandomContents(kit.state, kit.player, Random(seed))

            assertTrue(store.sections.size in 2..4)
            assertEquals(store.sections.distinct().size, store.sections.size)
            assertTrue(store.availableResources[Resource.FUEL]!! in 3..7)
            assertTrue(store.availableResources[Resource.MISSILES]!! in 2..6)
            assertTrue(store.availableResources[Resource.DRONES]!! in 2..4)
            seenSections += store.sections

            val stock = mapOf(
                StoreData.Section.WEAPONS to store.weapons,
                StoreData.Section.DRONES to store.drones,
                StoreData.Section.AUGMENTS to store.augments,
                StoreData.Section.CREW to store.crew,
            )
            for ((section, items) in stock) {
                if (section in store.sections)
                    assertEquals("$section with seed $seed", StoreData.VANILLA_ITEMS_PER_SECTION, items.size)
                else
                    assertTrue("$section with seed $seed", items.isEmpty())
            }
            assertTrue(store.systems.size <= StoreData.VANILLA_ITEMS_PER_SECTION)
            assertTrue(store.crew.filterNotNull().all { crew -> crew.skills.values.all { it == 0f } })
        }

        assertEquals(
            setOf(
                StoreData.Section.WEAPONS,
                StoreData.Section.DRONES,
                StoreData.Section.AUGMENTS,
                StoreData.Section.CREW,
                StoreData.Section.SYSTEMS,
            ),
            seenSections,
        )
    }

    @Test
    fun retailSystemOffersComeFromTheGeneratingShip() {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINT_XML, RETAIL_STOCK_XML),
            extraAnimations = listOf(RETAIL_ANIMATIONS_XML),
            playerShip = "PLAYER_SHIP_RETAIL_TEST",
        )
        val shields = kit.state.blueprintManager["shields"] as SystemBlueprint
        val drones = kit.state.blueprintManager["drones"] as SystemBlueprint
        val medbay = kit.state.blueprintManager["medbay"] as SystemBlueprint
        val clonebay = kit.state.blueprintManager["clonebay"] as SystemBlueprint
        var sawSystems = false
        var sawDronesWithSystems = false

        for (seed in 0 until 100) {
            val store = StoreData()
            store.generateRetailRandomContents(kit.state, kit.player, Random(seed))

            if (StoreData.Section.DRONES in store.sections) {
                assertTrue(StoreData.Section.SYSTEMS in store.sections)
                sawDronesWithSystems = true
            }
            if (StoreData.Section.SYSTEMS !in store.sections) {
                assertTrue(store.systems.isEmpty())
                continue
            }

            sawSystems = true
            assertTrue(shields in store.systems)
            assertTrue(medbay in store.systems || clonebay in store.systems)
            if (StoreData.Section.DRONES in store.sections)
                assertTrue(drones in store.systems)
        }

        assertTrue(sawSystems)
        assertTrue(sawDronesWithSystems)
    }

    @Test
    fun retailSystemOffersExcludeAeOnlySystemsWithoutAe() {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINT_XML, RETAIL_STOCK_XML),
            extraAnimations = listOf(RETAIL_ANIMATIONS_XML),
            playerShip = "PLAYER_SHIP_RETAIL_TEST",
            advancedEdition = false,
        )
        val aeOnlySystems = setOf("clonebay", "battery")
        var sawSystems = false

        for (seed in 0 until 100) {
            val store = StoreData()
            store.generateRetailRandomContents(kit.state, kit.player, Random(seed))
            sawSystems = sawSystems || store.systems.isNotEmpty()
            assertTrue(store.systems.none { it?.name in aeOnlySystems })
        }

        assertTrue(sawSystems)
    }

    @Test
    fun coopStoresConcatenateFullRetailPages() {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINT_XML, RETAIL_STOCK_XML),
            extraAnimations = listOf(RETAIL_ANIMATIONS_XML),
            playerShip = "PLAYER_SHIP_RETAIL_TEST",
        )
        val ally = kit.state.addHeadlessCoopAlly(2, "PLAYER_SHIP_RETAIL_TEST")
        val ships = listOf(kit.player, ally)
        val fuelTotals = HashSet<Int>()
        val sectionCounts = HashSet<Int>()
        var sawRepeatedSectionType = false

        for (seed in 0 until 50) {
            val store = StoreData()
            store.generateCoopRandomContents(kit.state, ships, Random(seed))

            val fuel = store.availableResources[Resource.FUEL]!!
            fuelTotals += fuel
            assertTrue(fuel in 6..14)
            assertTrue(store.availableResources[Resource.MISSILES]!! in 4..12)
            assertTrue(store.availableResources[Resource.DRONES]!! in 4..8)

            sectionCounts += store.sections.size
            sawRepeatedSectionType = sawRepeatedSectionType || store.sections.distinct().size != store.sections.size
            assertEquals("section count with seed $seed", 0, store.sections.size % 2)
            assertTrue(
                "store has ${store.sections.size / 2} pages with seed $seed",
                store.sections.size / 2 in ships.size..(ships.size * 2),
            )

            val stock = mapOf(
                StoreData.Section.WEAPONS to store.weapons,
                StoreData.Section.DRONES to store.drones,
                StoreData.Section.AUGMENTS to store.augments,
                StoreData.Section.CREW to store.crew,
                StoreData.Section.SYSTEMS to store.systems,
            )
            for ((section, items) in stock) {
                val occurrences = store.sections.count { it == section }
                assertEquals(
                    "$section has ${items.size} slots in $occurrences sections with seed $seed",
                    occurrences * StoreData.ITEMS_PER_SECTION,
                    items.size,
                )
                assertTrue("$section has empty slots with seed $seed", items.all { it != null })
            }

            val itemCount = store.systems.size + store.weapons.size + store.drones.size +
                    store.augments.size + store.crew.size
            assertEquals(store.sections.size * StoreData.ITEMS_PER_SECTION, itemCount)

            val droneSystemSlots = store.systems.mapIndexedNotNull { index, system ->
                if (system?.name == "drones") index else null
            }.toSet()
            assertEquals(droneSystemSlots, store.freeDrones.keys)
        }

        assertTrue(sectionCounts.contains(ships.size * 2))
        assertTrue(sectionCounts.contains(ships.size * 4))
        assertTrue(sawRepeatedSectionType)

        // Independent resource rolls can sum to an odd number; duplicating one
        // roll per ship could not.
        assertTrue(fuelTotals.any { it % 2 == 1 })
    }

    @Test
    fun beaconStoresUseCoopFleetGenerationWhenEnabled() {
        val kit = InGameTest(
            extraBlueprints = listOf(BLUEPRINT_XML, RETAIL_STOCK_XML),
            extraAnimations = listOf(RETAIL_ANIMATIONS_XML),
            playerShip = "PLAYER_SHIP_RETAIL_TEST",
        )
        kit.state.addHeadlessCoopAlly(2, "PLAYER_SHIP_RETAIL_TEST")
        kit.state.setCoopMultiplayer(true)
        kit.state.currentBeacon.hasStore = true

        val store = kit.state.currentBeacon.getStore(kit.state)!!

        assertTrue(store.availableResources[Resource.FUEL]!! in 6..14)
        assertTrue(store.availableResources[Resource.MISSILES]!! in 4..12)
        assertTrue(store.availableResources[Resource.DRONES]!! in 4..8)
        assertEquals(0, store.sections.size % 2)
        assertTrue(store.sections.size / 2 in 2..4)
        val itemCount = store.systems.size + store.weapons.size + store.drones.size +
                store.augments.size + store.crew.size
        assertEquals(store.sections.size * StoreData.ITEMS_PER_SECTION, itemCount)
    }

    @Test
    fun testSectionsAreFull() {
        val kit = InGameTest(extraBlueprints = listOf(BLUEPRINT_XML))
        var sawAugments = false

        for (seed in 0 until 20) {
            val store = StoreData()
            store.generateRandomContents(kit.state, Random(seed))

            val items = mapOf(
                StoreData.Section.WEAPONS to Pair(store.weapons, AbstractWeaponBlueprint::class.java),
                StoreData.Section.DRONES to Pair(store.drones, DroneBlueprint::class.java),
                StoreData.Section.AUGMENTS to Pair(store.augments, AugmentBlueprint::class.java),
                StoreData.Section.CREW to Pair(store.crew, CrewBlueprint::class.java),
            )
            for ((section, value) in items) {
                if (section !in store.sections)
                    continue

                // Each section is full, unless there's not enough things to sell
                val (list, type) = value
                val available = kit.state.lootPool.getManyRandom(type, Random(0), Int.MAX_VALUE).size
                val expected = minOf(StoreData.ITEMS_PER_SECTION, available)
                assertEquals("$section with seed $seed", expected, list.size)

                // Nothing's in a section twice
                assertEquals(list.toSet().size, list.size)
            }

            // There's enough augments to fill a section, so this checks
            // a section is actually filled.
            if (StoreData.Section.AUGMENTS in store.sections) {
                assertEquals(StoreData.ITEMS_PER_SECTION, store.augments.size)
                sawAugments = true
            }

            // The systems section can be shorter if there aren't enough systems to sell
            assertTrue(store.systems.size <= StoreData.ITEMS_PER_SECTION)
        }

        assertTrue(sawAugments)
    }

    @Test
    fun testOnlySystemsTheShipCanBuyAreOnSale() {
        // As in vanilla, a store's systems section leaves out the systems
        // the ship already has, and those it can't take at all.
        val kit = InGameTest(extraBlueprints = listOf(BLUEPRINT_XML))
        val player = kit.player
        val installed = player.systems.map { it.blueprint }.toSet()
        val noRoom = kit.state.blueprintManager.blueprints.values
            .filterIsInstance<SystemBlueprint>()
            .filter { system -> player.systemSlots.none { it.system == system } }
            .toSet()

        val sold = HashSet<SystemBlueprint>()
        for (seed in 0 until 50) {
            val store = StoreData()
            store.generateRandomContents(kit.state, Random(seed))
            sold += store.systems.filterNotNull()
        }
        assertTrue("$sold", sold.none { it in installed })
        assertTrue("$sold", sold.none { it in noRoom })
    }

    @Test
    fun testTheDronesSystemComesWithAFreeDrone() {
        // As in vanilla, a store selling the drones system gives a common
        // drone with it, and remembers which across a save
        val kit = InGameTest(extraBlueprints = listOf(BLUEPRINT_XML, FREE_DRONE_XML), playerShip = "TEST_DRONELESS_SHIP")
        var sawOne = false
        for (seed in 0 until 50) {
            val store = StoreData()
            store.generateRandomContents(kit.state, Random(seed))
            val sellsDrones = store.systems.any { it?.name == "drones" }
            if (!sellsDrones) {
                assertEquals(null, store.freeDrone)
                continue
            }
            sawOne = true
            assertEquals("TEST_COMMON_DRONE", store.freeDrone?.name)

            val elem = org.jdom2.Element("store")
            store.saveToXML(elem)
            val loaded = StoreData()
            loaded.loadFromXML(kit.state, elem)
            assertEquals(store.freeDrones, loaded.freeDrones)
        }
        assertTrue(sawOne)
    }

    @Test
    fun testAnAugmentTheShipHasThatDoesntStackIsntOnSale() {
        val kit = InGameTest(extraBlueprints = listOf(BLUEPRINT_XML))
        val owned = kit.state.blueprintManager["TEST_STORE_AUG_1"] as xyz.znix.xftl.augments.AugmentBlueprint
        kit.player.augments += owned
        for (seed in 0 until 50) {
            val store = StoreData()
            store.generateRandomContents(kit.state, Random(seed))
            assertTrue(store.augments.none { it == owned })
        }
    }

    @Test
    fun testTheresNoSystemsSectionWithNothingToBuy() {
        // Once the ship has all the systems it has room for, a store has no
        // (empty) systems section in place of something to buy
        val kit = InGameTest(extraBlueprints = listOf(BLUEPRINT_XML))
        val player = kit.player
        // (nowhere for any more)
        for (slot in player.systemSlots.toList())
            if (!slot.isInstalled && slot.room.system == null)
                slot.room.setSystem(slot)
        player.updateAvailableSystems()
        for (seed in 0 until 50) {
            val store = StoreData()
            store.generateRandomContents(kit.state, Random(seed))
            assertTrue(StoreData.Section.SYSTEMS !in store.sections)
        }
    }

    companion object {
        // A ship with room for a drones system, and a common drone and a
        // rare one (only the common one comes free)
        @Language("XML")
        private const val FREE_DRONE_XML = """
<FTL>
    <shipBlueprint name="TEST_DRONELESS_SHIP" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="1" room="1"/>
            <medbay power="1" max="1" room="4"/>
            <drones power="2" max="8" room="5" start="false"/>
        </systemList>
    </shipBlueprint>
    <droneBlueprint name="TEST_COMMON_DRONE">
        <type>REPAIR</type>
        <power>1</power>
        <cost>30</cost>
        <rarity>1</rarity>
    </droneBlueprint>
    <droneBlueprint name="TEST_RARE_DRONE">
        <type>REPAIR</type>
        <power>1</power>
        <cost>30</cost>
        <rarity>4</rarity>
    </droneBlueprint>
</FTL>
"""

        // Stores always look for these systems
        @Language("XML")
        private const val SYSTEMS_XML = """
    <systemBlueprint name="drones">
        <type>drones</type>
        <startPower>2</startPower>
        <maxPower>8</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>
    <systemBlueprint name="shields">
        <type>shields</type>
        <startPower>2</startPower>
        <maxPower>8</maxPower>
        <cost>1</cost>
        <upgradeCost/>
    </systemBlueprint>
"""

        @Language("XML")
        private const val RETAIL_STOCK_XML = """
<FTL>
    <shipBlueprint name="PLAYER_SHIP_RETAIL_TEST" layout="test_ship" img="test_ship">
        <health amount="30"/>
        <maxPower amount="30"/>
        <maxSystems>8</maxSystems>
        <systemList>
            <oxygen power="1" max="1" room="0"/>
            <pilot power="1" max="1" room="1"/>
            <engines power="1" max="1" room="2"/>
            <medbay power="1" max="1" room="3" start="false"/>
            <clonebay power="1" max="1" room="3" start="false"/>
            <shields power="2" max="8" room="4" start="false"/>
            <drones power="2" max="8" room="5" start="false"/>
            <teleporter power="1" max="3" room="5" start="false"/>
            <cloaking power="1" max="3" room="5" start="false"/>
            <battery power="1" max="2" room="5" start="false"/>
        </systemList>
    </shipBlueprint>
    <systemBlueprint name="clonebay">
        <type>clonebay</type>
        <startPower>1</startPower>
        <maxPower>3</maxPower>
        <cost>1</cost>
        <rarity>1</rarity>
        <upgradeCost/>
    </systemBlueprint>
    <systemBlueprint name="teleporter">
        <type>teleporter</type>
        <startPower>1</startPower>
        <maxPower>3</maxPower>
        <cost>1</cost>
        <rarity>1</rarity>
        <upgradeCost/>
    </systemBlueprint>
    <systemBlueprint name="cloaking">
        <type>cloaking</type>
        <startPower>1</startPower>
        <maxPower>3</maxPower>
        <cost>1</cost>
        <rarity>1</rarity>
        <upgradeCost/>
    </systemBlueprint>
    <systemBlueprint name="battery">
        <type>battery</type>
        <startPower>1</startPower>
        <maxPower>2</maxPower>
        <cost>1</cost>
        <rarity>1</rarity>
        <upgradeCost/>
    </systemBlueprint>
    <weaponBlueprint name="TEST_RETAIL_WEAPON_1">
        <type>LASER</type>
        <weaponArt>generic_test_weapon</weaponArt>
        <image>dummy_anim</image>
        <cost>10</cost>
        <rarity>1</rarity>
    </weaponBlueprint>
    <weaponBlueprint name="TEST_RETAIL_WEAPON_2">
        <type>LASER</type>
        <weaponArt>generic_test_weapon</weaponArt>
        <image>dummy_anim</image>
        <cost>10</cost>
        <rarity>1</rarity>
    </weaponBlueprint>
    <weaponBlueprint name="TEST_RETAIL_WEAPON_3">
        <type>LASER</type>
        <weaponArt>generic_test_weapon</weaponArt>
        <image>dummy_anim</image>
        <cost>10</cost>
        <rarity>1</rarity>
    </weaponBlueprint>
    <droneBlueprint name="TEST_RETAIL_DRONE_1">
        <type>REPAIR</type>
        <power>1</power>
        <cost>10</cost>
        <rarity>1</rarity>
    </droneBlueprint>
    <droneBlueprint name="TEST_RETAIL_DRONE_2">
        <type>REPAIR</type>
        <power>1</power>
        <cost>10</cost>
        <rarity>1</rarity>
    </droneBlueprint>
    <droneBlueprint name="TEST_RETAIL_DRONE_3">
        <type>REPAIR</type>
        <power>1</power>
        <cost>10</cost>
        <rarity>1</rarity>
    </droneBlueprint>
    <weaponBlueprint name="TEST_RETAIL_WEAPON_4">
        <type>LASER</type>
        <weaponArt>generic_test_weapon</weaponArt>
        <image>dummy_anim</image>
        <cost>10</cost>
        <rarity>1</rarity>
    </weaponBlueprint>
    <weaponBlueprint name="TEST_RETAIL_WEAPON_5">
        <type>LASER</type>
        <weaponArt>generic_test_weapon</weaponArt>
        <image>dummy_anim</image>
        <cost>10</cost>
        <rarity>1</rarity>
    </weaponBlueprint>
    <weaponBlueprint name="TEST_RETAIL_WEAPON_6">
        <type>LASER</type>
        <weaponArt>generic_test_weapon</weaponArt>
        <image>dummy_anim</image>
        <cost>10</cost>
        <rarity>1</rarity>
    </weaponBlueprint>
    <droneBlueprint name="TEST_RETAIL_DRONE_4">
        <type>REPAIR</type>
        <power>1</power>
        <cost>10</cost>
        <rarity>1</rarity>
    </droneBlueprint>
    <droneBlueprint name="TEST_RETAIL_DRONE_5">
        <type>REPAIR</type>
        <power>1</power>
        <cost>10</cost>
        <rarity>1</rarity>
    </droneBlueprint>
    <droneBlueprint name="TEST_RETAIL_DRONE_6">
        <type>REPAIR</type>
        <power>1</power>
        <cost>10</cost>
        <rarity>1</rarity>
    </droneBlueprint>
    <crewBlueprint name="TEST_RETAIL_CREW_1"><cost>10</cost><rarity>1</rarity></crewBlueprint>
    <crewBlueprint name="TEST_RETAIL_CREW_2"><cost>10</cost><rarity>1</rarity></crewBlueprint>
    <crewBlueprint name="TEST_RETAIL_CREW_3"><cost>10</cost><rarity>1</rarity></crewBlueprint>
    <crewBlueprint name="TEST_RETAIL_CREW_4"><cost>10</cost><rarity>1</rarity></crewBlueprint>
    <crewBlueprint name="TEST_RETAIL_CREW_5"><cost>10</cost><rarity>1</rarity></crewBlueprint>
    <crewBlueprint name="TEST_RETAIL_CREW_6"><cost>10</cost><rarity>1</rarity></crewBlueprint>
</FTL>
"""

        @Language("XML")
        private const val RETAIL_ANIMATIONS_XML = """
<FTL>
    <anim name="TEST_RETAIL_CREW_1_portrait"><sheet>dummy_sheet</sheet><desc length="1" x="0" y="0"/><time>1</time></anim>
    <anim name="TEST_RETAIL_CREW_2_portrait"><sheet>dummy_sheet</sheet><desc length="1" x="0" y="0"/><time>1</time></anim>
    <anim name="TEST_RETAIL_CREW_3_portrait"><sheet>dummy_sheet</sheet><desc length="1" x="0" y="0"/><time>1</time></anim>
    <anim name="TEST_RETAIL_CREW_4_portrait"><sheet>dummy_sheet</sheet><desc length="1" x="0" y="0"/><time>1</time></anim>
    <anim name="TEST_RETAIL_CREW_5_portrait"><sheet>dummy_sheet</sheet><desc length="1" x="0" y="0"/><time>1</time></anim>
    <anim name="TEST_RETAIL_CREW_6_portrait"><sheet>dummy_sheet</sheet><desc length="1" x="0" y="0"/><time>1</time></anim>
</FTL>
"""

        @Language("XML")
        private val BLUEPRINT_XML = "<FTL>" + SYSTEMS_XML + (1..StoreData.ITEMS_PER_SECTION).joinToString("") {
            "<augBlueprint name=\"TEST_STORE_AUG_$it\"><cost>10</cost><rarity>1</rarity><stackable>false</stackable></augBlueprint>"
        } + "</FTL>"
    }
}
