package xyz.znix.xftl.game

import xyz.znix.xftl.Constants
import xyz.znix.xftl.coop.client.CoopFleetPlacement
import xyz.znix.xftl.coop.client.coopPingColour
import xyz.znix.xftl.coop.protocol.DEFAULT_COOP_PING_RGB
import xyz.znix.xftl.coop.client.formatCoopPingHex
import xyz.znix.xftl.coop.client.parseCoopPingHex
import xyz.znix.xftl.f
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.sys.InterfaceScale
import xyz.znix.xftl.ui.Label
import xyz.znix.xftl.ui.Slider
import xyz.znix.xftl.ui.UIKitButton
import java.nio.file.Files
import xyz.znix.xftl.ui.WidgetContainer
import kotlin.reflect.KMutableProperty0

class OptionsWindow(val game: InGameState, val close: () -> Unit) : Window() {
    // (the saved game's Export and Import are only where there's a need, the
    // browser version, see SaveTransfer)
    private val widgetTree: WidgetContainer = game.uiLoader.load(
        "options",
        if (SaveTransfer.platform == null) setOf("exportSave", "importSave", "importFailed") else setOf("multiplayer")
    ).mainWidget

    private val soundSlider = widgetTree.byId["sound"] as Slider
    private val musicSlider = widgetTree.byId["music"] as Slider
    private val uiScaleSlider = widgetTree.byId["uiScale"] as Slider
    private val fleetPanelScaleSlider = widgetTree.byId["fleetPanelScale"] as? Slider
    private val fleetPlacementLabel = widgetTree.byId["fleetPlacementLabel"] as? Label
    private val fleetRotationLabel = widgetTree.byId["fleetRotationLabel"] as? Label
    private val textFont = game.getFont("JustinFont12Bold")
    private val playerNameField = SettingField(
        90, 42, 160, 40,
        game.mainGame.profile.coopPlayerName.ifBlank { "Captain" },
        validate = { it.trim().isNotEmpty() },
        commit = { game.mainGame.profile.coopPlayerName = it.trim() },
    )
    private val pingColourField = SettingField(
        90, 82, 90, 7,
        formatCoopPingHex(parseCoopPingHex(game.mainGame.profile.coopPingColour) ?: DEFAULT_COOP_PING_RGB),
        validate = { parseCoopPingHex(it) != null },
        commit = { value ->
            parseCoopPingHex(value)?.let { game.mainGame.profile.coopPingColour = formatCoopPingHex(it) }
        },
        accept = { it == '#' || it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' },
    )
    private val multiplayerFields = listOf(playerNameField, pingColourField)
    private var focusedField: SettingField? = null
    private var backspaceRepeatStarted = false
    private var nextBackspaceRepeatNanos = 0L

    override val size: IPoint get() = widgetTree.root.size

    init {
        val multiplayer = widgetTree.byId["multiplayer"]
        if (multiplayer != null) {
            val gameplay = widgetTree.byId.getValue("gameplay")
            val back = widgetTree.byId.getValue("back")
            val rowGap = multiplayer.position.y - (gameplay.position.y + gameplay.size.y)
            back.parentTop = multiplayer.position.y + multiplayer.size.y + rowGap
            multiplayer.parentBottom = null
            widgetTree.byId.getValue("audio").parentBottom = null
            widgetTree.updateLayout()
        }

        if (SaveTransfer.platform != null)
            layOutSaveTransfer()
        buttons += widgetTree.buildButtons(game, this, ConstPoint.ZERO)

        soundSlider.value = game.mainGame.profile.soundVolume
        musicSlider.value = game.mainGame.profile.musicVolume
        uiScaleSlider.value = InterfaceScale.toSlider(game.mainGame.profile.uiScale)
        fleetPanelScaleSlider?.value = InterfaceScale.toSlider(game.mainGame.profile.coopFleetPanelScale)

        soundSlider.changeListener = this::updateVolumes
        musicSlider.changeListener = this::updateVolumes
        uiScaleSlider.changeListener = this::updateScaleSettings
        fleetPanelScaleSlider?.changeListener = this::updateScaleSettings

        widgetTree.addButtonListener("keybinds") {
            game.shipUI.showKeybindWindow()
        }
        widgetTree.addButtonListener("display") {
            game.shipUI.showDisplayWindow()
        }
        widgetTree.addButtonListener("language") {
            game.shipUI.showLanguageWindow()
        }
        widgetTree.addButtonListener("back", this::escapePressed)

        val profile = game.mainGame.profile
        addToggle("mapAllConnections", profile::mapShowAllConnections)
        addToggle("mapFleetForecast", profile::mapShowFleetForecast)
        if (widgetTree.byId.containsKey("multiplayer"))
            addFleetViewControls()

        SaveTransfer.platform?.let(::addSaveTransfer)
    }

    /**
     * The saved game's Export and Import buttons, in a row above the back
     * button, level with the top of the audio window beside them: Export at
     * the left of the column it's in (below the gameplay window), Import at
     * the right, over the back button's edge.
     * They're bordered as it is, and its size (its width's its label's, in
     * the language the game's in), though no wider than half the column,
     * so they don't meet. Their labels are in the biggest font both fit in,
     * in the middle, and the message for a file that isn't a saved game is
     * under them.
     */
    private fun layOutSaveTransfer() {
        val root = widgetTree.root
        val back = widgetTree.byId.getValue("back")
        val export = widgetTree.byId.getValue("exportSave") as UIKitButton
        val import = widgetTree.byId.getValue("importSave") as UIKitButton
        val buttons = listOf(export, import)
        val labels = buttons.map { it.children.filterIsInstance<Label>().single() }

        val columnLeft = export.parentLeft ?: 0
        val columnWidth = root.size.x - columnLeft
        val width = minOf(back.size.x, (columnWidth - SAVE_TRANSFER_GAP) / 2)
        val room = width - 2 * SAVE_TRANSFER_MARGIN
        val fonts = listOf(game.getFont("HL2", 2f), game.getFont("JustinFont12Bold"), game.getFont("JustinFont10"))
        val font = fonts.firstOrNull { font -> labels.all { font.getWidth(it.text) <= room } } ?: fonts.last()

        val top = widgetTree.byId.getValue("audio").position.y - root.position.y
        for ((button, label) in buttons.zip(labels)) {
            button.size.x = width
            button.size.y = back.size.y
            button.parentTop = top
            label.font = font
            label.attemptStretch(width, 0)
            label.parentLeft = 0
            label.parentRight = null
            label.parentTop = (button.size.y - label.size.y) / 2
        }
        export.parentLeft = columnLeft
        export.parentRight = null
        import.parentLeft = null
        import.parentRight = 0

        val failed = widgetTree.byId.getValue("importFailed")
        failed.parentLeft = columnLeft
        failed.parentRight = null
        failed.parentTop = top + back.size.y + SAVE_TRANSFER_GAP
        root.updateLayout()
    }

    // The game being played, if the options were opened from it (rather
    // than the main menu, whose backdrop's a game too)
    private val playedGame: InGameState? get() = game.takeIf { game.mainGame.currentState === game }

    /**
     * Export the saved game, if there is one (the game being played's, saved
     * first, so it's as it is now), and Import one, in the main menu only:
     * a game being played would save over it.
     */
    private fun addSaveTransfer(platform: SaveTransfer.Platform) {
        val export = widgetTree.byId.getValue("exportSave") as UIKitButton
        val import = widgetTree.byId.getValue("importSave") as UIKitButton
        val failed = widgetTree.byId.getValue("importFailed")
        failed.isVisible = false

        playedGame?.let { ContinueSave.save(it) }
        export.disabled = !ContinueSave.exists()
        import.disabled = playedGame != null

        widgetTree.addButtonListener("exportSave") {
            playedGame?.let { ContinueSave.save(it) }
            if (ContinueSave.exists())
                platform.export(SaveTransfer.FILE_NAME, Files.readAllBytes(ContinueSave.file))
        }
        widgetTree.addButtonListener("importSave") {
            platform.pickFile { data ->
                if (ContinueSave.import(data)) {
                    // Back to the main menu, made again, so it can continue it
                    close()
                    game.mainGame.switchToMainMenu()
                } else {
                    failed.isVisible = true
                }
            }
        }
    }

    private fun addToggle(id: String, setting: KMutableProperty0<Boolean>) {
        val button = widgetTree.byId.getValue(id)
        val label = widgetTree.byId[id + "Label"] as Label
        val text = widgetTree.byId.getValue(id + "Text")
        text.position.y = button.position.y + (button.size.y - text.size.y) / 2

        fun updateLabel() {
            label.text = game.translator[if (setting.get()) "xftl_options_on" else "xftl_options_off"]
        }
        updateLabel()

        widgetTree.addButtonListener(id) {
            setting.set(!setting.get())
            updateLabel()
        }
    }

    private fun addFleetViewControls() {
        val profile = game.mainGame.profile
        updateFleetViewLabels()
        centreLabelOnButton("fleetPlacementText", "fleetPlacement")
        centreLabelOnButton("fleetRotationText", "fleetRotationDecrease")
        centreLabelOnButton("fleetRotationLabel", "fleetRotationDecrease")

        widgetTree.addButtonListener("fleetPlacement") {
            profile.coopFleetPlacement = CoopFleetPlacement.valueOf(profile.coopFleetPlacement).next().name
            updateFleetViewLabels()
        }
        widgetTree.addButtonListener("fleetRotationDecrease") {
            profile.coopFleetRotation--
            updateFleetViewLabels()
        }
        widgetTree.addButtonListener("fleetRotationIncrease") {
            profile.coopFleetRotation++
            updateFleetViewLabels()
        }
    }

    private fun centreLabelOnButton(labelId: String, buttonId: String) {
        val label = widgetTree.byId.getValue(labelId)
        val button = widgetTree.byId.getValue(buttonId)
        label.position.y = button.position.y + (button.size.y - label.size.y) / 2
    }

    private fun updateFleetViewLabels() {
        val profile = game.mainGame.profile
        fleetPlacementLabel?.text = profile.coopFleetPlacement
        fleetRotationLabel?.text = "${profile.coopFleetRotation * 90}°"
    }

    override fun draw(g: Graphics) {
        g.pushTransform()
        g.translate(position.x.f, position.y.f)

        widgetTree.draw(g)
        drawMultiplayerSettings(g)

        g.popTransform()
    }

    private fun drawMultiplayerSettings(g: Graphics) {
        val section = widgetTree.byId["multiplayer"] ?: return
        val x = section.position.x
        val y = section.position.y
        textFont.drawString((x + 15).f, (y + playerNameField.y + 17).f, game.translator["xftl_options_multiplayer_name"], Colour.white)
        textFont.drawString((x + 15).f, (y + pingColourField.y + 17).f, game.translator["xftl_options_multiplayer_ping_colour"], Colour.white)
        for (field in multiplayerFields)
            field.draw(g, x, y, focusedField === field)
        parseCoopPingHex(pingColourField.text)?.let { rgb ->
            val swatchX = x + pingColourField.x + pingColourField.width + 8
            val swatchY = y + pingColourField.y + 3
            g.colour = coopPingColour(rgb)
            g.fillRect(swatchX, swatchY, 18, 18)
            g.colour = Colour.lightGray
            g.drawRect(swatchX, swatchY, 17, 17)
        }
    }

    override fun mouseClick(button: Int, x: Int, y: Int) {
        if (button == Input.MOUSE_LEFT_BUTTON && widgetTree.byId.containsKey("multiplayer")) {
            val localX = x - position.x
            val localY = y - position.y
            val section = widgetTree.byId.getValue("multiplayer")
            val clicked = multiplayerFields.firstOrNull {
                it.contains(localX, localY, section.position.x, section.position.y)
            }
            focusField(clicked)
            if (clicked != null)
                return
        }
        super.mouseClick(button, x, y)
    }

    override fun updateUI(x: Int, y: Int) {
        super.updateUI(x, y)
        updateContinuousBackspace()
    }

    override fun onTextInput(key: Int, c: Char): Boolean {
        val field = focusedField ?: return false
        when (key) {
            Input.KEY_ESCAPE -> focusField(null)
            Input.KEY_TAB -> focusField(multiplayerFields[(multiplayerFields.indexOf(field) + 1) % multiplayerFields.size])
            Input.KEY_BACK -> {
                field.deleteBackward()
                resetBackspaceRepeat()
            }
            Input.KEY_DELETE -> field.clear()
            else -> when {
                Input.isEnter(key) -> focusField(null)
                !c.isISOControl() && c != '\u0000' -> field.append(c)
            }
        }
        return true
    }

    private fun focusField(field: SettingField?) {
        focusedField = field
        resetBackspaceRepeat()
    }

    private fun resetBackspaceRepeat() {
        backspaceRepeatStarted = false
        nextBackspaceRepeatNanos = 0L
    }

    private fun updateContinuousBackspace() {
        val field = focusedField
        if (field == null || !game.mainGame.gameContainer.input.isKeyDown(Input.KEY_BACK) || field.text.isEmpty()) {
            resetBackspaceRepeat()
            return
        }
        val now = System.nanoTime()
        if (!backspaceRepeatStarted) {
            backspaceRepeatStarted = true
            nextBackspaceRepeatNanos = now + (BACKSPACE_REPEAT_DELAY_SECONDS * 1_000_000_000).toLong()
        }
        while (backspaceRepeatStarted && now >= nextBackspaceRepeatNanos && field.text.isNotEmpty()) {
            field.deleteBackward()
            nextBackspaceRepeatNanos += (BACKSPACE_REPEAT_INTERVAL_SECONDS * 1_000_000_000).toLong()
        }
    }

    private inner class SettingField(
        val x: Int,
        val y: Int,
        val width: Int,
        private val maxLength: Int,
        initialText: String,
        private val validate: (String) -> Boolean,
        private val commit: (String) -> Unit,
        private val accept: (Char) -> Boolean = { true },
    ) {
        var text = initialText
            private set

        fun draw(g: Graphics, sectionX: Int, sectionY: Int, focused: Boolean) {
            val drawX = sectionX + x
            val drawY = sectionY + y
            g.colour = if (focused) Constants.UI_BUTTON_HOVER else Constants.SECTOR_CUTOUT_TEXT
            Buttons.drawRounded(g, drawX, drawY, width, 24, 3)
            if (!validate(text)) {
                g.colour = Colour.red
                g.drawRect(drawX, drawY, width - 1, 23)
            }
            var shown = text + if (focused) "_" else ""
            while (shown.length > 1 && textFont.getWidth(shown) > width - 10)
                shown = shown.drop(1)
            textFont.drawString((drawX + 5).f, (drawY + 17).f, shown, Constants.JUMP_DISABLED_TEXT)
        }

        fun contains(mouseX: Int, mouseY: Int, sectionX: Int, sectionY: Int): Boolean =
            mouseX in sectionX + x until sectionX + x + width && mouseY in sectionY + y until sectionY + y + 24

        fun append(c: Char) {
            if (text.length >= maxLength || !accept(c))
                return
            text += c
            commitIfValid()
        }

        fun deleteBackward() {
            if (text.isEmpty())
                return
            text = text.dropLast(1)
            commitIfValid()
        }

        fun clear() {
            text = ""
        }

        private fun commitIfValid() {
            if (validate(text))
                commit(text)
        }
    }

    override fun escapePressed() {
        updateVolumes()
        game.mainGame.profile.markDirty()

        close()
    }

    private fun updateScaleSettings() {
        val profile = game.mainGame.profile
        profile.uiScale = InterfaceScale.fromSlider(uiScaleSlider.value)
        fleetPanelScaleSlider?.let { profile.coopFleetPanelScale = InterfaceScale.fromSlider(it.value) }
    }

    private fun updateVolumes() {
        game.mainGame.profile.soundVolume = soundSlider.value
        game.mainGame.profile.musicVolume = musicSlider.value
    }
}

// The gap between the saved game's buttons, and between them and the back
// button (see OptionsWindow.layOutSaveTransfer)
private const val SAVE_TRANSFER_GAP = 8

// The least gap either side of a saved game button's label, inside its
// border
private const val SAVE_TRANSFER_MARGIN = 7
private const val BACKSPACE_REPEAT_DELAY_SECONDS = 0.4f
private const val BACKSPACE_REPEAT_INTERVAL_SECONDS = 0.03f
