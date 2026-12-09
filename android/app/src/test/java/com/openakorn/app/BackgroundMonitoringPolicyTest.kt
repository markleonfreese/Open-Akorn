package com.openakorn.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundMonitoringPolicyTest {
    @Test
    fun `keeps only a real grill transport while foreground service is active`() {
        assertTrue(BackgroundMonitoringPolicy.shouldRetainConnection(true, "tcp"))
        assertTrue(BackgroundMonitoringPolicy.shouldRetainConnection(true, "ble"))
        assertFalse(BackgroundMonitoringPolicy.shouldRetainConnection(false, "tcp"))
        assertFalse(BackgroundMonitoringPolicy.shouldRetainConnection(true, "demo"))
        assertFalse(BackgroundMonitoringPolicy.shouldRetainConnection(true, "none"))
    }
}
