package xyz.znix.xftl.game

import org.jdom2.Element
import org.newdawn.slick.geom.Rectangle
import xyz.znix.xftl.*
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.savegame.SaveUtil
import xyz.znix.xftl.sector.Choice
import xyz.znix.xftl.sector.Event
import xyz.znix.xftl.sector.EventStatus
import xyz.znix.xftl.sector.EventSystemUpgrade
import xyz.znix.xftl.sector.Mirage
import xyz.znix.xftl.sys.Input
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint
import kotlin.math.max
import kotlin.math.min
import kotlin.random.Random

data class EventRewardSnapshot(
    val resources: Map<String, Int>,
    val itemIds: List<String>,
    val crew: List<Pair<String, String>>,
    val lostCrewNames: List<String>,
    val intruders: List<Pair<String, String>>,
    val damage: List<Triple<Int, String?, Pair<Boolean, Boolean>>>,
    val upgrades: List<Pair<String, Int>>,
    val pursuitChange: Int,
    val itemIdsBySeat: Map<Int, List<String>> = emptyMap(),
)

data class EventChoiceSnapshot(
    val choiceId: String,
    val text: String,
    val blue: Boolean,
    val enabled: Boolean,
    val rewards: EventRewardSnapshot,
)

data class HeadlessEventSnapshot(
    val eventId: String,
    val text: String,
    val extraText: String,
    val rewards: EventRewardSnapshot,
    val choices: List<EventChoiceSnapshot>,
)

/** Deduplicates ship loads between the simultaneous windows of a per-player co-op event. */
class HeadlessEventShipLoadGate {
    private val loadedEvents = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<Event, Boolean>())

    fun claim(event: Event): Boolean = loadedEvents.add(event)

    internal fun save(parent: Element) {
        loadedEvents.map { it.deserialisationId }.sorted().forEach {
            parent.addContent(Element("loadedEvent").setAttribute("id", it))
        }
    }

    internal fun restore(parent: Element, game: InGameState) {
        for (element in parent.getChildren("loadedEvent"))
            claim(game.eventManager.getByDeserialisationId(element.getAttributeValue("id")))
    }
}

class DialogueWindow private constructor(
    val game: InGameState,
    val playerShip: Ship,
    val close: () -> Unit,
    private val headless: Boolean,
    private val headlessPersonalCoop: Boolean = false,
    private val shipLoadGate: HeadlessEventShipLoadGate? = null,
) :
    Window() {

    // Vanilla's size, which grows to fit a lot of rewards (such as a fight
    // with several ships', with an item from each), see fitContent. The
    // window stays centred, as it's placed by its size.
    private var width = BASE_WIDTH
    private var height = BASE_HEIGHT
    override val size: IPoint get() = ConstPoint(width, height)

    private lateinit var resourceNumFont: SILFontLoader
    private lateinit var font: SILFontLoader

    private var augmentStringWidth = 0

    private val shipUnlockSound = game.sounds.getSample("unlock")

    init {
        if (!headless) {
            resourceNumFont = game.getFont("JustinFont10")
            font = game.getFont("JustinFont11Bold")
            augmentStringWidth = font.getWidth(game.translator["augment"])
        }
    }

    /**
     * The currently-shown event. This is null if there's only [syntheticEvents]
     * remaining.
     */
    private var currentEvent: EvaluatedEvent? = null

    private var options: List<EvaluatedEvent> = emptyList()

    private val optionBoundingBoxes = ArrayList<Rectangle>()
    private var hoveredOption: Int? = null

    /**
     * The list of [SyntheticEvent]s that should be shown, one after the other.
     *
     * Adding a synthetic event will cause it to be shown in front of the
     * current event, even if that's already visible.
     */
    private val syntheticEvents = ArrayList<SyntheticEvent>()

    private val textX get() = position.x + 18

    private var extraText = ""

    private val continueEvent = EvaluatedEvent(null, game, null, 0)

    private val personalResourceShip: Ship? get() = playerShip.takeIf { headlessPersonalCoop }

    // In debug mode, every event has an extra option to skip it.
    private val debugSkipEvent = EvaluatedEvent(null, game, null, 0, isDebugSkip = true)

    private fun withDebugOptions(options: List<EvaluatedEvent>): List<EvaluatedEvent> {
        // Screenshots for the site shouldn't show it
        if (!XftlDebug.enabled || XftlDebug.recording)
            return options
        return options + debugSkipEvent
    }

    constructor(game: InGameState, playerShip: Ship, startingEvent: Event?, seed: Int, close: () -> Unit)
            : this(game, playerShip, close, false) {

        // Starting event can be null to get the window open before adding
        // a synthetic event.
        if (startingEvent != null) {
            loadEvent(EvaluatedEvent(startingEvent, game, null, seed, resourceShip = personalResourceShip))
        } else {
            // We have to set this for serialisation, and although it should
            // never be observed, it's still worth adding the continue event
            // to avoid the player getting stuck if something happens.
            options = listOf(continueEvent)
        }
    }

    private fun loadEvent(event: EvaluatedEvent) {
        extraText = ""

        if (shipLoadGate == null || shipLoadGate.claim(event.event))
            game.loadEventShip(event.event)

        if (event.event.isStore) {
            // This does a few things: show the store on the map, enable the store button
            // and cause the store window to open when this window is closed.
            game.currentBeacon.hasStore = true
        }

        // If this event triggers a quest, we have to evaluate it now to find out
        // what text to display (whether it was added to the current or next
        // sector, or there's no time as the next sector is the last stand).
        // A hidden one (see Event.questHidden) says nothing.
        val questName = event.event.questName
        if (questName != null) {
            val quest = game.eventManager[questName].resolve()
            val result = game.addQuest(quest, event.event.questAhead, event.event.questHidden)
            val messageId = when (result) {
                InGameState.QuestAddResult.CURRENT_SECTOR -> "added_quest"
                InGameState.QuestAddResult.NEXT_SECTOR -> "added_quest_sector"
                InGameState.QuestAddResult.TOO_LATE -> "no_time"
            }
            if (!event.event.questHidden)
                extraText += "\n\n" + game.translator[messageId]
        }

        // A game-wide counter it adds to, with a line saying where it's at,
        // if there's a text for it (xftl_counter_<name>, with \1 for its
        // new value)
        for ((name, add) in event.event.counterChanges) {
            val value = game.addToCounter(name, add)
            game.translator.getOrNull("xftl_counter_$name")?.let {
                extraText += "\n\n" + it.replace("\\1", value.toString())
            }
        }

        // A hurt wingman's offer to turn on its leader, taken
        if (event.event.turncoat)
            game.turncoatAccepted()

        // A mercenary hired for the next fight, with a line saying so
        event.event.mercenary?.let {
            game.hireMercenary(it)
            extraText += "\n\n" + game.translator["xftl_mercenary_hired"]
        }

        // When ships are first unlocked, they add on an extra line.
        // We also need to play the unlock sound now, so we might as well also
        // update the user's profile while we're here.
        val unlockShip = event.event.unlockShip
        if (unlockShip != null) {
            val family = game.content.shipFamilies.families.firstOrNull { it.unlockId == unlockShip }
            checkNotNull(family) { "No ship family with unlock ID: '$unlockShip'" }
            val profile = game.mainGame?.profile
            if (profile != null) {
                val oldStatus = profile.getShipUnlock(family)
                profile.unlockShip(family, game.difficulty)

                if (oldStatus == null) {
                    shipUnlockSound.play()
                    extraText += "\n\n" + game.translator["unlock_ship_$unlockShip"]
                }
            }
        }

        // Events that have no text are valid, usually they are the result of a choice
        // Eg, to give the player some items and close the menu
        if (event.text == null) {
            // Events that have text and give resources don't add the resources
            // until they're closed. That means the addResources call is made
            // when an option is selected. For these events that'll never happen,
            // so add the resources now.
            addResources(event)

            currentEvent = null

            // Stay open if a synthetic event was just created, we'll close when
            // that's done.
            checkClosed()

            return
        }

        currentEvent = event

        val newOptions = ArrayList<EvaluatedEvent>()
        for ((idx, choice) in event.event.choices.withIndex())
            newOptions.add(EvaluatedEvent(choice.event.resolve(), game, choice, event.choiceSeeds[idx], resourceShip = personalResourceShip))

        // Walk backwards from the end of the options list, removing
        // anything that's not suitable. Aside from iteration order,
        // we specifically need to go backwards to keep the last suitable
        // option among many with max_group set.
        val maxGroupHit = HashSet<Int>()
        for (i in newOptions.size - 1 downTo 0) {
            val option = newOptions[i]
            val choice = option.choice!!

            // If we don't have the blue option requirements, hide the option.
            // This doesn't consider regular resources (missiles, fuel, etc) since
            // if there's not enough of those, the option is merely greyed out.
            if (!hasRequiredEquipment(option)) {
                newOptions.removeAt(i)
                continue
            }

            // If multiple options with the same max_group are set,
            // only the last one (first one we see in this iteration
            // order) is kept.
            if (choice.maxGroup == null)
                continue

            if (maxGroupHit.contains(choice.maxGroup)) {
                newOptions.removeAt(i)
                continue
            }
            maxGroupHit.add(choice.maxGroup)
        }

        options = newOptions

        if (options.isEmpty()) {
            options = listOf(continueEvent)
        }

        options = withDebugOptions(options)

        optionBoundingBoxes.clear()
    }

    override fun draw(g: Graphics) {
        check(!headless) { "A headless event session has no renderer" }
        // Draw the frame
        game.windowRenderer.render(position.x, position.y, size.x, size.y)

        if (syntheticEvents.isNotEmpty()) {
            fitContent(drawSyntheticEvent(g, syntheticEvents.first()))
            return
        }

        // If syntheticEvent is empty, then currentEvent must not be null.
        val event = currentEvent!!

        var textY = drawEventOutcome(g, event.text!! + extraText, event.resources)

        val rebuildBBs = optionBoundingBoxes.isEmpty()

        // You can think of each option having a top and bottom Y. For text
        // events there's a spacing between the top of the space and the baseline
        // of the text (TEXT_OPTION_TOP_OFFSET), and then another offset from
        // the baseline to the bottom of the option (which is the top of the next
        // option) - TEXT_OPTION_BOTTOM_MARGIN.
        // When resources are involved, the top of the resource box sits exactly
        // at the option's Y top, and there's 10 pixels (RESOURCE_BOTTOM_MARGIN)
        // between the bottom of the box and the start of the next option.
        for ((i, option) in options.withIndex()) {
            val choice = option.choice
            val enabled = isConditionsSatisfied(option)
            val colour = when {
                !enabled -> Constants.TEXT_OPTION_DISABLED
                hoveredOption == i -> Constants.TEXT_OPTION_HOVER
                option.isDebugSkip -> TEXT_OPTION_DEBUG
                choice == null -> Colour.white
                choice.blue -> Constants.TEXT_OPTION_BLUE
                else -> Colour.white
            }

            val prefix = "${i + 1}. "
            var text = prefix + option.choiceText

            // The debug option is laid out like a normal text-only option
            if (option.isDebugSkip) {
                textY += TEXT_OPTION_TOP_OFFSET
                textY = drawText(textY, text, colour, rebuildBBs)
                textY += TEXT_OPTION_BOTTOM_MARGIN
                continue
            }

            // Handle the 'continue' option, since it fails if
            // we try to read its resources.
            // This is normally the only option, but leave space after it
            // in case the debug option follows it.
            if (option.isContinue) {
                textY = drawText(textY, text, colour, rebuildBBs)
                textY += TEXT_OPTION_BOTTOM_MARGIN
                continue
            }

            // Warn the user if they'll have to fire a crewmember
            if (option.resources.crew.isNotEmpty() && game.isPlayerCrewFull) {
                text += " " + game.translator["event_crew_full"]
            }

            // Draw the resources for this event, if appropriate
            if (option.choiceResources.hasAnything) {
                val boxSize = findResourceBoxSize(option.choiceResources)

                val textResourceMargin = 10

                // To support text wrapping, we do this in three parts:
                // 1. Figure out the maximum width of the text
                // 2. Draw the text, which tells us how wide it is
                // 3. Draw the resource box to line up with the text, or
                //    at it's maximum x position if the text is multi-line.
                // This can be tested with the ENGI_REFUGEES or
                // ZOLTAN_TRADE_HUB events (the latter with a blue option).
                // (note ENGI_REFUGEES isn't part of the final game, so
                //  you can't test it there).
                // This logic might not exactly match the base game for
                // other events, if so it should be fixed but it's not
                // likely to be a big problem.

                // Find the maximum box position
                val maxBoxRHS = position.x + size.x - 34
                val maxBoxX = maxBoxRHS - boxSize.x
                val maxTextX = maxBoxX - textResourceMargin

                // Align the text with the middle of the box
                val textTop = textY + (boxSize.y - FONT_HEIGHT) / 2
                val lineY = textTop + FONT_HEIGHT
                val textEndY = drawText(lineY, text, colour, rebuildBBs, maxTextX)
                val boxBottom: Int

                if (textEndY == lineY) {
                    // The event is only one line long, draw the resource
                    // box after the text.
                    val boxX = textX + font.getWidth(text) + textResourceMargin
                    val boxPos = ConstPoint(boxX, textY)
                    drawResourceBox(g, option.choiceResources, boxPos, boxSize, colour)
                    boxBottom = boxPos.y + boxSize.y
                } else {
                    // The text was multiple lines long, draw the resource box
                    // on the right-mode side and centred on the text.
                    // This does leave a notably larger spacing between the line
                    // above as space was made for the box, but that's there in
                    // vanilla FTL too (though slightly shorter - though it's
                    // close enough, and I've had enough of fiddling with
                    // layouts to care about this particular inconsistency).
                    val firstLineTop = lineY - FONT_HEIGHT
                    val textHeight = textEndY - firstLineTop
                    val centreY = firstLineTop + textHeight / 2 - boxSize.y / 2
                    val boxPos = ConstPoint(maxBoxX, centreY)
                    drawResourceBox(g, option.choiceResources, boxPos, boxSize, colour)
                    boxBottom = boxPos.y + boxSize.y
                }

                // The next option goes under the text, or under the box if
                // that's lower (a tall one, with a crewmember to hire, say):
                // its bottom on the screen, not just its height, or it
                // would be drawn over the next option. (Its height ends with
                // a row's gap, so a one-row box, as most are, keeps vanilla's
                // spacing, set by the text.)
                textY = max(textEndY + TEXT_OPTION_BOTTOM_MARGIN, boxBottom - ROW_GAP + RESOURCE_BOTTOM_MARGIN)
            } else {
                textY += TEXT_OPTION_TOP_OFFSET
                textY = drawText(textY, text, colour, rebuildBBs)
                textY += TEXT_OPTION_BOTTOM_MARGIN
            }
        }

        fitContent(textY)
    }

    /**
     * Grow the window (or shrink it back towards vanilla's size) to fit what
     * was just drawn, down to [contentBottom], and the widest rewards box,
     * for the next frame.
     */
    private fun fitContent(contentBottom: Int) {
        val newHeight = max(BASE_HEIGHT, contentBottom - position.y + BOTTOM_PADDING)
        val newWidth = max(BASE_WIDTH, widestBox + 2 * BOX_SIDE_PADDING)
        widestBox = 0
        if (newWidth == width && newHeight == height)
            return
        width = newWidth
        height = newHeight
        // The window moves to stay centred, so the options move with it
        optionBoundingBoxes.clear()
    }

    // The widest rewards box drawn this frame, for fitContent
    private var widestBox = 0

    private fun drawEventOutcome(g: Graphics, text: String, resourcesGained: ResourceSet): Int {
        var textY = position.y + 35
        textY = drawText(textY, text)

        if (resourcesGained.hasAnything) {
            // The box is centred 43 pixels below the baseline of the last line of
            // the event text.
            val boxMiddleY = textY + 43

            // A tall box (such as resources with an item under them, as the
            // fleet rewards often are) is moved down to keep it off the text
            val boxSize = findResourceBoxSize(resourcesGained)
            widestBox = max(widestBox, boxSize.x)
            val boxX = position.x + (size.x - boxSize.x) / 2
            val boxY = max(boxMiddleY - boxSize.y / 2, textY + RESOURCE_TOP_MARGIN)
            val boxPos = ConstPoint(boxX, boxY)
            drawResourceBox(g, resourcesGained, boxPos, boxSize, Colour.white)

            // The spacing between the event text and the options is constant, regardless
            // of the size of the rewards, unless the box was moved down.
            textY = max(textY + 95, boxY + boxSize.y + RESOURCE_OPTIONS_MARGIN)
        } else {
            textY += 45
        }

        // At this point, textY is where the choices should go.

        return textY
    }

    // Returns the bottom of what it drew
    private fun drawSyntheticEvent(g: Graphics, event: SyntheticEvent): Int {
        val textY = drawEventOutcome(g, event.text, event.resources)

        val rebuildBBs = optionBoundingBoxes.isEmpty()

        // Draw the continue option
        val colour = when (hoveredOption) {
            0 -> Constants.TEXT_OPTION_HOVER
            else -> Colour.white
        }

        val text = "1. " + game.translator["continue"]
        return drawText(textY, text, colour, rebuildBBs) + TEXT_OPTION_BOTTOM_MARGIN
    }

    /**
     * The width of the row of fuel/scrap/drones/missiles.
     */
    private fun resourceRowWidth(resourceSet: ResourceSet): Int {
        var width = RESOURCE_LEFT_START

        // Add up the width used by each of fuel/scrap/drones/missiles
        for ((_, amount) in resourceSet.entries) {
            // For the resource icon and it's padding to the number
            width += RESOURCE_ICON_SPACING

            width += resourceNumFont.getWidth(amount.toString())

            // The padding until the next number, or the end of the box
            width += RESOURCE_RIGHT_SPACING
        }

        return width
    }

    /**
     * The width of a weapon, drone or augment's row.
     */
    private fun blueprintRowWidth(bp: Blueprint): Int = when (bp) {
        is AbstractWeaponBlueprint -> {
            val nameWidth = resourceNumFont.getWidth(game.translator[bp.title!!])
            val img = bp.getLauncher(game).getChargedImage(game)
            10 + img.height + 10 + nameWidth + 16
        }

        is DroneBlueprint -> {
            val nameWidth = resourceNumFont.getWidth(game.translator[bp.title!!])
            10 + bp.iconSize.x + 8 + nameWidth + 12 // Approximate numbers
        }

        is AugmentBlueprint -> {
            val nameWidth = resourceNumFont.getWidth(bp.translateTitle(game))
            10 + augmentStringWidth + 8 + nameWidth + 11
        }

        else -> error("Can't draw non-weapon/drone/augment blueprint: $bp")
    }

    private fun findResourceBoxSize(resourceSet: ResourceSet): IPoint {
        var width = resourceRowWidth(resourceSet)

        // Every row is as tall as what's in it, with the same gap after each
        var height = 0

        if (resourceSet.isNotEmpty())
            height += TEXT_ROW_HEIGHT + ROW_GAP

        for (bp in resourceSet.items) {
            height += blueprintRowHeight(bp) + ROW_GAP
            width = max(width, blueprintRowWidth(bp))
        }

        for (crew in resourceSet.crew) {
            width = max(width, crewRowWidth(crew))
            height += TEXT_ROW_HEIGHT + ROW_GAP
        }

        for (crew in resourceSet.lostCrew) {
            val messageKey = if (crew.info.turnHostile) "traitor_crew" else "dead_crew"
            val message = game.translator[messageKey].replaceArg(crew.crew.info.name)

            // There's 30 pixels for the crew member to fit on the left
            // of the 'so-and-so is gone' message.
            val crewWidth = 30 + resourceNumFont.getWidth(message) + 14
            width = max(width, crewWidth)

            height += TEXT_ROW_HEIGHT + ROW_GAP
        }

        if (resourceSet.intruders.isNotEmpty()) {
            val message = game.translator["intruder_alert"]
            width = max(width, 32 + resourceNumFont.getWidth(message) + 30)
            height += TEXT_ROW_HEIGHT + ROW_GAP
        }

        if (resourceSet.damage.isNotEmpty()) {
            val (message, _) = getHullDamageText(resourceSet)
            if (message != null) {
                width = max(width, 30 + resourceNumFont.getWidth(message) + 30)
                height += TEXT_ROW_HEIGHT + ROW_GAP
            }
        }

        for (upgrade in resourceSet.upgrades) {
            val (message, _) = getUpgradeText(upgrade)
            width = max(width, 25 + resourceNumFont.getWidth(message) + 30)
            height += TEXT_ROW_HEIGHT + ROW_GAP
        }

        if (resourceSet.modifyPursuit != 0) {
            val (message, _) = getFleetPursuitText(resourceSet.modifyPursuit)
            width = max(width, 24 + resourceNumFont.getWidth(message) + 31)
            height += TEXT_ROW_HEIGHT + ROW_GAP
        }

        return ConstPoint(width, height)
    }

    private fun drawResourceBox(g: Graphics, resourceSet: ResourceSet, pos: IPoint, size: IPoint, textColour: Colour) {
        var y = pos.y

        g.colour = Constants.REWARDS_BACKGROUND
        g.fillRect(pos.x.f, y.f, size.x.f, size.y.f)

        g.colour = textColour
        g.drawRect(pos.x.f, y.f, size.x - 1f, size.y - 1f)
        g.drawRect(pos.x.f + 1, y + 1f, size.x - 3f, size.y - 3f)

        // The resources and the items are each centred in the box, so a
        // narrower row (such as an item under a lot of scrap) isn't off to
        // the left
        var resourceX = pos.x + RESOURCE_LEFT_START + (size.x - resourceRowWidth(resourceSet)) / 2

        for (pair in resourceSet.toList().sortedBy { it.first.ordinal }) {
            // Draw the icon
            val colour = if (pair.second > 0) Constants.REWARDS_ICONS else Constants.REWARDS_NEGATIVE_ICONS
            pair.first.getIcon(game).draw(resourceX.f, y.f, colour)
            resourceX += RESOURCE_ICON_SPACING

            // Draw the text
            val numText = pair.second.toString()
            resourceNumFont.drawString(resourceX.f, y + 21f, numText, textColour)
            resourceX += resourceNumFont.getWidth(numText)

            // Add some padding before the next resource
            resourceX += RESOURCE_RIGHT_SPACING
        }

        // If we drew some resources, move the blueprints down so they don't overlap
        if (resourceSet.isNotEmpty()) {
            y += TEXT_ROW_HEIGHT + ROW_GAP
        }

        // The items, then the crew, each centred in the box, with the same
        // gap between every row
        for (bp in resourceSet.items) {
            val rowX = pos.x + (size.x - blueprintRowWidth(bp)) / 2
            val height = blueprintRowHeight(bp)
            drawRewardBlueprint(g, bp, rowX, y, height, textColour)
            y += height + ROW_GAP
        }

        for (crew in resourceSet.crew) {
            val rowX = pos.x + (size.x - crewRowWidth(crew)) / 2
            drawRewardCrew(crew, rowX, y, textColour)
            y += TEXT_ROW_HEIGHT + ROW_GAP
        }

        for (crew in resourceSet.lostCrew) {
            y += drawLostCrew(crew, pos.x, y)
        }

        if (resourceSet.intruders.isNotEmpty()) {
            val message = game.translator["intruder_alert"]
            resourceNumFont.drawString(pos.x + 32f, y + 21f, message, Constants.SYS_ENERGY_BROKEN)
            y += TEXT_ROW_HEIGHT + ROW_GAP
        }

        if (resourceSet.damage.isNotEmpty()) {
            val (message, colour) = getHullDamageText(resourceSet)
            if (message != null) {
                resourceNumFont.drawString(pos.x + 30f, y + 21f, message, colour)
                y += TEXT_ROW_HEIGHT + ROW_GAP
            }
        }

        for (upgrade in resourceSet.upgrades) {
            val (message, colour) = getUpgradeText(upgrade)
            resourceNumFont.drawString(pos.x + 25f, y + 21f, message, colour)
            y += TEXT_ROW_HEIGHT + ROW_GAP
        }

        if (resourceSet.modifyPursuit != 0) {
            val (message, colour) = getFleetPursuitText(resourceSet.modifyPursuit)
            resourceNumFont.drawString(pos.x + 24f, y + 21f, message, colour)
            y += TEXT_ROW_HEIGHT + ROW_GAP
        }
    }

    private fun drawText(
        y: Int, msg: String, colour: Colour = Colour.white,
        addOption: Boolean = false, maxX: Int = -1
    ): Int {
        // The x coordinate where line wrapping is triggered
        val textFarX = if (maxX != -1) maxX.f else position.x + size.x - 25f
        val maxWidth = textFarX - textX

        var textY = y
        var longestLine = 0

        for (line in font.wrapString(msg, maxWidth.toInt())) {
            longestLine = longestLine.coerceAtLeast(font.getWidth(line))
            font.drawString(textX.f, textY.f, line, colour)
            textY += 20
        }

        // Remove the space used by the last line.
        textY -= 20

        if (addOption) {
            optionBoundingBoxes += Rectangle(textX.f, y.f - 11, longestLine.f, textY - y + 14f)
        }

        return textY
    }

    /**
     * How tall a weapon, drone or augment's row is: as tall as its image, or
     * a line of text.
     */
    private fun blueprintRowHeight(bp: Blueprint): Int = when (bp) {
        is AbstractWeaponBlueprint -> max(TEXT_ROW_HEIGHT, weaponSpan(bp))
        is DroneBlueprint -> max(TEXT_ROW_HEIGHT, bp.iconSize.y)
        is AugmentBlueprint -> TEXT_ROW_HEIGHT
        else -> error("Can't draw non-weapon/drone/augment blueprint: $bp")
    }

    // How tall a weapon's launcher is, lying on its side
    private fun weaponSpan(bp: AbstractWeaponBlueprint): Int {
        val launcher = bp.getLauncher(game)
        return launcher.getChargedImage(game).width
    }

    // The baseline of a line of text in the middle of a row [height] tall
    private fun rowTextY(top: Int, height: Int): Float = top + (height - TEXT_ROW_HEIGHT) / 2 + 21f

    /**
     * Draw a weapon, drone or augment in its row, [height] tall from [top].
     */
    private fun drawRewardBlueprint(g: Graphics, bp: Blueprint, boxX: Int, top: Int, height: Int, textColour: Colour) {
        val nameY = rowTextY(top, height)
        when (bp) {
            is AbstractWeaponBlueprint -> {
                val chargedImage = bp.getLauncher(game).getChargedImage(game)
                bp.drawLauncherUI(game, g, boxX + 10f, top + (height - chargedImage.width) / 2f)

                val name = game.translator[bp.title!!]
                resourceNumFont.drawString(boxX + chargedImage.height + 20f, nameY, name, textColour)
            }

            is DroneBlueprint -> {
                // (centred on its own width, so the icon stays inside the box,
                // left of its name)
                bp.drawIconUI(game, ConstPoint(boxX + 10 + bp.iconSize.x / 2, top + height / 2))

                val name = game.translator[bp.title!!]
                val textX = boxX + 10 + bp.iconSize.x + 8
                resourceNumFont.drawString(textX.f, nameY, name, textColour)
            }

            is AugmentBlueprint -> {
                val nameX = boxX + 10 + augmentStringWidth + 8

                font.drawString(boxX + 10f, nameY, game.translator["augment"], textColour)
                resourceNumFont.drawString(nameX.f, nameY, bp.translateTitle(game), textColour)
            }

            else -> error("Can't draw non-weapon/drone/augment blueprint: $bp")
        }
    }

    // A crew member's row: 30 pixels for their portrait, and their name
    private fun crewRowWidth(crew: LivingCrewInfo): Int = 30 + resourceNumFont.getWidth(crew.name) + 14

    private fun drawRewardCrew(crew: LivingCrewInfo, x: Int, y: Int, textColour: Colour) {
        crew.drawPortrait(x - 2, y - 2)

        resourceNumFont.drawString(x + 30f, y + 21f, crew.name, textColour)
    }

    private fun drawLostCrew(crew: RemoveCrewEval, x: Int, y: Int): Int {
        crew.crew.drawPortrait(x - 2, y - 2, false)

        val messageKey = if (crew.info.turnHostile) "traitor_crew" else "dead_crew"
        val message = game.translator[messageKey].replaceArg(crew.crew.info.name)
        resourceNumFont.drawString(x + 30f, y + 21f, message, Constants.SYS_ENERGY_BROKEN)

        return TEXT_ROW_HEIGHT + ROW_GAP
    }

    /**
     * Checks if we've got all the stuff required for an event (both
     * consumables and scrap if they're subtracted by the event, and
     * also equipment/crew used for blue options).
     */
    private fun isConditionsSatisfied(event: EvaluatedEvent): Boolean {
        if (event.isContinue)
            return true

        val res = event.resources
        val resourceShips = if (headless && !headlessPersonalCoop) {
            game.getHeadlessCoopPlayerShips().ifEmpty { listOf(playerShip) }
        } else {
            listOf(playerShip)
        }

        // A hull repair that costs something (as a repair station's) has
        // nothing to buy with the hull already whole
        val repairOnly = res.damage.isNotEmpty() && res.damage.all { it.amount < 0 && it.system == null }
        for (ship in resourceShips) {
            if (ship.scrap < -res.scrap)
                return false
            if (ship.missilesCount < -res.missiles)
                return false
            if (ship.dronesCount < -res.droneParts)
                return false
            if (ship.fuelCount < -res.fuel)
                return false
            if (res.scrap < 0 && repairOnly && ship.health >= ship.maxHealth)
                return false
        }

        return hasRequiredEquipment(event)
    }

    /**
     * Checks if the player has all the stuff requiredd for an event,
     * excluding resources.
     *
     * This is distinct from [isConditionsSatisfied], since the option is hidden
     * if the user lacks any of the required equipment.
     */
    private fun hasRequiredEquipment(event: EvaluatedEvent): Boolean {
        if (event.isContinue)
            return true

        // Check for the option requirement, which is usually used
        // for blue-option requirements.
        return event.choice?.let { checkReq(it) } ?: true
    }

    internal fun checkReq(choice: Choice): Boolean {
        val req = choice.req ?: return true

        // The events viewer opens every blue option (see EventsDemo)
        if (XftlDebug.eventsDemo != null)
            return true

        val ships = if (headless && !headlessPersonalCoop) {
            game.getHeadlessCoopPlayerShips().ifEmpty { listOf(playerShip) }
        } else {
            listOf(playerShip)
        }
        return ships.any { ship ->
            BlueOptions.meets(
                ship, game.blueprintManager, req, choice.minLevel, choice.maxLevel
            )
        }
    }

    override fun updateUI(x: Int, y: Int) {
        super.updateUI(x, y)

        hoveredOption = null
        for ((i, bb) in optionBoundingBoxes.withIndex()) {
            if (bb.contains(x.f, y.f)) {
                hoveredOption = i
            }
        }
    }

    override fun mouseClick(button: Int, x: Int, y: Int) {
        if (button != Input.MOUSE_LEFT_BUTTON) return

        val idx = hoveredOption ?: return

        selectOption(idx)
    }

    override fun escapePressed() {
        game.shipUI.showPauseWindow()
    }

    /**
     * What the automatic playtest picked in an event: the event's id and
     * text, the option's text, whether it was a blue option, and the quest
     * it started, if any.
     */
    // serialId is the event's deserialisation ID, which starts with the name
    // of the event (or event list, or ship) it's part of; it's null for the
    // synthetic continue and reward windows
    class AutoChoice(
        val eventId: String, val serialId: String?, val text: String, val option: String,
        val blue: Boolean, val quest: String?
    )

    /**
     * Pick one of the options the player could pick, for the automatic
     * playtest, which just presses on: a blue option if there is one (the
     * ship usually has what it takes), or else the first one that doesn't
     * take on or give up crew, or open a store (never the debug option that skips the
     * event). When it's [cautious] (its ship's in no state for a fight), it
     * leaves out the options that start one or damage the hull, if there are
     * others. Returns what it picked, or null if there's nothing to pick.
     */
    fun autoChoose(cautious: Boolean = false): AutoChoice? {
        if (syntheticEvents.isNotEmpty()) {
            val text = syntheticEvents.first().text
            selectOption(0)
            return AutoChoice("(reward)", null, text, "Continue", false, null)
        }
        val event = currentEvent ?: return null
        val allowed = options.indices.filter { !options[it].isDebugSkip && isConditionsSatisfied(options[it]) }
        if (allowed.isEmpty())
            return null
        fun risky(i: Int): Boolean {
            val option = options[i]
            if (option.isContinue)
                return false
            val next = option.event
            // (a ship turning hostile is a fight, whether it's a new one or
            // the one already at the beacon, as with vanilla's slaver)
            return next.loadShipHostile == true || next.hullDamage.any { it.amount > 0 }
        }
        val choices = if (cautious) allowed.filterNot(::risky).ifEmpty { allowed } else allowed
        fun pressesOn(i: Int): Boolean {
            val option = options[i]
            return option.isContinue ||
                    (option.event.addedCrew.isEmpty() && option.event.removedCrew.isEmpty() && !option.event.isStore)
        }
        val pick = choices.firstOrNull { options[it].choice?.blue == true && pressesOn(it) }
            ?: choices.firstOrNull(::pressesOn) ?: choices.first()
        val option = options[pick]
        val result = AutoChoice(
            if (event.isContinue) "(continue)" else event.event.debugId,
            if (event.isContinue) null else event.event.deserialisationId,
            event.text ?: "",
            option.choiceText,
            option.choice?.blue == true,
            if (option.isContinue) null else option.event.questName
        )
        selectOption(pick)
        return result
    }

    internal fun headlessSnapshot(): HeadlessEventSnapshot? {
        check(headless) { "Only headless event sessions can be inspected this way" }

        val synthetic = syntheticEvents.firstOrNull()
        if (synthetic != null) {
            return HeadlessEventSnapshot(
                "synthetic",
                synthetic.text,
                "",
                eventRewardSnapshot(synthetic.resources),
                listOf(EventChoiceSnapshot("continue", game.translator["continue"], false, true, eventRewardSnapshot(ResourceSet()))),
            )
        }

        val event = currentEvent ?: return null
        return HeadlessEventSnapshot(
            event.event.deserialisationId,
            event.text ?: "",
            extraText,
            eventRewardSnapshot(event.resources, game.isCoopCombatRewardEvent(event.event)),
            options.mapNotNull { option ->
                if (option.isDebugSkip)
                    return@mapNotNull null
                EventChoiceSnapshot(
                    option.headlessChoiceId,
                    option.choiceText,
                    option.choice?.blue == true,
                    isConditionsSatisfied(option),
                    eventRewardSnapshot(if (option.isContinue) ResourceSet() else option.choiceResources),
                )
            },
        )
    }

    internal fun headlessChoose(choiceId: String): Boolean {
        check(headless) { "Only headless event sessions can be controlled this way" }
        if (syntheticEvents.isNotEmpty()) {
            if (choiceId != "continue")
                return false
            selectOption(0)
            return true
        }
        if (currentEvent == null)
            return false
        val index = options.indexOfFirst { !it.isDebugSkip && it.headlessChoiceId == choiceId }
        if (index < 0 || !isConditionsSatisfied(options[index]))
            return false
        selectOption(index)
        return true
    }

    private fun eventRewardSnapshot(resources: ResourceSet, combatScrapReward: Boolean = false): EventRewardSnapshot {
        val coopShips = if (headlessPersonalCoop) listOf(playerShip) else game.headlessCoopPlayerShips
        val itemIdsBySeat = if (headless && (headlessPersonalCoop || coopShips.size > 1) && resources.hasRandomRewardItems) {
            coopShips.mapNotNull { ship ->
                val seatId = if (ship === game.player) 1 else game.opponentFor(ship)?.coopSeatId
                seatId?.let {
                    it to resources.itemsForCoopShip(game, ship).map { item -> item.name }
                }
            }.toMap()
        } else {
            emptyMap()
        }
        val resourceAmounts = resources.entries.associate { it.key.name to it.value }.toMutableMap()
        if (combatScrapReward && coopShips.size > 1)
            resourceAmounts[Resource.SCRAP.name] = game.previewCoopCombatScrapShare(resources.scrap)
        return EventRewardSnapshot(
            resourceAmounts,
            resources.items.map { it.name },
            resources.crew.map { it.race.name to it.name },
            resources.lostCrew.map { it.crew.info.name },
            resources.intruders.map { it.race.name to it.name },
            resources.damage.map { Triple(it.amount, it.system, it.effectFire to it.effectBreach) },
            resources.upgrades.map { it.system to it.amount },
            resources.modifyPursuit,
            itemIdsBySeat,
        )
    }

    fun selectOption(idx: Int) {
        // Pressing continue on a synthetic event closes it
        val syntheticEvent = syntheticEvents.firstOrNull()
        if (syntheticEvent != null) {
            if (idx == 0) {
                syntheticEvents.removeAt(0)

                if (headlessPersonalCoop)
                    game.giveHeadlessCoopPersonalEventResources(syntheticEvent.resources, playerShip)
                else
                    game.givePlayerResources(syntheticEvent.resources)

                // Re-calculate the bounding boxes now the event is visible again
                optionBoundingBoxes.clear()

                // Check if we're out of stuff to show and have to close
                checkClosed()
            }

            return
        }

        // If syntheticEvent is empty, then currentEvent must not be null.
        val event = currentEvent!!

        if (idx < 0 || idx >= options.size)
            return

        val choice = options[idx]

        // Block the selection of disabled options
        if (!isConditionsSatisfied(choice))
            return

        // The debug option closes the event without any of its effects,
        // including fighting any ship it brought along (or, at the
        // Mainframe, beats the phase, see InGameState.debugSkipEvent).
        if (choice.isDebugSkip) {
            currentEvent = null
            game.debugSkipEvent()
            checkClosed()
            return
        }

        // Add any resources the currently-visible event dropped.
        addResources(event)

        if (choice.isContinue) {
            currentEvent = null
            checkClosed()
            return
        }

        loadEvent(choice)
    }

    /**
     * Add a paragraph to the end of the current event's text, such as the
     * Distraction Buoys' message on a sector's start event.
     */
    fun appendText(text: String) {
        extraText += "\n\n" + text
    }

    fun addSyntheticEvent(syntheticEvent: SyntheticEvent) {
        syntheticEvents.add(syntheticEvent)

        // Re-calculate the bounding boxes to only show the continue option.
        optionBoundingBoxes.clear()
    }

    private fun addResources(event: EvaluatedEvent) {
        val playerShips = if (headless && !headlessPersonalCoop) {
            game.getHeadlessCoopPlayerShips().ifEmpty { listOf(playerShip) }
        } else {
            listOf(playerShip)
        }
        val combatScrapReward = headless && !headlessPersonalCoop && game.consumeCoopCombatRewardEvent(event.event)
        if (headlessPersonalCoop)
            game.giveHeadlessCoopPersonalEventResources(event.resources, playerShip)
        else if (headless && playerShips.size > 1 && combatScrapReward)
            game.giveHeadlessCoopCombatEventResources(event.resources, event.event)
        else if (headless && playerShips.size > 1)
            game.giveHeadlessCoopEventResources(event.resources, event.event)
        else
            game.givePlayerResources(event.resources)

        // Remove blueprints
        removeStuff@ for (name in event.event.removedStuff) {
            val blueprint = game.blueprintManager[name]
            if (blueprint is BlueprintList) {
                // Try and remove one item from the list.
                // This isn't used in vanilla, but seems like a logical behaviour
                // that mods will probably use.
                for (item in blueprint.list().shuffled()) {
                    if (playerShip.removeBlueprint(item)) {
                        playerShips.drop(1).forEach { it.removeBlueprint(item) }
                        continue@removeStuff
                    }
                }
            } else {
                // Cast is safe, as IBlueprint is always either
                // Blueprint or BlueprintList.
                playerShips.forEach { it.removeBlueprint(blueprint as Blueprint) }
            }
        }

        // Apply the status effects
        effectLoop@ for (effect in event.event.statuses) {
            val beacon = game.currentBeacon
            if (effect.target == EventStatus.Target.PLAYER) {
                val system = playerShip.systems.firstOrNull { it.codename == effect.system }
                if (system == null) {
                    println("Warning: event '${event.event.debugId}' is applying a status effect to system '${effect.system}', which ship PLAYER doesn't have!")
                    continue@effectLoop
                }
                val maxPower: Int? = when (effect.op) {
                    EventStatus.Operation.CLEAR -> null
                    EventStatus.Operation.DIVIDE -> system.energyLevels / effect.amount
                    EventStatus.Operation.LIMIT -> effect.amount
                    EventStatus.Operation.LOSS -> system.energyLevels - effect.amount
                }
                if (maxPower == null) {
                    beacon.powerLimitEffects.remove(system.codename)
                } else {
                    beacon.powerLimitEffects[system.codename] = maxPower.coerceIn(0..system.energyLevels)
                }
                playerShips.forEach { it.updateScriptedPowerLimits() }
            } else {
                val ship = game.enemy
                    ?: error("Cannot add enemy status in event '${event.event.debugId}' where no enemy is present!")
                val system = ship.systems.firstOrNull { it.codename == effect.system }
                if (system == null) {
                    println("Warning: event '${event.event.debugId}' is applying a status effect to system '${effect.system}', which ship ENEMY doesn't have!")
                    continue@effectLoop
                }
                val maxPower: Int? = when (effect.op) {
                    EventStatus.Operation.CLEAR -> null
                    EventStatus.Operation.DIVIDE -> system.energyLevels / effect.amount
                    EventStatus.Operation.LIMIT -> effect.amount
                    EventStatus.Operation.LOSS -> system.energyLevels - effect.amount
                }
                system.scriptedPowerLimit = maxPower
            }
        }

        if (event.event.revealMap) {
            val sector = game.currentBeacon.sector
            sector.mapRevealed = true
            // Half the time, the scouting gets through the mirages too
            if (Random.nextInt(100) < Mirage.SCOUTING_CHANCE)
                sector.mirageScouted = true
        }
    }

    private fun getHullDamageText(resourceSet: ResourceSet): Pair<String?, Colour> {
        val baseDamage = resourceSet.damage.sumOf { it.amount }

        if (baseDamage < 0) {
            // Limit the displayed health gain if some will be wasted
            // because the player will have full health. With the hull
            // already whole, it still says what was repaired (the event's
            // whole amount), rather than leaving the rewards box empty.
            val realHealing = min(playerShip.maxHealth - playerShip.health, -baseDamage)
            val shown = if (realHealing > 0) realHealing else -baseDamage

            val message = game.translator["heal_alert"].replaceArg(shown)
            return Pair(message, Constants.SYS_ENERGY_ACTIVE)
        }

        val realDamage = min(playerShip.health, baseDamage)
        val message = game.translator["damage_alert"].replaceArg(realDamage)
        return Pair(message, Constants.SYS_ENERGY_BROKEN)
    }

    private fun getUpgradeText(upgrade: EventSystemUpgrade): Pair<String, Colour> {
        val isReactor = upgrade.system == "reactor"
        val system = playerShip.systems.firstOrNull { it.codename == upgrade.system }
        val systemName = game.translator[upgrade.system]

        if (system == null && !isReactor) {
            val message = game.translator["upgrade_fail_missing"].replaceArg(systemName)
            return Pair(message, Colour.white)
        }

        val isMaxed = when {
            isReactor -> playerShip.purchasedReactorPower >= playerShip.maxReactorPower
            else -> system!!.energyLevels >= system.blueprint.maxPower
        }

        if (isMaxed) {
            val message = game.translator["upgrade_fail_max"].replaceArg(systemName)
            return Pair(message, Colour.white)
        }

        val message = game.translator["upgrade_success"]
            .replaceArg(systemName).replaceArg(upgrade.amount, 2)
        return Pair(message, Constants.SYS_ENERGY_ACTIVE)
    }

    private fun getFleetPursuitText(amount: Int): Pair<String, Colour> {
        when {
            amount == 1 -> {
                val message = game.translator["fleet_speed_1"]
                return Pair(message, Constants.SYS_ENERGY_BROKEN)
            }

            amount > 1 -> {
                val message = game.translator["fleet_speed"].replaceArg(amount)
                return Pair(message, Constants.SYS_ENERGY_BROKEN)
            }

            amount == -1 -> {
                // (a delay's good news, so it's green, as an upgrade is)
                val message = game.translator["fleet_delayed_1"]
                return Pair(message, Constants.SYS_ENERGY_ACTIVE)
            }

            else -> {
                val message = game.translator["fleet_delayed"].replaceArg(-amount)
                return Pair(message, Constants.SYS_ENERGY_ACTIVE)
            }
        }
    }

    private fun checkClosed() {
        if (syntheticEvents.isNotEmpty() || currentEvent != null)
            return

        close()
    }

    fun saveToXML(elem: Element, refs: ObjectRefs) {
        if (headless)
            elem.setAttribute("extraText", extraText)
        currentEvent?.let { event ->
            val currentEventElem = Element("currentEvent")
            saveEEToXML(event, currentEventElem, refs)
            if (headless && game.isCoopCombatRewardEvent(event.event))
                currentEventElem.setAttribute("combatReward", "true")
            elem.addContent(currentEventElem)
        }

        for (ev in syntheticEvents) {
            val syntheticElem = Element("syntheticEvent")
            SaveUtil.addAttr(syntheticElem, "text", ev.text)
            elem.addContent(syntheticElem)

            val resourcesElem = Element("resources")
            ev.resources.saveToXML(resourcesElem, refs, checkpointReward = headless)
            syntheticElem.addContent(resourcesElem)
        }

        for (option in options) {
            // This is added back when loading, if debug mode is still on
            if (option.isDebugSkip)
                continue

            val optionElem = Element("option")
            saveEEToXML(option, optionElem, refs)
            elem.addContent(optionElem)
        }
    }

    /**
     * Deserialise an event window from XML
     */
    constructor(game: InGameState, playerShip: Ship, elem: Element, refs: RefLoader, close: () -> Unit)
            : this(game, playerShip, close, false) {
        loadFromXML(elem, refs)
    }

    private fun loadFromXML(elem: Element, refs: RefLoader) {
        extraText = elem.getAttributeValue("extraText").orEmpty()
        val currentEventElem = elem.getChild("currentEvent")
        if (currentEventElem != null) {
            currentEvent = loadEEFromXML(currentEventElem, refs).also {
                if (headless && currentEventElem.getAttributeValue("combatReward") == "true")
                    game.markCoopCombatRewardEvent(it.event)
            }
        }

        for (syntheticElem in elem.getChildren("syntheticEvent")) {
            val text = SaveUtil.getAttr(syntheticElem, "text")
            val event = SyntheticEvent(text)

            val resourcesElem = syntheticElem.getChild("resources")
            event.resources += ResourceSet(resourcesElem, refs, game)

            syntheticEvents += event
        }

        val loadedOptions = ArrayList<EvaluatedEvent>()
        for (optionElem in elem.getChildren("option")) {
            loadedOptions.add(loadEEFromXML(optionElem, refs))
        }
        options = when (currentEvent) {
            null -> loadedOptions
            else -> withDebugOptions(loadedOptions)
        }
    }

    private fun saveEEToXML(event: EvaluatedEvent, elem: Element, refs: ObjectRefs) {
        if (event.isContinue) {
            elem.setAttribute("continue", "true")
            return
        }

        SaveUtil.addAttr(elem, "eventId", event.event.deserialisationId)
        SaveUtil.addAttr(elem, "choiceId", event.choice?.deserialisationId ?: "")
        SaveUtil.addAttrInt(elem, "seed", event.seed)
        if (headless) {
            val reward = Element("resources")
            event.resources.saveToXML(reward, refs, checkpointReward = true)
            elem.addContent(reward)
        }
    }

    private fun loadEEFromXML(elem: Element, refs: RefLoader): EvaluatedEvent {
        if (elem.getAttributeValue("continue") == "true") {
            return continueEvent
        }

        val eventId = SaveUtil.getAttr(elem, "eventId")
        val event = game.eventManager.getByDeserialisationId(eventId)
        var choiceId: String? = SaveUtil.getAttr(elem, "choiceId")
        if (choiceId == "") {
            choiceId = null
        }
        val choice = choiceId?.let { game.eventManager.getChoiceByDeserialisationId(it) }

        val seed = SaveUtil.getAttrInt(elem, "seed")

        val savedResources = elem.getChild("resources")?.let { ResourceSet(it, refs, game) }
        return EvaluatedEvent(event, game, choice, seed, resourceShip = personalResourceShip, savedResources = savedResources)
    }

    /**
     * Represents an event that doesn't appear in XML, but is inserted by
     * code when something happens. This includes breaking down duplicate
     * augments, and the crew clone success/failure messages.
     */
    class SyntheticEvent(val text: String) {
        val resources = ResourceSet()
    }

    /**
     * Represents an event with all the random stuff resolved, such as the title, text and choice text (if applicable)
     */
    private class EvaluatedEvent(
        private val eventInt: Event?,
        game: InGameState,
        val choice: Choice?,
        val seed: Int,
        /**
         * True for the option that skips the event, in debug mode. This is
         * otherwise treated like a continue option.
         */
        val isDebugSkip: Boolean = false,
        val resourceShip: Ship? = null,
        savedResources: ResourceSet? = null,
    ) {
        // The order this is used in must be deterministic, so only
        // the resources can lazy-use this.
        private val rand = Random(seed)

        val isContinue: Boolean = eventInt == null
        val event: Event get() = eventInt ?: throw Exception("Continue does not have an event")
        val resources by lazy { savedResources ?: event.resolveResources(game, rand, resourceShip) }
        val text: String? = eventInt?.text?.resolve(rand)

        /**
         * If this event is being displayed as a choice inside another event,
         * this is the text it's option uses.
         */
        private val rawChoiceText: String = when {
            isDebugSkip -> DEBUG_SKIP_TEXT
            else -> choice?.text?.resolve(rand) ?: game.translator["continue"]
        }

        /**
         * The choice's text, with "\1" in it (an XFTL extension) as what the
         * choice costs: the scrap, missiles, drone parts or fuel its event
         * takes, which may be more further into the game (see
         * Event.sectorScaledItems), so the text can't say it itself.
         */
        val choiceText: String
            get() {
                if ("\\1" !in rawChoiceText || isContinue)
                    return rawChoiceText
                val res = resources
                val cost = listOf(res.scrap, res.missiles, res.droneParts, res.fuel).firstOrNull { it < 0 } ?: return rawChoiceText
                return rawChoiceText.replace("\\1", (-cost).toString())
            }

        /**
         * The seeds used to initialise [EvaluatedEvent]s for each of
         * the choices contained within this event.
         *
         * Note that unlike [choiceText], [choiceResources] and [choice], this
         * field refers to the choices nested inside this event - NOT stuff
         * related to when this event is being used as a choice inside another
         * event.
         */
        val choiceSeeds: List<Int> = when {
            isContinue -> emptyList()
            else -> (0 until event.choices.size).map { rand.nextInt() }
        }

        /**
         * The resources that should be displayed in a choice. This filters out
         * crew losses, hidden items, and anything else that shouldn't show up.
         */
        val choiceResources: ResourceSet by lazy {
            val result = ResourceSet()

            // If hidden is set, don't show any resources.
            if (choice?.hidden == true)
                return@lazy result

            result += resources
            result.lostCrew.clear()
            result.damage.clear()
            result.upgrades.clear()
            result.modifyPursuit = 0

            if (event.itemsModifySteal) {
                result.scrap = 0
                result.fuel = 0
                result.droneParts = 0
                result.missiles = 0
            }

            return@lazy result
        }

        val headlessChoiceId: String get() = choice?.deserialisationId ?: "continue"
    }

    companion object {
        internal fun restoreHeadless(
            game: InGameState,
            ship: Ship,
            element: Element,
            refs: RefLoader,
            gate: HeadlessEventShipLoadGate? = null,
        ): DialogueWindow =
            DialogueWindow(game, ship, {}, headless = true, headlessPersonalCoop = gate != null, shipLoadGate = gate)
                .also { it.loadFromXML(element, refs) }

        internal fun forHeadless(
            game: InGameState,
            playerShip: Ship,
            startingEvent: Event,
            seed: Int,
            personalCoop: Boolean = false,
            shipLoadGate: HeadlessEventShipLoadGate? = null,
            close: () -> Unit,
        ): DialogueWindow {
            val window = DialogueWindow(
                game,
                playerShip,
                close,
                headless = true,
                headlessPersonalCoop = personalCoop,
                shipLoadGate = shipLoadGate,
            )
            window.loadEvent(EvaluatedEvent(startingEvent, game, null, seed, resourceShip = window.personalResourceShip))
            return window
        }

        // Not translated, as it's only for debugging
        private const val DEBUG_SKIP_TEXT = "(DEBUG) Skip Event"
        private val TEXT_OPTION_DEBUG = Colour(255, 80, 80)

        private const val FONT_HEIGHT = 11

        // How tall a line of text's row in the rewards box is, and the gap
        // after every row (see findResourceBoxSize)
        private const val TEXT_ROW_HEIGHT = 26
        private const val ROW_GAP = 6

        private const val BASE_WIDTH = 602
        private const val BASE_HEIGHT = 377
        // Below the last option, and either side of a wide rewards box
        private const val BOTTOM_PADDING = 10
        private const val BOX_SIDE_PADDING = 30

        // Text-only options (no resources) are spaced 32 pixels apart
        private const val TEXT_OPTION_SPACING = 32

        // The pixels between the top of an option and where it's text is placed
        private const val TEXT_OPTION_TOP_OFFSET = 15
        private const val TEXT_OPTION_BOTTOM_MARGIN = TEXT_OPTION_SPACING - TEXT_OPTION_TOP_OFFSET

        private const val RESOURCE_BOTTOM_MARGIN = 10

        // The least room between an event's text (the last line's baseline)
        // and its rewards' box, and between the box and the options. These
        // are what a box of one row has anyway, centred 43 pixels below the
        // text with the options 95 pixels below it, so only taller boxes move.
        private const val RESOURCE_TOP_MARGIN = 27
        private const val RESOURCE_OPTIONS_MARGIN = 36

        private const val RESOURCE_LEFT_START = 5
        private const val RESOURCE_ICON_SPACING = 30
        private const val RESOURCE_RIGHT_SPACING = 9
    }
}
