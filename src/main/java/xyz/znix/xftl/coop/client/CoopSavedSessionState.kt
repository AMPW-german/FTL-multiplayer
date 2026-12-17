package xyz.znix.xftl.coop.client

import xyz.znix.xftl.Constants
import xyz.znix.xftl.game.Buttons
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.sys.InterfaceScale
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

/** The continuation identity shown after a host saves and ends a co-op session. */
class CoopSavedSessionState(
    private val main: MainGame,
    private val scene: InGameState,
    private val gameId: String?,
    private val title: String,
    private val message: String,
) : MainGame.GameState() {
    private val font = scene.getFont("HL2", 2f)
    private val titleFont = scene.getFont("HL2", 3f)
    private val smallFont = scene.getFont("c&c")
    private var mouseX = 0
    private var mouseY = 0
    private var copied = false

    override fun shutdown() {
    }

    override fun update(container: GameContainer, delta: Float) {
        val uiScale = InterfaceScale.effectiveScale(container, main.profile.uiScale)
        mouseX = InterfaceScale.coordinate(container.input.mouseX, uiScale)
        mouseY = InterfaceScale.coordinate(container.input.mouseY, uiScale)
    }

    override fun render(rawContainer: GameContainer, g: Graphics) {
        val uiScale = InterfaceScale.effectiveScale(rawContainer, main.profile.uiScale)
        val container = InterfaceScale.container(rawContainer, uiScale)
        InterfaceScale.drawScaled(rawContainer, uiScale) {
            g.clear(Colour.black)
            val width = 620
            val height = 260
            val x = (container.width - width) / 2
            val y = (container.height - height) / 2
            scene.windowRenderer.render(x, y, width, height)
            titleFont.drawStringCentred(x.toFloat(), y + 42f, width.toFloat(), title, Colour.white)
            smallFont.drawStringCentred(x.toFloat(), y + 72f, width.toFloat(), message.take(100), Colour.lightGray)
            if (gameId != null) {
                smallFont.drawStringCentred(x.toFloat(), y + 105f, width.toFloat(), "ROOM / SAVE ID", Colour.lightGray)
                font.drawStringCentred(x.toFloat(), y + 136f, width.toFloat(), gameId, Colour.white)
                drawButton(g, x + 50, y + 185, 130, if (copied) "COPIED" else "COPY ID", true)
            }
            drawButton(g, x + 245, y + 185, 130, "MAIN MENU", true)
            drawButton(g, x + 440, y + 185, 130, "QUIT", true)
        }
    }

    private fun drawButton(g: Graphics, x: Int, y: Int, w: Int, text: String, enabled: Boolean) {
        val hover = enabled && mouseX in x until x + w && mouseY in y until y + 30
        g.colour = if (hover) Constants.UI_BUTTON_HOVER else Constants.SECTOR_CUTOUT_TEXT
        Buttons.drawRounded(g, x, y, w, 30, 4)
        font.drawStringCentred(x.toFloat(), y + 22f, w.toFloat(), text, if (enabled) Constants.JUMP_DISABLED_TEXT else Colour.gray)
    }

    override fun mousePressed(button: Int, x: Int, y: Int) {
        if (button != Input.MOUSE_LEFT_BUTTON) return
        val uiScale = InterfaceScale.effectiveScale(main.gameContainer, main.profile.uiScale)
        val container = InterfaceScale.container(main.gameContainer, uiScale)
        val uiX = InterfaceScale.coordinate(x, uiScale)
        val uiY = InterfaceScale.coordinate(y, uiScale)
        val bx = (container.width - 620) / 2
        val by = (container.height - 260) / 2
        if (gameId != null && hit(uiX, uiY, bx + 50, by + 185, 130)) {
            copyId()
        } else if (hit(uiX, uiY, bx + 245, by + 185, 130)) {
            main.switchToMainMenu()
        } else if (hit(uiX, uiY, bx + 440, by + 185, 130)) {
            main.quitGame()
        }
    }

    private fun hit(mx: Int, my: Int, x: Int, y: Int, w: Int, h: Int = 30) = mx in x until x + w && my in y until y + h

    private fun copyId() {
        val id = gameId ?: return
        try {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(id), null)
            copied = true
        } catch (_: Exception) {
        }
    }

    override fun keyPressed(key: Int, c: Char) {
        if (key == Input.KEY_ESCAPE)
            main.switchToMainMenu()
    }
}
