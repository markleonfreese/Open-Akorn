package com.openakorn.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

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
    fun nativeFahrenheitDisplayKeepsExactControllerIntegers() {
        assertEquals(
            200.0,
            temperatureForDisplay(93.3, 200, "fahrenheit", DisplayUnit.FAHRENHEIT)!!,
            0.0,
        )
        assertEquals(0, temperatureDisplayFractionDigits("fahrenheit", DisplayUnit.FAHRENHEIT))
        assertEquals(1, temperatureDisplayFractionDigits("fahrenheit", DisplayUnit.CELSIUS))
        assertEquals("200", formatTemperatureForDisplay(93.3, 200, "fahrenheit", DisplayUnit.FAHRENHEIT, Locale.US))
        assertEquals(
            80.0,
            temperatureForDisplay(26.7, 80, "fahrenheit", DisplayUnit.FAHRENHEIT)!!,
            0.0,
        )
    }

    @Test
    fun missingNativeValueDoesNotRoundTripThroughRoundedCelsius() {
        assertEquals(
            null as Double?,
            temperatureForDisplay(93.3, null, "fahrenheit", DisplayUnit.FAHRENHEIT),
        )
        assertEquals(
            null as Double?,
            temperatureForDisplay(null, 200, "celsius", DisplayUnit.CELSIUS),
        )
    }

    @Test
    fun alternateDisplayStillUsesCanonicalCelsiusOnce() {
        assertEquals(
            26.7,
            temperatureForDisplay(26.7, 80, "fahrenheit", DisplayUnit.CELSIUS)!!,
            0.0,
        )
        assertEquals(0, temperatureDisplayFractionDigits("celsius", DisplayUnit.CELSIUS))
        assertEquals(1, temperatureDisplayFractionDigits("celsius", DisplayUnit.FAHRENHEIT))
        assertEquals("93", formatTemperatureForDisplay(93.0, 199, "celsius", DisplayUnit.CELSIUS, Locale.US))
        assertEquals("93.3", formatTemperatureForDisplay(93.3, 200, "fahrenheit", DisplayUnit.CELSIUS, Locale.US))
        assertEquals(
            212.0,
            temperatureForDisplay(100.0, 212, "celsius", DisplayUnit.FAHRENHEIT)!!,
            0.0001,
        )
    }

    @Test
    fun perConnectionKeysAreStableButDoNotStoreEndpointsAsPreferenceKeys() {
        val tcp = DisplayUnitPreferences.connectionKey("tcp", "192.168.1.50")
        assertEquals(tcp, DisplayUnitPreferences.connectionKey("tcp", "192.168.1.50"))
        assertNotEquals(tcp, DisplayUnitPreferences.connectionKey("tcp", "192.168.1.51"))
        assertNotEquals(tcp, DisplayUnitPreferences.connectionKey("ble", "192.168.1.50"))
        assertTrue(tcp.matches(Regex("display_unit_[0-9a-f]{64}")))
    }

    @Test
    fun savedGrillPreferenceKeyFollowsProfileIdentityWhenEndpointChanges() {
        val saved = GrillProfile("Deck", GrillProfileTransport.WIFI_TCP, "192.168.1.50")
        val oldKey = DisplayUnitPreferences.profileKey(saved.id)
        val movedEndpoint = saved.copy(endpoint = "192.168.1.51")
        val otherGrill = GrillProfile("Garage", GrillProfileTransport.WIFI_TCP, "192.168.1.50")

        assertEquals(oldKey, DisplayUnitPreferences.profileKey(movedEndpoint.id))
        assertNotEquals(oldKey, DisplayUnitPreferences.profileKey(otherGrill.id))
        assertTrue(oldKey.matches(Regex("display_unit_[0-9a-f]{64}")))
    }

    @Test
    fun savedConnectionResolvesToItsProfileKeyAndUnsavedConnectionUsesEndpointKey() {
        val profile = GrillProfile("Deck", GrillProfileTransport.BLUETOOTH, "Akorn-12AB")

        assertEquals(
            profile,
            DisplayUnitPreferences.savedProfileForConnection(
                GrillProfileTransport.BLUETOOTH,
                "Akorn-12AB",
                listOf(profile),
            ),
        )
        assertEquals(
            null as GrillProfile?,
            DisplayUnitPreferences.savedProfileForConnection(
                GrillProfileTransport.BLUETOOTH,
                "Akorn-9999",
                listOf(profile),
            ),
        )
    }

    @Test
    fun savedProfileMigrationKeepsExistingChoiceAndRejectsInvalidLegacyValue() {
        assertEquals("f", DisplayUnitPreferences.migrationValue(null, "f"))
        assertEquals("c", DisplayUnitPreferences.migrationValue("c", "f"))
        assertEquals(null as String?, DisplayUnitPreferences.migrationValue(null, "unknown"))
    }
}
