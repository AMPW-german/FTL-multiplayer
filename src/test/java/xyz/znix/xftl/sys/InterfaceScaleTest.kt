package xyz.znix.xftl.sys

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import xyz.znix.xftl.rendering.Cursor
import java.nio.file.Path

/** Check the interface scale's slider mapping and coordinate conversion. */
class InterfaceScaleTest {
    private class FakeContainer(override val width: Int, override val height: Int) : GameContainer {
        override val input: Input get() = error("Not used")
        override val isDefaultSize: Boolean get() = true
        override val screens: List<Screen> get() = emptyList()
        override var onFilesDropped: ((List<Path>) -> Unit)? = null
        override fun exit() {}
        override fun setCursor(cursor: Cursor?) {}
    }

    @Test
    fun sliderCoversHalfToOneAndAHalfWithOneInTheMiddle() {
        assertEquals(0.5f, InterfaceScale.fromSlider(0f), 0.0001f)
        assertEquals(1f, InterfaceScale.fromSlider(0.5f), 0.0001f)
        assertEquals(1.5f, InterfaceScale.fromSlider(1f), 0.0001f)
        assertEquals(0.5f, InterfaceScale.toSlider(1f), 0.0001f)
    }

    @Test
    fun convertsMouseCoordinatesIntoScaledInterfaceSpace() {
        assertEquals(1280, InterfaceScale.coordinate(1920, 1.5f))
        assertEquals(3840, InterfaceScale.coordinate(1920, 0.5f))
    }

    @Test
    fun resolutionScaleUsesTheLimitingDimension() {
        assertEquals(1f, InterfaceScale.resolutionScale(FakeContainer(1920, 1080)), 0.0001f)
        assertEquals(4f / 3f, InterfaceScale.resolutionScale(FakeContainer(3440, 1440)), 0.0001f)
        assertEquals(1f, InterfaceScale.resolutionScale(FakeContainer(2560, 1080)), 0.0001f)
    }

    @Test
    fun effectiveScaleMultipliesResolutionAndPlayerScales() {
        val scale = InterfaceScale.effectiveScale(FakeContainer(3440, 1440), 1.5f)
        assertEquals(2f, scale, 0.0001f)
    }

    @Test
    fun scaledContainerHasInverseLogicalSize() {
        val base = FakeContainer(1920, 1080)
        assertSame(base, InterfaceScale.container(base, 1f))

        val scaled = InterfaceScale.container(base, 1.5f)
        assertEquals(1280, scaled.width)
        assertEquals(720, scaled.height)
    }
}
