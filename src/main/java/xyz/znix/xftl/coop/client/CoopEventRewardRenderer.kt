package xyz.znix.xftl.coop.client

import xyz.znix.xftl.Blueprint
import xyz.znix.xftl.Constants
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.coop.protocol.EventRewardSummary
import xyz.znix.xftl.crew.CrewBlueprint
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.f
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.Resource
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.replaceArg
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint
import kotlin.math.abs
import kotlin.math.max

/**
 * Draws co-op event rewards with the same framed-box presentation as
 * single-player events. The protocol only carries reward summaries, so this
 * resolves their blueprint IDs against the client's matching content.
 */
class CoopEventRewardRenderer(private val scene: InGameState) {
    private val resourceNumFont = scene.getFont("JustinFont10")
    private val font = scene.getFont("JustinFont11Bold")
    private val augmentStringWidth = font.getWidth(scene.translator["augment"])

    data class RewardCrew(val info: LivingCrewInfo?, val name: String)

    data class RewardTextRow(
        val message: String,
        val colour: Colour,
        val textXOffset: Int,
        val rightPadding: Int,
    )

    data class RewardVisual(
        val resources: Map<Resource, Int>,
        val items: List<Blueprint>,
        val crew: List<RewardCrew>,
        val textRows: List<RewardTextRow>,
    ) {
        val hasAnything: Boolean
            get() = resources.isNotEmpty() || items.isNotEmpty() || crew.isNotEmpty() || textRows.isNotEmpty()
    }

    fun visualFor(reward: EventRewardSummary): RewardVisual {
        val resources = buildMap {
            if (reward.fuel != 0) put(Resource.FUEL, reward.fuel)
            if (reward.missiles != 0) put(Resource.MISSILES, reward.missiles)
            if (reward.droneParts != 0) put(Resource.DRONES, reward.droneParts)
            if (reward.scrap != 0) put(Resource.SCRAP, reward.scrap)
        }
        val items = reward.itemBlueprintIds.mapNotNull {
            scene.blueprintManager.getOrNull(it) as? Blueprint
        }
        val crew = reward.crew.map { crewReward ->
            val race = scene.blueprintManager.getOrNull(crewReward.raceBlueprintId) as? CrewBlueprint
            RewardCrew(race?.let { LivingCrewInfo(scene, it, crewReward.name, 0) }, crewReward.name)
        }
        val textRows = buildList {
            for (name in reward.lostCrewNames) {
                val message = scene.translator["dead_crew"].replaceArg(name)
                add(RewardTextRow(message, Constants.SYS_ENERGY_BROKEN, 30, 14))
            }
            if (reward.intruders.isNotEmpty()) {
                add(RewardTextRow(scene.translator["intruder_alert"], Constants.SYS_ENERGY_BROKEN, 32, 30))
            }
            if (reward.damage.isNotEmpty()) {
                val amount = reward.damage.sumOf { it.amount }
                val message = if (amount < 0) {
                    scene.translator["heal_alert"].replaceArg(-amount)
                } else {
                    scene.translator["damage_alert"].replaceArg(amount)
                }
                val colour = if (amount < 0) Constants.SYS_ENERGY_ACTIVE else Constants.SYS_ENERGY_BROKEN
                add(RewardTextRow(message, colour, 30, 30))
            }
            for (upgrade in reward.upgrades) {
                val systemName = scene.translator[upgrade.system]
                val message = scene.translator["upgrade_success"]
                    .replaceArg(systemName)
                    .replaceArg(upgrade.amount, 2)
                add(RewardTextRow(message, Constants.SYS_ENERGY_ACTIVE, 25, 30))
            }
            if (reward.pursuitChange != 0) {
                val amount = reward.pursuitChange
                val (message, colour) = when {
                    amount == 1 -> scene.translator["fleet_speed_1"] to Constants.SYS_ENERGY_BROKEN
                    amount > 1 -> scene.translator["fleet_speed"].replaceArg(amount) to Constants.SYS_ENERGY_BROKEN
                    amount == -1 -> scene.translator["fleet_delayed_1"] to Constants.SYS_ENERGY_ACTIVE
                    else -> scene.translator["fleet_delayed"].replaceArg(abs(amount)) to Constants.SYS_ENERGY_ACTIVE
                }
                add(RewardTextRow(message, colour, 24, 31))
            }
        }
        return RewardVisual(resources, items, crew, textRows)
    }

    fun measure(reward: RewardVisual): IPoint {
        var width = resourceRowWidth(reward.resources)
        var height = 0

        if (reward.resources.isNotEmpty())
            height += TEXT_ROW_HEIGHT + ROW_GAP

        for (bp in reward.items) {
            height += blueprintRowHeight(bp) + ROW_GAP
            width = max(width, blueprintRowWidth(bp))
        }

        for (crew in reward.crew) {
            width = max(width, crewRowWidth(crew))
            height += TEXT_ROW_HEIGHT + ROW_GAP
        }

        for (row in reward.textRows) {
            width = max(width, row.textXOffset + resourceNumFont.getWidth(row.message) + row.rightPadding)
            height += TEXT_ROW_HEIGHT + ROW_GAP
        }

        return ConstPoint(width, height)
    }

    fun draw(g: Graphics, reward: RewardVisual, pos: IPoint, size: IPoint, textColour: Colour) {
        var y = pos.y

        g.colour = Constants.REWARDS_BACKGROUND
        g.fillRect(pos.x.f, y.f, size.x.f, size.y.f)

        g.colour = textColour
        g.drawRect(pos.x.f, y.f, size.x - 1f, size.y - 1f)
        g.drawRect(pos.x.f + 1, y + 1f, size.x - 3f, size.y - 3f)

        var resourceX = pos.x + RESOURCE_LEFT_START + (size.x - resourceRowWidth(reward.resources)) / 2
        for ((resource, amount) in reward.resources.toList().sortedBy { it.first.ordinal }) {
            val colour = if (amount > 0) Constants.REWARDS_ICONS else Constants.REWARDS_NEGATIVE_ICONS
            resource.getIcon(scene).draw(resourceX.f, y.f, colour)
            resourceX += RESOURCE_ICON_SPACING

            val numText = amount.toString()
            resourceNumFont.drawString(resourceX.f, y + 21f, numText, textColour)
            resourceX += resourceNumFont.getWidth(numText) + RESOURCE_RIGHT_SPACING
        }

        if (reward.resources.isNotEmpty())
            y += TEXT_ROW_HEIGHT + ROW_GAP

        for (bp in reward.items) {
            val rowX = pos.x + (size.x - blueprintRowWidth(bp)) / 2
            val height = blueprintRowHeight(bp)
            drawRewardBlueprint(g, bp, rowX, y, height, textColour)
            y += height + ROW_GAP
        }

        for (crew in reward.crew) {
            val rowX = pos.x + (size.x - crewRowWidth(crew)) / 2
            crew.info?.drawPortrait(rowX - 2, y - 2)
            resourceNumFont.drawString(rowX + 30f, y + 21f, crew.name, textColour)
            y += TEXT_ROW_HEIGHT + ROW_GAP
        }

        for (row in reward.textRows) {
            resourceNumFont.drawString((pos.x + row.textXOffset).toFloat(), y + 21f, row.message, row.colour)
            y += TEXT_ROW_HEIGHT + ROW_GAP
        }
    }

    private fun resourceRowWidth(resources: Map<Resource, Int>): Int {
        var width = RESOURCE_LEFT_START
        for ((_, amount) in resources.entries) {
            width += RESOURCE_ICON_SPACING
            width += resourceNumFont.getWidth(amount.toString())
            width += RESOURCE_RIGHT_SPACING
        }
        return width
    }

    private fun blueprintRowWidth(bp: Blueprint): Int = when (bp) {
        is AbstractWeaponBlueprint -> {
            val nameWidth = resourceNumFont.getWidth(scene.translator[bp.title!!])
            val img = bp.getLauncher(scene).getChargedImage(scene)
            10 + img.height + 10 + nameWidth + 16
        }

        is DroneBlueprint -> {
            val nameWidth = resourceNumFont.getWidth(scene.translator[bp.title!!])
            10 + bp.iconSize.x + 8 + nameWidth + 12
        }

        is AugmentBlueprint -> {
            val nameWidth = resourceNumFont.getWidth(bp.translateTitle(scene))
            10 + augmentStringWidth + 8 + nameWidth + 11
        }

        else -> error("Can't draw non-weapon/drone/augment blueprint: $bp")
    }

    private fun blueprintRowHeight(bp: Blueprint): Int = when (bp) {
        is AbstractWeaponBlueprint -> max(TEXT_ROW_HEIGHT, weaponSpan(bp))
        is DroneBlueprint -> max(TEXT_ROW_HEIGHT, bp.iconSize.y)
        is AugmentBlueprint -> TEXT_ROW_HEIGHT
        else -> error("Can't draw non-weapon/drone/augment blueprint: $bp")
    }

    private fun weaponSpan(bp: AbstractWeaponBlueprint): Int {
        val launcher = bp.getLauncher(scene)
        val offsets = bp.copyOffsets(launcher)
        return launcher.getChargedImage(scene).width + offsets.maxOf { it.x } - offsets.minOf { it.x }
    }

    private fun rowTextY(top: Int, height: Int): Float = top + (height - TEXT_ROW_HEIGHT) / 2 + 21f

    private fun drawRewardBlueprint(g: Graphics, bp: Blueprint, boxX: Int, top: Int, height: Int, textColour: Colour) {
        val nameY = rowTextY(top, height)
        when (bp) {
            is AbstractWeaponBlueprint -> {
                val chargedImage = bp.getLauncher(scene).getChargedImage(scene)
                bp.drawLauncherUI(scene, g, boxX + 10f, top + (height - chargedImage.width) / 2f)

                val name = scene.translator[bp.title!!]
                resourceNumFont.drawString(boxX + chargedImage.height + 20f, nameY, name, textColour)
            }

            is DroneBlueprint -> {
                bp.drawIconUI(scene, ConstPoint(boxX + 10 + bp.iconSize.x / 2, top + height / 2))

                val name = scene.translator[bp.title!!]
                val textX = boxX + 10 + bp.iconSize.x + 8
                resourceNumFont.drawString(textX.f, nameY, name, textColour)
            }

            is AugmentBlueprint -> {
                val nameX = boxX + 10 + augmentStringWidth + 8

                font.drawString(boxX + 10f, nameY, scene.translator["augment"], textColour)
                resourceNumFont.drawString(nameX.f, nameY, bp.translateTitle(scene), textColour)
            }

            else -> error("Can't draw non-weapon/drone/augment blueprint: $bp")
        }
    }

    private fun crewRowWidth(crew: RewardCrew): Int = 30 + resourceNumFont.getWidth(crew.name) + 14

    companion object {
        const val TEXT_ROW_HEIGHT = 26
        const val ROW_GAP = 6
        const val FONT_HEIGHT = 11
        const val RESOURCE_BOTTOM_MARGIN = 10
        const val RESOURCE_TOP_MARGIN = 27
        const val RESOURCE_OPTIONS_MARGIN = 36
        const val RESOURCE_LEFT_START = 5
        const val RESOURCE_ICON_SPACING = 30
        const val RESOURCE_RIGHT_SPACING = 9
    }
}
