package xyz.znix.xftl.game

import xyz.znix.xftl.Constants
import xyz.znix.xftl.coop.client.CoopFeatureFlags
import xyz.znix.xftl.coop.client.CoopSetupState
import xyz.znix.xftl.f
import xyz.znix.xftl.hangar.SelectShipState
import xyz.znix.xftl.math.Point
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Cursor
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.ITooltipProvider
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.sys.InterfaceScale

/**
 * The main menu, which the game starts in, as in FTL: the stock menu artwork
 * and title, with the menu in the bottom right corner.
 *
 * Its scene (see [InGameState.forMainMenu]) gives the menu the game's options,
 * display and confirmation windows.
 *
 * Escape does nothing here, only closing the windows. XFTL_SKIP_MENU skips
 * the menu (see [xyz.znix.xftl.XftlDebug.skipMenu]).
 */
class MainMenuState(private val main: MainGame, content: InGameState.GameContent) : MainGame.GameState() {
    private val scene: InGameState = InGameState.forMainMenu(main, content, STOCK_MENU_SHIP)
    private val ui: PlayerShipUI get() = scene.shipUI

    private val backgroundImage = scene.getImg("img/main_menus/main_base2.png")
    private val titleImage = scene.getImg("img/main_menus/main_FTL2.png")
    private val itemFont = scene.getFont("HL2", 3f)

    private val items: List<Item>
    private var hoveredItem: Item? = null

    private val shipOffset = Point(0, 0)
    private val mousePos = Point(0, 0)
    private var lastTooltip: ITooltipProvider? = null

    init {
        val hasSave = ContinueSave.exists()
        items = listOf(
            Item("mainmenu_continue", hasSave, this::continueClicked),
            Item("mainmenu_newgame", true) { newGameClicked(hasSave) },
            Item("xftl_mainmenu_multiplayer", CoopFeatureFlags.multiplayerEnabled) {
                main.setCurrentState(CoopSetupState(main, scene))
            },
            Item("mainmenu_options", true) { showOptions() },
            Item("xftl_mainmenu_statistics", true) { showStatistics() },
            Item("xftl_mainmenu_achievements", true) { showAchievements() },
            Item("mainmenu_credits", true) { showCredits() },
            Item("xftl_mainmenu_exit", true) { main.quitGame() },
        )
    }

    override fun shutdown() {
        // The scene's resources belong to the game content, like a game's
    }

    override fun update(container: GameContainer, delta: Float) {
        scene.updateMenuScene(delta)

        // Nothing should be looping here, but keep the volumes up to date
        // for the options window
        (scene.sounds as? RealSoundManager)?.let { sounds ->
            sounds.updateLoopedSounds(true)
            sounds.soundEffectVolume = main.profile.soundVolume
            sounds.musicVolume = main.profile.musicVolume
        }

        val input = container.input
        val uiScale = InterfaceScale.effectiveScale(container, main.profile.uiScale)
        mousePos.set(InterfaceScale.coordinate(input.mouseX, uiScale), InterfaceScale.coordinate(input.mouseY, uiScale))

        credits?.let { rolling ->
            rolling.update(delta)
            if (rolling.isFinished(container))
                credits = null
            hoveredItem = null
            creditsBackHovered = creditsBack.contains(mousePos.x, mousePos.y)
            return
        }

        if (ui.isWindowOpen) {
            hoveredItem = null
            ui.updateUI(input.mouseX, input.mouseY, shipOffset)
        } else {
            hoveredItem = items.firstOrNull { it.enabled && it.contains(mousePos.x, mousePos.y) }
        }
    }

    override fun render(container: GameContainer, g: Graphics) {
        g.clear(Colour.black)
        g.tooltip = null

        val uiScale = InterfaceScale.effectiveScale(container, main.profile.uiScale)
        val uiContainer = InterfaceScale.container(container, uiScale)
        InterfaceScale.drawScaled(container, uiScale) {
            drawMenuBackground(uiContainer)

            // The credits rolling, over just the stars, with Back in the
            // bottom-left corner
            val rolling = credits
            if (rolling != null) {
                rolling.render(uiContainer)
                drawCreditsBack(uiContainer)
            } else {
                drawItems(uiContainer)

                ui.renderMenuWindows(uiContainer, g)

                g.tooltip?.let { tooltip ->
                    tooltip.drawTooltip(
                        g, mousePos.x, mousePos.y, tooltip != lastTooltip,
                        uiContainer.width, uiContainer.height
                    )
                }
                lastTooltip = g.tooltip
            }
        }
    }

    // The stock menu artwork, scaled to cover the window, with the glow of
    // its title overlaid where it is in the artwork
    private fun drawMenuBackground(container: GameContainer) {
        val scale = maxOf(
            container.width.toFloat() / backgroundImage.width,
            container.height.toFloat() / backgroundImage.height
        )
        val width = backgroundImage.width * scale
        val height = backgroundImage.height * scale
        val x = (container.width - width) / 2
        val y = (container.height - height) / 2
        backgroundImage.draw(x, y, width, height)
        titleImage.draw(
            x + TITLE_IMAGE_X * scale,
            y + TITLE_IMAGE_Y * scale,
            titleImage.width * scale,
            titleImage.height * scale
        )
    }

    // The menu, in the bottom right corner, the first item at the top, above
    // the build's version
    private fun drawItems(container: GameContainer) {
        val right = container.width - MARGIN
        var y = container.height - BOTTOM_MARGIN - (items.size - 1) * ITEM_SPACING
        for (item in items) {
            val text = scene.translator[item.key]
            val width = itemFont.getWidth(text)
            val top = y - (itemFont.baselineToTop * itemFont.scale).toInt()
            item.setBox(right - width - ITEM_PADDING, top - ITEM_PADDING, width + 2 * ITEM_PADDING, y - top + 2 * ITEM_PADDING)

            val colour = when {
                !item.enabled -> DISABLED_COLOUR
                item == hoveredItem -> Constants.UI_BUTTON_HOVER
                else -> Colour.white
            }
            itemFont.drawStringLeftAligned(right + SHADOW_OFFSET.f, y + SHADOW_OFFSET.f, text, SHADOW_COLOUR)
            itemFont.drawStringLeftAligned(right.f, y.f, text, colour)

            y += ITEM_SPACING
        }
    }

    override fun mousePressed(button: Int, x: Int, y: Int) {
        // The credits' Back button, back to the menu
        val uiScale = InterfaceScale.effectiveScale(main.gameContainer, main.profile.uiScale)
        val uiX = InterfaceScale.coordinate(x, uiScale)
        val uiY = InterfaceScale.coordinate(y, uiScale)

        if (credits != null) {
            if (button == Input.MOUSE_LEFT_BUTTON && creditsBack.contains(uiX, uiY))
                credits = null
            return
        }

        if (ui.isWindowOpen) {
            ui.mouseClick(button, x, y, shipOffset)
            return
        }

        if (button != Input.MOUSE_LEFT_BUTTON)
            return
        items.firstOrNull { it.enabled && it.contains(uiX, uiY) }?.action?.invoke()
    }

    override fun mouseReleased(button: Int, x: Int, y: Int) {
        if (ui.isWindowOpen)
            ui.mouseUp(button, x, y, shipOffset)
    }

    override fun mouseWheelMoved(change: Int) {
        if (ui.isWindowOpen)
            ui.mouseScroll(change)
    }

    override fun keyPressed(key: Int, c: Char) {
        // Escape stops the credits
        if (credits != null) {
            if (key == Input.KEY_ESCAPE)
                credits = null
            return
        }

        // Escape does nothing on the menu itself
        if (!ui.isWindowOpen)
            return

        // Such as a key being bound in the hotkeys window
        if (ui.onTextInput(key, c))
            return

        if (key == Input.KEY_ESCAPE)
            ui.escapePressed()
    }

    override fun getCurrentCursor(): Cursor = ui.getCurrentCursor()

    private fun continueClicked() {
        // If it can't be loaded, it's moved out of the way, so show the menu
        // again without it
        if (!main.continueFromMainMenu())
            main.switchToMainMenu()
    }

    /** Open the options window, as Options does (and once another language is picked in it). */
    fun showOptions() = ui.showOptionsWindow()

    /** Open the statistics window, as Statistics does (and for the screenshots). */
    fun showStatistics() =
        ui.showMenuWindow(StatisticsWindow(scene, main.profile.shownTopGames) { ui.closeMenuWindow() })

    /** Open the achievements window, as Achievements does (and for the screenshots). */
    fun showAchievements() = ui.showMenuWindow(AchievementsWindow(scene) { ui.closeMenuWindow() })

    /** Roll the credits, in place of the menu (see Credits). */
    fun showCredits() {
        credits = Credits(scene)
    }

    // The credits rolling, if they are
    private var credits: Credits? = null

    // Their Back button, in the bottom-left corner, as a menu item (see drawCreditsBack)
    private val creditsBack = Item("xftl_button_back", true) { credits = null }
    private var creditsBackHovered = false

    private fun drawCreditsBack(container: GameContainer) {
        val text = scene.translator[creditsBack.key]
        val width = itemFont.getWidth(text)
        val y = container.height - BOTTOM_MARGIN
        val top = y - (itemFont.baselineToTop * itemFont.scale).toInt()
        creditsBack.setBox(MARGIN - ITEM_PADDING, top - ITEM_PADDING, width + 2 * ITEM_PADDING, y - top + 2 * ITEM_PADDING)
        val colour = if (creditsBackHovered) Constants.UI_BUTTON_HOVER else Colour.white
        itemFont.drawString(MARGIN + SHADOW_OFFSET.f, y + SHADOW_OFFSET.f, text, SHADOW_COLOUR)
        itemFont.drawString(MARGIN.f, y.f, text, colour)
    }

    /**
     * Go to the hangar, showing the ship [shipName] (for the screenshots).
     */
    fun showHangar(shipName: String) {
        main.switchToShipSelect()
        (main.currentState as SelectShipState).showShip(shipName)
    }

    /**
     * Go on to the hangar to pick the ship and difficulty, after asking first
     * if a new game would replace the saved one.
     */
    private fun newGameClicked(hasSave: Boolean) {
        val start = { main.switchToShipSelect() }
        if (hasSave) {
            val message = scene.translator["xftl_confirm_overwrite_save"]
            ui.showMenuWindow(ConfirmWindow(scene, message, start) { ui.closeMenuWindow() })
        } else {
            start()
        }
    }

    private class Item(val key: String, val enabled: Boolean, val action: () -> Unit) {
        // Where it was last drawn, for the mouse
        private var x = 0
        private var y = 0
        private var width = 0
        private var height = 0

        fun setBox(x: Int, y: Int, width: Int, height: Int) {
            this.x = x
            this.y = y
            this.width = width
            this.height = height
        }

        fun contains(mouseX: Int, mouseY: Int): Boolean =
            mouseX in x until x + width && mouseY in y until y + height
    }

    companion object {
        // The stock Kestrel (A)
        private const val STOCK_MENU_SHIP = "PLAYER_SHIP_HARD"

        private const val MARGIN = 60

        // Where the title's overlay goes in the menu artwork, which is 1280x720
        private const val TITLE_IMAGE_X = 820
        private const val TITLE_IMAGE_Y = 60

        // Leaves room for the build's version under the menu
        private const val BOTTOM_MARGIN = 50
        private const val ITEM_SPACING = 52
        private const val ITEM_PADDING = 6

        private const val SHADOW_OFFSET = 2
        private val SHADOW_COLOUR = Colour(0f, 0f, 0f, 0.7f)
        private val DISABLED_COLOUR = Colour(1f, 1f, 1f, 0.3f)
    }
}
