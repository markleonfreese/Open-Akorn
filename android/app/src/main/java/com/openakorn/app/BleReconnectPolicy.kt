package com.openakorn.app

/** Bounded backoff for restoring a lost, read-only BLE status subscription. */
object BleReconnectPolicy {
    const val MAX_RETRIES = 5
    private const val INITIAL_DELAY_MILLIS = 1_000L
    private const val MAX_DELAY_MILLIS = 30_000L

    /** Retry numbers are one-based; null means the bounded retry budget is exhausted. */
    fun delayMillis(retryNumber: Int): Long? {
        if (retryNumber !in 1..MAX_RETRIES) return null
        val multiplier = 1L shl (retryNumber - 1)
        return (INITIAL_DELAY_MILLIS * multiplier).coerceAtMost(MAX_DELAY_MILLIS)
    }

    /** A stale live BLE stream may be silently wedged even when Android still reports GATT connected. */
    fun shouldReconnectForStaleStatus(
        source: String,
        state: LinkState,
        hasGatt: Boolean,
        monitoringServiceStarted: Boolean,
    ): Boolean = source == "ble" && state == LinkState.STALE && hasGatt && monitoringServiceStarted
}
