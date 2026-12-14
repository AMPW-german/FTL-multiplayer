package xyz.znix.xftl.game

import xyz.znix.xftl.GameText
import xyz.znix.xftl.systems.Cloaking
import xyz.znix.xftl.*
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.crew.SkillLevel
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.systems.Doors
import xyz.znix.xftl.systems.Sensors
import xyz.znix.xftl.systems.SystemBlueprint
import xyz.znix.xftl.weapons.*
import kotlin.math.max

// TODO vertically offset all the non-system boxes correctly

class InfoPanel(private val game: InGameState) {
    private val systemLevelFont = game.getFont("JustinFont10")
    private val numberFont = game.getFont("num_font")
    private val titleFont = game.getFont("c&cnew", 2f)
    private val descriptionFont = game.getFont("JustinFont10")
    private val tipFont = game.getFont("JustinFont8")

    var position: IPoint = ConstPoint.ZERO

    fun drawAugment(blueprint: AugmentBlueprint) {
        drawDescriptionBox(blueprint.title, blueprint.desc, null, emptyList(), INFO_HEIGHT_AUGMENT)
    }

    fun drawItem(blueprint: ItemBlueprint) {
        drawDescriptionBox(blueprint.title, blueprint.desc, null, emptyList(), INFO_HEIGHT_ITEM)
    }

    // (without the tip under it, with [withTip] false, as the statistics
    // screen shows it, the tip being for buying it)
    fun drawDrone(blueprint: DroneBlueprint, withTip: Boolean = true) {
        val lines = ArrayList<String>()
        lines += game.translator["required_power"].replaceArg(blueprint.power)
        lines += game.translator["drone_required"]
        drawDescriptionBox(blueprint.title, blueprint.desc, blueprint.tip.takeIf { withTip }, lines, INFO_HEIGHT_DRONE)
    }

    fun drawWeapon(blueprint: AbstractWeaponBlueprint, withTip: Boolean = true) {
        val lines = ArrayList<String>()

        // Properly calculate the effective system and crew damage.
        val damage = Damage(blueprint)

        // Build all the weapon attributes that appear when hovering over it

        // A combined weapon (see WeaponSizes) says what it does first
        if (blueprint.isCombined) {
            val key = if (blueprint is BeamBlueprint) "xftl_weapon_combined_beam" else "xftl_weapon_combined"
            lines += game.translator[key].replaceArg(blueprint.combinedCount)
        }
        lines += game.translator["required_power"].replaceArg(blueprint.power)
        lines += game.translator["charge_time"].replaceArg(UIUtils.formatFloat(blueprint.chargeTime))
        if (blueprint.boost?.type == AbstractWeaponBlueprint.BoostType.COOLDOWN) {
            val maxBoost = blueprint.boost.maxCount * blueprint.boost.perShot
            lines += game.translator["boost_power_speed"]
            lines += game.translator["speed_cap"].replaceArg(maxBoost)
        }
        if (blueprint.boost?.type == AbstractWeaponBlueprint.BoostType.DAMAGE) {
            // We have to include the initial damage in the max value shown.
            // How does vanilla FTL do this?
            val baseDamage = max(blueprint.damage, blueprint.ionDamage)
            val maxDamage = blueprint.boost.maxCount * blueprint.boost.perShot + baseDamage
            lines += game.translator["boost_power_damage"]
            lines += game.translator["damage_cap"].replaceArg(maxDamage)
        }
        if (blueprint.missilesUsed > 0) {
            lines += game.translator["requires_missiles"]
        }
        if (blueprint is FlakBlueprint) {
            lines += game.translator["shots"].replaceArg(blueprint.projectileCount)
        } else if (blueprint.shots != 1 || blueprint is LaserBlueprint) {
            lines += game.translator["shots"].replaceArg(blueprint.shots)
        }
        if (blueprint.chargeLevels != null) {
            lines += game.translator["charge"].replaceArg(blueprint.chargeLevels)
        }
        if (blueprint is BeamBlueprint) {
            lines += game.translator["damage_room"].replaceArg(blueprint.damage)
        } else {
            lines += game.translator["damage_shot"].replaceArg(blueprint.damage)
        }
        if (blueprint.shieldPiercing != 0) {
            lines += game.translator["shield_piercing"].replaceArg(blueprint.shieldPiercing)
        }
        // How many layers of shields a beam gets through: as many as its
        // damage and shield piercing are more than them (an XFTL line, to
        // make the combined beams' extra piercing clear, see WeaponSizes)
        if (blueprint is BeamBlueprint && blueprint.damage > 0) {
            lines += game.translator["xftl_max_piercing"].replaceArg(blueprint.maxPiercing)
        }
        addChanceString(lines, "fire_chance", blueprint.fireChance)
        addChanceString(lines, "breach_chance", blueprint.breachChance)
        addChanceString(lines, "stun_chance", blueprint.stunChance)
        if (blueprint.ionDamage != 0) {
            lines += game.translator["ion_damage"].replaceArg(blueprint.ionDamage)
        }
        if (damage.effectiveCrewDamage != 0) {
            lines += game.translator["personnel_damage"].replaceArg(damage.effectiveCrewDamage)
        }
        if (damage.effectiveSysDamage != blueprint.damage) {
            lines += game.translator["system_damage"].replaceArg(damage.effectiveSysDamage)
        }
        if (blueprint.hullBust != 0) {
            lines += game.translator["double_damage"]
        }

        drawDescriptionBox(blueprint.title, blueprint.desc, blueprint.tip.takeIf { withTip }, lines, INFO_HEIGHT_WEAPON)
    }

    fun drawCrew(g: Graphics, info: LivingCrewInfo) {
        val raceName = game.translator[info.race.title!!]
        val title = GameText.literal("${info.name} ($raceName)")
        val powers = info.race.powerStringIds.map { "-" + game.translator[it] }
        drawDescriptionBox(title, info.race.desc, null, powers, INFO_HEIGHT_CREW)

        // Draw the skills box: two to a row, vanilla's six as vanilla has
        // them, and XFTL's two (the Drones and Life Support skills) in a row of their
        // own at the bottom (see CREW_PANEL_ORDER). Each row's as tall as
        // its longer description needs, two lines at the least, as vanilla's.
        val skills = CREW_PANEL_ORDER.filterNot { game.isCoopMultiplayer && it.isExtendedManningSkill }
        val descriptions = skills.map { skill ->
            val level = info.getSkillLevel(skill)
            val description = game.translator[skill.textKey + "_skill_infobox"]
                .replaceArg(skill.getDescription(game, level))
            tipFont.wrapString(description, 140)
        }
        val rowHeights = descriptions.chunked(2).map { row ->
            SKILL_ROW_BASE_HEIGHT + maxOf(2, row.maxOf { it.size }) * SKILL_LINE_HEIGHT
        }
        val skillsY = position.y + INFO_HEIGHT_CREW + 24
        game.windowRenderer.render(position.x, skillsY, 323, 44 + rowHeights.sum())

        val leftIconX = position.x + 9
        val rightIconX = position.x + 164

        titleFont.drawString(position.x + 28f, skillsY + 32f, game.translator["crew_skills"], Colour.white)

        for ((index, skill) in skills.withIndex()) {
            val row = index / 2
            val iconX = when {
                index == skills.size - 1 && index % 2 == 0 -> (leftIconX + rightIconX) / 2
                index % 2 == 0 -> leftIconX
                else -> rightIconX
            }
            val iconY = skillsY + 46 + rowHeights.take(row).sum()

            val skillLevel = info.getSkillLevel(skill)
            val iconColour = when {
                skillLevel.isMax -> Constants.SYS_ENERGY_REPAIR
                skillLevel.isPartial -> Constants.SYS_ENERGY_ACTIVE
                else -> Constants.UI_BACKGROUND_GLOW_COLOUR
            }
            val icon = game.getImg(skill.iconPath)
            icon.draw(iconX, iconY, iconColour)

            // Draw the skill bar
            info.drawSkillProgressBar(g, iconX + 30, iconY + 8, 111, 9, skill)

            // Draw the description text
            val textCentreX = iconX + 85
            for ((i, line) in descriptions[index].withIndex()) {
                val lineY = iconY + 32 + i * SKILL_LINE_HEIGHT
                tipFont.drawStringCentred(textCentreX.f, lineY.f, 0f, line, Colour.white)
            }
        }
    }

    /**
     * Note: this does not render the system power bars!
     *
     * Returns how much taller than usual the box is, for lines (such as the
     * drones system's free drone) that don't fit in it, to pass on to
     * [drawSystemPowerBox].
     */
    fun drawDescriptionBoxSystem(blueprint: SystemBlueprint, extraLines: List<String> = emptyList()): Int {
        val desc = if (blueprint.info == Cloaking.INFO) cloakingDescription(blueprint.desc) else blueprint.desc
        return drawDescriptionBox(blueprint.title, desc, null, extraLines, INFO_HEIGHT_SYSTEM) - INFO_HEIGHT_SYSTEM
    }

    /**
     * Note: this does not render the system power bars!
     */
    fun drawDescriptionBoxSystem(system: AbstractSystem) {
        // The artillery system uses it's weapon's title/description.
        val desc = if (system is Cloaking) cloakingDescription(system.description) else system.description
        drawDescriptionBox(system.title, desc, null, emptyList(), INFO_HEIGHT_SYSTEM)
    }

    // Cloaking's description, with the evasion it gives the player's ship
    // (less than it says, for a bigger ship, see Cloaking.withEvasion)
    private fun cloakingDescription(desc: GameText?): GameText? {
        val text = desc?.get(game.translator) ?: return null
        return GameText.literal(Cloaking.withEvasion(text, game.player))
    }

    fun drawDescriptionBox(
        title: GameText?,
        description: GameText?,
        tip: GameText?,
        extraLines: List<String>,
        minHeight: Int
    ): Int {
        val titleLines = title?.get(game.translator)?.let { titleFont.wrapString(it, 310) } ?: emptyList()
        val descriptionLines = description?.get(game.translator)?.let { descriptionFont.wrapString(it, 310) }
        val extraWrapped = extraLines.flatMap { descriptionFont.wrapString(it, 310) }

        // The box grows to fit text that's longer than usual (such as a
        // system's free drone, when its name wraps onto a second line), as
        // far down as the next line would start
        val textHeight = 30 + titleLines.size * 20 + 3 +
                (descriptionLines?.let { (it.size + 1 + extraWrapped.size) * 17 } ?: 0)
        val height = maxOf(minHeight, textHeight)

        game.windowRenderer.render(position.x, position.y, 333, height)

        var y = position.y + 30

        for (line in titleLines) {
            titleFont.drawString(
                position.x + 11f, y.f,
                line,
                Colour.white
            )
            y += 20
        }

        y += 3

        if (descriptionLines != null) {
            for (line in descriptionLines) {
                descriptionFont.drawString(position.x + 11f, y.f, line, Colour.white)
                y += 17
            }

            // Draw the extra lines, which are for stuff like weapon attributes.
            y += 17
            for (line in extraWrapped) {
                descriptionFont.drawString(position.x + 11f, y.f, line, Colour.white)
                y += 17
            }
        }

        if (tip != null) {
            val tipStr = game.translator[tip]
            val tipLines = tipFont.wrapString(tipStr, 303)

            val tipY = position.y + height + 17
            val tipHeight = 31 + tipLines.size * 15

            game.windowRenderer.render(position.x, tipY, 333, tipHeight)

            var lineY = tipY + 27
            for (line in tipLines) {
                tipFont.drawString(position.x + 13f, lineY.f, line, Colour.white)
                lineY += 15
            }
        }

        return height
    }

    /**
     * Draw the system's levels, [extraHeight] further down than usual, below
     * a description box that's grown that much (see [drawDescriptionBoxSystem]).
     */
    fun drawSystemPowerBox(g: Graphics, system: SystemBlueprint, energyLevels: Int, undoablePower: Int, extraHeight: Int = 0) {
        val x = position.x
        val y = position.y + 133 + extraHeight
        val totalWidth = 333 // Maybe this comes from localisation?

        val scrapIcon = game.getImg("img/upgradeUI/details_scrap.png")

        val maxNonUndoable = energyLevels - undoablePower

        // The sensors and doors have a level past the most they can be
        // upgraded to, which they get by being manned at that level
        val hasMannedLevel = system.info == Sensors.INFO || system.info == Doors.INFO

        // Draw the level text
        for (i in 0 until 8) {
            val canHaveLevel = i < system.maxPower
            val hasLevel = i < energyLevels
            val undoable = hasLevel && i >= maxNonUndoable
            val boxY = y + 192 - i * 26
            val isMannedLevel = hasMannedLevel && i == system.maxPower

            // The details images are drawn on top, so we have to paint
            // the background that the text sits on here.
            g.colour = when (canHaveLevel || isMannedLevel) {
                true -> Constants.UPGRADE_DETAILS_BG_ON
                false -> Constants.UPGRADE_DETAILS_BG_OFF
            }
            g.fillRect(x + 68f, boxY.f, 261f, 24f)

            // That level, which can't be bought, says how it's got instead
            // of its price
            // (with the level's name lined up with the others')
            if (isMannedLevel) {
                systemLevelFont.drawString(x + 74f, boxY + 17f, game.translator["xftl_level_manned"], Colour.white)
                val description = system.info!!.getLevelName(i, game.translator)
                systemLevelFont.drawString(x + 142f, boxY + 17f, description, Colour.white)
                continue
            }

            if (!canHaveLevel) {
                continue
            }

            // Only draw the prices for levels the player can buy or refund.
            if (!hasLevel || undoable) {
                scrapIcon.draw(x + 68, boxY)

                val price = system.upgradeCost.getOrElse(i - 1) { -1 }
                numberFont.drawString(x + 98f, boxY + 19f, price.toString(), Colour.white)
            }

            val description = system.info!!.getLevelName(i, game.translator)
            systemLevelFont.drawString(x + 142f, boxY + 17f, description, Colour.white)
        }

        val offsetY = y + 6 // Due to the ledge at the top of the left side

        // The images are drawn on top of the text
        val leftSideImg = game.getImg("img/upgradeUI/details_base_A.png")
        leftSideImg.draw(x - ShipWindow.GLOW_WIDTH, y - ShipWindow.GLOW_WIDTH)

        val rightSideImg = game.getImg("img/upgradeUI/details_base_C.png")
        val rightX = x + totalWidth + ShipWindow.GLOW_WIDTH - rightSideImg.width
        rightSideImg.draw(rightX, offsetY - ShipWindow.GLOW_WIDTH)

        val middleImg = game.getImg("img/upgradeUI/details_base_B.png")
        val rightSideOfLeftImg = x - ShipWindow.GLOW_WIDTH + leftSideImg.width
        middleImg.draw(
            rightSideOfLeftImg.f, offsetY.f - ShipWindow.GLOW_WIDTH,
            rightX.f, offsetY.f - ShipWindow.GLOW_WIDTH + middleImg.height,
            0f, 0f, middleImg.width.f, middleImg.height.f
        )

        // Finally, draw on the energy bars
        for (i in 0 until system.maxPower) {
            val hasLevel = i < energyLevels
            val undoable = hasLevel && i >= maxNonUndoable

            g.colour = when {
                undoable -> Constants.SYS_ENERGY_PURCHASE_UNDOABLE
                hasLevel -> Constants.SYS_ENERGY_ACTIVE
                else -> Constants.UPGRADE_DETAILS_POWER_OFF
            }
            g.fillRect(x + 20f, y.f + 195 - i * 26, 28f, 18f)
        }
    }

    private fun addChanceString(lines: ArrayList<String>, baseKey: String, chance: Int) {
        // Always look this up to quickly catch invalid keys
        val baseStr = game.translator[baseKey]

        if (chance == 0) {
            return
        }

        val chanceKey = when (chance) {
            in 1..3 -> "chance_low"
            in 4..6 -> "chance_medium"
            else -> "chance_high"
        }

        val chanceStr = game.translator[chanceKey]
        lines += baseStr.replaceArg(chanceStr)
    }

    companion object {
        const val INFO_HEIGHT_SYSTEM = 121
        const val INFO_HEIGHT_AUGMENT = 136
        const val INFO_HEIGHT_CREW = 168

        // The crew's skills panel's rows (see drawCrew): vanilla's 66 pixels
        // for two lines of description, and a line's height more for each
        // line past that
        private const val SKILL_LINE_HEIGHT = 15
        private const val SKILL_ROW_BASE_HEIGHT = 66 - 2 * SKILL_LINE_HEIGHT

        /**
         * The order the crew's skills panel shows the skills in, two to a
         * row: vanilla's six as vanilla has them, then XFTL's Drones and Life
         * Support skills in the bottom row.
         */
        val CREW_PANEL_ORDER: List<Skill> = listOf(
            Skill.PILOTING, Skill.ENGINES, Skill.SHIELDS, Skill.WEAPONS,
            Skill.REPAIRS, Skill.COMBAT, Skill.DRONES, Skill.LIFE_SUPPORT
        )
        const val INFO_HEIGHT_ITEM = 121
        const val INFO_HEIGHT_DRONE = 162
        const val INFO_HEIGHT_WEAPON = 252
    }
}
