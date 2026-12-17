package xyz.znix.xftl.coop.client

import xyz.znix.xftl.BuildInfo
import xyz.znix.xftl.Constants
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.coop.protocol.DEFAULT_COOP_PING_RGB
import xyz.znix.xftl.game.Buttons
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.sys.InterfaceScale
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor

internal enum class CoopJoinTarget {
    LOBBY_INVITE,
    SEAT_RECLAIM,
}

internal fun coopJoinTarget(roomId: String): CoopJoinTarget? {
    val trimmed = roomId.trim()
    if (!trimmed.matches(Regex("[A-Za-z0-9-]{1,64}")))
        return null
    return if (trimmed.uppercase().matches(Regex("[0-9A-F]{8}")))
        CoopJoinTarget.LOBBY_INVITE
    else
        CoopJoinTarget.SEAT_RECLAIM
}

/** Server/captain setup screen reached from the main menu. */
class CoopSetupState(
    private val main: MainGame,
    private val scene: InGameState,
) : MainGame.GameState() {
    private val font = scene.getFont("HL2", 2f)
    private val titleFont = scene.getFont("HL2", 4f)
    private val smallFont = scene.getFont("c&c")
    private val buttonFont = scene.getFont("HL2", 1f)
    private var client: CoopClient? = null
    private var session: CoopClientSession? = null
    private var status = "Enter the server details. Use only a trusted LAN or VPN server."
    private var transferClient = false
    private var pendingConnectAction: (() -> Unit)? = null
    private var connectActionInFlight = false
    private var mouseX = 0
    private var mouseY = 0
    private var backspaceHeldSeconds = 0f
    private var nextBackspaceRepeatSeconds = BACKSPACE_REPEAT_DELAY_SECONDS
    private val hostField = Field("Server", main.profile.coopServerAddress)
    private val portField = Field("Port", main.profile.coopServerPort.toString())
    private val inviteField = Field("Room ID", "")
    private val fields = listOf(hostField, portField, inviteField)
    private var focused = 0

    init {
        System.getenv("XFTL_COOP_PLAYER_NAME")?.takeUnless { it.isBlank() }?.let {
            main.profile.coopPlayerName = it
        }
        System.getenv("XFTL_COOP_PING_COLOUR")?.let { parseCoopPingHex(it) }?.let {
            main.profile.coopPingColour = formatCoopPingHex(it)
        }
    }

    override fun shutdown() {
        if (!transferClient) client?.close()
    }

    override fun update(container: GameContainer, delta: Float) {
        val uiScale = InterfaceScale.effectiveScale(container, main.profile.uiScale)
        mouseX = InterfaceScale.coordinate(container.input.mouseX, uiScale)
        mouseY = InterfaceScale.coordinate(container.input.mouseY, uiScale)
        updateContinuousBackspace(container.input, delta)
        val activeSession = session ?: return
        activeSession.update()
        if (client?.phase == CoopClient.Phase.CONNECTED) {
            pendingConnectAction?.let { action ->
                pendingConnectAction = null
                action()
            }
        }
        if (activeSession.gameStarted && activeSession.lobby != null) {
            transferClient = true
            activeSession.gameStarted = false
            main.setCurrentState(CoopBattleState(main, main.gameContent, activeSession))
            return
        }
        if (activeSession.gameId != null && activeSession.lobby != null) {
            transferClient = true
            main.setCurrentState(CoopLobbyState(main.datafile, main, activeSession))
            return
        }
        activeSession.lastError?.let {
            connectActionInFlight = false
            status = "${it.code}: ${it.detail}"
        }
        client?.let {
            if (it.phase == CoopClient.Phase.FAILED)
                status = "Connection failed: ${it.failure ?: "unknown error"}"
        }
    }

    override fun render(rawContainer: GameContainer, g: Graphics) {
        val uiScale = InterfaceScale.effectiveScale(rawContainer, main.profile.uiScale)
        val container = InterfaceScale.container(rawContainer, uiScale)
        InterfaceScale.drawScaled(rawContainer, uiScale) {
            g.clear(Colour.black)
            val width = 620
            val height = 420
            val x = (container.width - width) / 2
            val y = (container.height - height) / 2
            scene.windowRenderer.render(x, y, width, height)
            titleFont.drawStringCentred(x.toFloat(), y + 42f, width.toFloat(), "MULTIPLAYER", Colour.white)
            smallFont.drawString(x + 34f, y + 68f, "Trusted LAN/VPN only. Use a room ID to join, or a game/save ID to reclaim your captain.", Colour.lightGray)
            smallFont.drawString(x + 34f, y + 84f, "There is no public matchmaking.", Colour.lightGray)
            fields.forEachIndexed { index, field -> field.draw(g, x + 50, y + 105 + index * 48, index == focused) }
            val busy = client?.phase == CoopClient.Phase.CONNECTING || connectActionInFlight
            drawButton(g, x + 50, y + 300, 150, "CREATE FLEET", !busy)
            drawButton(g, x + 220, y + 300, 150, "JOIN BY ID", !busy)
            drawButton(g, x + 50, y + 355, 100, "BACK", true)
            drawButton(g, x + 390, y + 355, 170, "VIEW: ${main.profile.coopFleetPlacement}/${main.profile.coopFleetFacing}", true)
            val phaseText = when {
                activeSessionError() != null -> status
                client?.phase == CoopClient.Phase.CONNECTING -> "Connecting / checking game version..."
                client?.phase == CoopClient.Phase.CONNECTED -> status
                else -> status
            }
            val colour = if (client?.phase == CoopClient.Phase.FAILED) Colour.red else Colour.white
            if (font.getWidth(phaseText) > width - 60) {
                smallFont.drawStringCentred(x.toFloat(), y + 280f, width.toFloat(), phaseText.take(95), colour)
            } else {
                font.drawStringCentred(x.toFloat(), y + 280f, width.toFloat(), phaseText, colour)
            }
        }
    }

    private fun activeSessionError() = session?.lastError

    private fun drawButton(g: Graphics, x: Int, y: Int, w: Int, text: String, enabled: Boolean) {
        val hover = enabled && mouseX in x until x + w && mouseY in y until y + 30
        g.colour = if (hover) Constants.UI_BUTTON_HOVER else Constants.SECTOR_CUTOUT_TEXT
        Buttons.drawRounded(g, x, y, w, 30, 4)
        val colour = if (enabled) Constants.JUMP_DISABLED_TEXT else Colour.gray
        val baseline = (30f - (buttonFont.baselineToTop + buttonFont.trueBaselineOffset) * buttonFont.scale) / 2f +
            buttonFont.baselineToTop * buttonFont.scale
        buttonFont.drawStringCentred(x.toFloat(), y + baseline, w.toFloat(), text, colour)
    }

    override fun mousePressed(button: Int, x: Int, y: Int) {
        if (button != Input.MOUSE_LEFT_BUTTON) return
        val uiScale = InterfaceScale.effectiveScale(main.gameContainer, main.profile.uiScale)
        val container = InterfaceScale.container(main.gameContainer, uiScale)
        val uiX = InterfaceScale.coordinate(x, uiScale)
        val uiY = InterfaceScale.coordinate(y, uiScale)
        val bx = (container.width - 620) / 2
        val by = (container.height - 420) / 2
        val clickedField = fields.withIndex().firstOrNull { (index, field) ->
            field.contains(uiX, uiY, bx + 50, by + 105 + index * 48)
        }?.index
        if (clickedField != null) focused = clickedField
        val busy = client?.phase == CoopClient.Phase.CONNECTING || connectActionInFlight
        if (hit(uiX, uiY, bx + 50, by + 300, 150) && !busy) connect(true)
        else if (hit(uiX, uiY, bx + 220, by + 300, 150) && !busy) connect(false)
        else if (hit(uiX, uiY, bx + 50, by + 355, 100)) main.switchToMainMenu()
        else if (hit(uiX, uiY, bx + 390, by + 355, 170)) cycleLayout()
    }

    private fun hit(mx: Int, my: Int, x: Int, y: Int, w: Int, h: Int = 30) = mx in x until x + w && my in y until y + h

    private fun connect(create: Boolean) {
        val roomId = inviteField.text.trim()
        if (!create && roomId.isBlank()) {
            status = "Enter the room or save ID first"
            return
        }
        val target = if (create) null else coopJoinTarget(roomId)
        if (!create && target == null) {
            status = "The room or save ID may contain letters, digits and dashes"
            return
        }
        startConnection()
        connectActionInFlight = true
        val name = main.profile.coopPlayerName.trim().ifBlank { "Captain" }
        val colourRgb = parseCoopPingHex(main.profile.coopPingColour) ?: DEFAULT_COOP_PING_RGB
        pendingConnectAction = {
            when {
                create -> session!!.send(CoopMessage.CreateLobby(name, colourRgb))
                target == CoopJoinTarget.LOBBY_INVITE -> session!!.send(CoopMessage.JoinLobby(normalizeInvite(roomId)!!, name, colourRgb))
                else -> session!!.send(CoopMessage.RestoreSeatClaim(roomId, name, colourRgb))
            }
            status = when {
                create -> "Creating fleet..."
                target == CoopJoinTarget.LOBBY_INVITE -> "Joining fleet..."
                else -> "Reclaiming captain..."
            }
        }
    }

    private fun startConnection() {
        saveFields()
        val fingerprint = CoopGameplayFingerprint.calculate(main.datafile, true)
        client?.close()
        pendingConnectAction = null
        connectActionInFlight = false
        val newClient = CoopClient(hostField.text.trim(), portField.text.toIntOrNull() ?: 3035, BuildInfo.version, fingerprint)
        client = newClient
        session = CoopClientSession(newClient)
        newClient.start()
        status = "Connecting / checking game version..."
    }

    private fun normalizeInvite(raw: String): String? =
        raw.trim().uppercase().takeIf { it.matches(Regex("[0-9A-F]{8}")) }

    private fun extractJoinId(raw: String): String? {
        Regex("[0-9A-Fa-f]{8}(?:-[0-9A-Fa-f]{4}){3}-[0-9A-Fa-f]{12}").find(raw)?.let { return it.value }
        Regex("[0-9A-Fa-f]{8}").find(raw)?.let { return it.value.uppercase() }
        return Regex("[A-Za-z0-9-]{1,64}").findAll(raw).maxByOrNull { it.value.length }?.value
    }

    private fun pasteJoinId() {
        try {
            val clipboard = Toolkit.getDefaultToolkit().systemClipboard
            val text = clipboard.getData(DataFlavor.stringFlavor) as? String ?: return
            val id = extractJoinId(text)
            if (id != null) {
                inviteField.text = id
                status = "Room or save ID pasted"
            } else {
                status = "Clipboard does not contain a room or save ID"
            }
        } catch (_: Exception) {
            status = "Clipboard is unavailable"
        }
    }

    private fun saveFields() {
        main.profile.coopServerAddress = hostField.text.trim()
        main.profile.coopServerPort = portField.text.toIntOrNull() ?: 3035
        val roomId = inviteField.text.trim()
        if (roomId.isNotEmpty() && normalizeInvite(roomId) == null)
            main.profile.coopContinuationGameId = roomId
    }

    private fun cycleLayout() {
        val placement = CoopFleetPlacement.valueOf(main.profile.coopFleetPlacement).next()
        if (placement == CoopFleetPlacement.LEFT)
            main.profile.coopFleetFacing = CoopFleetFacing.valueOf(main.profile.coopFleetFacing).next().name
        main.profile.coopFleetPlacement = placement.name
    }

    private fun updateContinuousBackspace(input: Input, delta: Float) {
        val active = fields[focused] === inviteField &&
            input.isKeyDown(Input.KEY_BACK) &&
            inviteField.text.isNotEmpty()
        if (!active) {
            backspaceHeldSeconds = 0f
            nextBackspaceRepeatSeconds = BACKSPACE_REPEAT_DELAY_SECONDS
            return
        }
        backspaceHeldSeconds += delta
        while (backspaceHeldSeconds >= nextBackspaceRepeatSeconds && inviteField.text.isNotEmpty()) {
            inviteField.text = inviteField.text.dropLast(1)
            nextBackspaceRepeatSeconds += BACKSPACE_REPEAT_INTERVAL_SECONDS
        }
    }

    override fun keyPressed(key: Int, c: Char) {
        if (key == Input.KEY_ESCAPE) {
            main.switchToMainMenu()
            return
        }
        if (key == Input.KEY_TAB) {
            focused = (focused + 1) % fields.size
            return
        }
        if (key == Input.KEY_V && (main.gameContainer.input.isKeyDown(Input.KEY_LCTRL) || main.gameContainer.input.isKeyDown(Input.KEY_RCTRL))) {
            pasteJoinId()
            return
        }
        fields[focused].key(key, c)
    }

    private companion object {
        const val BACKSPACE_REPEAT_DELAY_SECONDS = 0.4f
        const val BACKSPACE_REPEAT_INTERVAL_SECONDS = 0.03f
    }

    private inner class Field(val label: String, var text: String) {
        fun draw(g: Graphics, x: Int, y: Int, focused: Boolean) {
            font.drawString(x + 3f, y + 20f, label, Colour.white)
            g.colour = if (focused) Constants.UI_BUTTON_HOVER else Constants.SECTOR_CUTOUT_TEXT
            Buttons.drawRounded(g, x + 115, y, 380, 28, 3)
            var shown = text + if (focused) "_" else ""
            while (shown.length > 1 && font.getWidth(shown) > 360)
                shown = shown.drop(1)
            font.drawString(x + 123f, y + 21f, shown, Constants.JUMP_DISABLED_TEXT)
        }
        fun contains(mx: Int, my: Int, x: Int, y: Int) = mx in x + 115 until x + 495 && my in y until y + 28
        fun key(key: Int, c: Char) {
            when (key) {
                Input.KEY_BACK -> if (text.isNotEmpty()) text = text.dropLast(1)
                Input.KEY_DELETE -> text = ""
                else -> if (!c.isISOControl() && c != '\u0000' && text.length < 64) text += c
            }
        }
    }
}
