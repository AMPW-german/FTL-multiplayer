package xyz.znix.xftl.game

import xyz.znix.xftl.Constants
import xyz.znix.xftl.XftlDebug
import xyz.znix.xftl.f
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.math.Point
import xyz.znix.xftl.math.Rectangle
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.StandardTooltip
import xyz.znix.xftl.coop.protocol.CampaignBallotKind
import xyz.znix.xftl.coop.protocol.CoopMessage
import xyz.znix.xftl.sector.GameMap
import xyz.znix.xftl.sector.SectorMapNode
import xyz.znix.xftl.sector.SectorType

class SectorMapWindow<T : SectorMapNode<T>>(
    private val game: InGameState,
    private val sectors: List<List<T>>,
    private val currentSector: T,
    private val visitedSectors: Collection<T>,
    private val coopVoting: Boolean = false,
    private val selectedCallback: (T?) -> Unit,
) : Window() {

    // Widened to fit the sectors in games longer than vanilla, and made
    // taller to fit maps with more than four sectors in a column.
    private val extraWidth = (sectors.size - GameMap.VANILLA_SECTOR_COUNT).coerceAtLeast(0) * SECTOR_X_SPACING
    private val rows = (sectors.maxOfOrNull { it.size } ?: VANILLA_ROWS).coerceAtLeast(VANILLA_ROWS)
    private val extraHeight = (rows - VANILLA_ROWS) * SECTOR_Y_SPACING

    override val size = ConstPoint(567 + extraWidth, 327 + extraHeight)

    private val titleFont = game.getFont("HL2", 3f)
    private val sectorColourFont = game.getFont("HL1", 2f)
    private val sectorNameFont = game.getFont("JustinFont8")
    private val beaconLabelFont = game.getFont("HL1")

    private val backgroundImage = game.getImg("img/map/sector_box.png")
    private val closeButtonOutline = game.getImg("img/storeUI/store_close_base.png")
    private val targetBoxHover = game.getImg("img/map/map_targetbox_sector_g.png")
    private val targetBoxOption = game.getImg("img/map/map_targetbox_sector_y.png")

    private val playerShip = game.getImg("img/map/map_icon_ship.png")

    private val closeButton = Buttons.BasicButton(
        game, size + ConstPoint(-132, 7),
        ConstPoint(103, 32), game.translator["button_close"],
        4, titleFont, 25,
        this::escapePressed
    )

    private var coopBallot: CoopMessage.CampaignBallotState? = null
    private var onCoopVote: ((String) -> Unit)? = null

    // All the sectors we can reach from our current position (or from
    // the currently-hovered beacon, if there is one).
    private val accessible = HashSet<T>()

    // The potential beacons we can jump to, ordered by Y coordinate
    private val nextSectors = currentSector.nextSectors.sortedBy { it.columnIndex }

    // In debug mode, or with the 'aj' (anyjump) debug flag, the player can
    // jump to any sector, including the last stand.
    private val anyJump: Boolean get() = !coopVoting && (XftlDebug.enabled || game.debugFlags.anyJump.set)

    private var hoveredSector: T? = null

    private val startingNanos = System.nanoTime()

    private val nextSectorNameBoxes = ArrayList<Rectangle>()

    // The sector under the mouse, whether or not it can be jumped to, for its tooltip
    private var tooltipSector: T? = null

    init {
        buttons += closeButton

        // Figure out which sectors are possible to access
        updateAccessibleSectors(null)
    }

    fun updateCoopBallot(
        ballot: CoopMessage.CampaignBallotState?,
        onVote: ((String) -> Unit)?,
    ) {
        coopBallot = ballot
        onCoopVote = onVote
    }

    private fun activeCoopBallot(): CoopMessage.CampaignBallotState? {
        if (!coopVoting)
            return null
        return coopBallot?.takeIf {
            it.kind == CampaignBallotKind.NAVIGATION && it.resolvedChoiceId == null
        }
    }

    private fun coopChoiceFor(
        sector: T,
        ballot: CoopMessage.CampaignBallotState,
    ) = ballot.choices.firstOrNull {
        it.choiceId == "sector:${sector.columnNumber}:${sector.columnIndex}"
    }

    override fun draw(g: Graphics) {
        // Subtract out the glow, so 0,0 is at the top-left pixel (if you got rid
        // of the bevel).
        backgroundImage.drawWithInsertedSpace(
            position.x - 7, position.y - 7,
            BACKGROUND_SPLIT_X, BACKGROUND_CHUNK_WIDTH, extraWidth,
            BACKGROUND_SPLIT_Y, BACKGROUND_CHUNK_HEIGHT, extraHeight
        )

        // Draw the window title
        titleFont.drawString(
            position.x + 13f, position.y + 25f,
            game.translator["sector_title"],
            Constants.JUMP_DISABLED_TEXT
        )

        // There's 149 pixels between the LHS of the button and the RHS
        // of the window, plus 6 pixels of glow on the button outline.
        closeButtonOutline.draw(position.x + size.x - 149 - 6, position.y + size.y)
        closeButton.draw(g)

        for (column in sectors) {
            for (sector in column) {
                drawSector(g, sector)
            }
        }

        // Draw the labels naming the next sectors
        val updateBoxes = nextSectorNameBoxes.isEmpty()
        for (sector in nextSectors) {
            drawSectorLabel(g, sector, updateBoxes)
        }

        // Draw the cutout that says what each colour means
        var cutoutX = position.x + 10
        val cutoutY = position.y + size.y - 28

        drawCutoutBevel(g, cutoutX, cutoutY, true)
        cutoutX += 3
        cutoutX += drawCutoutLabel(
            g, cutoutX, cutoutY, true, false,
            Constants.SECTOR_CIVILIAN, game.translator["sector_legend_civilian"]
        )

        cutoutX += 3 // Margin between labels

        cutoutX += drawCutoutLabel(
            g, cutoutX, cutoutY, false, false,
            Constants.SECTOR_HOSTILE, game.translator["sector_legend_hostile"]
        )

        cutoutX += 3 // Margin between labels
        cutoutX += drawCutoutLabel(
            g, cutoutX, cutoutY, false, false,
            Constants.SECTOR_NEBULA, game.translator["sector_legend_nebula"]
        )

        cutoutX += 3 // Margin between labels
        cutoutX += drawCutoutLabel(
            g, cutoutX, cutoutY, false, true,
            Constants.SECTOR_HAZARD, game.translator["xftl_sector_legend_hazard"]
        )
        drawCutoutBevel(g, cutoutX, cutoutY, false)

        tooltipSector?.let { sector ->
            val text = sectorDescription(sector)
            g.tooltip = object : StandardTooltip(game) {
                override fun getText(): String = text
            }
        }
    }

    /**
     * The text of a sector's tooltip. The player knows the names of the
     * sector they're in and the ones they can jump to, and only the type of
     * the others, as vanilla's sector labels say ("Unidentified Hostile
     * Sector"). In debug mode, every sector's name is shown, along with its
     * sector type.
     */
    private fun sectorDescription(sector: T): String {
        val name = game.translator[sector.type.nameTextId]
        if (XftlDebug.enabled)
            return "$name\n(${sector.type.name})"

        if (sector == currentSector || sector in nextSectors)
            return name

        return game.translator[
            when {
                isHazardous(sector) -> "xftl_sector_hazard"
                sector.sectorClass == GameMap.SectorClass.CIVILIAN -> "sector_civilian"
                sector.sectorClass == GameMap.SectorClass.HOSTILE -> "sector_hostile"
                else -> "sector_nebula"
            }
        ]
    }

    /**
     * True for XFTL's hazardous sectors, where every beacon has hazards
     * (see [SectorType.hazards]): they have their own colour on the map.
     */
    private fun isHazardous(sector: T): Boolean =
        sector.type.hazards != SectorType.HazardLevel.NORMAL

    private fun getSectorPos(info: T, out: Point) {
        // Find the x,y of the top-left corner (if you filled the corner in)
        // of the sector icon.
        out.x = position.x + 43
        out.y = position.y + 75

        val sectorsInColumn = sectors[info.columnNumber].size

        // Offset the first sector so they're all centred
        out.y += (rows - sectorsInColumn) * SECTOR_Y_SPACING / 2

        // And space them out appropriately
        out.x += info.columnNumber * SECTOR_X_SPACING
        out.y += info.columnIndex * SECTOR_Y_SPACING
    }

    private fun drawSector(g: Graphics, info: T) {
        val pos = Point(0, 0)
        val other = Point(0, 0)

        getSectorPos(info, pos)

        var colour = when {
            isHazardous(info) -> Constants.SECTOR_HAZARD
            info.sectorClass == GameMap.SectorClass.CIVILIAN -> Constants.SECTOR_CIVILIAN
            info.sectorClass == GameMap.SectorClass.HOSTILE -> Constants.SECTOR_HOSTILE
            else -> Constants.SECTOR_NEBULA
        }
        var branchColour = Constants.SECTOR_BRANCH

        if (hoveredSector == info) {
            // Make the hovered branch and beacon turn green
            branchColour = Constants.SECTOR_BRANCH_HOVER
        }

        if (visitedSectors.contains(info)) {
            // If we've already been to this sector, highlight it appropriately
            branchColour = Constants.SECTOR_BRANCH_PATH
        } else if (!accessible.contains(info)) {
            // Grey out this sector, it's impossible to reach
            colour = Colour(colour.r / 4, colour.g / 4, colour.b / 4)
            branchColour = Constants.SECTOR_BRANCH_GREYED
        }

        // First draw all the branches, since we'll later draw
        // the next sector on top so we don't have to care about
        // drawing over the sector circle here.
        g.lineWidth = 2f
        for (next in info.nextSectors) {
            getSectorPos(next, other)

            g.colour = when {
                hoveredSector == next && info == currentSector -> Constants.SECTOR_BRANCH_HOVER
                accessible.contains(next) && accessible.contains(info) -> Constants.SECTOR_BRANCH
                visitedSectors.contains(next) && visitedSectors.contains(info) -> Constants.SECTOR_BRANCH_PATH
                else -> Constants.SECTOR_BRANCH_GREYED
            }
            g.drawLine(
                pos.x.f + SECTOR_RADIUS, pos.y.f + SECTOR_RADIUS,
                other.x.f + SECTOR_RADIUS, other.y.f + SECTOR_RADIUS
            )
        }
        g.lineWidth = 1f

        drawSectorCircle(g, pos.x, pos.y, branchColour, colour)

        val ballot = activeCoopBallot()
        val choice = ballot?.let { coopChoiceFor(info, it) }
        if (ballot != null && choice != null) {
            val voters = ballot.votes.filterValues { it == choice.choiceId }.keys
                .mapNotNull { seat -> ballot.eligibleSeatIds.firstOrNull { it == seat }?.let { "P$it" } }
            val voteText = "${voters.size}/${ballot.eligibleSeatIds.size}" +
                if (voters.isEmpty()) "" else " ${voters.joinToString(",")}"
            beaconLabelFont.drawString(pos.x + 18f, pos.y + 11f, voteText, Colour.white)
        }

        // Draw the player ship. Note this is duplicated from JumpWindow, though
        // the player ship offset was changed to move it closer in.
        if (info == currentSector) {
            val periodNS = 20_000_000_000
            val timerNS = (System.nanoTime() % periodNS).toFloat()
            val rotation = timerNS / periodNS * 360f

            val centreX = pos.x + SECTOR_RADIUS
            val centreY = pos.y + SECTOR_RADIUS

            // These offsets are approximate
            g.pushTransform()
            g.rotate(centreX.f, centreY.f, -rotation)
            playerShip.draw(centreX - 12, centreY - 32)
            g.popTransform()
        }

        // Draw the hover icon, if appropriate
        val isOption = nextSectors.contains(info) || (anyJump && info == hoveredSector)
        if (isOption) {
            // We need the centre point position
            pos.x += SECTOR_RADIUS
            pos.y += SECTOR_RADIUS

            when (hoveredSector) {
                info -> drawTargetBox(g, pos, true)
                null -> drawTargetBox(g, pos, false)
                else -> Unit // Don't draw the box if the other beacon is hovered
            }
        }
    }

    private fun drawSectorCircle(g: Graphics, x: Int, y: Int, outer: Colour, inner: Colour) {
        val outerDiameter = SECTOR_RADIUS * 2f
        val innerDiameter = (SECTOR_RADIUS - 1) * 2f

        g.colour = outer
        g.fillOval(x.f, y.f, outerDiameter, outerDiameter)
        g.colour = inner
        g.fillOval(x + 1f, y + 1f, innerDiameter, innerDiameter)
    }

    private fun drawSectorLabel(g: Graphics, sector: T, updateBoxes: Boolean) {
        val pos = Point(0, 0)
        getSectorPos(sector, pos)

        val colour = when (hoveredSector) {
            sector -> Constants.SECTOR_NAME_TEXT_HOVER
            null -> Constants.SECTOR_NAME_TEXT
            else -> Constants.SECTOR_NAME_TEXT_GREYED
        }

        val index = nextSectors.indexOf(sector)

        // If the player has two options, that determines whether the box
        // goes above or below the beacon. Otherwise the label is always
        // above the sector.
        // Speedruns are a good way to find this kind of thing out, particularly
        // if they have the timer that shows what sector they're in - you can
        // seek through the video to find the jumps easily.
        if (index == 0) {
            pos.y -= 33
        } else {
            pos.y += 27
        }

        val name = game.translator[sector.type.shortTextId]
        val text = "%d. %s".format(index + 1, name)

        val textOffset = 6
        val width = textOffset + sectorNameFont.getWidth(text) + 2
        val height = 18

        pos.x = pos.x + 49 - width

        // Draw the outline
        g.colour = colour
        g.drawRect(pos.x.f, pos.y.f, width.f, height.f)

        // And the transparent background
        g.colour = Constants.SECTOR_NAME_BACKGROUND
        g.fillRect(pos.x + 1f, pos.y + 1f, width - 2f, height.f - 2f)

        // Finally, draw the sector name
        sectorNameFont.drawString(pos.x.f + textOffset, pos.y + 13f, text, colour)

        // If needed, register the bounds of this name box so it can be hovered
        if (updateBoxes) {
            val rect = Rectangle(ConstPoint(pos.x, pos.y), ConstPoint(width, height))
            nextSectorNameBoxes.add(rect)
        }
    }

    override fun updateUI(x: Int, y: Int) {
        super.updateUI(x, y)

        val pos = Point(0, 0)

        val oldHovered = hoveredSector
        hoveredSector = null

        // Any sector can show its tooltip
        tooltipSector = sectors.flatten().lastOrNull { sector ->
            getSectorPos(sector, pos)
            val margin = 5
            x in pos.x - margin..pos.x + SECTOR_RADIUS * 2 + margin
                    && y in pos.y - margin..pos.y + SECTOR_RADIUS * 2 + margin
        }

        val clickable = when {
            anyJump -> sectors.flatten() - currentSector
            else -> nextSectors
        }

        // Check if the sector icons are hovered
        for (sector in clickable) {
            getSectorPos(sector, pos)

            // Add in a small margin to make the selection feel a bit more reliable
            val margin = 5

            // Check if we're hovering over this beacon?
            if (x !in pos.x - margin..pos.x + SECTOR_RADIUS * 2 + margin)
                continue
            if (y !in pos.y - margin..pos.y + SECTOR_RADIUS * 2 + margin)
                continue

            hoveredSector = sector
        }

        // Check if one of the name boxes is hovered
        for ((i, rect) in nextSectorNameBoxes.withIndex()) {
            if (!rect.contains(x, y))
                continue

            hoveredSector = nextSectors[i]
        }

        if (oldHovered != hoveredSector) {
            updateAccessibleSectors(hoveredSector)
        }
    }

    override fun mouseClick(button: Int, x: Int, y: Int) {
        super.mouseClick(button, x, y)

        val hovered = hoveredSector ?: return
        if (coopVoting) {
            val ballot = activeCoopBallot() ?: return
            val choice = coopChoiceFor(hovered, ballot) ?: return
            onCoopVote?.invoke(choice.choiceId)
            return
        }

        // If a sector is hovered, jump to it.
        selectedCallback(hovered)
    }

    private fun updateAccessibleSectors(hovered: T?) {
        accessible.clear()

        val next = ArrayList<T>()

        // If we're hovering over a sector, grey out all the sectors
        // we couldn't reach after jumping to it. Don't grey out
        // the current sector, though.
        if (hovered != null) {
            next.add(hovered)
            accessible.add(currentSector)
        } else {
            next.add(currentSector)
        }

        // Perform a simple wavefront-style walk through all the accessible sectors
        while (next.isNotEmpty()) {
            accessible.addAll(next)
            val newNext = next.flatMap { it.nextSectors }.filter { it !in accessible }.distinct()
            next.clear()
            next.addAll(newNext)
        }
    }

    private fun drawTargetBox(g: Graphics, pos: IPoint, hover: Boolean) {
        val targetBox = if (hover) targetBoxHover else targetBoxOption

        // We can re-use JumpWindow's implementation
        JumpWindow.drawTargetMarkers(g, targetBox, pos.x, pos.y)
    }

    // Draw one of the cutouts for the description of a beacon type
    private fun drawCutoutBevel(g: Graphics, x: Int, y: Int, leftSide: Boolean) {
        // TODO Consolidate this functionality and JumpWindow's drawCutout
        g.colour = Constants.SECTOR_TYPE_CUTOUT
        g.lineWidth = 1f

        for (i in 0..2) {
            val cutout = if (leftSide) 3 - i else i + 1
            val px = x + i
            g.drawLine(px.f, y.f + cutout, px.f, y.f + TYPE_WINDOW_HEIGHT - cutout - 1f)
        }
    }

    private fun drawCutoutLabel(
        g: Graphics, x: Int, y: Int,
        bevelledStart: Boolean, bevelledEnd: Boolean,
        colour: Colour, name: String
    ): Int {
        // For alignment purposes, the bevel counts as part of the padding
        val originX = if (bevelledStart) x - 3 else x

        val prePadding = 7
        val beaconToText = 8
        val textWidth = sectorColourFont.getWidth(name)
        val postTextPadding = if (bevelledEnd) 3 else 6
        var width = prePadding + SECTOR_RADIUS * 2 + beaconToText + textWidth + postTextPadding

        if (bevelledStart)
            width -= 3

        g.colour = Constants.SECTOR_TYPE_CUTOUT
        g.fillRect(x.f, y.f, width.f, TYPE_WINDOW_HEIGHT.f)

        drawSectorCircle(g, originX + prePadding, y + 5, Constants.SECTOR_BRANCH, colour)

        val textX = originX + prePadding + SECTOR_RADIUS * 2 + beaconToText
        sectorColourFont.drawString(textX.f, y + 18f, name, Constants.SECTOR_TYPE_CUTOUT_TEXT)

        return width
    }

    override fun escapePressed() {
        selectedCallback(null)
    }

    companion object {
        const val SECTOR_Y_SPACING = 50
        const val SECTOR_X_SPACING = 66

        // Where the background is split to widen it, and how much of it
        // is repeated to fill the gap. This is inside the plain middle part.
        private const val BACKGROUND_SPLIT_X = 300
        private const val BACKGROUND_CHUNK_WIDTH = 100
        private const val BACKGROUND_SPLIT_Y = 200
        private const val BACKGROUND_CHUNK_HEIGHT = 100

        // The most sectors in a column in vanilla, which the window is sized for
        private const val VANILLA_ROWS = 4

        const val SECTOR_RADIUS = 7

        // The height of the little window at the bottom that says what
        // each of the sector colours mean.
        const val TYPE_WINDOW_HEIGHT = 23
    }
}

class CoopSectorMapNode(
    override val columnNumber: Int,
    override val columnIndex: Int,
    override val type: SectorType,
    override val sectorClass: GameMap.SectorClass,
) : SectorMapNode<CoopSectorMapNode> {
    override val nextSectors = ArrayList<CoopSectorMapNode>()
}
