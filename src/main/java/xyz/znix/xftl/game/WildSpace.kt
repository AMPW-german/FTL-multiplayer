package xyz.znix.xftl.game

/**
 * How strange the game's events get, as Fallout: New Vegas' Wild Wasteland:
 * the Chonkestrel mod's wild events are only placed in a sector up to this
 * level (`xftlWild` on a sector's events, see [xyz.znix.xftl.sector.SectorType.EventInfo]).
 *
 * It only changes what happens and how it's told, not how much it's worth:
 * a wild event's rewards and risks are the same as a normal one's, so the
 * games' scores can still be compared.
 */
enum class WildSpace(
    /** The highest `xftlWild` of the events placed: 0 is only the normal ones. */
    val level: Int,
    /** Its name's text in the statistics. */
    val textKey: String
) {
    /** Only the normal events, as vanilla. */
    OFF(0, "xftl_wild_off"),

    /** And strange ones: odd, but they could happen. */
    STRANGE(1, "xftl_wild_strange"),

    /** And unhinged ones: anything goes. */
    UNHINGED(2, "xftl_wild_unhinged");

    companion object {
        /** The one saved under [name], or [OFF] for none (or one that's gone). */
        fun parse(name: String?): WildSpace = entries.firstOrNull { it.name == name } ?: OFF
    }
}
