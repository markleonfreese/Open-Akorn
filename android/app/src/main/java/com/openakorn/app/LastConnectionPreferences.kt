package com.openakorn.app

import android.content.SharedPreferences

/** Remembers only the last explicitly entered endpoint so reconnect stays one tap after process death. */
data class LastConnection(
    val transport: GrillProfileTransport,
    val endpoint: String,
) {
    fun isValid(): Boolean = when (transport) {
        GrillProfileTransport.WIFI_TCP -> PrivateAddress.parse(endpoint) != null
        GrillProfileTransport.BLUETOOTH -> endpoint.startsWith("Akorn-") &&
            endpoint.length > "Akorn-".length && endpoint.length <= MAX_BLE_NAME_LENGTH &&
            endpoint.none { it.isWhitespace() || it.isISOControl() || it == '|' }
    }

    fun encode(): String = "${transport.storageKey}|$endpoint"

    companion object {
        const val MAX_BLE_NAME_LENGTH = 64

        fun decode(value: String?): LastConnection? {
            val fields = value?.split('|', limit = 2) ?: return null
            if (fields.size != 2) return null
            val transport = when (fields[0]) {
                GrillProfileTransport.WIFI_TCP.storageKey -> GrillProfileTransport.WIFI_TCP
                GrillProfileTransport.BLUETOOTH.storageKey -> GrillProfileTransport.BLUETOOTH
                else -> return null
            }
            return LastConnection(transport, fields[1]).takeIf(LastConnection::isValid)
        }
    }
}

class LastConnectionPreferences(private val preferences: SharedPreferences) {
    fun load(): LastConnection? = LastConnection.decode(preferences.getString(KEY, null))

    fun save(transport: GrillProfileTransport, endpoint: String) {
        val last = LastConnection(transport, endpoint.trim())
        require(last.isValid()) { "The selected local endpoint is invalid" }
        preferences.edit()
            .putString(KEY, last.encode())
            .apply()
    }

    companion object {
        private const val KEY = "last_connection_v1"
    }
}
