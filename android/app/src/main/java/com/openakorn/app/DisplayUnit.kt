package com.openakorn.app

import android.content.SharedPreferences
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

enum class DisplayUnit(val key: String, val label: String, val suffix: String) {
    CELSIUS("c", "Celsius", "°C"),
    FAHRENHEIT("f", "Fahrenheit", "°F");

    fun fromCelsius(value: Double): Double = when (this) {
        CELSIUS -> value
        FAHRENHEIT -> value * 9.0 / 5.0 + 32.0
    }

    companion object {
        fun fromKey(key: String?): DisplayUnit = if (key == FAHRENHEIT.key) FAHRENHEIT else CELSIUS
    }
}

/** Per-connection display choices are local only; canonical telemetry remains Celsius. */
class DisplayUnitPreferences(private val preferences: SharedPreferences) {
    fun get(connectionKey: String): DisplayUnit =
        DisplayUnit.fromKey(preferences.getString(connectionKey, null))

    fun set(connectionKey: String, unit: DisplayUnit) {
        preferences.edit().putString(connectionKey, unit.key).apply()
    }

    companion object {
        fun connectionKey(transport: String, endpoint: String): String {
            val input = "$transport\u0000$endpoint".toByteArray(StandardCharsets.UTF_8)
            val digest = MessageDigest.getInstance("SHA-256").digest(input)
                .joinToString("") { "%02x".format(it) }
            return "display_unit_$digest"
        }
    }
}
