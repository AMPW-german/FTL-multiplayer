package xyz.znix.xftl.coop.client

import xyz.znix.xftl.rendering.Colour

private val coopPingHexPattern = Regex("#?[0-9A-Fa-f]{6}")

internal fun parseCoopPingHex(text: String): Int? {
    val trimmed = text.trim()
    if (!trimmed.matches(coopPingHexPattern))
        return null
    return trimmed.removePrefix("#").toInt(16)
}

internal fun formatCoopPingHex(rgb: Int): String =
    (rgb and 0xFFFFFF).toString(16).uppercase().padStart(6, '0')

internal fun coopPingColour(rgb: Int, alpha: Float = 1f): Colour = Colour(
    ((rgb shr 16) and 0xff) / 255f,
    ((rgb shr 8) and 0xff) / 255f,
    (rgb and 0xff) / 255f,
    alpha,
)

/** Where the smaller allied hull panels are placed around the focused hull. */
enum class CoopFleetPlacement {
    LEFT,
    RIGHT,
    TOP,
    BOTTOM;

    fun next(): CoopFleetPlacement = entries[(ordinal + 1) % entries.size]
}

/** The screen-facing direction used for allied hulls. */
enum class CoopFleetFacing {
    LEFT,
    RIGHT;

    fun next(): CoopFleetFacing = entries[(ordinal + 1) % entries.size]
}

object CoopFeatureFlags {
    /**
     * Co-op is additive and disabled only for emergency diagnosis. The default
     * path leaves every single-player state untouched.
     */
    val multiplayerEnabled: Boolean
        get() = System.getProperty("xftl.coop.enabled", "true").toBoolean()
}
