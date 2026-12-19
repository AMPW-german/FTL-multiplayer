package xyz.znix.xftl.game

/**
 * Moving the saved game in and out of the game, for the browser version
 * (see web/'s WebSaveTransfer), whose saves are kept in the browser, out of
 * the player's reach: the options window's Export and Import buttons (see
 * OptionsWindow), there only when [platform] is set.
 */
object SaveTransfer {
    /** How the game hands the player a file, and asks them for one; null where there's no need (the desktop). */
    @JvmStatic
    var platform: Platform? = null

    interface Platform {
        /** Give the player [data] to keep, as a file called [name] (a download, in the browser). */
        fun export(name: String, data: ByteArray)

        /**
         * Ask the player for a file, and call [done] with what's in it
         * (later on, once they've picked one; not at all if they don't).
         */
        fun pickFile(done: (ByteArray) -> Unit)
    }

    /** The exported file's name. */
    const val FILE_NAME = "ftl-multiplayer-save.xml"
}
