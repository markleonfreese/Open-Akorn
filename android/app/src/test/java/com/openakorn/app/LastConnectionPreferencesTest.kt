package com.openakorn.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LastConnectionPreferencesTest {
    @Test
    fun `encodes and restores a private TCP endpoint`() {
        val encoded = LastConnection(GrillProfileTransport.WIFI_TCP, "192.168.1.37").encode()
        assertEquals(
            LastConnection(GrillProfileTransport.WIFI_TCP, "192.168.1.37"),
            LastConnection.decode(encoded),
        )
    }

    @Test
    fun `encodes and restores an advertised BLE name`() {
        val encoded = LastConnection(GrillProfileTransport.BLUETOOTH, "Akorn-123456").encode()
        assertEquals(
            LastConnection(GrillProfileTransport.BLUETOOTH, "Akorn-123456"),
            LastConnection.decode(encoded),
        )
    }

    @Test
    fun `rejects invalid or unknown saved endpoints`() {
        assertNull(LastConnection.decode("ble|not-a-controller"))
        assertNull(LastConnection.decode("unknown|Akorn-123456"))
        assertNull(LastConnection.decode("ble|Akorn-123456|extra"))
        assertFalse(LastConnection(GrillProfileTransport.WIFI_TCP, "8.8.8.8").isValid())
        assertFalse(LastConnection(GrillProfileTransport.BLUETOOTH, "Akorn-\nname").isValid())
        assertTrue(LastConnection(GrillProfileTransport.BLUETOOTH, "Akorn-123456").isValid())
    }
}
