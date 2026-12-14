package xyz.znix.xftl.game

import xyz.znix.xftl.AbstractSystem
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.rendering.DelayedTooltip
import xyz.znix.xftl.replaceArg
import xyz.znix.xftl.systems.*

/**
 * The tooltip for the button representing each system in the player's power bar.
 */
class SystemButtonTooltip(val game: InGameState, val system: AbstractSystem) : DelayedTooltip(game) {
    override fun getText(): String = textFor(game, system)

    companion object {
        /**
         * The tooltip's text for a system. This is separate so it can be
         * tested without the tooltip's font.
         */
        fun textFor(game: InGameState, system: AbstractSystem): String {
                val power = when (system) {
                    is MainSystem -> system.powerSelected
                    else -> system.undamagedEnergy
                }

                val levelText: String = when {
                    power <= 0 -> game.translator[system.codename + "_off"]
                    else -> {
                        val name = system.info.getLevelName(power - 1, game.translator)

                        game.translator["level"]
                            .replaceArg(power)
                            .replaceArg(name, 2)
                    }
                }

                val lines = ArrayList<String>()
                // (cloaking gives a bigger ship less evasion than it says)
                val tooltip = game.translator["tooltip_" + system.codename]
                lines += if (system is Cloaking) Cloaking.withEvasion(tooltip, game.player) else tooltip
                lines += ""
                lines += levelText

                // TODO make this more modding-friendly
                val skillType: Skill? = when (system) {
                    is Piloting -> Skill.PILOTING
                    is Engines -> Skill.ENGINES
                    is Shields -> Skill.SHIELDS
                    is Weapons -> Skill.WEAPONS
                    // (an XFTL extension, see Drones.manningSpeed)
                    is Drones -> Skill.DRONES
                    // (and Artillery.manningBonus)
                    is Artillery -> Skill.WEAPONS
                    // (and Manning)
                    is Hacking -> Skill.DRONES
                    is MindControl, is Oxygen -> Skill.LIFE_SUPPORT
                    else -> null
                }
                val skillLevel = skillType?.let { system.getSkillLevel(it) }
                if (skillLevel != null && power > 0) {
                    val desc = when (system) {
                        is Artillery -> game.translator["xftl_artillery_skill"].replaceArg(Weapons.SKILL_BONUSES[skillLevel.level] * Artillery.MANNING_SHARE)
                        is Hacking -> game.translator["xftl_hacking_skill"].replaceArg(Manning.SKILL_BONUSES[skillLevel.level])
                        is MindControl -> game.translator["xftl_mind_skill"].replaceArg(Manning.SKILL_BONUSES[skillLevel.level])
                        is Oxygen -> game.translator["xftl_oxygen_skill"].replaceArg(Manning.SKILL_BONUSES[skillLevel.level])
                        else -> skillType.getDescription(game, skillLevel)
                    }
                    lines += ""
                    lines += game.translator["manning_bonus"].replaceArg(desc)
                }

                lines += ""
                lines += game.translator["status"]
                val powerStateKey = when (power) {
                    system.energyLevels -> if (system is MainSystem) "full_powered" else "full_functional"
                    0 -> "unpowered"
                    else -> if (system is MainSystem) "partial_powered" else "partial_functional"
                }
                lines += "-" + game.translator[powerStateKey]

                if (power > 0 && system.isManningEnabled && system.manningCrew == null) {
                    lines += "-" + game.translator["unmanned"]
                }

                // Nebulas stop the sensors working
                if (system is Sensors && system.isInNebula) {
                    lines += "-" + game.translator["xftl_sensors_nebula"]
                }

                // An enemy's hacking drone at work on it
                if (system.isHackActive) {
                    lines += "-" + game.translator["hacked"]
                }

                // The keys that power it up and down, if they're bound
                // (the medbay and clonebay share the medical ones)
                if (system is MainSystem) {
                    val id = "sys_power_" + if (system is Medbay || system is Clonebay) "medical" else system.codename
                    val add = game.getButtonNameForHotkey(id, null)
                    val remove = game.getButtonNameForHotkey(id + "_off", null)
                    if (add != null || remove != null)
                        lines += ""
                    add?.let { lines += game.translator["add_power"].replaceArg(it) }
                    remove?.let { lines += game.translator["remove_power"].replaceArg(it) }
                }

                return lines.joinToString("\n")
        }
    }
}
