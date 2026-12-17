package xyz.znix.xftl.hangar

import xyz.znix.xftl.Constants
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.f
import xyz.znix.xftl.game.ShortNames
import xyz.znix.xftl.rendering.Graphics

class AugmentPanel(val editor: ShipEditor) : UIObject {
    override val selectPriority: Int get() = -1

    val width = 240
    val height: Int
        get() = SLOTS_TOP + augmentSlots.size * ROW_HEIGHT + BOTTOM_PADDING

    var baseX: Int = 0
    var baseY: Int = 0

    private val blueprint get() = editor.state.blueprints.getShip(editor.ship.baseBlueprint)

    private val augmentFont = editor.state.getFont("JustinFont12Bold")
    private val augmentSmallerFonts = listOf(editor.state.getFont("JustinFont11Bold"), editor.state.getFont("JustinFont10"))

    private val augmentSlots: List<AugmentBlueprint?>
        get() {
            val augments = blueprint.initialAugments
                .mapNotNull { editor.state.blueprints.getOrNull(it) as? AugmentBlueprint }

            return List(blueprint.maxAugments) { augments.getOrNull(it) }
        }

    override fun draw(g: Graphics) {
        val title = editor.state.translator["equipment_frame_augments"]
        editor.state.windowRenderer.renderWithTitleTab(
            g, editor.titleTab, editor.titleFont, baseX, baseY, width, height, title
        )

        val rowX = baseX + 10
        val rowWidth = width - 20

        for ((index, augment) in augmentSlots.withIndex()) {
            val rowY = baseY + SLOTS_TOP + index * ROW_HEIGHT

            g.colour = if (augment == null) Constants.AUGMENT_EMPTY_OUTLINE else Constants.AUGMENT_BOX_OUTLINE
            g.fillRect(rowX.f, rowY.f, rowWidth.f, BOX_HEIGHT.f)
            g.colour = if (augment == null) Constants.AUGMENT_EMPTY_INSIDE else Constants.AUGMENT_BOX_INSIDE
            g.fillRect(rowX + 2f, rowY + 2f, rowWidth - 4f, BOX_HEIGHT - 4f)

            if (augment != null) {
                val name = augment.title?.let { editor.state.translator[it] } ?: augment.name
                val room = rowWidth - 2 * NAME_MARGIN
                val font = (listOf(augmentFont) + augmentSmallerFonts).firstOrNull { it.getWidth(name) <= room }
                    ?: augmentSmallerFonts.last()
                val shown = if (font.getWidth(name) <= room) name else ShortNames.fit(name, font, room, 1)
                font.drawStringCentred(rowX.f, rowY + TEXT_BASELINE.f, rowWidth.f, shown, Constants.AUGMENT_NAME_TEXT)
            }
        }
    }

    override fun canSelectFrom(mouseX: Int, mouseY: Int): Boolean {
        return false
    }

    companion object {
        private const val SLOTS_TOP = 34
        private const val ROW_HEIGHT = 22
        private const val BOX_HEIGHT = 20
        private const val TEXT_BASELINE = 16
        private const val NAME_MARGIN = 8
        private const val BOTTOM_PADDING = 8
    }
}
