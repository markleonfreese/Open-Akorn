package com.openakorn.app

import kotlin.math.roundToInt

/** Selects the provenance-labelled default row from the shared CSV fixture. */
internal object DemoFixtureLoader {
    private const val DEFAULT_FIXTURE_NAME = "akorn_auto_tcp_synthetic_apk208"

    fun loadDefaultTcp(lines: Sequence<String>): TelemetryReading? = try {
        val columns = lines.drop(1)
            .map { it.split(',') }
            .first { row ->
                row.size >= 18 &&
                    row[0] == DEFAULT_FIXTURE_NAME &&
                    row[1] == "synthetic-apk-derived-2.0.8" &&
                    row[2] == "tcp" &&
                    row[5] == "true"
            }
        AkornProtocol.decodeTcp(AkornProtocol.fromHex(columns[4]), columns[3].toInt())
    } catch (_: Exception) {
        null
    }
}

/** Local-only simulated telemetry for exercising the dashboard without a grill. */
data class DemoScenario(
    val pitC: Double,
    val pitTargetC: Double,
    val probe1C: Double,
    val probe1TargetC: Double,
    val probe2C: Double,
    val probe2TargetC: Double,
    val probe1Disconnected: Boolean = false,
    val probe2Disconnected: Boolean = false,
    val alarmActive: Boolean = false,
    val nativeUnit: String = "fahrenheit",
    val fanMode: String? = null,
    val fanPercent: Int? = null,
    val controllerTimerMinutes: Int? = null,
    val controllerErrorCode: String? = null,
    val controllerState: String? = null,
) {
    init {
        listOf(pitC, pitTargetC, probe1C, probe1TargetC, probe2C, probe2TargetC).forEach {
            require(it.isFinite() && it in MIN_C..MAX_C) {
                "Simulated temperature must be between $MIN_C and $MAX_C °C"
            }
        }
        require(nativeUnit == "celsius" || nativeUnit == "fahrenheit") {
            "Simulated native unit must be Celsius or Fahrenheit"
        }
        require(fanMode == null || fanMode in setOf("off", "auto", "manual")) {
            "Simulated fan mode is invalid"
        }
        require((fanMode == "manual" && fanPercent != null && fanPercent in 1..100) ||
            (fanMode != "manual" && fanPercent == null)) {
            "Manual fan report requires 1 to 100 percent"
        }
        require(controllerTimerMinutes == null || controllerTimerMinutes in 0..1440) {
            "Simulated controller timer must be between 0 and 1440 minutes"
        }
        require(controllerErrorCode == null || controllerErrorCode in setOf("ErH", "ErP", "ErF")) {
            "Simulated controller message is invalid"
        }
        require(controllerState == null || controllerState in setOf("on", "off")) {
            "Simulated controller state is invalid"
        }
    }

    fun applyTo(base: TelemetryReading): TelemetryReading = base.copy(
        pit = probe(pitC, pitTargetC, disconnected = false, nativeUnit = nativeUnit),
        probe1 = probe(probe1C, probe1TargetC, probe1Disconnected, nativeUnit),
        probe2 = probe(probe2C, probe2TargetC, probe2Disconnected, nativeUnit),
        alarm = alarmActive,
        nativeUnit = nativeUnit,
        fanMode = fanMode,
        fanPercent = fanPercent,
        controllerTimerMinutes = controllerTimerMinutes,
        timerRaw = null,
        controllerErrorCode = controllerErrorCode,
        controllerState = controllerState,
    )

    companion object {
        const val MIN_C = -17.8
        const val MAX_C = 398.9

        fun from(reading: TelemetryReading): DemoScenario = DemoScenario(
            pitC = reading.pit.currentC ?: 40.6,
            pitTargetC = reading.pit.targetC ?: 107.2,
            probe1C = reading.probe1.currentC ?: 20.6,
            probe1TargetC = reading.probe1.targetC ?: 35.6,
            probe2C = reading.probe2.currentC ?: 20.6,
            probe2TargetC = reading.probe2.targetC ?: 35.6,
            probe1Disconnected = reading.probe1.currentC == null,
            probe2Disconnected = reading.probe2.currentC == null,
            alarmActive = reading.alarm == true,
            nativeUnit = reading.nativeUnit,
            fanMode = reading.fanMode,
            fanPercent = reading.fanPercent,
            controllerTimerMinutes = reading.controllerTimerMinutes,
            controllerErrorCode = reading.controllerErrorCode,
            controllerState = reading.controllerState,
        )

        private fun probe(
            currentC: Double,
            targetC: Double,
            disconnected: Boolean,
            nativeUnit: String,
        ): ProbeReading {
            if (disconnected) return ProbeReading(null, null, null, null)
            val current = reportedTemperature(currentC, nativeUnit)
            val target = reportedTemperature(targetC, nativeUnit)
            return ProbeReading(current.first, current.second, target.first, target.second)
        }

        private fun fahrenheit(celsius: Double): Int = (celsius * 9 / 5 + 32).roundToInt()

        private fun reportedTemperature(celsius: Double, nativeUnit: String): Pair<Int, Double> =
            if (nativeUnit == "celsius") {
                val nativeC = celsius.roundToInt()
                fahrenheit(nativeC.toDouble()) to nativeC.toDouble()
            } else {
                val nativeF = fahrenheit(celsius)
                nativeF to celsius(nativeF)
            }

        private fun celsius(fahrenheit: Int): Double =
            (((fahrenheit - 32) * 50.0 / 9.0).roundToInt() / 10.0)
    }
}
