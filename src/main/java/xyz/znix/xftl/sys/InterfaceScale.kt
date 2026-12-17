package xyz.znix.xftl.sys

import xyz.znix.xftl.rendering.ViewLayer
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * The interface's resolution scale and the player's own adjustment of it,
 * with the coordinate conversion used both to draw it and to hit-test it.
 */
object InterfaceScale {
    const val MIN = 0.5f
    const val MAX = 1.5f

    private val layer = ViewLayer()

    fun fromSlider(value: Float): Float = MIN + (MAX - MIN) * value

    fun toSlider(scale: Float): Float = ((scale - MIN) / (MAX - MIN)).coerceIn(0f, 1f)

    fun coordinate(value: Int, scale: Float): Int = (value / scale).roundToInt()

    /**
     * The scale that keeps the interface using the same proportion of the
     * screen at any resolution, before the player's own adjustment. The
     * container's size is already in game pixels, so this is the scale in
     * addition to any whole-game scaling (see LWJGLGameContainer.gameSizeFor).
     */
    fun resolutionScale(container: GameContainer): Float =
        minOf(container.width / 1920f, container.height / 1080f)

    /** The automatic resolution scale times the player's own adjustment. */
    fun effectiveScale(container: GameContainer, userScale: Float): Float =
        resolutionScale(container) * userScale

    /**
     * Draw an interface in its own coordinate space, scaled sharply to fill
     * the game (see ViewLayer). Unlike a plain graphics transformation, this
     * keeps the pixels uniform at fractional scales.
     */
    fun drawScaled(container: GameContainer, scale: Float, draw: () -> Unit) {
        if (scale == 1f) {
            draw()
            return
        }
        layer.draw(container.width / scale, container.height / scale, draw)
    }

    fun container(container: GameContainer, scale: Float): GameContainer {
        if (scale == 1f)
            return container
        return ScaledGameContainer(container, scale)
    }

    private class ScaledGameContainer(private val base: GameContainer, private val scale: Float) : GameContainer by base {
        override val width: Int get() = ceil(base.width / scale).toInt()
        override val height: Int get() = ceil(base.height / scale).toInt()
    }
}
