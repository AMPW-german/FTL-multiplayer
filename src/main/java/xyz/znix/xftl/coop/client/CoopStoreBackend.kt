package xyz.znix.xftl.coop.client

import xyz.znix.xftl.Blueprint
import xyz.znix.xftl.Ship
import xyz.znix.xftl.SystemInstallConfiguration
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.StoreOfferKind
import xyz.znix.xftl.coop.protocol.StoreSaleSlot
import xyz.znix.xftl.crew.CrewBlueprint
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.Resource
import xyz.znix.xftl.game.StoreData
import xyz.znix.xftl.game.StoreTransactionBackend
import xyz.znix.xftl.systems.SystemBlueprint
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint
import kotlin.math.max

/**
 * The authoritative backend behind the vanilla store window in co-op. The
 * window still uses the single-player layout and hit-testing, but actions are
 * sent to the server instead of mutating the projection ship or shared store.
 */
class CoopStoreBackend(
    private val game: InGameState,
    private val session: CoopClientSession,
    private val expectedBeaconId: String,
    private val shipProvider: () -> Ship?,
    private val setStatus: (String) -> Unit,
) : StoreTransactionBackend {
    val store = StoreData()

    var refreshContents: (() -> Unit)? = null

    private val inventory: CoopMessage.StoreInventoryState?
        get() = session.store?.takeIf { it.beaconId == expectedBeaconId }

    private val sellSound = game.sounds.getSample("sell")
    private var pendingActionId: Long? = null
    private var mirroredInventoryKey: String? = null
    private var waitingForInitialInventory = true

    override val repairPrice: Int get() = inventory?.repairPrice ?: 0

    init {
        setStatus("Loading store inventory...")
        session.send(CoopMessage.RequestStoreInventory)
    }

    override fun update() {
        processTransactionResults()
        syncStoreMirror()
    }

    override fun chargeScrap(price: Int): Boolean {
        if (inventory == null) {
            setStatus("Loading store inventory...")
            return false
        }
        if (pendingActionId != null) {
            setStatus("Waiting for the server to finish the previous transaction")
            return false
        }
        return (shipProvider()?.scrap ?: 0) >= price
    }

    override fun buyResource(resource: Resource) {
        sendPurchase(StoreOfferKind.RESOURCE, 0, resource.name)
    }

    override fun buySystem(slot: Int, system: SystemBlueprint, install: SystemInstallConfiguration) {
        sendPurchase(StoreOfferKind.SYSTEM, slot, system.name)
    }

    override fun buyCrew(slot: Int, crew: LivingCrewInfo) {
        sendPurchase(StoreOfferKind.CREW, slot, crew.race.name)
    }

    override fun buyWeapon(slot: Int, weapon: AbstractWeaponBlueprint) {
        sendPurchase(StoreOfferKind.WEAPON, slot, weapon.name)
    }

    override fun buyDrone(slot: Int, drone: DroneBlueprint) {
        sendPurchase(StoreOfferKind.DRONE, slot, drone.name)
    }

    override fun buyAugment(slot: Int, augment: AugmentBlueprint) {
        sendPurchase(StoreOfferKind.AUGMENT, slot, augment.name)
    }

    override fun repair(repairAll: Boolean) {
        val actionId = beginTransaction() ?: return
        session.send(CoopMessage.StoreRepair(actionId, currentRevision(), repairAll))
        setStatus("Repair request sent to the server...")
    }

    override fun equipmentSaleInterceptor(): (StoreSaleSlot, Int, Blueprint) -> Unit {
        return sale@{ saleSlot, slot, blueprint ->
            val actionId = beginTransaction() ?: return@sale
            session.send(CoopMessage.StoreSell(actionId, currentRevision(), saleSlot, slot, blueprint.name))
            setStatus("Sale sent to the server...")
        }
    }

    override fun equipmentRearrangeInterceptor(): (StoreSaleSlot, Int, StoreSaleSlot, Int) -> Unit {
        return { srcSlot, srcIndex, dstSlot, dstIndex ->
            session.send(CoopMessage.RearrangeEquipment(srcSlot, srcIndex, dstSlot, dstIndex))
        }
    }

    private fun sendPurchase(kind: StoreOfferKind, slot: Int, itemId: String) {
        val actionId = beginTransaction() ?: return
        session.send(CoopMessage.StorePurchase(actionId, currentRevision(), kind, slot, itemId, 1))
        setStatus("Purchase sent to the server...")
    }

    private fun beginTransaction(): Long? {
        if (inventory == null) {
            setStatus("Loading store inventory...")
            return null
        }
        if (pendingActionId != null) {
            setStatus("Waiting for the server to finish the previous transaction")
            return null
        }
        if (shipProvider() == null) {
            setStatus("Your ship is unavailable")
            return null
        }
        val actionId = session.client.nextCommandId()
        pendingActionId = actionId
        return actionId
    }

    private fun processTransactionResults() {
        while (session.storeResults.isNotEmpty()) {
            val result = session.storeResults.removeFirst()
            if (result.actionId != pendingActionId)
                continue
            pendingActionId = null
            if (result.accepted) {
                setStatus(resultText(result))
                if (result.reason == "SOLD")
                    sellSound.play()
            } else {
                setStatus(resultText(result))
                if (result.reason == "INSUFFICIENT_SCRAP")
                    game.shipUI.playInsufficientScrapAnimation()
            }
        }
    }

    private fun resultText(result: CoopMessage.StoreTransactionResult): String = when (result.reason) {
        "PURCHASED" -> "Purchase complete (${result.totalCost} scrap)"
        "SOLD" -> "Sold for ${result.totalCost} scrap"
        "REPAIRED" -> "Hull repaired (${result.totalCost} scrap)"
        "INSUFFICIENT_SCRAP" -> "Not enough scrap"
        "OUT_OF_STOCK" -> "Out of stock"
        "STALE_INVENTORY", "STALE_EQUIPMENT", "STALE_REVISION" -> "The store changed; try again"
        "NO_CAPACITY" -> "Your ship has no room for that"
        "NO_REPAIR_NEEDED" -> "The hull is already fully repaired"
        "UNSAFE_BEACON" -> "The store is not safe right now"
        "NO_STORE" -> "There is no store here"
        "CAMPAIGN_HOLD" -> "Wait until the current event decision is resolved"
        "RECONNECT_HOLD" -> "Wait until the fleet reconnection vote is resolved"
        else -> "Server rejected the transaction: ${result.reason.lowercase().replace('_', ' ')}"
    }

    private fun syncStoreMirror() {
        val state = inventory ?: return
        if (state.beaconId == "none")
            return
        val key = "${state.beaconId}:${state.revision}"
        if (key == mirroredInventoryKey)
            return
        mirroredInventoryKey = key

        store.availableResources[Resource.FUEL] = state.resources[Resource.FUEL.name] ?: 0
        store.availableResources[Resource.MISSILES] = state.resources[Resource.MISSILES.name] ?: 0
        store.availableResources[Resource.DRONES] = state.resources[Resource.DRONES.name] ?: 0

        store.sections.clear()
        store.sections += state.sections.mapNotNull {
            when (it) {
                StoreOfferKind.WEAPON -> StoreData.Section.WEAPONS
                StoreOfferKind.DRONE -> StoreData.Section.DRONES
                StoreOfferKind.AUGMENT -> StoreData.Section.AUGMENTS
                StoreOfferKind.SYSTEM -> StoreData.Section.SYSTEMS
                StoreOfferKind.CREW -> StoreData.Section.CREW
                StoreOfferKind.RESOURCE -> null
            }
        }

        syncBlueprintList(store.systems, state.offers[StoreOfferKind.SYSTEM].orEmpty())
        syncBlueprintList(store.weapons, state.offers[StoreOfferKind.WEAPON].orEmpty())
        syncBlueprintList(store.drones, state.offers[StoreOfferKind.DRONE].orEmpty())
        syncBlueprintList(store.augments, state.offers[StoreOfferKind.AUGMENT].orEmpty())
        syncCrew(state)
        store.freeDrones.clear()
        for ((slot, droneId) in state.freeDroneIds) {
            store.freeDrones[slot] = blueprint<DroneBlueprint>(droneId)
        }

        refreshContents?.invoke()
        if (waitingForInitialInventory) {
            waitingForInitialInventory = false
            setStatus("")
        }
    }

    private inline fun <reified T : Blueprint> syncBlueprintList(target: MutableList<T?>, itemIds: List<String>) {
        target.clear()
        itemIds.mapTo(target) { itemId ->
            if (itemId.isEmpty()) null else blueprint(itemId)
        }
    }

    private fun syncCrew(inventory: CoopMessage.StoreInventoryState) {
        store.crew.clear()
        val itemIds = inventory.offers[StoreOfferKind.CREW].orEmpty()
        itemIds.forEachIndexed { index, itemId ->
            if (itemId.isEmpty()) {
                store.crew += null
                return@forEachIndexed
            }
            val offer = inventory.crewOffers.getOrNull(index)
            val race = blueprint<CrewBlueprint>(offer?.raceBlueprintId ?: itemId)
            if (offer == null || race == null) {
                store.crew += null
                return@forEachIndexed
            }
            store.crew += LivingCrewInfo(game, race, offer.name, offer.colour).apply {
                Skill.entries.forEachIndexed { skillIndex, skill ->
                    skills[skill] = offer.skillProgress.getOrNull(skillIndex) ?: 0f
                }
            }
        }
    }

    private inline fun <reified T : Blueprint> blueprint(itemId: String): T? =
        game.blueprintManager.getOrNull(itemId) as? T

    private fun currentRevision(): Long = max(
        inventory?.revision ?: 0L,
        max(session.resources?.revision ?: 0L, session.snapshot?.revision ?: 0L),
    )
}
