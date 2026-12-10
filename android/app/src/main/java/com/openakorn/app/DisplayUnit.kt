package com.openakorn.app

import android.content.SharedPreferences
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale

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

/** Use exact native integers when displaying the controller's own unit. */
internal fun temperatureForDisplay(
    valueC: Double?,
    valueF: Int?,
    nativeUnit: String,
    displayUnit: DisplayUnit,
): Double? {
    return when {
        displayUnit == DisplayUnit.FAHRENHEIT && nativeUnit == "fahrenheit" -> valueF?.toDouble()
        displayUnit == DisplayUnit.CELSIUS && nativeUnit == "celsius" ->
            valueC?.takeIf(Double::isFinite)
        else -> valueC?.takeIf(Double::isFinite)?.let(displayUnit::fromCelsius)
    }
}

/** Native whole-degree readings stay whole; converted display values retain one decimal. */
internal fun temperatureDisplayFractionDigits(
    nativeUnit: String,
    displayUnit: DisplayUnit,
): Int = if (
    (nativeUnit == "fahrenheit" && displayUnit == DisplayUnit.FAHRENHEIT) ||
    (nativeUnit == "celsius" && displayUnit == DisplayUnit.CELSIUS)
) 0 else 1

internal fun formatTemperatureForDisplay(
    valueC: Double?,
    valueF: Int?,
    nativeUnit: String,
    displayUnit: DisplayUnit,
    locale: Locale = Locale.getDefault(),
): String? = temperatureForDisplay(valueC, valueF, nativeUnit, displayUnit)?.let { value ->
    String.format(locale, "%.${temperatureDisplayFractionDigits(nativeUnit, displayUnit)}f", value)
}

/** Per-grill display choices are local only; canonical telemetry remains Celsius. */
class DisplayUnitPreferences(private val preferences: SharedPreferences) {
    fun get(connectionKey: String): DisplayUnit =
        DisplayUnit.fromKey(preferences.getString(connectionKey, null))

    fun set(connectionKey: String, unit: DisplayUnit) {
        preferences.edit().putString(connectionKey, unit.key).apply()
    }

    /** Move an older endpoint-keyed choice onto a saved grill's stable local profile ID. */
    fun migrateConnectionPreference(transport: String, endpoint: String, profileId: String) {
        val profileKey = profileKey(profileId)
        if (preferences.contains(profileKey)) return
        val previous = migrationValue(null, preferences.getString(connectionKey(transport, endpoint), null))
            ?: return
        preferences.edit().putString(profileKey, previous).apply()
    }

    companion object {
        fun profileKey(profileId: String): String = hashedKey("profile\u0000$profileId")

        fun savedProfileForConnection(
            transport: GrillProfileTransport,
            endpoint: String,
            profiles: List<GrillProfile>,
        ): GrillProfile? {
            val requestedKey = connectionKey(transport.protocolKey(), endpoint.trim())
            return profiles.firstOrNull { profile ->
                profile.transport == transport &&
                    connectionKey(transport.protocolKey(), profile.endpoint) == requestedKey
            }
        }

        fun migrationValue(profileValue: String?, connectionValue: String?): String? =
            listOf(profileValue, connectionValue).firstOrNull {
                it == DisplayUnit.CELSIUS.key || it == DisplayUnit.FAHRENHEIT.key
            }

        fun connectionKey(transport: String, endpoint: String): String {
            return hashedKey("$transport\u0000$endpoint")
        }

        private fun hashedKey(value: String): String {
            val input = value.toByteArray(StandardCharsets.UTF_8)
            val digest = MessageDigest.getInstance("SHA-256").digest(input)
                .joinToString("") { "%02x".format(it) }
            return "display_unit_$digest"
        }
    }
}
