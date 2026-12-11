package com.openakorn.app

/** A background transport stays open only while its user-visible foreground service is active. */
object BackgroundMonitoringPolicy {
    fun shouldRetainConnection(serviceStarted: Boolean, source: String): Boolean =
        serviceStarted && source in setOf("tcp", "ble")
}
