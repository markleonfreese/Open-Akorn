package com.openakorn.app

enum class LinkState(val wireValue: String) {
    WAITING("waiting"),
    CONNECTING("connecting"),
    LIVE("live"),
    STALE("stale"),
    DISCONNECTED("disconnected"),
    UNAVAILABLE("unavailable"),
}

data class StatusEnvelope(
    val schemaVersion: Int = 1,
    val model: String = "akorn-auto",
    val source: String = "none",
    val demo: Boolean = false,
    val state: LinkState = LinkState.WAITING,
    val ageSeconds: Double? = null,
    val sampleAtMillis: Long? = null,
    val validFrameCount: Int = 0,
    val rejectedFrameCount: Int = 0,
    val reconnectCount: Int = 0,
    val lastErrorCode: String? = null,
    val lastRejectedFrameCode: String? = null,
    val reading: TelemetryReading? = null,
)

class TelemetryStore(private val freshnessMillis: Long = 5_000L) {
    private var source = "none"
    private var demo = false
    private var state = LinkState.WAITING
    private var reading: TelemetryReading? = null
    private var lastSampleAt: Long? = null
    private var validFrameCount = 0
    private var rejectedFrameCount = 0
    private var reconnectCount = 0
    private var lastErrorCode: String? = null
    private var lastRejectedFrameCode: String? = null

    @Synchronized
    fun connecting(source: String, demo: Boolean = false) {
        this.source = source
        this.demo = demo
        state = LinkState.CONNECTING
        reading = null
        lastSampleAt = null
    }

    @Synchronized
    fun publish(value: TelemetryReading, source: String, demo: Boolean, nowMillis: Long) {
        this.source = source
        this.demo = demo
        reading = value
        lastSampleAt = nowMillis
        if (!demo && source in setOf("tcp", "ble")) validFrameCount += 1
        lastErrorCode = null
        state = LinkState.LIVE
    }

    @Synchronized
    fun reject(errorCode: String) {
        val safeCode = errorCode.takeIf { it in SAFE_ERROR_CODES } ?: "unknown-transport-error"
        val rejectedFrameCodes = setOf("ambiguous-status-profile", "invalid-status-frame", "truncated-status-frame")
        if (safeCode in rejectedFrameCodes) {
            rejectedFrameCount += 1
            lastRejectedFrameCode = safeCode
        }
        lastErrorCode = safeCode
        clearReading()
    }

    @Synchronized
    fun unavailable(errorCode: String? = null) {
        lastErrorCode = errorCode?.takeIf { it in SAFE_ERROR_CODES } ?: errorCode?.let { "unknown-transport-error" } ?: lastErrorCode
        clearReading()
    }

    private fun clearReading() {
        reading = null
        state = LinkState.UNAVAILABLE
    }

    @Synchronized
    fun noteReconnect() {
        reconnectCount += 1
    }

    @Synchronized
    fun disconnect(source: String = this.source, demo: Boolean = this.demo) {
        this.source = source
        this.demo = demo
        reading = null
        state = LinkState.DISCONNECTED
    }

    @Synchronized
    fun snapshot(nowMillis: Long): StatusEnvelope {
        val age = lastSampleAt?.let { ((nowMillis - it).coerceAtLeast(0L)) / 1000.0 }
        val stale = state == LinkState.LIVE && age != null && age * 1000.0 > freshnessMillis
        return StatusEnvelope(
            source = source,
            demo = demo,
            state = if (stale) LinkState.STALE else state,
            ageSeconds = age,
            sampleAtMillis = lastSampleAt,
            validFrameCount = validFrameCount,
            rejectedFrameCount = rejectedFrameCount,
            reconnectCount = reconnectCount,
            lastErrorCode = lastErrorCode,
            lastRejectedFrameCode = lastRejectedFrameCode,
            reading = reading.takeUnless { stale || state != LinkState.LIVE },
        )
    }

    private companion object {
        val SAFE_ERROR_CODES = setOf(
            "tcp-unavailable", "tcp-stream-closed", "tcp-status-stale",
            "ble-unavailable", "ble-status-stale", "ambiguous-status-profile", "invalid-status-frame", "truncated-status-frame",
        )
    }
}
