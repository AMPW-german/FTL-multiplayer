package xyz.znix.xftl.game

import xyz.znix.xftl.Constants
import xyz.znix.xftl.LazyShipBlueprint
import xyz.znix.xftl.Ship
import xyz.znix.xftl.XftlDebug
import xyz.znix.xftl.coop.client.CoopFeatureFlags
import xyz.znix.xftl.coop.client.CoopSetupState
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.drones.AbstractIndoorsDrone
import xyz.znix.xftl.crew.CrewBlueprint
import xyz.znix.xftl.crew.LivingCrew
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.systems.Cloaking
import xyz.znix.xftl.systems.Teleporter
import xyz.znix.xftl.environment.AbstractEnvironment
import xyz.znix.xftl.environment.MixedEnvironment
import xyz.znix.xftl.f
import xyz.znix.xftl.hangar.SelectShipState
import xyz.znix.xftl.math.Point
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Cursor
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.ITooltipProvider
import xyz.znix.xftl.sector.Beacon.EnvironmentType
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input

/**
 * The main menu, which the game starts in, as in FTL: the game's name, a
 * ship, in front of a random extreme hazard's backdrop (without its
 * effects), and the menu in the bottom right corner.
 *
 * The ship's the saved game's, just as it was saved, crew, systems and all
 * (see [savedScene]), but calm (see [calmSavedShip]); without one, it's
 * one of the big ships at random (see [menuShip]), new, full of crew manning its stations or waiting in the
 * teleporter (see [fillCrew]). Its scene (see [InGameState.forMainMenu])
 * also gives the menu the game's options, display and confirmation
 * windows.
 *
 * Escape does nothing here, only closing the windows. XFTL_SKIP_MENU skips
 * the menu (see [xyz.znix.xftl.XftlDebug.skipMenu]).
 */
class MainMenuState(private val main: MainGame, content: InGameState.GameContent) : MainGame.GameState() {
    // The saved game's own scene, if there's one that loads, or a new
    // game's (see menuScene)
    private val savedScene: InGameState? = savedScene(main, content)
    private val scene: InGameState = savedScene ?: InGameState.forMainMenu(main, content, menuShip(content))
    private val ship: Ship get() = scene.player
    private val ui: PlayerShipUI get() = scene.shipUI

    private val backdrop: AbstractEnvironment

    private val titleFont = scene.getFont("HL2", 5f)
    private val itemFont = scene.getFont("HL2", 3f)

    private val items: List<Item>
    private var hoveredItem: Item? = null

    private val shipOffset = Point(0, 0)
    private val mousePos = Point(0, 0)
    private var lastTooltip: ITooltipProvider? = null

    init {
        if (savedScene == null)
            fillCrew()
        else
            calmSavedShip()
        backdrop = randomBackdrop()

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

    /**
     * Crew the ship: the systems that can be manned are all put in (as if
     * the player had bought them), with someone at each station, and a
     * boarding party of [BOARDING_PARTY] waits in the teleporter, also put
     * in; nobody stands about with nothing to do. The crew are of all the
     * races, but the one Lanius has the cloaking room (put in too, and with
     * no station for anyone else to come to) to themselves, as they drain
     * the air from their room, which would suffocate anyone in it with them.
     */
    private fun fillCrew() {
        val races = CREW_RACES.mapNotNull { scene.blueprintManager.getOrNull(it) as? CrewBlueprint }
        fun newCrew() = LivingCrewInfo.generateRandom(races.random(), scene)

        // The systems to man, and the teleporter, in any room still empty
        for (slot in ship.systemSlots) {
            val wanted = slot.system.info?.canBeManned == true ||
                    slot.system.info == Teleporter.INFO || slot.system.info == Cloaking.INFO
            if (wanted && !slot.isInstalled && slot.room.system == null)
                slot.room.setSystem(slot)
        }
        ship.updateAvailableSystems()

        val lanius = scene.blueprintManager.getOrNull(LANIUS) as? CrewBlueprint
        val laniusRoom = if (lanius != null) ship.cloaking?.room else null
        if (lanius != null && laniusRoom != null)
            ship.addCrewMember(LivingCrewInfo.generateRandom(lanius, scene), false, false, laniusRoom)

        for (system in ship.systems) {
            if (ship.crew.size >= ship.maxCrew)
                break
            val room = system.room ?: continue
            if (room == laniusRoom || !system.info.canBeManned)
                continue
            val station = system.configuration.computerPoint ?: continue
            if (room.isSlotFree(station, AbstractCrew.SlotType.CREW))
                ship.addCrewMember(newCrew(), false, false, room)
        }

        // The boarding party, in the teleporter
        val teleporter = ship.teleporter?.room ?: return
        repeat(BOARDING_PARTY) {
            if (ship.crew.size < ship.maxCrew && teleporter.firstFreeSlot(AbstractCrew.SlotType.CREW) != null)
                ship.addCrewMember(newCrew(), false, false, teleporter)
        }
    }

    /**
     * The saved ship, as it is, but without what a fight left aboard, if it
     * was saved in one: no enemy boarders, nor the enemy's boarding drones
     * (of either kind), nor enemies it was mind controlling, and no fires.
     * Only the menu's copy: continuing loads the game again, all of it.
     */
    private fun calmSavedShip() {
        val enemies = ship.crew.filter { crew ->
            when (crew) {
                // (a boarding drone's an intruder; the ship's own anti-personnel drones aren't)
                is AbstractIndoorsDrone.Pawn -> crew.mode == AbstractCrew.SlotType.INTRUDER
                is LivingCrew -> crew.ownerShip != ship
                else -> false
            }
        }
        // (just taken off, not killed: a drone would explode)
        ship.crew.removeAll(enemies.toSet())
        for (room in ship.rooms) {
            for (enemy in enemies)
                room.releaseCells(enemy)
            room.fires.fill(null)
        }
        ship.updateCrewReservedSlots()
        scene.updatePlayerCrew()
    }

    /**
     * Two to four hazards of different kinds, as an extreme hazard beacon
     * has (see [MixedEnvironment]), with any kind of nebula.
     */
    private fun randomBackdrop(): AbstractEnvironment {
        val nebula = NEBULAS.random()
        val types = listOf(nebula, EnvironmentType.ASTEROID, EnvironmentType.SUN, EnvironmentType.PULSAR)
            .shuffled()
            .take((2..4).random())
        val beacon = scene.currentBeacon
        return MixedEnvironment(scene, beacon, types.map { it.create(scene, beacon) })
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
        mousePos.set(input.mouseX, input.mouseY)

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
            ui.updateUI(mousePos.x, mousePos.y, shipOffset)
        } else {
            hoveredItem = items.firstOrNull { it.enabled && it.contains(mousePos.x, mousePos.y) }
        }
    }

    override fun render(container: GameContainer, g: Graphics) {
        g.clear(Colour.black)
        g.tooltip = null

        // Just the backdrop and scenery: no flares, pulses or lightning
        backdrop.renderBackground(container, g)

        // The credits rolling, over just the stars, with Back in the
        // bottom-left corner
        credits?.let { rolling ->
            rolling.render(container)
            drawCreditsBack(container)
            return
        }

        // The ship a bit left of the middle, out of the way of the menu
        val hullCentreX = ship.hullOffset.x + ship.hullImage.width / 2
        val hullCentreY = ship.hullOffset.y + ship.hullImage.height / 2
        shipOffset.set(container.width * 2 / 5 - hullCentreX, container.height / 2 - hullCentreY)
        g.pushTransform()
        g.translate(shipOffset.x.f, shipOffset.y.f)
        ship.render(g, true, null)
        g.popTransform()

        drawTitle(container)
        drawItems(container)

        ui.renderMenuWindows(container, g)

        g.tooltip?.let { tooltip ->
            tooltip.drawTooltip(
                g, mousePos.x, mousePos.y, tooltip != lastTooltip,
                container.width, container.height
            )
        }
        lastTooltip = g.tooltip
    }

    // The game's name in the top right, a word to a line ("PROJECT" over
    // "CHONKESTREL"), right-aligned like the menu
    private fun drawTitle(container: GameContainer) {
        val right = container.width - MARGIN
        var y = TITLE_TOP + (titleFont.baselineToTop * titleFont.scale).toInt()
        for (line in main.title.uppercase().split(' ')) {
            titleFont.drawStringLeftAligned(right + SHADOW_OFFSET.f, y + SHADOW_OFFSET.f, line, SHADOW_COLOUR)
            titleFont.drawStringLeftAligned(right.f, y.f, line, Colour.white)
            y += TITLE_LINE_SPACING
        }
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
        if (credits != null) {
            if (button == Input.MOUSE_LEFT_BUTTON && creditsBack.contains(x, y))
                credits = null
            return
        }

        if (ui.isWindowOpen) {
            ui.mouseClick(button, x, y, shipOffset)
            return
        }

        if (button != Input.MOUSE_LEFT_BUTTON)
            return
        items.firstOrNull { it.enabled && it.contains(x, y) }?.action?.invoke()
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

    /**
     * Open the new game window, as New Game does (for the screenshots, see
     * [xyz.znix.xftl.devutil.ScreenshotDirector]).
     */
    fun showNewGameWindow() = newGameClicked(ContinueSave.exists())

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
     * Pick the difficulty and crew names, then go on to the hangar to pick
     * the ship, after asking first if a new game would replace the saved
     * one (no goes back to the choices).
     */
    private fun newGameClicked(hasSave: Boolean) {
        lateinit var setup: NewGameWindow
        setup = NewGameWindow(scene, { difficulty, namePreset, wildSpace ->
            val start = { main.startNewGameFromMenu(difficulty, namePreset, wildSpace) }
            if (hasSave) {
                val message = scene.translator["xftl_confirm_overwrite_save"]
                ui.showMenuWindow(ConfirmWindow(scene, message, start) { ui.showMenuWindow(setup) })
            } else {
                start()
            }
        }, ui::closeMenuWindow)
        ui.showMenuWindow(setup)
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
        /**
         * The saved game, loaded for the menu to show its ship just as it
         * is, crew, systems and all (see [InGameState.forMainMenu]), or null
         * if there's none, it doesn't load, or the screenshots and videos
         * are being made (which show the default ship).
         */
        private fun savedScene(main: MainGame, content: InGameState.GameContent): InGameState? {
            if (XftlDebug.recording)
                return null
            val save = ContinueSave.load() ?: return null
            return try {
                InGameState.forMainMenu(main, content, save)
            } catch (ex: Exception) {
                println("[menu] Couldn't load the saved game's ship to show: $ex")
                null
            }
        }

        /**
         * The ship the menu shows without a saved game (see [savedScene]):
         * one of the bigger player ships at random (such as the Chonkestrel
         * and the race ships). The backdrop's random either way. The
         * screenshots and video always show the default ship.
         */
        private fun menuShip(content: InGameState.GameContent): String {
            val manager = content.blueprintManager
            if (XftlDebug.recording)
                return manager.defaultPlayerShip
            val big = manager.blueprints.values.filterIsInstance<LazyShipBlueprint>()
                .filter { it.name.startsWith("PLAYER_SHIP_") && it.shipSize > 1 }
            return big.randomOrNull()?.name ?: manager.defaultPlayerShip
        }

        // The races the crew are picked from, and the Lanius, who has a room
        // to themselves (only with Advanced Edition's data, see fillCrew)
        private val CREW_RACES = listOf("human", "engi", "mantis", "rock", "energy", "slug", "crystal")
        private const val LANIUS = "anaerobic"

        // How many crew wait in the teleporter
        private const val BOARDING_PARTY = 4

        private val NEBULAS = listOf(
            EnvironmentType.NEBULA, EnvironmentType.ION_STORM,
            EnvironmentType.RADIATION, EnvironmentType.MIRAGE, EnvironmentType.DARK
        )

        private const val MARGIN = 60
        private const val TITLE_TOP = 50
        private const val TITLE_LINE_SPACING = 80

        // Leaves room for the build's version under the menu
        private const val BOTTOM_MARGIN = 50
        private const val ITEM_SPACING = 52
        private const val ITEM_PADDING = 6

        private const val SHADOW_OFFSET = 2
        private val SHADOW_COLOUR = Colour(0f, 0f, 0f, 0.7f)
        private val DISABLED_COLOUR = Colour(1f, 1f, 1f, 0.3f)
    }
}
