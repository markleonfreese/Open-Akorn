package com.openakorn.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DisplayUnitTest {
    @Test
    fun celsiusIsTheDefaultAndUnknownPreferenceFailsClosedToCelsius() {
        assertEquals(DisplayUnit.CELSIUS, DisplayUnit.fromKey(null))
        assertEquals(DisplayUnit.CELSIUS, DisplayUnit.fromKey("unknown"))
    }

    @Test
    fun fahrenheitConversionUsesCanonicalCelsiusValues() {
        assertEquals(212.0, DisplayUnit.FAHRENHEIT.fromCelsius(100.0), 0.0001)
        assertEquals(32.0, DisplayUnit.FAHRENHEIT.fromCelsius(0.0), 0.0001)
        assertEquals(100.0, DisplayUnit.CELSIUS.fromCelsius(100.0), 0.0001)
    }

    @Test
    fun perConnectionKeysAreStableButDoNotStoreEndpointsAsPreferenceKeys() {
        val tcp = DisplayUnitPreferences.connectionKey("tcp", "192.168.1.50")
        assertEquals(tcp, DisplayUnitPreferences.connectionKey("tcp", "192.168.1.50"))
        assertNotEquals(tcp, DisplayUnitPreferences.connectionKey("tcp", "192.168.1.51"))
        assertNotEquals(tcp, DisplayUnitPreferences.connectionKey("ble", "192.168.1.50"))
        assertTrue(tcp.matches(Regex("display_unit_[0-9a-f]{64}")))
    }
}
