package xyz.znix.xftl.systems

import org.jdom2.Element
import xyz.znix.xftl.crew.Skill
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.SystemInfo
import xyz.znix.xftl.Translator
import xyz.znix.xftl.game.UIUtils
import xyz.znix.xftl.replaceArg
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import kotlin.math.max
import kotlin.math.roundToInt

class Oxygen(blueprint: SystemBlueprint) : MainSystem(blueprint) {
    override val sortingType: SortingType get() = SortingType.OXYGEN

    val refillRate: Float
        get() {
            // Drains 6% per second, including the constant drain rate.
            if (isHackActive)
                return -(0.06f - ROOM_DRAIN_RATE)

            if (powerSelected == 0)
                return 0f

            // (faster with someone at its console, an XFTL extension, see Manning)
            return refillMultiplier(powerSelected) * ROOM_DRAIN_RATE * Manning.speed(this, Skill.LIFE_SUPPORT)
        }

    // How long it's been manned refilling the air since its last Life
    // Support skill point (see Manning.OXYGEN_SECONDS_PER_ACTION)
    private var refillingTime = 0f

    override fun update(dt: Float) {
        super.update(dt)

        val refilling = powerSelected > 0 && !isHackActive && manningCrew != null &&
                ship.rooms.any { it.oxygen < 1f }
        if (!refilling)
            return
        refillingTime += dt
        if (refillingTime >= Manning.OXYGEN_SECONDS_PER_ACTION) {
            refillingTime -= Manning.OXYGEN_SECONDS_PER_ACTION
            addSkillPoint(Skill.LIFE_SUPPORT)
        }
    }

    override fun drawManningIcon(g: Graphics, x: Int, y: Int) {
        drawManningSkillIcon(x, y, getSkillLevel(Skill.LIFE_SUPPORT))
    }

    // Nothing to serialise
    override fun saveSystem(elem: Element, refs: ObjectRefs) = Unit
    override fun loadSystem(elem: Element, refs: RefLoader) = Unit

    companion object {
        /**
         * 1.2% oxygen drain per second, with the oxygen system off.
         */
        const val ROOM_DRAIN_RATE = 0.012f

        /**
         * The amount of oxygen below which crew take damage and the warning stripes appear.
         */
        const val OXYGEN_CRITICAL_LEVEL = 0.05f

        const val REFILL_SCALING = 3f

        const val VANILLA_MAX_POWER = 3

        /**
         * How fast the oxygen system refills with [power] bars, in drain
         * rates. The UI is wrong, the refill rates are 1,4,7: we add 2,
         * since for level 1 we have to offset the drain rate, then also
         * refill at a rate equal to the drain rate.
         */
        fun refillMultiplier(power: Int): Float = 2 + (power - 1) * REFILL_SCALING

        /** The refill speed the UI shows for [level] (zero-indexed). */
        fun shownSpeed(level: Int): Float = max(1f, REFILL_SCALING * level)

        val INFO: SystemInfo = OxygenInfo
    }
}

private object OxygenInfo : SystemInfo("oxygen") {
    // (an XFTL extension, see Manning)
    override val canBeManned: Boolean get() = true

    override fun create(blueprint: SystemBlueprint) = Oxygen(blueprint)

    override fun getLevelName(level: Int, translator: Translator): String {
        val fixedPoint = (Oxygen.shownSpeed(level) * 100).roundToInt()
        val speedStr = UIUtils.formatStringFTL(fixedPoint)
        return translator["oxygen_on"].replaceArg(speedStr)
    }
}
