package xyz.znix.xftl.game

import org.junit.Assert.assertEquals
import org.junit.Test
import xyz.znix.xftl.sys.WindowMode

/** Check the profile settings added for resolution and interface scaling. */
class SaveProfileTest {
    @Test
    fun interfaceAndFleetPanelScalesPersistClamped() {
        val profile = SaveProfile.createBlank()
        profile.uiScale = 2f
        profile.coopFleetPanelScale = 0.25f

        val loaded = SaveProfile.fromDocument(profile.save())
        assertEquals(1.5f, loaded.uiScale, 0.0001f)
        assertEquals(0.5f, loaded.coopFleetPanelScale, 0.0001f)
    }

    @Test
    fun fleetViewSettingsDefaultToBottomAndPersist() {
        val profile = SaveProfile.createBlank()
        assertEquals("BOTTOM", profile.coopFleetPlacement)
        val blankDocument = profile.save()
        blankDocument.rootElement.getChild("coop").removeAttribute("fleetPlacement")
        assertEquals("BOTTOM", SaveProfile.fromDocument(blankDocument).coopFleetPlacement)

        profile.coopFleetPlacement = "LEFT"
        profile.coopFleetRotation = -1

        val loaded = SaveProfile.fromDocument(profile.save())
        assertEquals("LEFT", loaded.coopFleetPlacement)
        assertEquals(3, loaded.coopFleetRotation)
    }

    @Test
    fun windowModePersists() {
        val profile = SaveProfile.createBlank()
        profile.displayWindowMode = WindowMode.BORDERLESS
        assertEquals(WindowMode.BORDERLESS, SaveProfile.fromDocument(profile.save()).displayWindowMode)
    }

    @Test
    fun resolutionIsPreferredAndLegacyWindowSizeStillLoads() {
        val profile = SaveProfile.createBlank()
        profile.displayWindowSize = 2560 to 1440
        val doc = profile.save()
        val display = doc.rootElement.getChild("display")

        display.setAttribute("windowWidth", "1904")
        display.setAttribute("windowHeight", "1040")
        assertEquals(2560 to 1440, SaveProfile.fromDocument(doc).displayWindowSize)

        display.removeAttribute("resolutionWidth")
        display.removeAttribute("resolutionHeight")
        assertEquals(1904 to 1040, SaveProfile.fromDocument(doc).displayWindowSize)
    }
}
