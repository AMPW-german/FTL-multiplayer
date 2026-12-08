package xyz.znix.xftl.coop.client

import xyz.znix.xftl.Constants
import xyz.znix.xftl.Ship
import xyz.znix.xftl.coop.protocol.CoopCommandKind
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.SnapshotCrew
import xyz.znix.xftl.coop.protocol.SnapshotDoor
import xyz.znix.xftl.coop.protocol.SnapshotShip
import xyz.znix.xftl.crew.CrewBlueprint
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.game.Buttons
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.VanillaHotkeys
import xyz.znix.xftl.layout.Door
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.RoomPoint
import xyz.znix.xftl.systems.MainSystem
import xyz.znix.xftl.systems.Shields
import xyz.znix.xftl.systems.SelectedTarget
import xyz.znix.xftl.weapons.IRoomTargetingWeapon
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import kotlin.math.max

/**
 * Server-authoritative co-op battle. The stock single-player scene renders the
 * focused hull, its player UI, hostile target windows, environment and menus;
 * the ships inside it are projection objects corrected from server snapshots.
 */
class CoopBattleState(
    private val main: MainGame,
    private val content: InGameState.GameContent,
    private val session: CoopClientSession,
) : MainGame.GameState() {
    private val scene = InGameState.forMainMenu(main, content, content.blueprintManager.defaultPlayerShip)
    private val font = scene.getFont("HL2", 2f)
    private val smallFont = scene.getFont("c&c")
    private val eventFont = scene.getFont("JustinFont11Bold")
    private val projections = LinkedHashMap<Long, ProjectionShip>()
    private var focusedShipId: Long? = null
    private var installedFleetSignature = ""
    private var selectedWeapon = 0
    private var tradeOpen = false
    private var tradeRecipient = 0
    private var tradeScrap = 0
    private var status = ""
    private data class PendingCommand(
        val encounterId: Long,
        val entityId: Long,
        val kind: CoopCommandKind,
        val value: Long,
        val retries: Int = 0,
    )
    private val pendingCommands = ArrayDeque<PendingCommand>()
    private var commandInFlight = false
    private var inFlightCommand: PendingCommand? = null
    private var commandRevision: Long? = null
    private var mouseX = 0
    private var mouseY = 0
    private var alliedViewRotation = 0

    init {
        scene.shipUI.coopCrewStationHandler = ::handleCrewStationsClicked
    }

    override fun shutdown() {
        session.client.close()
    }

    override fun update(container: GameContainer, delta: Float) {
        mouseX = container.input.mouseX
        mouseY = container.input.mouseY
        scene.updateCoopPresentationClock(delta)
        session.update()
        session.rememberReconnect(main.profile)
        val snapshot = session.snapshot ?: return
        val navigationBallot = session.ballot?.takeIf {
            it.kind == xyz.znix.xftl.coop.protocol.CampaignBallotKind.NAVIGATION && it.resolvedChoiceId == null
        }
        if (navigationBallot != null && session.event?.presentation?.open != true) {
            snapshot.campaignMap?.let { map ->
                scene.shipUI.updateCoopJumpMap(map, navigationBallot) { choiceId ->
                    session.ballot?.takeIf { it.ballotId == navigationBallot.ballotId }?.let {
                        session.send(CoopMessage.CampaignVote(it.ballotId, it.revision, choiceId))
                    }
                }
            }
        }
        if (session.event?.presentation?.open == true ||
            (session.ballot?.kind == xyz.znix.xftl.coop.protocol.CampaignBallotKind.NAVIGATION &&
                session.ballot?.resolvedChoiceId != null)
        ) {
            scene.shipUI.closeCoopJumpMap()
        }

        val seen = HashSet<Long>()
        val bestSensors = snapshot.ships.filter { it.ally }
            .flatMap { it.systems }
            .filter { it.name == "sensors" }
            .maxOfOrNull { it.selectedPower } ?: 0
        val presentationFrozen = session.pause?.tacticalPaused == true ||
                session.pause?.reconnectHold == true ||
                session.event?.presentation?.open == true
        for (shipSnapshot in snapshot.ships) {
            seen += shipSnapshot.id
            val projection = projections.getOrPut(shipSnapshot.id) { ProjectionShip(shipSnapshot) }
            projection.sync(shipSnapshot, shipSnapshot.ally || bestSensors >= 2)
            if (!presentationFrozen)
                projection.update(delta)
        }
        projections.keys.removeIf { it !in seen }
        resolveCrewOwnership()
        applyFleetResources()
        applyWeaponSnapshots()

        if (focusedShipId !in projections.keys) {
            focusedShipId = snapshot.ships.firstOrNull { it.ownerSeatId == session.seatId }?.id
                ?: snapshot.ships.firstOrNull { it.ally }?.id
        }
        installFleetIfNeeded()

        // Keep the stock buttons/weapon boxes animating, but never run the
        // local simulation: the server is authoritative.
        scene.shipUI.updateAlways(delta)
        val pos = playerShipPosition()
        scene.shipUI.updateUI(mouseX, mouseY, ConstPoint(pos[0], pos[1]))
        session.commandResults.removeFirstOrNull()?.let {
            commandInFlight = false
            commandRevision = it.revision
            val completed = inFlightCommand
            inFlightCommand = null
            if (!it.accepted && it.reason == "STALE_REVISION" && completed?.retries == 0) {
                pendingCommands.addFirst(completed.copy(retries = 1))
                status = "Resyncing order"
            } else {
                status = if (it.accepted) "Order ${it.reason.lowercase()}" else "Order rejected: ${it.reason}"
            }
        }
        flushPendingCommand(snapshot)
    }

    private fun applyFleetResources() {
        val resources = session.resources ?: return
        for (seatResources in resources.seats) {
            val projection = projections.values.firstOrNull { it.snapshot.ownerSeatId == seatResources.seatId } ?: continue
            projection.ship.fuelCount = seatResources.fuel
            projection.ship.missilesCount = seatResources.missiles
            projection.ship.dronesCount = seatResources.droneParts
            projection.ship.scrap = seatResources.scrap
        }
    }

    private fun findRoomByEntity(entityId: Long): Room? {
        for (projection in projections.values) {
            val snapshotRoom = projection.snapshot.rooms.firstOrNull { it.id == entityId } ?: continue
            return projection.ship.rooms.firstOrNull { it.id == snapshotRoom.localRoomId }
        }
        return null
    }

    private fun applyWeaponSnapshots() {
        for (projection in projections.values) {
            for (weaponSnapshot in projection.snapshot.weapons) {
                val weapon = projection.ship.hardpoints.getOrNull(weaponSnapshot.slot)?.weapon ?: continue
                weapon.setCoopProjectionState(weaponSnapshot.powered, weaponSnapshot.chargeProgress)
                val weapons = projection.ship.weaponsFor(weapon) ?: continue
                val current = weapons.selectedTargets.getTarget(weaponSnapshot.slot)
                val targetRoomId = weaponSnapshot.targetRoomId
                if (targetRoomId == null) {
                    if (current != null)
                        weapons.selectedTargets.unTarget(weaponSnapshot.slot)
                    continue
                }
                val targetRoom = findRoomByEntity(targetRoomId) ?: continue
                if ((current as? SelectedTarget.RoomAim)?.room !== targetRoom) {
                    weapons.selectedTargets.unTarget(weaponSnapshot.slot)
                    if (weapon is IRoomTargetingWeapon)
                        weapons.selectedTargets.targetRoom(weaponSnapshot.slot, targetRoom, weaponSnapshot.autofire)
                }
                weapons.selectedTargets.getTarget(weaponSnapshot.slot)?.autofire = weaponSnapshot.autofire
            }
        }
    }

    private fun resolveCrewOwnership() {
        for (projection in projections.values) {
            for ((crewId, member) in projection.crew) {
                val snapshot = projection.snapshot.crew.firstOrNull { it.id == crewId } ?: continue
                member.ownerShip = projections[snapshot.ownerShipId]?.ship
            }
            projection.ship.updateCoopProjectionCrewSides()
            projection.ship.updateCoopProjectionCrewSlots()
        }
        scene.updatePlayerCrew()
    }

    private fun installFleetIfNeeded() {
        val snapshot = session.snapshot ?: return
        val focused = focusedShipId?.let { projections[it] } ?: return
        val hostileIds = snapshot.ships.filter { it.hostile }.map { it.id }
        val signature = "${snapshot.encounterId}:$focusedShipId:${hostileIds.joinToString(",")}"
        if (signature == installedFleetSignature && scene.player == focused.ship)
            return
        scene.installCoopProjectionPlayer(focused.ship)
        scene.shipUI.setCoopJumpMapOpener(::openCoopNavigationMap)
        scene.shipUI.coopCrewStationHandler = ::handleCrewStationsClicked
        scene.clearCoopProjectionOpponents()
        for (shipSnapshot in snapshot.ships.filter { it.hostile }) {
            val projection = projections[shipSnapshot.id] ?: continue
            scene.addCoopProjectionOpponent(projection.ship, true, false, null)
        }
        scene.finishCoopProjectionOpponents()
        installedFleetSignature = signature
    }

    private fun openCoopNavigationMap() {
        val snapshot = session.snapshot ?: return
        val map = snapshot.campaignMap ?: return
        val ballot = session.ballot?.takeIf {
            it.kind == xyz.znix.xftl.coop.protocol.CampaignBallotKind.NAVIGATION &&
                it.resolvedChoiceId == null
        }
        scene.shipUI.openCoopJumpMap(map, ballot) { choiceId ->
            session.ballot?.takeIf { it.ballotId == ballot?.ballotId }?.let {
                session.send(CoopMessage.CampaignVote(it.ballotId, it.revision, choiceId))
            }
        }
    }

    override fun render(container: GameContainer, g: Graphics) {
        val snapshot = session.snapshot
        if (snapshot == null) {
            g.clear(Colour.black)
            font.drawStringCentred(0f, container.height / 2f, container.width.toFloat(), "WAITING FOR FLEET STATE", Colour.white)
            return
        }

        // The complete stock single-player battle scene and UI.
        scene.render(container, g)

        drawTopCoopButtons(g)
        drawAlliedPanels(g, container)
        drawEventAndBallots(container)
        if (tradeOpen) drawTrade(container, g)
        drawPauseAndReconnectStatus(container, g)
        if (status.isNotBlank())
            font.drawStringCentred(0f, (container.height - 8).toFloat(), container.width.toFloat(), status, Colour.white)
    }

    private fun drawTopCoopButtons(g: Graphics) {
        // Next to the stock jump button (x=531): additive, compact and out of
        // the way of the existing ship/options buttons.
        drawButton(g, 220, 34, 44, "<", true)
        drawButton(g, 272, 34, 44, ">", true)
        drawButton(g, 430, 34, 90, "TRADE", true)
        drawButton(g, 332, 34, 90, "VIEW ${main.profile.coopFleetPlacement}", true)
    }

    private data class AlliedPanel(val projection: ProjectionShip, val x: Int, val y: Int, val w: Int, val h: Int)

    private fun alliedPanels(container: GameContainer): List<AlliedPanel> {
        val snapshot = session.snapshot ?: return emptyList()
        val allies = snapshot.ships.filter { it.ally && it.id != focusedShipId }
        val placement = CoopFleetPlacement.valueOf(main.profile.coopFleetPlacement)
        val result = ArrayList<AlliedPanel>()
        val w = 270
        val h = 210
        allies.forEachIndexed { index, shipSnapshot ->
            val projection = projections[shipSnapshot.id] ?: return@forEachIndexed
            val x = when (placement) {
                CoopFleetPlacement.LEFT -> 12
                CoopFleetPlacement.RIGHT -> 505
                else -> 220 + index * (w + 10)
            }
            val y = when (placement) {
                CoopFleetPlacement.TOP -> 68
                CoopFleetPlacement.BOTTOM -> container.height - h - 205
                else -> 78 + index * (h + 10)
            }
            result += AlliedPanel(projection, x, y, w, h)
        }
        return result
    }

    private fun drawAlliedPanels(g: Graphics, container: GameContainer) {
        for (panel in alliedPanels(container)) {
            val ship = panel.projection
            g.colour = Colour(0f, 0f, 0f, 0.58f)
            g.fillRect(panel.x, panel.y, panel.w, panel.h)
            g.colour = Constants.SHIP_BOX_ALLY
            g.drawRect(panel.x, panel.y, panel.w - 1, panel.h - 1)
            smallFont.drawStringCentred(panel.x.toFloat(), panel.y + 17f, panel.w.toFloat(), seatName(ship), Constants.SHIP_BOX_TEXT_ALLY)
            val rotatedWidth = if (alliedViewRotation % 2 == 0) ship.width else ship.height
            val rotatedHeight = if (alliedViewRotation % 2 == 0) ship.height else ship.width
            val scale = minOf(
                (panel.w - 30f) / max(rotatedWidth, 1),
                (panel.h - 62f) / max(rotatedHeight, 1),
                0.72f,
            )
            val centreX = panel.x + panel.w / 2f
            val centreY = panel.y + 34f + (panel.h - 62f) / 2f
            drawShip(g, ship, centreX, centreY, scale)
            drawButton(g, panel.x + panel.w - 82, panel.y + 5, 72, "ENLARGE", true)
            drawHull(g, ship, panel.x + 10, panel.y + panel.h - 20, panel.w - 20)
        }
    }

    private fun drawShip(g: Graphics, projection: ProjectionShip, centreX: Float, centreY: Float, scale: Float) {
        g.pushTransform()
        g.translate(centreX, centreY)
        g.rotate(0f, 0f, alliedViewRotation * 90f)
        g.scale(scale, scale)
        if (CoopFleetFacing.valueOf(main.profile.coopFleetFacing) == CoopFleetFacing.LEFT) {
            g.scale(-1f, 1f)
        }
        g.translate(-projection.width / 2f, -projection.height / 2f)
        projection.ship.render(g, true, null)
        g.popTransform()
    }

    private fun seatName(ship: ProjectionShip): String {
        val seat = ship.snapshot.ownerSeatId ?: return "ALLY"
        val captain = session.lobby?.seats?.firstOrNull { it.seatId == seat }?.playerName ?: "Seat $seat"
        return if (seat == session.seatId) "$captain (YOU)" else captain
    }

    private fun drawHull(g: Graphics, ship: ProjectionShip, x: Int, y: Int, width: Int) {
        val fraction = (ship.snapshot.hull / ship.snapshot.maxHull).coerceIn(0f, 1f)
        g.colour = Colour(0f, 0f, 0f, 0.7f)
        g.fillRect(x, y, width, 10)
        g.colour = if (fraction < 0.3f) Colour.red else Colour.green
        g.fillRect(x, y, (width * fraction).toInt(), 10)
        g.colour = Colour.white
        g.drawRect(x, y, width - 1, 9)
    }

    private fun drawEventAndBallots(container: GameContainer) {
        val event = session.event?.presentation?.takeIf { it.open }
        if (event != null)
            drawEvent(container, event)
    }

    private data class EventOptionLayout(
        val choice: xyz.znix.xftl.coop.protocol.EventChoicePresentation,
        val index: Int,
        val baseline: Int,
        val bottom: Int,
        val rewardBaseline: Int,
        val rewardLines: List<String>,
        val voters: List<String>,
    )

    private data class EventLayout(
        val x: Int,
        val y: Int,
        val w: Int,
        val h: Int,
        val textLines: List<String>,
        val eventRewardBaseline: Int,
        val eventRewardLines: List<String>,
        val options: List<EventOptionLayout>,
    )

    private fun layoutEvent(container: GameContainer, event: xyz.znix.xftl.coop.protocol.CampaignEventPresentation): EventLayout {
        // Match DialogueWindow's vanilla geometry: a 602px window, text at
        // x+18/y+35, numbered text options rather than menu-style buttons.
        val w = 602
        val textXOffset = 18
        val maxWidth = w - textXOffset - 25
        val text = event.text + event.extraText
        val textLines = eventFont.wrapString(text, maxWidth)
        val textLastBaseline = 35 + (textLines.size - 1).coerceAtLeast(0) * 20
        var cursor = textLastBaseline + 45
        val eventRewardLines = event.rewards?.let(::formatEventRewards)
            ?.takeIf { it.isNotEmpty() }
            ?.let { smallFont.wrapString("Event effects: $it", maxWidth) }
            .orEmpty()
        val eventRewardBaseline = cursor
        if (eventRewardLines.isNotEmpty())
            cursor += eventRewardLines.size * 15 + 8
        val votes = session.ballot?.takeIf { it.kind.name == "EVENT" }?.votes ?: emptyMap()
        val options = event.choices.mapIndexed { index, choice ->
            val lines = eventFont.wrapString("${index + 1}. ${choice.text}", maxWidth)
            val baseline = cursor + 15
            val choiceBottom = baseline + (lines.size - 1) * 20
            val rewardLines = formatEventRewards(choice.rewards)
                .takeIf { it.isNotEmpty() }
                ?.let { smallFont.wrapString("Get: $it", maxWidth) }
                .orEmpty()
            val rewardBaseline = choiceBottom + 15
            val voters = votes.filterValues { it == choice.choiceId }.keys
                .mapNotNull { seat -> session.lobby?.seats?.firstOrNull { it.seatId == seat }?.playerName }
            cursor = if (rewardLines.isEmpty()) choiceBottom + 17
            else rewardBaseline + (rewardLines.size - 1) * 15 + 17
            EventOptionLayout(choice, index, baseline, cursor, rewardBaseline, rewardLines, voters)
        }
        val h = max(377, cursor - 35 + 10 + 35)
        val x = (container.width - w) / 2
        val y = (container.height - h) / 2
        val positionedOptions = options.map { it.copy(baseline = it.baseline + y, bottom = it.bottom + y) }
        return EventLayout(
            x, y, w, h, textLines, eventRewardBaseline + y,
            eventRewardLines, positionedOptions,
        )
    }

    private fun formatEventRewards(reward: xyz.znix.xftl.coop.protocol.EventRewardSummary): String =
        buildList {
            if (reward.fuel != 0) add("${reward.fuel} fuel")
            if (reward.missiles != 0) add("${reward.missiles} missiles")
            if (reward.droneParts != 0) add("${reward.droneParts} drone parts")
            if (reward.scrap != 0) add("${reward.scrap} scrap")
            if (reward.itemBlueprintIds.isNotEmpty())
                add("items: ${reward.itemBlueprintIds.joinToString { it.substringAfterLast('.').replace('_', ' ').lowercase() }}")
            if (reward.crew.isNotEmpty()) add("crew: ${reward.crew.joinToString { it.name }}")
            if (reward.lostCrewNames.isNotEmpty()) add("lost: ${reward.lostCrewNames.joinToString()}")
            if (reward.intruders.isNotEmpty()) add("intruders: ${reward.intruders.joinToString { it.name }}")
            reward.damage.forEach { damage ->
                val effects = listOfNotNull(
                    if (damage.fire) "fire" else null,
                    if (damage.breach) "breach" else null,
                )
                add("${damage.amount} damage${damage.system?.let { " to $it" } ?: ""}" +
                    if (effects.isEmpty()) "" else " (${effects.joinToString()})")
            }
            reward.upgrades.forEach { add("${it.amount} ${it.system} upgrade") }
            if (reward.pursuitChange != 0) {
                val description = if (reward.pursuitChange > 0) "fleet advances" else "fleet delayed"
                add("$description ${kotlin.math.abs(reward.pursuitChange)}")
            }
        }.joinToString(", ")

    private fun drawEvent(container: GameContainer, event: xyz.znix.xftl.coop.protocol.CampaignEventPresentation) {
        val layout = layoutEvent(container, event)
        scene.windowRenderer.render(layout.x, layout.y, layout.w, layout.h)
        smallFont.drawStringLeftAligned(
            (layout.x + layout.w - 18).toFloat(),
            layout.y + 18f,
            "FLEET PAUSED FOR VOTE",
            Colour.lightGray,
        )
        val textX = layout.x + 18f
        layout.textLines.forEachIndexed { index, line ->
            eventFont.drawString(textX, (layout.y + 35 + index * 20).toFloat(), line, Colour.white)
        }
        layout.eventRewardLines.forEachIndexed { index, line ->
            smallFont.drawString(textX, (layout.eventRewardBaseline + index * 15).toFloat(), line, Colour.lightGray)
        }
        for (option in layout.options) {
            val lines = eventFont.wrapString("${option.index + 1}. ${option.choice.text}", layout.w - 43)
            val hovered = mouseX in layout.x + 18 until layout.x + layout.w - 25 &&
                mouseY in option.baseline - 11 until option.bottom
            val colour = when {
                !option.choice.enabled -> Constants.TEXT_OPTION_DISABLED
                hovered -> Constants.TEXT_OPTION_HOVER
                option.choice.blue -> Constants.TEXT_OPTION_BLUE
                else -> Colour.white
            }
            lines.forEachIndexed { lineIndex, line ->
                eventFont.drawString(textX, (option.baseline + lineIndex * 20).toFloat(), line, colour)
            }
            option.rewardLines.forEachIndexed { lineIndex, line ->
                smallFont.drawString(textX, (option.rewardBaseline + lineIndex * 15).toFloat(), line, Colour.lightGray)
            }
            if (option.voters.isNotEmpty()) {
                val label = "Voted: ${option.voters.joinToString(", ")}"
                smallFont.drawStringLeftAligned((layout.x + layout.w - 28).toFloat(), option.baseline + 4f, label.take(52), Colour.lightGray)
            }
        }
    }

    private fun reconnectPanel(container: GameContainer): IntArray {
        val voting = session.reconnectVote?.takeIf { !it.resolved } != null
        val width = 430
        val height = if (voting) 165 else 105
        return intArrayOf((container.width - width) / 2, 105, width, height)
    }

    private fun drawPauseAndReconnectStatus(container: GameContainer, g: Graphics) {
        val pause = session.pause
        if (pause?.reconnectHold == true) {
            val (x, y, w, h) = reconnectPanel(container)
            scene.windowRenderer.render(x, y, w, h)
            font.drawStringCentred(x.toFloat(), y + 28f, w.toFloat(), "CONNECTION HOLD", Colour.white)
            val disconnected = session.lobby?.seats?.filter { !it.connected }?.map { it.playerName } ?: emptyList()
            val waiting = if (disconnected.isEmpty()) "Waiting for a captain to reconnect" else
                "Waiting for ${disconnected.joinToString(", ")} to reconnect"
            smallFont.drawStringCentred(x.toFloat(), y + 52f, w.toFloat(), waiting.take(72), Colour.lightGray)
            val vote = session.reconnectVote?.takeIf { !it.resolved }
            if (vote != null) {
                smallFont.drawStringCentred(x.toFloat(), y + 76f, w.toFloat(),
                    "Reconnect expired. Resume without them, or end the session?", Colour.lightGray)
                drawButton(g, x + 45, y + 95, 150, "RESUME (${vote.resumeVotes})", session.seatId in vote.eligibleSeatIds)
                drawButton(g, x + w - 195, y + 95, 150, "END (${vote.endVotes})", session.seatId in vote.eligibleSeatIds)
                smallFont.drawStringCentred(x.toFloat(), y + 143f, w.toFloat(),
                    "${vote.eligibleSeatIds.size} connected captain(s) may vote", Colour.lightGray)
            }
            return
        }
        val eventPaused = session.event?.presentation?.open == true
        if (!eventPaused && pause?.tacticalPaused != true)
            return

        val pauseImg = scene.getImg("img/Text_pause2.png")
        val imgY = container.height - 193 - scene.shipUI.weaponBoxStackHeight
        val imgX = container.width / 2 - pauseImg.width / 2
        pauseImg.draw(imgX, imgY)
        val ownerName = pause?.ownerSeatId?.let { ownerId ->
            session.lobby?.seats?.firstOrNull { it.seatId == ownerId }?.playerName
        }
        val text = when {
            eventPaused -> "PAUSED - EVENT VOTE"
            pause?.ownerSeatId == session.seatId -> {
            val pauseKey = scene.getButtonNameForHotkey(VanillaHotkeys.PAUSE, "<unbound>")
            "PAUSED - Press ESC or $pauseKey to resume"
            }
            else -> "PAUSED BY ${ownerName ?: "another captain"}"
        }
        smallFont.drawStringCentred(
            container.width / 2f, (imgY + 64).toFloat(), 0f,
            text, Constants.PAUSE_TEXT_COLOUR,
        )
    }

    private fun drawTrade(container: GameContainer, g: Graphics) {
        val w = 390
        val h = 210
        val x = (container.width - w) / 2
        val y = 100
        scene.windowRenderer.render(x, y, w, h)
        font.drawStringCentred(x.toFloat(), y + 28f, w.toFloat(), "PLAYER TRADE", Colour.white)
        val recipients = session.lobby?.seats?.filter { it.seatId != session.seatId } ?: emptyList()
        if (recipients.isEmpty()) {
            smallFont.drawStringCentred(x.toFloat(), y + 80f, w.toFloat(), "No other captain is connected", Colour.lightGray)
            return
        }
        tradeRecipient = recipients.getOrElse(tradeRecipient.coerceIn(0, recipients.lastIndex)) { recipients.first() }.seatId
        val recipient = recipients.first { it.seatId == tradeRecipient }
        drawButton(g, x + 40, y + 55, 130, "TO: ${recipient.playerName.take(10)}", true)
        drawButton(g, x + 220, y + 55, 110, "SCRAP $tradeScrap", true)
        drawButton(g, x + 40, y + 105, 130, "SEND GIFT", tradeScrap > 0)
        drawButton(g, x + 220, y + 105, 110, "CLOSE", true)
        smallFont.drawStringCentred(x.toFloat(), y + 165f, w.toFloat(), "Click scrap to add 10, right-click to subtract 10.", Colour.lightGray)
    }

    private fun drawButton(g: Graphics, x: Int, y: Int, w: Int, text: String, enabled: Boolean) {
        val hover = enabled && mouseX in x until x + w && mouseY in y until y + 28
        g.colour = if (hover) Constants.UI_BUTTON_HOVER else Constants.SECTOR_CUTOUT_TEXT
        Buttons.drawRounded(g, x, y, w, 28, 4)
        smallFont.drawStringCentred(x.toFloat(), y + 19f, w.toFloat(), text, if (enabled) Constants.JUMP_DISABLED_TEXT else Colour.gray)
    }

    override fun mousePressed(button: Int, x: Int, y: Int) {
        if (button != Input.MOUSE_LEFT_BUTTON && button != Input.MOUSE_RIGHT_BUTTON) return
        if (hit(x, y, 430, 34, 90)) {
            tradeOpen = !tradeOpen
            return
        }
        if (hit(x, y, 220, 34, 44)) {
            rotateAlliedViews(-1)
            return
        }
        if (hit(x, y, 272, 34, 44)) {
            rotateAlliedViews(1)
            return
        }
        if (hit(x, y, 332, 34, 90)) {
            main.profile.coopFleetPlacement = CoopFleetPlacement.valueOf(main.profile.coopFleetPlacement).next().name
            return
        }
        if (handleOverlayClick(button, x, y)) return
        if (handleAlliedPanelClick(x, y)) return

        // Jump/store/pause are fleet-level actions in co-op. The ship button
        // is personal management, so let the stock UI open it for the focused
        // ship when it is our own.
        if (y in 20..75 && x >= 632) {
            val shipManagementButton = x in 632 until 692
            val focused = projections[focusedShipId]
            if (!shipManagementButton) {
                status = "Fleet actions are controlled by the co-op server"
                return
            }
            if (focused == null || !ownsFocusedShip(focused)) {
                status = "Focus your own ship to manage it"
                return
            }
        }

        if (processStockTargetClick(button, x, y)) return
        val focused = projections[focusedShipId]
        if ((focused == null || !ownsFocusedShip(focused)) && scene.shipUI.clickJumpButton(button, x, y))
            return
        if (button == Input.MOUSE_RIGHT_BUTTON && handleCoopCrewMove(x, y)) return
        delegateStockMouseDown(button, x, y)
    }

    override fun mouseReleased(button: Int, x: Int, y: Int) {
        val focused = projections[focusedShipId] ?: return
        if (!ownsFocusedShip(focused)) return
        val before = captureControlState(focused)
        val pos = playerShipPosition()
        scene.shipUI.mouseUp(button, x, y, ConstPoint(pos[0], pos[1]))
        sendControlChanges(focused, before)
    }

    private data class ControlState(
        val systems: Map<Long, Int>,
        val systemLevels: Map<Long, Int>,
        val weapons: Map<Int, Boolean>,
        val doors: Map<Long, Boolean>,
        val reactorPower: Int,
        val scrap: Int,
    )

    private fun ownsFocusedShip(projection: ProjectionShip): Boolean =
        projection.snapshot.ownerSeatId == session.seatId

    private fun handleCrewStationsClicked(save: Boolean) {
        val focused = projections[focusedShipId] ?: return
        if (!ownsFocusedShip(focused)) return
        val snap = session.snapshot ?: return
        val kind = if (save) CoopCommandKind.SAVE_CREW_POSITIONS else CoopCommandKind.RETURN_CREW_POSITIONS
        queueCommand(snap, 0L, kind, 0L)
        status = if (save) "Save stations order pending" else "Return to stations order pending"
    }

    private fun captureControlState(projection: ProjectionShip): ControlState {
        val systems = projection.ship.systems.filterIsInstance<MainSystem>().mapIndexedNotNull { index, system ->
            projection.snapshot.systems.getOrNull(index)?.id?.to(system.powerSelected)
        }.toMap()
        val systemLevels = projection.ship.systems.filterIsInstance<MainSystem>().mapIndexedNotNull { index, system ->
            projection.snapshot.systems.getOrNull(index)?.id?.to(system.energyLevels)
        }.toMap()
        val weapons = projection.ship.hardpoints.mapIndexedNotNull { index, hardpoint ->
            hardpoint.weapon?.let { index to it.isPowered }
        }.toMap()
        val doors = projection.snapshot.doors.mapNotNull { snapshotDoor ->
            val door = projection.localDoor(snapshotDoor) ?: return@mapNotNull null
            if (door.group.first() !== door)
                return@mapNotNull null
            snapshotDoor.id to door.isSetOpen
        }.toMap()
        return ControlState(systems, systemLevels, weapons, doors, projection.ship.purchasedReactorPower, projection.ship.scrap)
    }

    private fun sendControlChanges(projection: ProjectionShip, before: ControlState) {
        if (!ownsFocusedShip(projection)) return
        val snap = session.snapshot ?: return
        var upgradeTouched = false
        projection.ship.systems.filterIsInstance<MainSystem>().forEachIndexed { index, system ->
            val entityId = projection.snapshot.systems.getOrNull(index)?.id ?: return@forEachIndexed
            val beforeLevel = before.systemLevels[entityId] ?: return@forEachIndexed
            if (system.energyLevels != beforeLevel) {
                if (system.energyLevels == beforeLevel + 1) {
                    queueCommand(snap, entityId, CoopCommandKind.UPGRADE_SYSTEM, system.energyLevels.toLong())
                    status = "System upgrade order pending"
                }
                system.energyLevels = beforeLevel
                upgradeTouched = true
            }
        }
        if (projection.ship.purchasedReactorPower != before.reactorPower) {
            if (projection.ship.purchasedReactorPower == before.reactorPower + 1) {
                queueCommand(snap, 0L, CoopCommandKind.UPGRADE_REACTOR, 1L)
                status = "Reactor upgrade order pending"
            }
            projection.ship.purchasedReactorPower = before.reactorPower
            upgradeTouched = true
        }
        if (upgradeTouched)
            projection.ship.scrap = before.scrap
        for ((entityId, beforeOpen) in before.doors) {
            val snapshotDoor = projection.snapshot.doors.firstOrNull { it.id == entityId } ?: continue
            val door = projection.localDoor(snapshotDoor) ?: continue
            if (door.isSetOpen != beforeOpen) {
                queueCommand(snap, entityId, CoopCommandKind.SET_DOOR_OPEN, if (door.isSetOpen) 1L else 0L)
                status = "Door order pending"
            }
        }
        projection.ship.systems.filterIsInstance<MainSystem>().forEachIndexed { index, system ->
            val entityId = projection.snapshot.systems.getOrNull(index)?.id ?: return@forEachIndexed
            if (before.systems[entityId] != system.powerSelected) {
                queueCommand(snap, entityId, CoopCommandKind.SET_SYSTEM_POWER, system.powerSelected.toLong())
                status = "Power order pending"
            }
        }
        projection.ship.hardpoints.forEachIndexed { index, hardpoint ->
            val weapon = hardpoint.weapon ?: return@forEachIndexed
            if (before.weapons[index] != weapon.isPowered) {
                queueCommand(snap, index.toLong(), CoopCommandKind.SET_WEAPON_POWER, if (weapon.isPowered) 1L else 0L)
                status = "Weapon power order pending"
            }
        }
    }

    private fun queueCommand(
        snapshot: CoopMessage.BattleSnapshot,
        entityId: Long,
        kind: CoopCommandKind,
        value: Long,
    ) {
        pendingCommands.addLast(PendingCommand(snapshot.encounterId, entityId, kind, value))
    }

    private fun flushPendingCommand(snapshot: CoopMessage.BattleSnapshot) {
        if (commandInFlight)
            return
        while (pendingCommands.isNotEmpty()) {
            val pending = pendingCommands.removeFirst()
            if (pending.encounterId != snapshot.encounterId)
                continue
            val expectedRevision = maxOf(snapshot.revision, commandRevision ?: snapshot.revision)
            session.send(
                CoopMessage.Command(
                    session.client.nextCommandId(), pending.encounterId, pending.entityId,
                    expectedRevision, pending.kind, pending.value,
                ),
            )
            inFlightCommand = pending
            commandInFlight = true
            return
        }
    }

    private fun delegateStockMouseDown(button: Int, x: Int, y: Int) {
        val focused = projections[focusedShipId] ?: return
        if (!ownsFocusedShip(focused)) return
        val before = captureControlState(focused)
        val pos = playerShipPosition()
        val shift = main.gameContainer.input.isKeyDown(Input.KEY_LSHIFT) || main.gameContainer.input.isKeyDown(Input.KEY_RSHIFT)
        scene.shipUI.mouseClick(button, x, y, ConstPoint(pos[0], pos[1]), shift)
        sendControlChanges(focused, before)
    }

    private fun roomAt(ship: Ship, shipX: Int, shipY: Int, x: Int, y: Int): Room? {
        val localX = x - shipX
        val localY = y - shipY
        return ship.rooms.firstOrNull { room ->
            localX >= room.offsetX && localY >= room.offsetY &&
                localX < room.offsetX + room.width * 35 && localY < room.offsetY + room.height * 35
        }
    }

    private fun roomEntity(projection: ProjectionShip, room: Room): Long? =
        projection.snapshot.rooms.firstOrNull { it.localRoomId == room.id }?.id

    private fun processStockTargetClick(button: Int, x: Int, y: Int): Boolean {
        val listener = scene.clickEvent ?: return false
        if (button == Input.MOUSE_RIGHT_BUTTON) {
            scene.clickEvent = null
            return true
        }
        if (button != Input.MOUSE_LEFT_BUTTON) return false

        val playerPos = playerShipPosition()
        var room = roomAt(scene.player, playerPos[0], playerPos[1], x, y)
        var roomProjection = projections.values.firstOrNull { it.ship == scene.player }
        if (room == null) {
            for (opponent in scene.opponents) {
                val pos = opponent.ui.shipPos
                val opponentRoom = roomAt(opponent.ship, pos.x, pos.y, x, y)
                if (opponentRoom != null) {
                    room = opponentRoom
                    roomProjection = projections.values.firstOrNull { it.ship == opponent.ship }
                    break
                }
            }
        }
        val targetRoom = room ?: return false
        val projection = roomProjection ?: return false
        if (!listener.canTargetRoom(targetRoom)) return false

        val weaponIndex = scene.shipUI.coopTargetingWeapon
        val roomEntityId = roomEntity(projection, targetRoom)
        val snap = session.snapshot
        if (weaponIndex != null && roomEntityId != null && snap != null && targetRoom.ship != scene.player) {
            queueCommand(snap, weaponIndex.toLong(), CoopCommandKind.TARGET_ENEMY, roomEntityId)
            status = "Weapon target order pending"
        }
        listener.roomClicked(targetRoom, main.gameContainer)
        scene.clickEvent = null
        return true
    }

    private fun handleCoopCrewMove(x: Int, y: Int): Boolean {
        val focused = projections[focusedShipId] ?: return false
        val pos = playerShipPosition()
        val room = roomAt(focused.ship, pos[0], pos[1], x, y) ?: return false
        if (!ownsFocusedShip(focused)) return true
        val snap = session.snapshot ?: return true
        val roomEntityId = roomEntity(focused, room) ?: return true
        var sent = false
        for (member in scene.shipUI.coopSelectedCrew) {
            val crewId = focused.crew.entries.firstOrNull { it.value == member }?.key ?: continue
            if ((member as? LivingCrew)?.ownerShip !== focused.ship) continue
            queueCommand(snap, crewId, CoopCommandKind.MOVE_CREW, roomEntityId)
            sent = true
        }
        if (sent) status = "Move order pending"
        return true
    }

    private fun handleReconnectVoteClick(button: Int, x: Int, y: Int, container: GameContainer): Boolean {
        if (button != Input.MOUSE_LEFT_BUTTON) return false
        if (session.pause?.reconnectHold != true) return false
        val vote = session.reconnectVote?.takeIf { !it.resolved } ?: return false
        if (session.seatId !in vote.eligibleSeatIds) return false
        val (panelX, panelY, panelW) = reconnectPanel(container)
        if (hit(x, y, panelX + 45, panelY + 95, 150, 28)) {
            session.send(CoopMessage.ReconnectVote(true))
            return true
        }
        if (hit(x, y, panelX + panelW - 195, panelY + 95, 150, 28)) {
            session.send(CoopMessage.ReconnectVote(false))
            return true
        }
        return false
    }

    private fun handleOverlayClick(button: Int, x: Int, y: Int): Boolean {
        val container = main.gameContainer
        if (handleReconnectVoteClick(button, x, y, container)) return true
        val event = session.event?.presentation?.takeIf { it.open }
        if (event != null) {
            val layout = layoutEvent(container, event)
            for (option in layout.options) {
                val inX = x in layout.x + 18 until layout.x + layout.w - 25
                val inY = y in option.baseline - 11 until option.bottom
                if (option.choice.enabled && inX && inY) {
                    val ballot = session.ballot
                    if (ballot != null)
                        session.send(CoopMessage.CampaignVote(ballot.ballotId, ballot.revision, option.choice.choiceId))
                    return true
                }
            }
        }
        if (tradeOpen) {
            val bx = (container.width - 390) / 2
            val by = 100
            if (hit(x, y, bx + 40, by + 55, 130, 28)) {
                tradeRecipient++
                return true
            }
            if (hit(x, y, bx + 220, by + 55, 110, 28)) {
                tradeScrap = (tradeScrap + if (button == Input.MOUSE_RIGHT_BUTTON) -10 else 10).coerceAtLeast(0)
                return true
            }
            if (hit(x, y, bx + 220, by + 105, 110, 28)) {
                tradeOpen = false
                return true
            }
            if (hit(x, y, bx + 40, by + 105, 130, 28) && tradeScrap > 0) {
                val revision = session.resources?.revision ?: session.snapshot?.revision ?: 0
                session.send(CoopMessage.FleetGift(session.client.nextCommandId(), revision, tradeRecipient, 0, 0, 0, tradeScrap, emptyList(), emptyList()))
                tradeScrap = 0
                return true
            }
        }
        return false
    }

    private fun handleAlliedPanelClick(x: Int, y: Int): Boolean {
        for (panel in alliedPanels(main.gameContainer)) {
            if (hit(x, y, panel.x + panel.w - 82, panel.y + 5, 72, 28)) {
                focusedShipId = panel.projection.snapshot.id
                installedFleetSignature = ""
                return true
            }
        }
        return false
    }

    private fun rotateFocusedPlayer(direction: Int) {
        val snapshot = session.snapshot ?: return
        val allies = snapshot.ships.filter { it.ally }.map { it.id }
        if (allies.isEmpty()) return
        val current = allies.indexOf(focusedShipId).takeIf { it >= 0 } ?: 0
        focusedShipId = allies[(current + direction + allies.size) % allies.size]
        installedFleetSignature = ""
        val seat = projections[focusedShipId]?.snapshot?.ownerSeatId
        val name = session.lobby?.seats?.firstOrNull { it.seatId == seat }?.playerName
        status = if (name == null) "Focused allied ship" else "Focused $name"
    }

    private fun rotateAlliedViews(direction: Int) {
        alliedViewRotation = (alliedViewRotation + direction + 4) % 4
        status = "Other ship views: ${alliedViewRotation * 90} deg"
    }

    override fun keyPressed(key: Int, c: Char) {
        if (key == pauseKeyCode()) {
            toggleTacticalPause()
            return
        }
        if (key == Input.KEY_TAB) {
            val reverse = main.gameContainer.input.isKeyDown(Input.KEY_LSHIFT) || main.gameContainer.input.isKeyDown(Input.KEY_RSHIFT)
            rotateFocusedPlayer(if (reverse) -1 else 1)
            return
        }
        if (key == Input.KEY_ESCAPE) {
            if (tradeOpen) {
                tradeOpen = false
            } else {
                toggleTacticalPause()
            }
            return
        }
        if (c == '+' || c == '=') adjustPower(1)
        if (c == '-') adjustPower(-1)
        if (c in '1'..'8') {
            selectedWeapon = c - '1'
            val focused = projections[focusedShipId]
            if (focused != null && ownsFocusedShip(focused)) {
                val before = captureControlState(focused)
                val shift = main.gameContainer.input.isKeyDown(Input.KEY_LSHIFT) || main.gameContainer.input.isKeyDown(Input.KEY_RSHIFT)
                scene.shipUI.weaponHotkeyPressed(selectedWeapon, shift)
                sendControlChanges(focused, before)
            }
        }
    }

    private fun pauseKeyCode(): Int? {
        val hotkey = scene.hotkeyManager.byID[VanillaHotkeys.PAUSE] ?: return null
        return scene.reverseHotkeyBindings[hotkey]?.keyID
    }

    private fun toggleTacticalPause() {
        val pause = session.pause
        if (pause?.reconnectHold == true) {
            status = "A disconnected captain is holding the session"
            return
        }
        if (pause?.tacticalPaused != true) {
            session.send(CoopMessage.RequestPause)
            return
        }
        if (pause.ownerSeatId == session.seatId) {
            session.send(CoopMessage.ReleasePause)
            return
        }
        val owner = session.lobby?.seats?.firstOrNull { it.seatId == pause.ownerSeatId }
        if (owner?.connected == false) {
            session.send(CoopMessage.PauseVote(true))
        } else {
            status = "Only ${owner?.playerName ?: "the pause owner"} can resume"
        }
    }

    private fun adjustPower(delta: Int) {
        val focused = projections[focusedShipId] ?: return
        val shipPos = playerShipPosition()
        val localX = mouseX - shipPos[0]
        val localY = mouseY - shipPos[1]
        val systemSnapshot = focused.snapshot.systems.firstOrNull { system ->
            val room = focused.ship.systems.firstOrNull { it.codename == system.name }?.room
            room != null && localX >= room.offsetX && localY >= room.offsetY &&
                localX < room.offsetX + room.width * 35 && localY < room.offsetY + room.height * 35
        } ?: return
        val level = (systemSnapshot.selectedPower + delta).coerceIn(0, systemSnapshot.maximumPower)
        val snap = session.snapshot ?: return
        queueCommand(snap, systemSnapshot.id, CoopCommandKind.SET_SYSTEM_POWER, level.toLong())
        status = "Power order pending"
    }

    private fun playerShipPosition(): IntArray {
        val edges = scene.playerSpaceScreen
        return intArrayOf(-edges[0], -edges[1])
    }

    private fun hit(mx: Int, my: Int, x: Int, y: Int, w: Int, h: Int = 28) = mx in x until x + w && my in y until y + h

    private inner class ProjectionShip(initial: SnapshotShip) {
        val blueprint = content.blueprintManager.getShip(initial.blueprintId)
        val ship = Ship(blueprint, scene, null, null, null)
        var snapshot: SnapshotShip = initial
            private set
        val crew = LinkedHashMap<Long, LivingCrew>()
        val width: Int
        val height: Int

        init {
            ship.loadDefaultContents()
            ship.crew.clear()
            val minX = ship.rooms.minOf { it.offsetX }
            val minY = ship.rooms.minOf { it.offsetY }
            val maxX = ship.rooms.maxOf { it.offsetX + it.width * 35 }
            val maxY = ship.rooms.maxOf { it.offsetY + it.height * 35 }
            width = max(maxX - minX, ship.hullImage.width)
            height = max(maxY - minY, ship.hullImage.height)
        }

        fun sync(next: SnapshotShip, interiorVisible: Boolean) {
            snapshot = next
            ship.health = next.hull.toInt()
            ship.ftlChargeProgress = next.ftlChargeProgress.coerceIn(0f, 1f)
            ship.coopFtlReadyOverride = next.ftlReady
            ship.coopCanChargeFtlOverride = next.canChargeFtl
            ship.purchasedReactorPower = next.reactorPower
            ship.updateAvailablePower()
            val snapshotRooms = next.rooms.associateBy { it.localRoomId }
            ship.rooms.forEach { room ->
                room.setCoopProjectionVision(interiorVisible)
                snapshotRooms[room.id]?.let { room.oxygen = it.oxygen }
            }
            ship.updateCoopProjectionOxygen()
            for (doorSnapshot in next.doors) {
                val door = localDoor(doorSnapshot) ?: continue
                if (door.isSetOpen != doorSnapshot.open)
                    door.open = doorSnapshot.open
            }
            val systems = ship.systems.filterIsInstance<MainSystem>()
            next.systems.forEachIndexed { index, systemSnapshot ->
                val system = systems.getOrNull(index) ?: return@forEachIndexed
                if (system.codename == systemSnapshot.name) {
                    system.energyLevels = systemSnapshot.maximumPower
                    system.setCoopProjectionPower(systemSnapshot.selectedPower)
                    (system as? Shields)?.setCoopProjectionState(
                        systemSnapshot.activeShieldLayers ?: 0,
                        systemSnapshot.shieldRechargeTimer ?: 0f,
                    )
                }
            }
            // Recalculate the reserve after installing the authoritative
            // distribution, so the stock reactor meter matches it.
            ship.updateAvailablePower()
            val seen = HashSet<Long>()
            for (crewSnapshot in next.crew) {
                seen += crewSnapshot.id
                val room = ship.rooms.firstOrNull { it.id == crewSnapshot.roomId } ?: continue
                val existing = crew[crewSnapshot.id]
                val member = existing ?: spawnCrew(crewSnapshot, room).also { crew[crewSnapshot.id] = it }
                member.health = crewSnapshot.health
                val targetRoom = crewSnapshot.targetRoomId?.let { targetId ->
                    ship.rooms.firstOrNull { it.id == targetId }
                }
                val target = targetRoom?.let { RoomPoint(it, crewSnapshot.targetX, crewSnapshot.targetY) }
                member.setCoopProjectionState(
                    room, crewSnapshot.pixelX, crewSnapshot.pixelY, target,
                    forcePosition = existing == null,
                )
            }
            crew.entries.removeIf { (id, member) ->
                val remove = id !in seen
                if (remove) member.removeFromShip()
                remove
            }
        }

        fun localDoor(snapshot: SnapshotDoor): Door? = ship.doors.firstOrNull { door ->
            door.position.x == snapshot.x && door.position.y == snapshot.y &&
                door.isVertical == snapshot.vertical &&
                door.left?.id == snapshot.leftLocalRoomId &&
                door.right?.id == snapshot.rightLocalRoomId
        }

        private fun spawnCrew(snapshot: SnapshotCrew, room: Room): LivingCrew {
            val race = content.blueprintManager.getOrNull(snapshot.race) as? CrewBlueprint
                ?: content.blueprintManager.get("human") as CrewBlueprint
            val info = LivingCrewInfo(scene, race, snapshot.name, 0)
            return ship.addCrewMember(info, false, false, room).apply { isCoopProjection = true }
        }

        fun update(dt: Float) {
            ship.doors.forEach { it.clearCoopProjectionOpenDemand() }
            crew.values.forEach { it.updateCoopProjection(dt) }
        }
    }
}
