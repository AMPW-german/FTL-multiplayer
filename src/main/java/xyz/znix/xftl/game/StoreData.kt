package xyz.znix.xftl.game

import org.jdom2.Element
import xyz.znix.xftl.Blueprint
import xyz.znix.xftl.Ship
import xyz.znix.xftl.augments.AugZoltanShield
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.crew.CrewBlueprint
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.crew.SkillLevel
import xyz.znix.xftl.rollChance
import xyz.znix.xftl.savegame.SaveUtil
import xyz.znix.xftl.systems.*
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint
import java.util.*
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.random.Random

/**
 * Carries persistent information about a store, like its available items and prices.
 */
class StoreData {
    val availableResources = ResourceSet()

    val sections = ArrayList<Section>()

    /**
     * If this store has a systems section, this contains the systems, or null if they're sold out.
     */
    val systems = ArrayList<SystemBlueprint?>()

    /**
     * The drones that come free with drone-control system offers, keyed by
     * the offer's slot in [systems], as in vanilla: one of the common ones,
     * at random. Entries are removed once given.
     */
    val freeDrones = sortedMapOf<Int, DroneBlueprint>()

    /** The first remaining free drone, for places that only need to inspect it. */
    val freeDrone: DroneBlueprint? get() = freeDrones.values.firstOrNull()

    /**
     * If this store has a weapons section, this contains the weapons, or null if they're sold out.
     */
    val weapons = ArrayList<AbstractWeaponBlueprint?>()

    /**
     * If this store has a drones section, this contains the drones, or null if they're sold out.
     */
    val drones = ArrayList<DroneBlueprint?>()

    /**
     * If this store has an augments section, this contains the augments, or null if they're sold out.
     */
    val augments = ArrayList<AugmentBlueprint?>()

    /**
     * If this store has a crew section, this is the crew, or null if they're sold out.
     */
    val crew = ArrayList<LivingCrewInfo?>()

    /**
     * Fill the store, as a store in a sector with [profile] is (see
     * doc/game/stores.md), [progress] through the game (0 to 1).
     */
    fun generateRandomContents(
        game: InGameState, rand: Random,
        profile: StoreProfile = StoreProfile.CIVILIAN, progress: Float = 0f,
    ) {
        // See the original XFTL's doc/stores for generation details.
        // Stores are bigger than in vanilla, so they have more resources too
        // (and the more dangerous sectors' have less). Later on there are
        // more missiles: twice as many by the end of the game. A bigger ship, which
        // takes more fuel a jump, finds as many jumps' worth of fuel.
        val scale = ITEMS_PER_SECTION / VANILLA_ITEMS_PER_SECTION * profile.resources
        fun resource(range: IntRange, factor: Float = 1f) = (range.random(rand) * scale * factor).roundToInt()
        availableResources[Resource.FUEL] = resource(3..7, game.player.type.shipSize.toFloat())
        availableResources[Resource.MISSILES] = resource(2..6, 1 + progress)
        availableResources[Resource.DRONES] = resource(2..4)

        // Generate the section types: the systems one (if there is one)
        // counts towards the store's sections
        val numSections = profile.sections.random(rand)
        val itemsPerSection = profile.itemsPerSection.random(rand)

        val ship = game.player
        val numSystems = ship.systems.size

        val possibleSections = ArrayList<Section>()
        possibleSections += Section.AUGMENTS
        possibleSections += Section.CREW
        possibleSections += Section.DRONES
        possibleSections += Section.WEAPONS

        // With no system the ship can still buy (once it's got all it has
        // room for), there's no systems section, rather than an empty one
        // in place of something to buy
        val anySystems = game.blueprintManager.blueprints.values.filterIsInstance<SystemBlueprint>()
            .any { it.rarity != 0 && canBuy(ship, it) }

        // On non-AE, systems don't spawn once you've got them all.
        if ((game.content.enableAdvancedEdition || numSystems < 11) && anySystems) {
            possibleSections += Section.SYSTEMS
        }

        // If you have <11 systems (including subsystems), there's
        // a 50% chance the first section will be a systems section.
        // A bigger ship has more than that from the start, so for it, it's
        // while it has an empty system room left.
        val wantsSystems = when {
            ship.type.shipSize > 1 -> ship.systemSlots.any { it.system.rarity != 0 && it.room.system == null }
            else -> numSystems < 11
        }
        if (wantsSystems && anySystems && rand.rollChance(50)) {
            possibleSections.remove(Section.SYSTEMS)
            sections += Section.SYSTEMS
        }

        // Randomly spawn the rest of the sections
        while (sections.size < numSections && possibleSections.isNotEmpty()) {
            sections += possibleSections.removeAt(possibleSections.indices.random(rand))
        }

        systems += generateSystems(game, rand, itemsPerSection)
        val dronesSystemSlot = systems.indexOfFirst { it?.info == Drones.INFO }
        if (dronesSystemSlot >= 0) {
            pickFreeDrone(game, rand, game.player)?.let { freeDrones[dronesSystemSlot] = it }
        }

        // The weapons and drones
        if (sections.contains(Section.WEAPONS)) {
            weapons += game.lootPool.getManyRandom(
                AbstractWeaponBlueprint::class.java, rand, itemsPerSection, profile.rareBias
            )
        }
        if (sections.contains(Section.DRONES)) {
            drones += game.lootPool.getManyRandom(
                DroneBlueprint::class.java, rand, itemsPerSection, profile.rareBias
            )
        }
        // (not those the player can't buy: one they have that doesn't stack,
        // or a Zoltan Shield once they have as many as stack)
        if (sections.contains(Section.AUGMENTS)) {
            val augmentOffers = game.lootPool.getManyRandom(
                AugmentBlueprint::class.java, rand, itemsPerSection, rareBias = profile.rareBias,
                allowed = { canBuy(game.player, it) }
            ).toMutableList()
            addZoltanShield(game, rand, progress, augmentOffers)
            augments += augmentOffers
        }

        // The crew for hire, with more of their skills learnt further into
        // the game, and in the more dangerous sectors. Repeated races are
        // generated separately, so their names, colours and skills differ.
        if (sections.contains(Section.CREW)) {
            val races = game.lootPool.getManyRandom(
                CrewBlueprint::class.java,
                rand,
                itemsPerSection,
                rareBias = profile.rareBias,
            )
            crew += races
                .map { LivingCrewInfo.generateRandom(it, game).also { info -> trainCrew(info, game, profile, progress, rand) } }
        }
    }

    /**
     * Fill this shared co-op store with one or two independently generated
     * retail-style store pages for each captain, in ship order. Each page has
     * two sections, and each section fills the multiplayer shelf of six
     * slots. Everyone can buy every offer, but the systems and other stock
     * each player contributes are chosen from their own ship's situation.
     * Resource stock is the sum of the independent retail rolls.
     */
    fun generateCoopRandomContents(game: InGameState, ships: List<Ship>, rand: Random) {
        require(ships.size in 1..3)
        val generated = ships.map { ship ->
            StoreData().apply {
                generateRetailRandomContents(
                    game,
                    ship,
                    rand,
                    sectionCount = 2 * (1..2).random(rand),
                    itemsPerSection = ITEMS_PER_SECTION,
                    fillSystemShelf = true,
                )
            }
        }

        for (store in generated) {
            for ((resource, count) in store.availableResources.entries) {
                availableResources[resource] = (availableResources[resource] ?: 0) + count
            }
        }

        // Keep duplicate section types: those are separate pages contributed
        // by different captains, not extra shelves of one shared section.
        // Pad every contributor shelf so the global section occurrence index
        // stays aligned with the concatenated item arrays after purchases.
        fun <T> paddedShelf(items: List<T?>, present: Boolean): List<T?> {
            if (!present)
                return emptyList()
            require(items.size <= ITEMS_PER_SECTION)
            return items + List(ITEMS_PER_SECTION - items.size) { null }
        }

        val paddedSystems = generated.map { paddedShelf(it.systems, Section.SYSTEMS in it.sections) }
        val paddedWeapons = generated.map { paddedShelf(it.weapons, Section.WEAPONS in it.sections) }
        val paddedDrones = generated.map { paddedShelf(it.drones, Section.DRONES in it.sections) }
        val paddedAugments = generated.map { paddedShelf(it.augments, Section.AUGMENTS in it.sections) }
        val paddedCrew = generated.map { paddedShelf(it.crew, Section.CREW in it.sections) }

        sections += generated.flatMap { it.sections }
        systems += paddedSystems.flatten()
        weapons += paddedWeapons.flatten()
        drones += paddedDrones.flatten()
        augments += paddedAugments.flatten()
        crew += paddedCrew.flatten()

        // Offset each free-drone key by where that player's padded system
        // shelf starts in the concatenated shared shelf.
        var systemOffset = 0
        for ((index, store) in generated.withIndex()) {
            for ((slot, drone) in store.freeDrones) {
                freeDrones[systemOffset + slot] = drone
            }
            systemOffset += paddedSystems[index].size
        }
    }

    /**
     * Generate one retail FTL store for [ship]. Unlike the expanded XFTL
     * stores above, retail stores have three items in each section, retail
     * resource ranges, and untrained crew. Retail itself uses the default
     * two-to-four sections; co-op passes exact even [sectionCount] values
     * and multiplayer-sized shelves.
     */
    internal fun generateRetailRandomContents(
        game: InGameState,
        ship: Ship,
        rand: Random,
        sectionCount: Int? = null,
        itemsPerSection: Int = VANILLA_ITEMS_PER_SECTION,
        fillSystemShelf: Boolean = false,
    ) {
        availableResources[Resource.FUEL] = (3..7).random(rand)
        availableResources[Resource.MISSILES] = (2..6).random(rand)
        availableResources[Resource.DRONES] = (2..4).random(rand)

        val numSections = sectionCount ?: (2..4).random(rand)
        val systemsEnabled = game.content.enableAdvancedEdition || ship.systems.size < 11

        val possibleSections = arrayListOf(
            Section.AUGMENTS,
            Section.CREW,
            Section.DRONES,
            Section.WEAPONS,
        )
        if (systemsEnabled)
            possibleSections += Section.SYSTEMS

        if (ship.systems.size < 11 && rand.rollChance(50)) {
            possibleSections.remove(Section.SYSTEMS)
            sections += Section.SYSTEMS
        }

        while (sections.size < numSections && possibleSections.isNotEmpty()) {
            sections += possibleSections.removeAt(possibleSections.indices.random(rand))
        }

        replaceRetailDroneSections(ship)

        systems += generateSystems(game, rand, itemsPerSection, ship, retail = true, fillSystemShelf = fillSystemShelf)
        val dronesSystemSlot = systems.indexOfFirst { it?.info == Drones.INFO }
        if (dronesSystemSlot >= 0) {
            pickFreeDrone(game, rand, ship)?.let { freeDrones[dronesSystemSlot] = it }
        }

        if (sections.contains(Section.WEAPONS)) {
            weapons += game.lootPool.getManyRandom(
                AbstractWeaponBlueprint::class.java,
                rand,
                itemsPerSection,
            )
        }
        if (sections.contains(Section.DRONES)) {
            drones += game.lootPool.getManyRandom(
                DroneBlueprint::class.java,
                rand,
                itemsPerSection,
            )
        }
        if (sections.contains(Section.AUGMENTS)) {
            augments += game.lootPool.getManyRandom(
                AugmentBlueprint::class.java,
                rand,
                itemsPerSection,
            )
        }
        if (sections.contains(Section.CREW)) {
            crew += game.lootPool.getManyRandom(CrewBlueprint::class.java, rand, itemsPerSection)
                .map { LivingCrewInfo.generateRandom(it, game) }
        }
    }

    /**
     * Retail replaces drone-blueprint sections when a ship without drone
     * control cannot use them and the store has no systems section through
     * which it could buy drone control.
     */
    private fun replaceRetailDroneSections(ship: Ship) {
        if (ship.systems.any { it is Drones } || sections.contains(Section.SYSTEMS))
            return

        val replacements = listOf(Section.WEAPONS, Section.AUGMENTS, Section.CREW, Section.SYSTEMS)
        for ((index, section) in sections.withIndex()) {
            if (section != Section.DRONES)
                continue
            val replacement = replacements.firstOrNull { it !in sections } ?: continue
            sections[index] = replacement
        }
    }

    /**
     * Give a crew member for hire their skills: every skill a level or so
     * [progress] through the game (0 to 1), up to [CREW_LEVELS_BY_THE_END]
     * by the end, and on top of that, [profile]'s stores' crew have some
     * skills [PARTIAL_SKILL_LEVELS] levels further on, and some fully learnt,
     * picked at random.
     */
    private fun trainCrew(info: LivingCrewInfo, game: InGameState, profile: StoreProfile, progress: Float, rand: Random) {
        val base = progress * CREW_LEVELS_BY_THE_END
        val skills = Skill.entries
            .filterNot { game.isCoopMultiplayer && it.isExtendedManningSkill }
            .shuffled(rand)
        for ((i, skill) in skills.withIndex()) {
            // (each a level more, or not, at random)
            val level = (base + rand.nextFloat()).toInt()
            info.skills[skill] = SkillLevel.progressAt(
                when {
                    i < profile.crewMaxSkills -> SkillLevel.MAX_LEVEL
                    i < profile.crewMaxSkills + profile.crewPartialSkills -> level + PARTIAL_SKILL_LEVELS
                    else -> level
                }.coerceAtMost(SkillLevel.MAX_LEVEL)
            )
        }
    }

    /**
     * Now and then, the augments section has a Zoltan Shield (which stacks,
     * see AugZoltanShield) in place of one of its augments: more often the
     * further through the game it is ([progress], 0 to 1), from
     * [ZOLTAN_SHIELD_CHANCE_START] to [ZOLTAN_SHIELD_CHANCE_END]. Not once
     * the ship has as many as stack.
     */
    private fun addZoltanShield(
        game: InGameState,
        rand: Random,
        progress: Float,
        augments: MutableList<AugmentBlueprint>,
    ) {
        if (augments.isEmpty())
            return
        val shield = game.blueprintManager.getOrNull(AugZoltanShield.NAME) as? AugmentBlueprint ?: return
        if (shield in augments || game.player.augments.count { it == shield } >= AugZoltanShield.MAX_STACKED)
            return
        val chance = ZOLTAN_SHIELD_CHANCE_START + (ZOLTAN_SHIELD_CHANCE_END - ZOLTAN_SHIELD_CHANCE_START) * progress
        if (rand.nextFloat() < chance)
            augments[augments.indices.random(rand)] = shield
    }

    // A common drone (rarity 1 or 2, such as Combat I or Defense I) to come
    // free with the drones system: one the player hasn't got yet, if there is
    // one, so a ship with several drones systems doesn't end up with the same
    // drone each time.
    private fun pickFreeDrone(game: InGameState, rand: Random, ship: Ship): DroneBlueprint? {
        val owned = (ship.droneSystems.flatMap { system -> system.drones.mapNotNull { it?.type } } +
                ship.cargoBlueprints.filterIsInstance<DroneBlueprint>()).map { it.name }.toSet()

        val common = game.blueprintManager.blueprints.values.filterIsInstance<DroneBlueprint>()
            .filter { (it.rarity ?: 0) in FREE_DRONE_RARITIES }
            .sortedBy { it.name }
        return common.filter { it.name !in owned }.ifEmpty { common }.randomOrNull(rand)
    }

    private fun generateSystems(
        game: InGameState,
        rand: Random,
        itemCount: Int,
        ship: Ship = game.player,
        retail: Boolean = false,
        fillSystemShelf: Boolean = false,
    ): List<SystemBlueprint?> {
        val systems = ArrayList<SystemBlueprint?>()

        // Return an empty list to reduce the savefile size
        if (!sections.contains(Section.SYSTEMS)) {
            return systems
        }

        // (not those with a rarity of 0, which are never sold, such as the
        // mod's piloting)
        val possibleSystems = ArrayList(
            game.blueprintManager.blueprints.values.filterIsInstance<SystemBlueprint>().filter { it.rarity != 0 }
        )
        if (retail && !game.content.enableAdvancedEdition)
            possibleSystems.removeIf { it.info in AE_SYSTEM_INFOS }
        val dronesSystem = possibleSystems.first { it.info == Drones.INFO }
        val shieldsSystem = possibleSystems.first { it.info == Shields.INFO }
        val medbaySystem = possibleSystems.first { it.info == Medbay.INFO }
        val clonebaySystem = possibleSystems.firstOrNull { it.info == Clonebay.INFO } // Null on non-AE

        val playerHasDrones = ship.systems.any { it is Drones }
        val playerHasShields = ship.systems.any { it is Shields }
        val playerHasMedical = ship.systems.any { it is Medbay || it is Clonebay }

        val forcedSystems = ArrayList<SystemBlueprint>()

        if (sections.contains(Section.DRONES) && !playerHasDrones) {
            forcedSystems += dronesSystem
            possibleSystems.remove(dronesSystem)
        }

        if (!playerHasShields) {
            forcedSystems += shieldsSystem
            possibleSystems.remove(shieldsSystem)
        }

        if (!playerHasMedical) {
            val medicalSystem = when {
                game.content.enableAdvancedEdition -> listOf(medbaySystem, clonebaySystem!!).random(rand)
                else -> medbaySystem
            }

            forcedSystems += medicalSystem

            // A forced medical system hides both the clonebay and medbay.
            possibleSystems.remove(medbaySystem)
            clonebaySystem?.let { possibleSystems.remove(it) }
        }

        // Only the systems the ship can still buy are offered: not those it
        // has (unless they replace one it has, as a clonebay does the
        // medbay), nor those it can't take at all (some modded ships can't
        // take every system)
        forcedSystems.removeIf { !canBuy(ship, it) }
        possibleSystems.removeIf { !canBuy(ship, it) }

        // The Artillery Beam (bought in place of hacking or mind control, see
        // BuyableArtillery) is rare in the expanded game, and isn't a retail
        // store system at all.
        val offerArtillery = !retail && rand.nextFloat() < ARTILLERY_CHANCE
        if (!offerArtillery)
            possibleSystems.removeIf { it.info == Artillery.INFO }

        // The forced systems first (as in vanilla, they're offered first),
        // then the others at random, three at most in all (or however many
        // the store has a section). Retail decides how many offers there
        // are from the randomised list alone, so a forced system can leave
        // the shelf short when there aren't enough other systems to sell.
        // Multiplayer overrides that count so its wider shelves stay full
        // whenever enough distinct systems can be sold. See the original
        // XFTL's doc/stores for more information.
        val numSystems = if (retail && !fillSystemShelf)
            min(itemCount, possibleSystems.size)
        else
            min(itemCount, forcedSystems.size + possibleSystems.size)
        systems += (forcedSystems + possibleSystems.shuffled(rand)).take(numSystems)

        return systems
    }

    /**
     * Whether [ship] can buy [augment]: it doesn't have it, unless it
     * stacks (and, for a Zoltan Shield, not as many as stack).
     */
    private fun canBuy(ship: Ship, augment: AugmentBlueprint): Boolean {
        val owned = ship.augments.count { it == augment }
        if (owned == 0)
            return true
        if (!augment.stackable)
            return false
        return augment.name != AugZoltanShield.NAME || owned < AugZoltanShield.MAX_STACKED
    }

    /**
     * Whether [ship] can buy [system]: it has a free place for it (or one
     * it'd replace, as a clonebay does the medbay), and room for another
     * system.
     */
    private fun canBuy(ship: Ship, system: SystemBlueprint): Boolean {
        val slot = ship.findFreeSystemSlot(system) ?: return false
        val replaces = slot.room.system != null
        val isSubSystem = system.info?.isSubSystem == true
        if (isSubSystem && !replaces && ship.subSystems.size >= ship.maxSubSystems)
            return false
        if (!isSubSystem && !replaces && ship.mainSystems.size >= ship.maxMainSystems)
            return false
        return true
    }

    fun saveToXML(elem: Element) {
        for (section in sections) {
            val sectionElem = Element("section")
            SaveUtil.addAttr(sectionElem, "id", section.name)
            elem.addContent(sectionElem)
        }

        for ((name, count) in availableResources.entries) {
            elem.setAttribute(name.name, count.toString())
        }

        saveBlueprints(elem, "drone", drones)
        saveBlueprints(elem, "weapon", weapons)
        saveBlueprints(elem, "system", systems)
        saveBlueprints(elem, "augment", augments)
        for ((slot, drone) in freeDrones) {
            val droneElem = Element("freeDrone")
            SaveUtil.addAttrInt(droneElem, "idx", slot)
            SaveUtil.addAttr(droneElem, "v", drone.name)
            elem.addContent(droneElem)
        }

        for ((i, crew) in crew.withIndex()) {
            if (crew == null)
                continue

            val crewElem = Element("crew")
            SaveUtil.addAttrInt(crewElem, "idx", i)
            crew.saveToXML(crewElem)
            elem.addContent(crewElem)
        }
    }

    fun loadFromXML(game: InGameState, elem: Element) {
        for (sectionElem in elem.getChildren("section")) {
            val sectionName = SaveUtil.getAttr(sectionElem, "id")
            sections += Section.valueOf(sectionName)
        }

        for (resource in Resource.entries) {
            val value = elem.getAttributeValue(resource.name)?.toInt() ?: continue
            availableResources[resource] = value
        }

        loadBlueprints(game, elem, "drone", drones, DroneBlueprint::class.java)
        loadBlueprints(game, elem, "weapon", weapons, AbstractWeaponBlueprint::class.java)
        loadBlueprints(game, elem, "system", systems, SystemBlueprint::class.java)
        loadBlueprints(game, elem, "augment", augments, AugmentBlueprint::class.java)
        for (droneElem in elem.getChildren("freeDrone")) {
            val drone = game.blueprintManager[SaveUtil.getAttr(droneElem, "v")] as? DroneBlueprint ?: continue
            val legacySlot = systems.indexOfFirst { it?.info == Drones.INFO }
            val slot = droneElem.getAttributeValue("idx")?.toInt() ?: legacySlot
            if (slot >= 0)
                freeDrones[slot] = drone
        }

        for (crewElem in elem.getChildren("crew")) {
            val idx = SaveUtil.getAttrInt(crewElem, "idx")
            while (crew.size <= idx) {
                crew.add(null)
            }

            crew[idx] = LivingCrewInfo.loadFromXML(crewElem, game)
        }
    }

    private fun saveBlueprints(elem: Element, name: String, items: List<Blueprint?>) {
        for ((i, item) in items.withIndex()) {
            if (item == null)
                continue

            val itemElem = Element(name)
            SaveUtil.addAttrInt(itemElem, "idx", i)
            SaveUtil.addAttr(itemElem, "type", item.name)
            elem.addContent(itemElem)
        }
    }

    private fun <T> loadBlueprints(
        game: InGameState,
        elem: Element, name: String,
        items: MutableList<T?>,
        type: Class<T>
    ) {
        for (itemElem in elem.getChildren(name)) {
            val idx = SaveUtil.getAttrInt(itemElem, "idx")
            val itemName = SaveUtil.getAttr(itemElem, "type")

            val item = game.blueprintManager[itemName]
            require(type.isInstance(item))
            @Suppress("UNCHECKED_CAST")
            val casted: T = run { item as T } // Run block needed to suppress the warning

            // Grow the items list until it can fit the item in the correct index
            while (items.size <= idx) {
                items.add(null)
            }

            items[idx] = casted
        }
    }

    companion object {
        /**
         * The chance of a store's systems offering the Artillery Beam, when
         * the ship could buy it (see generateSystems).
         */
        const val ARTILLERY_CHANCE = 0.3f

        /**
         * The chance of a store's augments section having a Zoltan Shield (see
         * addZoltanShield), at the start of the game and at the end.
         */
        const val ZOLTAN_SHIELD_CHANCE_START = 0.02f
        const val ZOLTAN_SHIELD_CHANCE_END = 0.25f

        /**
         * The skill level every skill of a crew member for hire has by the
         * end of the game (they start with none), see trainCrew.
         */
        private const val CREW_LEVELS_BY_THE_END = 3f

        /** How many levels further on a store's better-trained skills are. */
        private const val PARTIAL_SKILL_LEVELS = 2

        /** The rarities of the drones that can come free with the drones system. */
        private val FREE_DRONE_RARITIES = 1..2

        /** Systems retail FTL only sells with Advanced Edition content enabled. */
        private val AE_SYSTEM_INFOS = setOf(MindControl.INFO, Hacking.INFO, Clonebay.INFO, BackupBattery.INFO)

        /**
         * The number of items in each section of a store. This is twice
         * as many as in vanilla, and [StoreWindow] makes room for them.
         */
        const val ITEMS_PER_SECTION = 6

        /**
         * How many missiles a store takes for a drone part: big ships go
         * through drone parts fast, so every store trades them, at about
         * what they're worth (a missile costs 6 scrap, and a drone part 8,
         * so a little less, as the store keeps the difference).
         */
        const val MISSILES_PER_DRONE_PART = 2

        /**
         * Whether stores show the trade (it's hidden for now, and only the
         * automatic playtest uses it).
         */
        const val SHOW_MISSILE_TRADE = false

        /**
         * Trade the [ship]'s missiles for drone parts, [times] times at most
         * (as long as it has the missiles): [missiles] missiles for [parts]
         * drone parts each time. Returns how many drone parts it got.
         */
        fun tradeMissilesForDrones(
            ship: Ship, times: Int = 1, missiles: Int = MISSILES_PER_DRONE_PART, parts: Int = 1
        ): Int {
            var got = 0
            var traded = 0
            while (traded < times && ship.missilesCount >= missiles) {
                ship.missilesCount -= missiles
                ship.dronesCount += parts
                got += parts
                traded++
            }
            return got
        }

        const val VANILLA_ITEMS_PER_SECTION = 3
    }

    enum class Section {
        AUGMENTS,
        CREW,
        DRONES,
        SYSTEMS,
        WEAPONS;

        val localisationKey get() = "store_title_" + name.lowercase()
    }
}
