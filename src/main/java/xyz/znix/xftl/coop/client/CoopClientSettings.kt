package xyz.znix.xftl.coop.client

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
