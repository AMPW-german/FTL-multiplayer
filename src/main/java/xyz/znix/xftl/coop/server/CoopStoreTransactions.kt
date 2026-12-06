package xyz.znix.xftl.coop.server

import xyz.znix.xftl.Ship
import xyz.znix.xftl.Blueprint
import xyz.znix.xftl.coop.protocol.StoreOfferKind
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.Resource
import xyz.znix.xftl.game.StoreData
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.systems.Clonebay
import xyz.znix.xftl.systems.Drones
import xyz.znix.xftl.systems.Medbay

data class StorePurchaseResult(
    val accepted: Boolean,
    val reason: String,
    val units: Int = 0,
    val totalCost: Int = 0,
)

class CoopStoreTransactions(private val game: InGameState) {
    @Synchronized
    fun buyResource(store: StoreData, buyer: Ship, resource: Resource, units: Int): StorePurchaseResult {
        if (units <= 0 || resource == Resource.SCRAP)
            return StorePurchaseResult(false, "INVALID_PURCHASE")

        val available = store.availableResources[resource] ?: 0
        if (available < units)
            return StorePurchaseResult(false, "OUT_OF_STOCK")
        val blueprint = resource.getBlueprint(game)
            ?: return StorePurchaseResult(false, "RESOURCE_NOT_FOR_SALE")
        val cost = try {
            Math.multiplyExact(blueprint.cost, units)
        } catch (_: ArithmeticException) {
            return StorePurchaseResult(false, "PRICE_OVERFLOW")
        }
        if (buyer.scrap < cost)
            return StorePurchaseResult(false, "INSUFFICIENT_SCRAP")

        buyer.scrap -= cost
        store.availableResources[resource] = available - units
        when (resource) {
            Resource.FUEL -> buyer.fuelCount += units
            Resource.MISSILES -> buyer.missilesCount += units
            Resource.DRONES -> buyer.dronesCount += units
            Resource.SCRAP -> error("Scrap is not sold as a store resource")
        }
        return StorePurchaseResult(true, "PURCHASED", units, cost)
    }

    @Synchronized
    fun purchase(
        store: StoreData,
        buyer: Ship,
        kind: StoreOfferKind,
        slot: Int,
        itemId: String,
        units: Int,
    ): StorePurchaseResult {
        if (kind == StoreOfferKind.RESOURCE) {
            if (slot != 0)
                return StorePurchaseResult(false, "INVALID_PURCHASE")
            val resource = runCatching { Resource.valueOf(itemId) }.getOrNull()
                ?: return StorePurchaseResult(false, "INVALID_RESOURCE")
            return buyResource(store, buyer, resource, units)
        }
        if (units != 1 || slot < 0)
            return StorePurchaseResult(false, "INVALID_PURCHASE")

        val section = when (kind) {
            StoreOfferKind.WEAPON -> StoreData.Section.WEAPONS
            StoreOfferKind.DRONE -> StoreData.Section.DRONES
            StoreOfferKind.AUGMENT -> StoreData.Section.AUGMENTS
            StoreOfferKind.SYSTEM -> StoreData.Section.SYSTEMS
            StoreOfferKind.CREW -> StoreData.Section.CREW
            StoreOfferKind.RESOURCE -> error("Handled above")
        }
        if (section !in store.sections)
            return StorePurchaseResult(false, "SECTION_UNAVAILABLE")

        val item: Blueprint
        val applyPurchase: () -> Boolean
        when (kind) {
            StoreOfferKind.WEAPON -> {
                item = store.weapons.getOrNull(slot)
                    ?: return StorePurchaseResult(false, "OUT_OF_STOCK")
                if (item.name != itemId)
                    return StorePurchaseResult(false, "STALE_INVENTORY")
                if (!buyer.hasRoomFor(item))
                    return StorePurchaseResult(false, "NO_CAPACITY")
                applyPurchase = {
                    if (!buyer.addBlueprint(item, false))
                        false
                    else {
                        store.weapons[slot] = null
                        true
                    }
                }
            }
            StoreOfferKind.DRONE -> {
                item = store.drones.getOrNull(slot)
                    ?: return StorePurchaseResult(false, "OUT_OF_STOCK")
                if (item.name != itemId)
                    return StorePurchaseResult(false, "STALE_INVENTORY")
                if (!buyer.hasRoomFor(item))
                    return StorePurchaseResult(false, "NO_CAPACITY")
                applyPurchase = {
                    if (!buyer.addBlueprint(item, false))
                        false
                    else {
                        store.drones[slot] = null
                        true
                    }
                }
            }
            StoreOfferKind.AUGMENT -> {
                item = store.augments.getOrNull(slot)
                    ?: return StorePurchaseResult(false, "OUT_OF_STOCK")
                if (item.name != itemId)
                    return StorePurchaseResult(false, "STALE_INVENTORY")
                if (buyer.augments.size >= buyer.maxAugments ||
                    (!item.stackable && item in buyer.augments))
                    return StorePurchaseResult(false, "NO_CAPACITY")
                applyPurchase = {
                    if (!buyer.addBlueprint(item, false))
                        false
                    else {
                        store.augments[slot] = null
                        true
                    }
                }
            }
            StoreOfferKind.SYSTEM -> {
                item = store.systems.getOrNull(slot)
                    ?: return StorePurchaseResult(false, "OUT_OF_STOCK")
                if (item.name != itemId)
                    return StorePurchaseResult(false, "STALE_INVENTORY")
                val install = buyer.findFreeSystemSlot(item)
                    ?: return StorePurchaseResult(false, "NO_CAPACITY")
                val isSubSystem = item.info?.isSubSystem == true
                if (isSubSystem && buyer.subSystems.size >= buyer.maxSubSystems ||
                    !isSubSystem && buyer.mainSystems.size >= buyer.maxMainSystems &&
                    install.room.system == null)
                    return StorePurchaseResult(false, "NO_CAPACITY")
                val replacement = install.room.system
                if (item.info == Drones.INFO && store.freeDrone != null &&
                    !buyer.hasRoomFor(store.freeDrone!!))
                    return StorePurchaseResult(false, "NO_CAPACITY")
                applyPurchase = {
                    install.room.setSystem(install)
                    val installed = install.room.system
                    if (installed != null && (replacement is Medbay || replacement is Clonebay))
                        installed.energyLevels = maxOf(
                            installed.energyLevels,
                            replacement.energyLevels.coerceAtMost(installed.blueprint.maxPower),
                        )
                    if (item.info == Drones.INFO) {
                        store.freeDrone?.let {
                            buyer.addBlueprint(it, true)
                            store.freeDrone = null
                        }
                    }
                    store.systems[slot] = null
                    true
                }
            }
            StoreOfferKind.CREW -> {
                val info = store.crew.getOrNull(slot)
                    ?: return StorePurchaseResult(false, "OUT_OF_STOCK")
                if (info.race.name != itemId)
                    return StorePurchaseResult(false, "STALE_INVENTORY")
                val ownedCrew = buyer.crew.filterIsInstance<LivingCrew>().count { it.ownerShip === buyer }
                if (ownedCrew >= buyer.maxCrew ||
                    runCatching {
                        buyer.findSpaceForCrew(null, AbstractCrew.SlotType.CREW)
                    }.isFailure)
                    return StorePurchaseResult(false, "NO_CAPACITY")
                item = info.race
                applyPurchase = {
                    buyer.addCrewMember(info, false)
                    store.crew[slot] = null
                    true
                }
            }
            StoreOfferKind.RESOURCE -> error("Handled above")
        }

        val cost = item.cost ?: return StorePurchaseResult(false, "INVALID_PRICE")
        if (buyer.scrap < cost)
            return StorePurchaseResult(false, "INSUFFICIENT_SCRAP")
        if (!applyPurchase())
            return StorePurchaseResult(false, "NO_CAPACITY")
        buyer.scrap -= cost
        return StorePurchaseResult(true, "PURCHASED", 1, cost)
    }
}
