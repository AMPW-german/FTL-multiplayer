package xyz.znix.xftl.game

import xyz.znix.xftl.Constants
import xyz.znix.xftl.SILFontLoader
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.sys.GameContainer

/**
 * The main menu's credits, as FTL's: the menu and the ship go, and the
 * credits roll up the screen over the stars, as at the end of a film,
 * until they're gone (or the player goes back, with the Back button in
 * the bottom-left corner or escape, see MainMenuState). Short, as it's a mod made for fun: first those
 * who've added to its code, then the players on
 * Reddit the changelog thanks by name for their bug reports, then those
 * whose words are on the site, then the authors of FTL, of XFTL (which
 * this is a fork of) and of the open source libraries it's made with.
 */
class Credits(scene: InGameState) {
    private val titleFont = scene.getFont("HL2", 4f)
    private val headingFont = scene.getFont("HL2", 2f)
    private val textFont = scene.getFont("JustinFont12Bold")

    // A line of the credits: its text and font, how far down the credits
    // it is (its baseline), and its colour
    private class Line(val text: String, val font: SILFontLoader, val y: Int, val colour: Colour)

    private val lines = ArrayList<Line>()

    // How tall the credits are, from the first line's top to the last's bottom
    private val height: Int

    // How far they've rolled up, in pixels, from starting just under the
    // bottom of the screen
    private var rolled = 0f

    init {
        var y = 0
        fun add(text: String, font: SILFontLoader, colour: Colour, after: Int) {
            y += (font.baselineToTop * font.scale).toInt()
            lines += Line(text, font, y, colour)
            y += after
        }

        add("FTL", titleFont, Colour.white, TITLE_SPACING)
        add("MULTIPLAYER", titleFont, Colour.white, SECTION_GAP * 2)
        for ((heading, names) in SECTIONS) {
            add(heading.uppercase(), headingFont, Constants.UI_BUTTON_HOVER, HEADING_SPACING)
            for (name in names)
                add(name, textFont, Colour.white, TEXT_SPACING)
            y += SECTION_GAP
        }
        height = y
    }

    /** Whether they've all rolled off the top of the screen. */
    fun isFinished(container: GameContainer): Boolean = rolled > container.height + height

    fun update(delta: Float) {
        rolled += delta * SPEED
    }

    fun render(container: GameContainer) {
        val top = container.height - rolled.toInt()
        val middle = container.width / 2f
        for (line in lines) {
            val y = top + line.y
            if (y < -50 || y > container.height + 50)
                continue
            val width = line.font.getWidth(line.text)
            line.font.drawString(middle - width / 2f + SHADOW, y + SHADOW.toFloat(), line.text, SHADOW_COLOUR)
            line.font.drawString(middle - width / 2f, y.toFloat(), line.text, line.colour)
        }
    }

    companion object {
        /**
         * The credits, in English (the names are the same in every
         * language): each section's heading, and its lines.
         */
        val SECTIONS: List<Pair<String, List<String>>> = listOf(
            // Who's added to the game's code, by their Reddit names
            "Contributors" to listOf("u/kpashka", "u/4MPW"),
            // The two who reported the most bugs, by far, first
            "Chief bug hunters" to listOf("u/ActivityFew2621", "u/dougmc"),
            "Bug reports" to listOf(
                "u/Acacias2001", "u/RighteousWraith", "u/CatacombOfYarn", "u/qaser7",
                "u/Synergiance", "u/SquidFetus", "u/Tough-Elk541", "u/r000r",
                "u/CrashWasntYourFault", "u/TipsyTophats", "u/trifortay123", "u/Lybchikfreed",
                "u/Romaingator", "u/NinjadudEze",
            ),
            "Feedback & support" to listOf(
                "u/Worldly-Mud-2600", "u/MauriceDynasty", "u/TallBluejay824", "u/SilentStorm064",
                "u/Dynamesmouse2", "u/MaddytheBunny", "u/KrimsunV", "u/wellthathappened43",
                "u/engiewannabe", "u/dumb_avali", "u/lonewolfempire", "u/DiksteBeer",
                "",
                "and everyone on r/ftlgame who played it",
            ),
            "Subset Games" to listOf("Justin Ma", "Matthew Davis", "Music by Ben Prunty"),
            "XFTL" to listOf("Campbell Suter", "Kommandant_Julk", "The Dumb Dino"),
            "Open source" to listOf(
                "Kotlin", "LWJGL", "Slick2D", "JOrbis", "JDOM", "Slipstream Mod Manager (Vhati)",
                "Saxon-HE", "Jackson", "SLF4J", "TeaVM", "Roboto",
            ),
            "Thanks for playing!" to listOf(),
        )

        // How fast they roll, in pixels a second
        private const val SPEED = 60f

        private const val TITLE_SPACING = 10
        private const val HEADING_SPACING = 16
        private const val TEXT_SPACING = 10
        private const val SECTION_GAP = 60

        private const val SHADOW = 2
        private val SHADOW_COLOUR = Colour(0f, 0f, 0f, 0.7f)
    }
}
