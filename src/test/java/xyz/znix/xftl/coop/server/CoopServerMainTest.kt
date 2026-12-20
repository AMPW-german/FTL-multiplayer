package xyz.znix.xftl.coop.server

import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Test

class CoopServerMainTest {
    @Test
    fun capacityOptionsUseFiniteDefaultsAndAcceptPositiveIntegers() {
        val defaults = parseOptions(arrayOf("--port", "3035", "--build", "test"))
        assertEquals("0.0.0.0", defaults["bind"])
        assertEquals(
            DEFAULT_COOP_MAX_SESSIONS,
            positiveIntOption(defaults, "max-sessions", DEFAULT_COOP_MAX_SESSIONS),
        )
        assertEquals(
            DEFAULT_COOP_MAX_CONNECTIONS,
            positiveIntOption(defaults, "max-connections", DEFAULT_COOP_MAX_CONNECTIONS),
        )

        val configured = parseOptions(
            arrayOf(
                "--bind", "127.0.0.1",
                "--port", "3035",
                "--build", "test",
                "--max-sessions", "9",
                "--max-connections", "27",
            ),
        )
        assertEquals(9, positiveIntOption(configured, "max-sessions", DEFAULT_COOP_MAX_SESSIONS))
        assertEquals(27, positiveIntOption(configured, "max-connections", DEFAULT_COOP_MAX_CONNECTIONS))
    }

    @Test
    fun capacityOptionsRejectZeroNegativeAndUnboundedValues() {
        listOf(
            "max-sessions" to DEFAULT_COOP_MAX_SESSIONS,
            "max-connections" to DEFAULT_COOP_MAX_CONNECTIONS,
        ).forEach { (name, default) ->
            listOf("0", "-1", "unlimited", "1.5").forEach { value ->
                try {
                    positiveIntOption(mapOf(name to value), name, default)
                    fail("Expected '$value' for --$name to be rejected")
                } catch (_: IllegalArgumentException) {
                }
            }
        }
    }

    @Test
    fun finalOptionIsAFlag() {
        val parsed = parseOptions(
            arrayOf("--bind", "127.0.0.1", "--port", "3035", "--build", "test", "--final"),
        )
        assertEquals("true", parsed["final"])
    }

    @Test
    fun unknownCapacityOptionIsRejected() {
        try {
            parseOptions(arrayOf("--port", "3035", "--build", "test", "--max-sessions"))
            fail("Expected missing option value to be rejected")
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun editionOptionIsNotAccepted() {
        try {
            parseOptions(arrayOf("--port", "3035", "--build", "test", "--edition", "standard"))
            fail("Expected --edition to be rejected")
        } catch (_: IllegalArgumentException) {
        }
    }
}
