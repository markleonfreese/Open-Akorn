package com.openakorn.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BleReconnectPolicyTest {
    @Test
    fun retriesUseIncreasingBoundedDelays() {
        assertEquals(1_000L, BleReconnectPolicy.delayMillis(1))
        assertEquals(2_000L, BleReconnectPolicy.delayMillis(2))
        assertEquals(4_000L, BleReconnectPolicy.delayMillis(3))
        assertEquals(8_000L, BleReconnectPolicy.delayMillis(4))
        assertEquals(16_000L, BleReconnectPolicy.delayMillis(5))
    }

    @Test
    fun retryBudgetIsFinite() {
        assertNull(BleReconnectPolicy.delayMillis(0))
        assertNull(BleReconnectPolicy.delayMillis(6))
    }

    @Test
    fun staleStatusReconnectRequiresLiveBleGattAndBackgroundService() {
        assertEquals(
            true,
            BleReconnectPolicy.shouldReconnectForStaleStatus("ble", LinkState.STALE, true, true),
        )
        assertEquals(
            false,
            BleReconnectPolicy.shouldReconnectForStaleStatus("tcp", LinkState.STALE, true, true),
        )
        assertEquals(
            false,
            BleReconnectPolicy.shouldReconnectForStaleStatus("ble", LinkState.LIVE, true, true),
        )
        assertEquals(
            false,
            BleReconnectPolicy.shouldReconnectForStaleStatus("ble", LinkState.STALE, false, true),
        )
        assertEquals(
            false,
            BleReconnectPolicy.shouldReconnectForStaleStatus("ble", LinkState.STALE, true, false),
        )
    }
}
