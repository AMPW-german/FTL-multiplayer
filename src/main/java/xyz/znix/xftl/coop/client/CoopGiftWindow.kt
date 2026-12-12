package xyz.znix.xftl.coop.client

import xyz.znix.xftl.Blueprint
import xyz.znix.xftl.Constants
import xyz.znix.xftl.Ship
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.GiftedBlueprint
import xyz.znix.xftl.coop.protocol.LobbySeat
import xyz.znix.xftl.coop.protocol.StoreSaleSlot
import xyz.znix.xftl.f
import xyz.znix.xftl.game.Buttons
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.InfoPanel
import xyz.znix.xftl.game.Resource
import xyz.znix.xftl.game.ShipEquipmentPanel
import xyz.znix.xftl.game.Window
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sys.Input
import kotlin.math.max

class CoopGiftWindow(
    private val game: InGameState,
    private val ship: Ship,
    private val session: CoopClientSession,
    private val setStatus: (String) -> Unit,
    private val close: () -> Unit,
) : Window() {
    override val size: IPoint get() = ConstPoint(587, 423 + equipmentPanel.extraHeight)
    override val windowCentreOffset = ConstPoint(-50, 0)

    private val sellImage = game.getImg("img/storeUI/store_sell_main.png")
    private val closeButtonOutline = game.getImg("img/storeUI/store_close_base.png")
    private val titleFont = game.getFont("HL2", 3f)
    private val sectionFont = game.getFont("HL2", 2f)
    private val smallFont = game.getFont("c&c")
    private val numberFont = game.getFont("num_font")

    private val equipmentPanel = ShipEquipmentPanel(game, ship).apply {
        giftUI = true
        authoritativeSaleHandler = { saleSlot, slot, blueprint ->
            sendEquipmentGift(saleSlot, slot, blueprint)
        }
    }
    private val infoPanel = InfoPanel(game)

    private val resourceAmounts = Resource.entries.associateWith { 0 }.toMutableMap()
    private val recipientButtons = ArrayList<Buttons.BasicButton>()
    private val resourceButtons = ArrayList<Buttons.BasicButton>()
    private var recipientButtonKey = ""
    private var recipientSeatId: Int? = null
    private var pendingActionId: Long? = null
    private var pendingResources = false

    private val closeButton = Buttons.BasicButton(
        game, ConstPoint(466, 472), ConstPoint(103, 32), game.translator["button_close"],
        4, titleFont, 25, this::escapePressed,
    )

    private val sendResourcesButton = object : Buttons.BasicButton(
        game,
        ConstPoint(LEFT_X + 10, RESOURCES_Y + 145),
        ConstPoint(COLUMN_WIDTH - 20, 24),
        "SEND RESOURCES",
        4,
        sectionFont,
        18,
        {},
    ) {
        override val disabled: Boolean
            get() = pendingActionId != null || selectedRecipient() == null || resourceAmounts.values.sum() == 0

        override fun click(button: Int) {
            if (button == Input.MOUSE_LEFT_BUTTON && !disabled)
                sendResourcesGift()
        }
    }

    init {
        buttons += closeButton
        buttons += sendResourcesButton
        for (resource in Resource.entries) {
            resourceButtons += resourceButton(resource, -1)
            resourceButtons += resourceButton(resource, 1)
        }
        buttons += resourceButtons
        updateRecipientButtons()
    }

    private fun recipients() = session.lobby?.seats?.filter { it.seatId != session.seatId }.orEmpty()

    private fun selectedRecipient(): LobbySeat? {
        val recipients = recipients()
        val selected = recipients.firstOrNull { it.seatId == recipientSeatId } ?: recipients.firstOrNull()
        recipientSeatId = selected?.seatId
        return selected
    }

    private fun updateRecipientButtons() {
        val recipients = recipients()
        val key = recipients.joinToString(",") { "${it.seatId}:${it.playerName}" }
        if (key == recipientButtonKey)
            return
        recipientButtonKey = key
        buttons.removeAll(recipientButtons)
        recipientButtons.clear()
        recipients.forEachIndexed { index, seat ->
            val button = object : Buttons.BasicButton(
                game,
                ConstPoint(LEFT_X + 8, RECIPIENT_Y + 24 + index * 22),
                ConstPoint(COLUMN_WIDTH - 16, 20),
                seat.playerName.take(18),
                3,
                smallFont,
                15,
                { recipientSeatId = seat.seatId },
            ) {
                override fun draw(g: Graphics) {
                    super.draw(g)
                    if (seat.seatId == recipientSeatId) {
                        g.colour = Constants.SYS_ENERGY_ACTIVE
                        g.drawRect(pos.x + 1f, pos.y + 1f, size.x - 3f, size.y - 3f)
                    }
                }
            }
            recipientButtons += button
        }
        buttons += recipientButtons
        positionUpdated()
    }

    private fun resourceButton(resource: Resource, direction: Int): Buttons.BasicButton {
        val row = resource.ordinal
        val x = LEFT_X + if (direction < 0) 132 else 195
        val y = RESOURCES_Y + 39 + row * 25
        return object : Buttons.BasicButton(
            game,
            ConstPoint(x, y),
            ConstPoint(23, 20),
            if (direction < 0) "-" else "+",
            3,
            sectionFont,
            16,
            {},
        ) {
            override val disabled: Boolean
                get() {
                    if (pendingActionId != null)
                        return true
                    val amount = resourceAmounts[resource] ?: 0
                    return if (direction < 0) amount <= 0 else amount >= available(resource)
                }

            override fun click(button: Int) {
                if (disabled)
                    return
                val step = when (button) {
                    Input.MOUSE_LEFT_BUTTON -> 1
                    Input.MOUSE_RIGHT_BUTTON -> 10
                    else -> return
                }
                changeAmount(resource, direction * step)
            }
        }
    }

    private fun available(resource: Resource): Int = when (resource) {
        Resource.FUEL -> ship.fuelCount
        Resource.MISSILES -> ship.missilesCount
        Resource.DRONES -> ship.dronesCount
        Resource.SCRAP -> ship.scrap
    }

    private fun changeAmount(resource: Resource, delta: Int) {
        val current = resourceAmounts[resource] ?: 0
        resourceAmounts[resource] = (current + delta).coerceIn(0, available(resource))
    }

    private fun currentRevision(): Long = max(
        session.resources?.revision ?: 0L,
        session.snapshot?.revision ?: 0L,
    )

    private fun sendEquipmentGift(saleSlot: StoreSaleSlot, slot: Int, blueprint: Blueprint) {
        val recipient = selectedRecipient()
        if (recipient == null) {
            setStatus("No other captain can receive the gift")
            return
        }
        if (pendingActionId != null) {
            setStatus("Waiting for the previous gift")
            return
        }
        val actionId = session.client.nextCommandId()
        pendingActionId = actionId
        pendingResources = false
        session.send(
            CoopMessage.FleetGift(
                actionId,
                currentRevision(),
                recipient.seatId,
                0,
                0,
                0,
                0,
                listOf(GiftedBlueprint(saleSlot, slot, blueprint.name)),
                emptyList(),
            ),
        )
        setStatus("Sending ${blueprint.translateTitle(game)} to ${recipient.playerName}...")
    }

    private fun sendResourcesGift() {
        val recipient = selectedRecipient() ?: return
        val actionId = session.client.nextCommandId()
        pendingActionId = actionId
        pendingResources = true
        session.send(
            CoopMessage.FleetGift(
                actionId,
                currentRevision(),
                recipient.seatId,
                resourceAmounts[Resource.FUEL] ?: 0,
                resourceAmounts[Resource.MISSILES] ?: 0,
                resourceAmounts[Resource.DRONES] ?: 0,
                resourceAmounts[Resource.SCRAP] ?: 0,
                emptyList(),
                emptyList(),
            ),
        )
        setStatus("Sending resources to ${recipient.playerName}...")
    }

    private fun processTransactionResults() {
        val actionId = pendingActionId ?: return
        val index = session.storeResults.indexOfFirst { it.actionId == actionId }
        if (index < 0)
            return
        val result = session.storeResults.removeAt(index)
        val resourcesWerePending = pendingResources
        pendingActionId = null
        pendingResources = false
        if (result.accepted) {
            if (resourcesWerePending)
                resourceAmounts.keys.forEach { resourceAmounts[it] = 0 }
            setStatus("Gift sent")
        } else {
            setStatus(failureText(result.reason))
        }
    }

    private fun failureText(reason: String): String = when (reason) {
        "UNSAFE_BEACON" -> "Gifts are only available at a safe beacon"
        "INSUFFICIENT_FUNDS" -> "You no longer have those resources"
        "NO_CAPACITY" -> "The recipient has no room for that equipment"
        "NO_CREW_CAPACITY" -> "The recipient has no room for that crew"
        "STALE_REVISION", "STALE_BLUEPRINT" -> "The fleet changed; try again"
        "BLUEPRINT_NOT_OWNED", "EMPTY_SLOT" -> "That equipment is no longer there"
        "INVALID_RECIPIENT" -> "That captain cannot receive the gift"
        "CAMPAIGN_HOLD" -> "Wait until the current fleet vote is resolved"
        "RECONNECT_HOLD" -> "Wait until the fleet reconnection vote is resolved"
        else -> "Gift rejected: ${reason.lowercase().replace('_', ' ')}"
    }

    override fun draw(g: Graphics) {
        equipmentPanel.drawBackground(sellImage, position)
        drawGiftControls(g)
        equipmentPanel.draw(g)

        closeButtonOutline.draw(closeButton.pos + ConstPoint(-23, -7))
        closeButton.draw(g)
        titleFont.drawStringCentred(position.x + 179f, position.y + 32f, 136f, "GIFT", Constants.JUMP_DISABLED_TEXT)

        equipmentPanel.drawInfoPanel(infoPanel)
        equipmentPanel.drawDrag(g)
    }

    private fun drawGiftControls(g: Graphics) {
        val x = position.x + LEFT_X
        val recipientY = position.y + RECIPIENT_Y
        game.windowRenderer.render(x, recipientY, COLUMN_WIDTH, RECIPIENT_HEIGHT)
        sectionFont.drawString(x + 10f, recipientY + 15f, "RECIPIENT", Constants.JUMP_DISABLED_TEXT)
        if (recipients().isEmpty()) {
            smallFont.drawStringCentred(x.toFloat(), recipientY + 44f, COLUMN_WIDTH.toFloat(), "No other captain", Colour.lightGray)
        }
        recipientButtons.forEach { it.draw(g) }

        val resourcesY = position.y + RESOURCES_Y
        game.windowRenderer.render(x, resourcesY, COLUMN_WIDTH, RESOURCES_HEIGHT)
        sectionFont.drawString(x + 10f, resourcesY + 15f, "RESOURCES", Constants.JUMP_DISABLED_TEXT)
        smallFont.drawStringCentred(x.toFloat(), resourcesY + 28f, COLUMN_WIDTH.toFloat(), "Right-click +/- for 10", Colour.lightGray)
        for (resource in Resource.entries) {
            val rowY = resourcesY + 39 + resource.ordinal * 25
            resource.getIcon(game).draw(x + 12f, rowY + 1f)
            val label = when (resource) {
                Resource.FUEL -> "FUEL"
                Resource.MISSILES -> "MISSILES"
                Resource.DRONES -> "DRONE PARTS"
                Resource.SCRAP -> "SCRAP"
            }
            smallFont.drawString(x + 42f, rowY + 16f, label, Colour.lightGray)
            smallFont.drawString(x + 112f, rowY + 16f, available(resource).toString(), Colour.gray)
            numberFont.drawStringCentred(
                x + 157f,
                rowY + 19f,
                34f,
                (resourceAmounts[resource] ?: 0).toString(),
                Constants.SECTOR_CUTOUT_TEXT,
            )
        }
        resourceButtons.forEach { it.draw(g) }
        sendResourcesButton.draw(g)
    }

    override fun escapePressed() {
        close()
    }

    override fun mouseClick(button: Int, x: Int, y: Int) {
        super.mouseClick(button, x, y)
        equipmentPanel.mouseClick(button, x, y)
    }

    override fun mouseReleased(button: Int, x: Int, y: Int) {
        super.mouseReleased(button, x, y)
        equipmentPanel.mouseReleased(button, x, y)
    }

    override fun updateUI(x: Int, y: Int) {
        for (resource in Resource.entries) {
            val amount = resourceAmounts[resource] ?: 0
            resourceAmounts[resource] = amount.coerceAtMost(available(resource))
        }
        updateRecipientButtons()
        processTransactionResults()
        super.updateUI(x, y)
        equipmentPanel.updateUI(x, y)
    }

    override fun shipModified() {
        super.shipModified()
        equipmentPanel.shipModified()
    }

    override fun positionUpdated() {
        super.positionUpdated()
        equipmentPanel.position = position + ConstPoint(7, 0)
        infoPanel.position = position + ConstPoint(size.x + 13, 32)
        closeButton.windowOffset = position + ConstPoint(0, equipmentPanel.extraHeight)
    }

    companion object {
        private const val LEFT_X = -268
        private const val COLUMN_WIDTH = 250
        private const val RECIPIENT_Y = 34
        private const val RECIPIENT_HEIGHT = 70
        private const val RESOURCES_Y = 222
        private const val RESOURCES_HEIGHT = 174
    }
}
