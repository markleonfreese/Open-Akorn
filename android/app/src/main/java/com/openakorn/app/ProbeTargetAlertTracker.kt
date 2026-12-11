package com.openakorn.app

data class ProbeTargetReached(
    val probeNumber: Int,
    val targetC: Double,
    val targetF: Int,
    val nativeUnit: String,
)

/** Detects a real probe crossing its reported setpoint once per connection. */
class ProbeTargetAlertTracker {
    private data class Previous(val current: Double, val target: Double, val nativeUnit: String)

    private val previous = mutableMapOf<Int, Previous>()
    private val alerted = mutableSetOf<Int>()

    fun update(reading: TelemetryReading): List<ProbeTargetReached> {
        val reached = mutableListOf<ProbeTargetReached>()
        listOf(1 to reading.probe1, 2 to reading.probe2).forEach { (number, probe) ->
            val current = when (reading.nativeUnit) {
                "celsius" -> probe.currentC
                "fahrenheit" -> probe.currentF?.toDouble()
                else -> null
            }
            val target = when (reading.nativeUnit) {
                "celsius" -> probe.targetC
                "fahrenheit" -> probe.targetF?.toDouble()
                else -> null
            }
            val targetF = probe.targetF
            if (current == null || target == null || targetF == null || !current.isFinite() || !target.isFinite()) {
                previous.remove(number)
                return@forEach
            }

            val before = previous[number]
            if (number !in alerted && before != null && before.nativeUnit == reading.nativeUnit && before.target == target &&
                before.current < target && current >= target
            ) {
                val targetC = probe.targetC
                if (targetC != null) {
                    reached += ProbeTargetReached(number, targetC, targetF, reading.nativeUnit)
                    alerted += number
                }
            }
            previous[number] = Previous(current, target, reading.nativeUnit)
        }
        return reached
    }

    /** Drops crossing continuity after stale/lost readings without repeating a delivered alert. */
    fun breakContinuity() {
        previous.clear()
    }

    /** Starts a new connection and allows one alert per probe again. */
    fun reset() {
        previous.clear()
        alerted.clear()
    }
}
