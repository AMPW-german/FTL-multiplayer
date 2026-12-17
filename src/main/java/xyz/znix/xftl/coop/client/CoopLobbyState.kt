package xyz.znix.xftl.coop.client

import xyz.znix.xftl.Constants
import xyz.znix.xftl.Datafile
import xyz.znix.xftl.SILFontLoader
import xyz.znix.xftl.coop.protocol.CoopDifficulty
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.hangar.SelectShipState
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.sys.InterfaceScale
import xyz.znix.xftl.game.Buttons
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

/** The fleet lobby, built directly on the hangar's stock ship selector. */
class CoopLobbyState(
    datafile: Datafile,
    private val main: MainGame,
    val session: CoopClientSession,
) : SelectShipState(datafile, main) {
    private var lastHullSent = currentBlueprint.name
    private var transfer = false
    private var notice = ""
    private var copyNoticeSeconds = 0f
    private var confirmingLeave = false
    private var leaveInProgress = false
    private val inviteFont = SILFontLoader(fontHL2).apply { scale = 2f }

    init {
        startGameButton.onDifficultySelected = { difficulty ->
            if (session.lobby?.ownerSeatId == session.seatId)
                session.send(CoopMessage.SetDifficulty(CoopDifficulty.valueOf(difficulty.name)))
        }
        session.lobby?.seats?.firstOrNull { it.seatId == session.seatId }?.let { seat ->
            ships.firstOrNull { it.name == seat.shipBlueprintId }?.let { selectShip(it.real) }
            lastHullSent = seat.shipBlueprintId
        }
    }

    override fun shutdown() {
        if (!transfer)
            session.client.close()
        super.shutdown()
    }

    override fun update(container: GameContainer, delta: Float) {
        super.update(container, delta)
        copyNoticeSeconds = (copyNoticeSeconds - delta).coerceAtLeast(0f)
        session.update()
        session.rememberReconnect(main.profile)
        if (currentBlueprint.name != lastHullSent) {
            lastHullSent = currentBlueprint.name
            session.send(CoopMessage.SelectHull(lastHullSent))
        }
        session.lastError?.let { notice = "${it.code}: ${it.detail}" }
        session.leaveResult?.let { result ->
            session.leaveResult = null
            if (result.accepted) {
                session.clearReconnect(main.profile)
                session.client.close()
                main.switchToMainMenu()
                return
            }
            leaveInProgress = false
            notice = "Leave failed: ${result.reason}"
        }
        session.sessionEnded?.let {
            session.sessionEnded = null
            session.clearReconnect(main.profile)
            session.client.close()
            main.switchToMainMenu()
            return
        }
        if (session.client.phase == CoopClient.Phase.FAILED) {
            session.clearReconnect(main.profile)
            main.switchToMainMenu()
            return
        }
        if (session.gameStarted) {
            transfer = true
            session.gameStarted = false
            main.setCurrentState(CoopBattleState(main, main.gameContent, session))
        }
    }

    override fun render(rawContainer: GameContainer, g: Graphics) {
        val lobby = session.lobby
        val local = lobby?.seats?.firstOrNull { it.seatId == session.seatId }
        startGameButton.textOverride = when {
            lobby == null -> "WAITING"
            lobby.ownerSeatId == session.seatId -> "START FLEET"
            local?.ready == true -> "UNREADY"
            else -> "READY"
        }
        val connectedGuests = lobby?.seats?.filter { it.connected && it.seatId != lobby.ownerSeatId } ?: emptyList()
        startGameButton.startEnabled = when {
            lobby == null -> false
            lobby.ownerSeatId != session.seatId -> true
            else -> connectedGuests.isNotEmpty() && connectedGuests.all { it.ready }
        }
        startGameButton.difficultyEnabled = lobby?.ownerSeatId == session.seatId
        lobby?.let { startGameButton.selected = Difficulty.valueOf(it.difficulty.name) }
        super.render(rawContainer, g)
        val uiScale = InterfaceScale.effectiveScale(rawContainer, main.profile.uiScale)
        val uiContainer = InterfaceScale.container(rawContainer, uiScale)
        InterfaceScale.drawScaled(rawContainer, uiScale) {
            drawLobby(uiContainer, g)
            if (confirmingLeave)
                drawLeaveConfirmation(uiContainer, g)
        }
    }

    private fun drawLobby(container: GameContainer, g: Graphics) {
        val lobby = session.lobby
        val panelWidth = 260
        val panelHeight = 112
        val x = 20
        val firstY = 150
        for (seatIndex in 0 until 3) {
            val y = firstY + seatIndex * (panelHeight + 10)
            windowRenderer.render(x, y, panelWidth, panelHeight)
            val seat = lobby?.seats?.firstOrNull { it.seatId == seatIndex + 1 }
            if (seat == null) {
                font.drawStringCentred(x.toFloat(), y + 42f, panelWidth.toFloat(), "EMPTY SEAT", Colour.gray)
                fontHL2.drawStringCentred(x.toFloat(), y + 70f, panelWidth.toFloat(), "Waiting for captain", Colour.lightGray)
                continue
            }
            val title = buildString {
                append(seat.playerName)
                if (seat.seatId == session.seatId) append(" (YOU)")
                if (lobby?.ownerSeatId == seat.seatId) append(" [OWNER]")
            }
            fontHL2.drawStringCentred(x.toFloat(), y + 22f, panelWidth.toFloat(), title,
                if (seat.connected) Colour.white else Colour.gray)
            drawSeatShip(seat.shipBlueprintId, x, y + 28, panelWidth, 60)
            font.drawStringCentred(x.toFloat(), y + 98f, panelWidth.toFloat(),
                if (seat.ready) "READY" else if (seat.connected) "NOT READY" else "DISCONNECTED",
                if (seat.ready) Colour.green else Colour.lightGray)
        }
        drawInvite(container, g)
        if (notice.isNotBlank())
            font.drawStringCentred(0f, container.height - 4f, container.width.toFloat(), notice, Colour.red)
        lobby?.let {
            val connectedGuests = it.seats.filter { seat -> seat.connected && seat.seatId != it.ownerSeatId }
            if (it.ownerSeatId == session.seatId && !startGameButton.startEnabled) {
                val reason = when {
                    connectedGuests.isEmpty() -> "Waiting for another captain"
                    else -> "Guests must ready up"
                }
                font.drawString((container.width - 360).toFloat(), container.height - 38f, reason, Colour.lightGray)
            }
        }
    }

    private fun leaveConfirmationPanel(container: GameContainer): IntArray {
        val width = 430
        val height = 150
        return intArrayOf((container.width - width) / 2, (container.height - height) / 2, width, height)
    }

    private fun drawLeaveConfirmation(container: GameContainer, g: Graphics) {
        val (x, y, w, h) = leaveConfirmationPanel(container)
        g.colour = Colour(0, 0, 0, 180)
        g.fillRect(0, 0, container.width, container.height)
        windowRenderer.render(x, y, w, h)
        inviteFont.drawStringCentred(x.toFloat(), y + 34f, w.toFloat(), "LEAVE FLEET?", Colour.white)
        val isOwner = session.lobby?.ownerSeatId == session.seatId
        fontHL2.drawStringCentred(x.toFloat(), y + 66f, w.toFloat(), "Leave this multiplayer lobby?", Colour.lightGray)
        fontHL2.drawStringCentred(
            x.toFloat(), y + 86f, w.toFloat(),
            if (isOwner) "Every other captain will be disconnected." else "Your seat will be released.",
            Colour.lightGray,
        )
        drawLeaveButton(g, x + 65, y + 105, "YES")
        drawLeaveButton(g, x + w - 165, y + 105, "NO")
    }

    private fun drawLeaveButton(g: Graphics, x: Int, y: Int, text: String) {
        val hover = mousePos.x in x until x + 100 && mousePos.y in y until y + 30
        g.colour = if (hover) Constants.UI_BUTTON_HOVER else Constants.SECTOR_CUTOUT_TEXT
        Buttons.drawRounded(g, x, y, 100, 30, 4)
        fontHL2.drawStringCentred(x.toFloat(), y + 22f, 100f, text, Constants.JUMP_DISABLED_TEXT)
    }

    private fun hit(mx: Int, my: Int, x: Int, y: Int, w: Int, h: Int = 30) = mx in x until x + w && my in y until y + h

    private fun drawSeatShip(shipBlueprintId: String, x: Int, y: Int, width: Int, height: Int) {
        val ship = ships.firstOrNull { it.name == shipBlueprintId }
        val image = ship?.let {
            getImgOrNull("img/customizeUI/xftl_ach_ship_${it.img}.png")
                ?: getImgOrNull("img/customizeUI/miniship_${it.img}.png")
        }
        if (image == null) {
            font.drawStringCentred(x.toFloat(), y + height / 2f + 4f, width.toFloat(), shipBlueprintId, Colour.lightGray)
            return
        }
        val scale = minOf(width.toFloat() / image.width, height.toFloat() / image.height)
        val drawWidth = image.width * scale
        val drawHeight = image.height * scale
        image.draw(x + (width - drawWidth) / 2f, y + (height - drawHeight) / 2f, drawWidth, drawHeight)
    }

    private fun invitePanel(container: GameContainer): IntArray {
        val panelWidth = 310
        return intArrayOf(container.width - panelWidth - 14, 104, panelWidth, 62)
    }

    private fun drawInvite(container: GameContainer, g: Graphics) {
        val invite = session.inviteCode ?: return
        val (x, y, panelWidth, panelHeight) = invitePanel(container)
        windowRenderer.render(x, y, panelWidth, panelHeight)
        inviteFont.drawString(x + 16f, y + 40f, "ROOM ID: $invite", Colour.white)
        val buttonWidth = 64
        val buttonX = x + panelWidth - buttonWidth - 12
        val buttonY = y + 15
        val hovering = mousePos.x in buttonX until buttonX + buttonWidth && mousePos.y in buttonY until buttonY + 32
        g.colour = if (hovering) Constants.UI_BUTTON_HOVER else Constants.SECTOR_CUTOUT_TEXT
        Buttons.drawRounded(g, buttonX, buttonY, buttonWidth, 32, 4)
        font.drawStringCentred(buttonX.toFloat(), buttonY + 22f, buttonWidth.toFloat(),
            if (copyNoticeSeconds > 0f) "COPIED" else "COPY", Constants.JUMP_DISABLED_TEXT)
    }

    private fun copyInvite() {
        val invite = session.inviteCode ?: return
        try {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(invite), null)
            copyNoticeSeconds = 2f
        } catch (_: Exception) {
            notice = "Clipboard is unavailable"
        }
    }

    private fun uiScale(): Float = InterfaceScale.effectiveScale(main.gameContainer, main.profile.uiScale)

    private fun interfaceContainer(): xyz.znix.xftl.sys.GameContainer =
        InterfaceScale.container(main.gameContainer, uiScale())

    private fun uiCoordinate(value: Int): Int = InterfaceScale.coordinate(value, uiScale())

    override fun mouseClicked(button: Int, x: Int, y: Int, clickCount: Int) {
        val uiX = uiCoordinate(x)
        val uiY = uiCoordinate(y)
        if (confirmingLeave) {
            if (button != Input.MOUSE_LEFT_BUTTON)
                return
            val (panelX, panelY, panelWidth) = leaveConfirmationPanel(interfaceContainer())
            if (hit(uiX, uiY, panelX + 65, panelY + 105, 100)) {
                confirmingLeave = false
                leaveInProgress = true
                notice = "Leaving lobby..."
                session.send(CoopMessage.LeaveGame)
            } else if (hit(uiX, uiY, panelX + panelWidth - 165, panelY + 105, 100)) {
                confirmingLeave = false
            }
            return
        }
        if (leaveInProgress)
            return
        val invite = session.inviteCode
        val (panelX, panelY, panelWidth) = invitePanel(interfaceContainer())
        val buttonWidth = 64
        val buttonX = panelX + panelWidth - buttonWidth - 12
        if (invite != null && button == Input.MOUSE_LEFT_BUTTON &&
            uiX in buttonX until buttonX + buttonWidth && uiY in panelY + 15 until panelY + 47
        ) {
            copyInvite()
            return
        }
        super.mouseClicked(button, x, y, clickCount)
    }

    override fun startGame(selected: Difficulty) {
        val lobby = session.lobby ?: return
        if (lobby.ownerSeatId == session.seatId) {
            session.send(CoopMessage.StartLobby)
        } else {
            val ready = lobby.seats.firstOrNull { it.seatId == session.seatId }?.ready == true
            session.send(CoopMessage.SetReady(!ready))
        }
    }

    override fun keyReleased(key: Int, c: Char) {
        if (key == Input.KEY_ESCAPE) {
            if (confirmingLeave) {
                confirmingLeave = false
                return
            }
            if (leaveInProgress)
                return
            if (!shipListVisible && !isShipEdited) {
                confirmingLeave = true
                return
            }
        }
        if (confirmingLeave)
            return
        super.keyReleased(key, c)
    }
}
