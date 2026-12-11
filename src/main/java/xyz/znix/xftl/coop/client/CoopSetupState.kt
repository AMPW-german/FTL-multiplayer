package xyz.znix.xftl.coop.client

import xyz.znix.xftl.BuildInfo
import xyz.znix.xftl.Constants
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.game.Buttons
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor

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
    private val nameField = Field(
        "Captain",
        System.getenv("XFTL_COOP_PLAYER_NAME")?.takeUnless { it.isBlank() }
            ?: main.profile.coopPlayerName.ifBlank { "Captain" },
    )
    private val hostField = Field("Server", main.profile.coopServerAddress)
    private val portField = Field("Port", main.profile.coopServerPort.toString())
    private val inviteField = Field("Invite", "")
    private val continuationField = Field("Save ID", main.profile.coopContinuationGameId ?: "")
    private val fields = listOf(nameField, hostField, portField, inviteField, continuationField)
    private var focused = 0

    override fun shutdown() {
        if (!transferClient) client?.close()
    }

    override fun update(container: GameContainer, delta: Float) {
        mouseX = container.input.mouseX
        mouseY = container.input.mouseY
        val activeSession = session ?: return
        activeSession.update()
        if (client?.phase == CoopClient.Phase.CONNECTED) {
            pendingConnectAction?.let { action ->
                pendingConnectAction = null
                action()
            }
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

    override fun render(container: GameContainer, g: Graphics) {
        g.clear(Colour.black)
        val width = 620
        val height = 480
        val x = (container.width - width) / 2
        val y = (container.height - height) / 2
        scene.windowRenderer.render(x, y, width, height)
        titleFont.drawStringCentred(x.toFloat(), y + 42f, width.toFloat(), "MULTIPLAYER", Colour.white)
        smallFont.drawString(x + 34f, y + 68f, "Trusted LAN/VPN only. Start runCoopServer first.", Colour.lightGray)
        smallFont.drawString(x + 34f, y + 84f, "There is no public matchmaking.", Colour.lightGray)
        fields.forEachIndexed { index, field -> field.draw(g, x + 50, y + 105 + index * 48, index == focused) }
        val busy = client?.phase == CoopClient.Phase.CONNECTING || connectActionInFlight
        drawButton(g, x + 50, y + 360, 150, "CREATE FLEET", !busy)
        drawButton(g, x + 220, y + 360, 150, "JOIN BY INVITE", !busy)
        drawButton(g, x + 390, y + 360, 150, "CONTINUE SAVE", continuationField.text.isNotBlank() && !busy)
        val canReconnect = main.profile.coopReconnectGameId != null && main.profile.coopReconnectCredential != null
        drawButton(g, x + 220, y + 415, 150, "RECONNECT", canReconnect && !busy)
        drawButton(g, x + 50, y + 415, 100, "BACK", true)
        drawButton(g, x + 390, y + 415, 170, "VIEW: ${main.profile.coopFleetPlacement}/${main.profile.coopFleetFacing}", true)
        val phaseText = when {
            activeSessionError() != null -> status
            client?.phase == CoopClient.Phase.CONNECTING -> "Connecting / checking game version..."
            client?.phase == CoopClient.Phase.CONNECTED -> status
            else -> status
        }
        val colour = if (client?.phase == CoopClient.Phase.FAILED) Colour.red else Colour.white
        if (font.getWidth(phaseText) > width - 60) {
            smallFont.drawStringCentred(x.toFloat(), y + 340f, width.toFloat(), phaseText.take(95), colour)
        } else {
            font.drawStringCentred(x.toFloat(), y + 340f, width.toFloat(), phaseText, colour)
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
        val bx = (main.gameContainer.width - 620) / 2
        val by = (main.gameContainer.height - 480) / 2
        val clickedField = fields.withIndex().firstOrNull { (index, field) ->
            field.contains(x, y, bx + 50, by + 105 + index * 48)
        }?.index
        if (clickedField != null) focused = clickedField
        val busy = client?.phase == CoopClient.Phase.CONNECTING || connectActionInFlight
        if (hit(x, y, bx + 50, by + 360, 150) && !busy) connect(true)
        else if (hit(x, y, bx + 220, by + 360, 150) && !busy) connect(false)
        else if (hit(x, y, bx + 390, by + 360, 150) && !busy) continueSaved()
        else if (hit(x, y, bx + 220, by + 415, 150) && !busy) reconnect()
        else if (hit(x, y, bx + 50, by + 415, 100)) main.switchToMainMenu()
        else if (hit(x, y, bx + 390, by + 415, 170)) cycleLayout()
    }

    private fun hit(mx: Int, my: Int, x: Int, y: Int, w: Int, h: Int = 30) = mx in x until x + w && my in y until y + h

    private fun connect(create: Boolean) {
        val invite = if (create) null else normalizeInvite(inviteField.text)
        if (!create && inviteField.text.isBlank()) {
            status = "Enter the room ID first"
            return
        }
        if (!create && invite == null) {
            status = "The room ID is eight hexadecimal digits"
            return
        }
        startConnection()
        connectActionInFlight = true
        val name = nameField.text.trim().ifBlank { "Captain" }
        pendingConnectAction = {
            if (create) session!!.send(CoopMessage.CreateLobby(name))
            else session!!.send(CoopMessage.JoinLobby(invite!!, name))
            status = if (create) "Creating fleet..." else "Joining fleet..."
        }
    }

    private fun continueSaved() {
        val gameId = continuationField.text.trim()
        if (!gameId.matches(Regex("[A-Za-z0-9-]{1,64}"))) {
            status = "The save ID may contain letters, digits and dashes"
            return
        }
        startConnection()
        connectActionInFlight = true
        val name = nameField.text.trim().ifBlank { "Captain" }
        pendingConnectAction = {
            session!!.send(CoopMessage.RestoreSeatClaim(gameId, name))
            status = "Restoring saved fleet..."
        }
    }

    private fun reconnect() {
        val gameId = main.profile.coopReconnectGameId ?: return
        val credential = main.profile.coopReconnectCredential ?: return
        startConnection()
        connectActionInFlight = true
        pendingConnectAction = {
            session!!.send(CoopMessage.Reconnect(gameId, main.profile.coopReconnectSeatId, credential))
            status = "Reconnecting..."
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

    private fun extractInvite(raw: String): String? =
        Regex("[0-9A-Fa-f]{8}").find(raw)?.value?.uppercase()

    private fun pasteInvite() {
        try {
            val clipboard = Toolkit.getDefaultToolkit().systemClipboard
            val text = clipboard.getData(DataFlavor.stringFlavor) as? String ?: return
            val invite = extractInvite(text)
            if (invite != null) {
                inviteField.text = invite
                status = "Room ID pasted"
            } else {
                status = "Clipboard does not contain an eight-digit hex room ID"
            }
        } catch (_: Exception) {
            status = "Clipboard is unavailable"
        }
    }

    private fun pasteContinuationId() {
        try {
            val clipboard = Toolkit.getDefaultToolkit().systemClipboard
            val text = clipboard.getData(DataFlavor.stringFlavor) as? String ?: return
            val id = Regex("[A-Za-z0-9-]{1,64}").find(text)?.value
            if (id != null) {
                continuationField.text = id
                status = "Save ID pasted"
            } else {
                status = "Clipboard does not contain a save ID"
            }
        } catch (_: Exception) {
            status = "Clipboard is unavailable"
        }
    }

    private fun saveFields() {
        main.profile.coopPlayerName = nameField.text.trim()
        main.profile.coopServerAddress = hostField.text.trim()
        main.profile.coopServerPort = portField.text.toIntOrNull() ?: 3035
        main.profile.coopContinuationGameId = continuationField.text.trim().ifEmpty { null }
    }

    private fun cycleLayout() {
        val placement = CoopFleetPlacement.valueOf(main.profile.coopFleetPlacement).next()
        if (placement == CoopFleetPlacement.LEFT)
            main.profile.coopFleetFacing = CoopFleetFacing.valueOf(main.profile.coopFleetFacing).next().name
        main.profile.coopFleetPlacement = placement.name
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
            if (fields[focused] === continuationField) pasteContinuationId() else pasteInvite()
            return
        }
        fields[focused].key(key, c)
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
