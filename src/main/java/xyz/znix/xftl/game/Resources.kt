package xyz.znix.xftl.game

import org.jdom2.Element
import xyz.znix.xftl.Blueprint
import xyz.znix.xftl.ItemBlueprint
import xyz.znix.xftl.Ship
import xyz.znix.xftl.crew.CrewBlueprint
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.sector.EventHullDamage
import xyz.znix.xftl.sector.EventSystemUpgrade
import xyz.znix.xftl.sector.RemoveCrew
import java.util.*
import kotlin.random.Random

enum class Resource {
    FUEL,
    MISSILES,
    DRONES,
    SCRAP;

    private var image: Image? = null

    fun getIcon(game: InGameState): Image {
        image?.let { return it }

        val img = game.getImg("img/ui_icons/icon_${name.lowercase()}.png")
        image = img
        return img
    }

    fun getBlueprint(game: InGameState): ItemBlueprint? {
        if (this == SCRAP)
            return null

        return game.blueprintManager.itemBlueprints.getValue(name.lowercase())
    }

    companion object {
        fun byName(name: String): Resource = when (name.lowercase()) {
            "fuel" -> FUEL
            "missiles" -> MISSILES
            "drones" -> DRONES
            "scrap" -> SCRAP

            // ... and then 'missile' is used once by ROCK_STARSHIP_MINE
            "missile" -> MISSILES

            else -> throw IllegalArgumentException("Invalid resource name $name")
        }
    }
}

/**
 * Rolls one item whose exact blueprint was left unspecified by an event or
 * reward table. [targetShip] lets ship-sensitive pools, such as augments the
 * recipient already owns, remain correct when a co-op reward is rolled per hull.
 * [alreadyRolled] is the reward's earlier random results for that ship.
 */
fun interface RandomRewardItem {
    fun generate(game: InGameState, rand: Random, targetShip: Ship, alreadyRolled: List<Blueprint>): Blueprint
}

class ResourceSet() : Map<Resource, Int> {
    var fuel: Int = 0
    var missiles: Int = 0
    var droneParts: Int = 0
    var scrap: Int = 0
    val items = ArrayList<Blueprint>()
    private val randomRewardItems = LinkedHashMap<Int, RandomRewardItem>()
    private val coopItemsByShip = IdentityHashMap<Ship, MutableMap<Int, Blueprint>>()
    val crew = ArrayList<LivingCrewInfo>()
    val lostCrew = ArrayList<RemoveCrewEval>()
    val intruders = ArrayList<LivingCrewInfo>()
    val damage = ArrayList<EventHullDamage>()
    val upgrades = ArrayList<EventSystemUpgrade>()

    // Should this really be here? It's convenient for the dialogue stuff.
    var modifyPursuit: Int = 0

    val hasRandomRewardItems: Boolean get() = randomRewardItems.isNotEmpty() || coopItemsByShip.isNotEmpty()

    /**
     * Add [item], recording [randomRewardItem] when the item was only one
     * possible result and each co-op hull needs its own roll later.
     */
    fun addItem(item: Blueprint, randomRewardItem: RandomRewardItem? = null) {
        if (randomRewardItem != null)
            randomRewardItems[items.size] = randomRewardItem
        items += item
    }

    /** Copy only the items and random-item provenance of [other]. */
    fun copyItemsFrom(other: ResourceSet) {
        val offset = items.size
        items += other.items
        for ((index, generator) in other.randomRewardItems)
            randomRewardItems[offset + index] = generator
        for ((ship, rolls) in other.coopItemsByShip) {
            val shipRolls = coopItemsByShip.getOrPut(ship) { mutableMapOf() }
            for ((index, item) in rolls)
                shipRolls[offset + index] = item
        }
    }

    /**
     * The items [ship] receives in headless co-op. Fixed items are shared;
     * random items are rolled once per ship and cached so the event preview
     * and the later inventory update agree.
     */
    fun itemsForCoopShip(game: InGameState, ship: Ship): List<Blueprint> {
        if (!hasRandomRewardItems || game.headlessCoopPlayerShips.size <= 1)
            return items
        val rolls = coopItemsByShip.getOrPut(ship) {
            rollItemsForCoopShip(game, ship, Random.Default)
        }
        return items.mapIndexed { index, item -> rolls[index] ?: item }
    }

    /** Roll all per-ship random items now, with the event's own random stream. */
    fun prepareCoopItems(game: InGameState, ships: List<Ship>, rand: Random) {
        if (randomRewardItems.isEmpty())
            return
        for (ship in ships) {
            coopItemsByShip.getOrPut(ship) {
                rollItemsForCoopShip(game, ship, rand)
            }
        }
    }

    private fun rollItemsForCoopShip(
        game: InGameState,
        ship: Ship,
        rand: Random,
    ): MutableMap<Int, Blueprint> {
        val rolled = LinkedHashMap<Int, Blueprint>()
        for ((index, generator) in randomRewardItems)
            rolled[index] = generator.generate(game, rand, ship, rolled.values.toList())
        return rolled
    }

    val hasAnything: Boolean
        get() = isNotEmpty() || items.isNotEmpty() || crew.isNotEmpty() || lostCrew.isNotEmpty()
                || intruders.isNotEmpty() || damage.isNotEmpty() || upgrades.isNotEmpty() || modifyPursuit != 0

    constructor(basicResources: Map<Resource, Int>) : this() {
        for ((k, v) in basicResources) {
            this[k] = v
        }
    }

    override val entries: Set<Map.Entry<Resource, Int>>
        get() = keys.map { res ->
            object : Map.Entry<Resource, Int> {
                override val key: Resource get() = res
                override val value: Int get() = this@ResourceSet[res]!!
            }
        }.toSet()

    override val keys: Set<Resource>
        get() {
            val hs = HashSet<Resource>(size)
            if (fuel != 0) hs.add(Resource.FUEL)
            if (missiles != 0) hs.add(Resource.MISSILES)
            if (droneParts != 0) hs.add(Resource.DRONES)
            if (scrap != 0) hs.add(Resource.SCRAP)
            return hs
        }

    override val size: Int
        get() {
            var count = 0
            if (fuel != 0) count++
            if (missiles != 0) count++
            if (droneParts != 0) count++
            if (scrap != 0) count++
            return count
        }

    override fun containsKey(key: Resource): Boolean = this[key] != null

    override operator fun get(key: Resource): Int? {
        val value = when (key) {
            Resource.FUEL -> fuel
            Resource.MISSILES -> missiles
            Resource.DRONES -> droneParts
            Resource.SCRAP -> scrap
        }

        return if (value == 0) null else value
    }

    operator fun set(key: Resource, value: Int) {
        when (key) {
            Resource.FUEL -> fuel = value
            Resource.MISSILES -> missiles = value
            Resource.DRONES -> droneParts = value
            Resource.SCRAP -> scrap = value
        }
    }

    fun remove(key: Resource) = set(key, 0)

    override fun isEmpty(): Boolean = size == 0

    // Neither of these make sense for this class
    override val values: Collection<Int> get() = error("Not supported, not very useful")
    override fun containsValue(value: Int): Boolean = error("Unimplemented")

    operator fun plusAssign(other: ResourceSet) {
        this.fuel += other.fuel
        this.scrap += other.scrap
        this.droneParts += other.droneParts
        this.missiles += other.missiles
        copyItemsFrom(other)
        this.crew += other.crew
        this.lostCrew += other.lostCrew
        this.intruders += other.intruders
        this.damage += other.damage
        this.modifyPursuit += other.modifyPursuit
    }

    fun clear() {
        fuel = 0
        missiles = 0
        droneParts = 0
        scrap = 0
        items.clear()
        randomRewardItems.clear()
        coopItemsByShip.clear()
        crew.clear()
        lostCrew.clear()
        intruders.clear()
        damage.clear()
        upgrades.clear()
        modifyPursuit = 0
    }

    fun saveToXML(elem: Element, refs: ObjectRefs) = saveToXML(elem, refs, checkpointReward = false)

    internal fun saveToXML(elem: Element, refs: ObjectRefs, checkpointReward: Boolean) {
        for ((name, count) in entries) {
            elem.setAttribute(name.name, count.toString())
        }

        for (item in items) {
            val itemElem = Element("item")
            itemElem.setAttribute("name", item.name)
            elem.addContent(itemElem)
        }

        for (crewMember in crew) {
            val crewElem = Element("addCrew")
            crewElem.setAttribute("race", crewMember.race.name)
            crewElem.setAttribute("humanName", crewMember.name)
            elem.addContent(crewElem)
        }

        for (crewMember in intruders) {
            val crewElem = Element("intruder")
            crewElem.setAttribute("race", crewMember.race.name)
            crewElem.setAttribute("humanName", crewMember.name)
            elem.addContent(crewElem)
        }

        for (removeCrew in lostCrew) {
            if (checkpointReward && !refs.contains(removeCrew.crew))
                continue
            val crewElem = Element("removeCrew")
            crewElem.setAttribute("rid", refs[removeCrew.crew])

            // Store the index of the RemoveCrewEval object inside it's event
            val event = removeCrew.info.event
            val index = event.removedCrew.indexOf(removeCrew.info)
            require(index != -1) { "Can't find correct RemoveCrew info on event ${event.deserialisationId}." }
            crewElem.setAttribute("event", event.deserialisationId)
            crewElem.setAttribute("index", index.toString())

            elem.addContent(crewElem)
        }

        for (hullDamage in damage) {
            val damageElem = Element("hullDamage")
            damageElem.setAttribute("amount", hullDamage.amount.toString())
            hullDamage.system?.let { damageElem.setAttribute("system", it) }
            damageElem.setAttribute("fire", hullDamage.effectFire.toString())
            damageElem.setAttribute("breach", hullDamage.effectBreach.toString())
            elem.addContent(damageElem)
        }

        for (upgrade in upgrades) {
            val upgradeElem = Element("upgrade")
            upgradeElem.setAttribute("amount", upgrade.amount.toString())
            upgradeElem.setAttribute("system", upgrade.system)
            elem.addContent(upgradeElem)
        }

        if (checkpointReward) {
            elem.setAttribute("modifyPursuit", modifyPursuit.toString())
            for ((ship, rolls) in coopItemsByShip) {
                if (!refs.contains(ship))
                    continue
                for ((index, item) in rolls) {
                    elem.addContent(Element("coopItem")
                        .setAttribute("ship", refs[ship])
                        .setAttribute("index", index.toString())
                        .setAttribute("name", item.name))
                }
            }
        }
    }

    /**
     * Deserialise a saved ResourceSet.
     */
    constructor(elem: Element, refs: RefLoader, game: InGameState) : this() {
        for (res in Resource.values()) {
            val count = elem.getAttributeValue(res.name)?.toInt() ?: 0
            this[res] = count
        }

        for (itemElem in elem.getChildren("item")) {
            val name = itemElem.getAttributeValue("name")
            items += game.blueprintManager[name] as Blueprint
        }

        for (crewElem in elem.getChildren("addCrew")) {
            val race = crewElem.getAttributeValue("race")
            val name = crewElem.getAttributeValue("humanName")
            val blueprint = game.blueprintManager[race] as CrewBlueprint
            crew += LivingCrewInfo.generateWithName(blueprint, game, name)
        }

        for (crewElem in elem.getChildren("intruder")) {
            val race = crewElem.getAttributeValue("race")
            val name = crewElem.getAttributeValue("humanName")
            val blueprint = game.blueprintManager[race] as CrewBlueprint
            intruders += LivingCrewInfo.generateWithName(blueprint, game, name)
        }

        for (crewElem in elem.getChildren("removeCrew")) {
            val objectId = crewElem.getAttributeValue("rid")

            // Find the RemoveCrewEval object by its index into it's event
            val eventId = crewElem.getAttributeValue("event")
            val index = crewElem.getAttributeValue("index")!!.toInt()

            val event = game.eventManager.getByDeserialisationId(eventId)
            val info = event.removedCrew[index]

            refs.asyncResolve(LivingCrew::class.java, objectId) {
                lostCrew += RemoveCrewEval(it!!, info)
            }
        }

        for (damageElem in elem.getChildren("hullDamage")) {
            val amount = damageElem.getAttributeValue("amount")!!.toInt()
            val system: String? = damageElem.getAttributeValue("system")
            val fire = damageElem.getAttributeValue("fire")!!.toBoolean()
            val breach = damageElem.getAttributeValue("breach")!!.toBoolean()
            damage += EventHullDamage(amount, system, fire, breach)
        }

        for (upgradeElem in elem.getChildren("upgrade")) {
            val amount: Int = upgradeElem.getAttributeValue("amount")!!.toInt()
            val system: String = upgradeElem.getAttributeValue("system")!!
            upgrades += EventSystemUpgrade(amount, system)
        }
        modifyPursuit = elem.getAttributeValue("modifyPursuit")?.toInt() ?: 0
        for (itemElem in elem.getChildren("coopItem")) {
            val index = itemElem.getAttributeValue("index").toInt()
            val item = game.blueprintManager[itemElem.getAttributeValue("name")] as Blueprint
            refs.asyncResolve(Ship::class.java, itemElem.getAttributeValue("ship")) { ship ->
                coopItemsByShip.getOrPut(requireNotNull(ship)) { mutableMapOf() }[index] = item
            }
        }
    }

    companion object {
        fun of(type: Resource, count: Int) = ResourceSet().apply { this[type] = count }
    }
}

class RemoveCrewEval(val crew: LivingCrew, val info: RemoveCrew)
