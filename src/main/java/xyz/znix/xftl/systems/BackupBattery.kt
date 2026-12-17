package xyz.znix.xftl.systems

import org.jdom2.Element
import xyz.znix.xftl.*
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.game.*
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.savegame.SaveUtil
import xyz.znix.xftl.sys.Input

class BackupBattery(blueprint: SystemBlueprint) : SubSystem(blueprint) {
    override val sortingType: SortingType get() = SortingType.BATTERY

    var timeRemaining: Float? = null
        private set

    /**
     * The amount of power this system contributes to the ship's reactor.
     */
    val contributedPower: Int
        get() = when (timeRemaining) {
            null -> 0
            else -> powerFor(undamagedEnergy)
        }

    // While it's giving power, its bars have the white padlock around them,
    // as the cloak's do while it's up
    override val hasWhiteLockingBox: Boolean get() = timeRemaining != null

    override fun update(dt: Float) {
        super.update(dt)

        if (timeRemaining != null) {
            if (broken || isHackActive) {
                timeRemaining = 0f
            }

            val newTime = timeRemaining!! - dt
            timeRemaining = newTime.coerceAtLeast(0f)

            if (newTime <= 0f) {
                timeRemaining = null
                enterCooldown()
            }
        }
    }

    private fun enterCooldown() {
        var duration = 20f

        if (ship.hasAugment(AugmentBlueprint.BATTERY_CHARGER)) {
            duration /= 2f
        }

        ionTimer += duration

        // Update all the systems, to pull power from them as required.
        for (system in ship.systems) {
            system.powerStateChanged()
        }
    }

    fun startBattery() {
        // This is called constantly by the AI, so we have to check if we're ready.
        if (ionTimer > 0f || timeRemaining != null)
            return
        if (isHackActive)
            return

        val coopHandler = ship.sys.shipUI?.coopBatteryActivationHandler
        if (coopHandler != null) {
            coopHandler(this)
            return
        }

        timeRemaining = DURATION
    }

    /** Install server-authoritative activation state in a co-op projection ship. */
    fun setCoopProjectionState(remaining: Float?) {
        timeRemaining = remaining?.takeIf { it > 0f }
    }

    /** Advance the projected activation timer between server snapshots. */
    fun updateCoopProjection(dt: Float) {
        val current = timeRemaining ?: return
        val next = current - dt
        timeRemaining = if (next <= 0f) null else next
    }

    override fun makeExtraButtons(powerPos: IPoint): List<Button> {
        return listOf(BatteryButton(powerPos))
    }

    override fun hotkeyPressed(key: Hotkey) {
        super.hotkeyPressed(key)

        if (key.id == VanillaHotkeys.SYS_ACTION_BATTERY) {
            startBattery()
        }
    }

    override fun saveSystem(elem: Element, refs: ObjectRefs) {
        SaveUtil.addAttrFloat(elem, "timeRemaining", timeRemaining)
    }

    override fun loadSystem(elem: Element, refs: RefLoader) {
        timeRemaining = SaveUtil.getAttrFloatOrNull(elem, "timeRemaining")
    }

    private inner class BatteryButton(powerPos: IPoint) : SystemPowerButton(ship.sys, 3, powerPos) {

        // The battery base image is slightly different to properly fit the square subsystem icon.
        override val base = game.getImg("img/systemUI/button_battery3_base.png")

        override val timeRemaining: Float? get() = this@BackupBattery.timeRemaining
        override val duration: Float get() = DURATION
        override val isOff: Boolean get() = ionTimer != 0f || isHackActive

        override fun click(button: Int) {
            if (button != Input.MOUSE_LEFT_BUTTON)
                return

            if (disabled)
                return

            startBattery()
        }
    }

    companion object {
        val INFO: SystemInfo = BatteryInfo

        const val DURATION: Float = 30f

        // The power each level of a battery gives, while it's on
        const val POWER_PER_LEVEL: Int = 2

        /** The power a battery with [levels] bars gives. */
        fun powerFor(levels: Int): Int = levels * POWER_PER_LEVEL
    }
}

private object BatteryInfo : SystemInfo("battery") {
    override val canBeManned: Boolean get() = false
    override val isSubSystem: Boolean get() = true

    override fun create(blueprint: SystemBlueprint): AbstractSystem = BackupBattery(blueprint)

    override fun getLevelName(level: Int, translator: Translator): String {
        val power = BackupBattery.powerFor(level + 1)
        return translator["battery_power"].replaceArg(power)
    }
}

object BatteryEnergySource : EnergySource {
    override val serialisationId: String get() = "battery"

    override fun adjustShipPower(ship: Ship, power: MutableMap<EnergySource, Int>) {
        // Ships can have several batteries, whose power adds together
        if (ship.batterySystems.isEmpty())
            return

        var batteryPower = 0
        for (battery in ship.batterySystems) {
            when {
                battery.isHackActive -> {
                    power[ReactorEnergySource] = power[ReactorEnergySource]!! - 2
                }

                else -> {
                    batteryPower += battery.contributedPower
                }
            }
        }
        power[BatteryEnergySource] = batteryPower
    }

    override fun getSystemPower(system: MainSystem): Int {
        return 0
    }

    override fun drawSystemPowerBar(g: Graphics, system: AbstractSystem, x: Int, y: Int, width: Int, height: Int) {
        if (system.isHackActive || system.isIonised) {
            ReactorEnergySource.drawSystemPowerBar(g, system, x, y, width, height)
            return
        }

        drawReactorPowerBar(g, x, y, width, height)
    }

    override fun drawReactorPowerBar(g: Graphics, x: Int, y: Int, width: Int, height: Int) {
        g.colour = Constants.SYS_ENERGY_BATTERY_OUTLINE
        g.drawRect(x, y, width - 1, height - 1)

        g.colour = Constants.SYS_ENERGY_ACTIVE
        g.fillRect(x + 2, y + 2, width - 4, height - 4)
    }
}
