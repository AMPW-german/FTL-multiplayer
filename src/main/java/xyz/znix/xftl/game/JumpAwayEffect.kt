package xyz.znix.xftl.game

import xyz.znix.xftl.Ship
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image

/**
 * An enemy ship jumping away (escaping with its FTL drive), using retail's
 * visual: its hull shrinks and fades while a glare sweeps up across it.
 * It's only for show, as the ship's already gone from the fight (see
 * InGameState.removeOpponent).
 */
class JumpAwayEffect(private val hull: Image, hullPos: IPoint, private val glare: Image?) {
    private val pos = ConstPoint(hullPos)
    private var time = 0f

    val isFinished: Boolean get() = time >= DURATION

    fun update(dt: Float) {
        time += dt
    }

    fun render(g: Graphics) {
        if (isFinished)
            return

        val progress = (time / DURATION).coerceAtMost(1f)
        val shipScale = Ship.jumpAnimationScale(progress)
        val centreX = pos.x + hull.width / 2f
        val centreY = pos.y + hull.height / 2f

        g.pushTransform()
        g.translate(centreX, centreY)
        g.scale(shipScale, shipScale)
        g.translate(-centreX, -centreY)
        try {
            hull.draw(
                pos.x.toFloat(), pos.y.toFloat(),
                Colour(1f, 1f, 1f, 1f - progress)
            )

            val sparkProgress = (progress / 0.75f).coerceAtMost(1f)
            val sparkScale: Float
            val sparkHalf: Float
            if (sparkProgress < 0.5f) {
                sparkScale = sparkProgress * 1200f + 64f
                sparkHalf = sparkScale * 0.5f
            } else {
                val shrink = (sparkProgress - 0.5f) * 600f
                sparkScale = 600f - shrink * 2f
                sparkHalf = sparkScale * 0.5f
            }
            if (sparkScale <= 0f)
                return

            val sparkX = hull.width / 2f - sparkHalf
            val sparkY = hull.height - sparkHalf - hull.height * sparkProgress
            glare?.draw(
                pos.x + sparkX, pos.y + sparkY,
                sparkScale, sparkScale,
                Colour.white
            )
        } finally {
            g.popTransform()
        }
    }

    companion object {
        private const val DURATION = Ship.JUMP_ANIMATION_DURATION
    }
}
