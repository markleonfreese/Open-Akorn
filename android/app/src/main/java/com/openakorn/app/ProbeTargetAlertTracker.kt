package com.openakorn.app

data class ProbeTargetReached(val probeNumber: Int, val targetC: Double)

/** Detects a real probe crossing its reported setpoint once per connection. */
class ProbeTargetAlertTracker {
    private data class Previous(val currentF: Int, val targetF: Int)

    private val previous = mutableMapOf<Int, Previous>()
    private val alerted = mutableSetOf<Int>()

    fun update(reading: TelemetryReading): List<ProbeTargetReached> {
        val reached = mutableListOf<ProbeTargetReached>()
        listOf(1 to reading.probe1, 2 to reading.probe2).forEach { (number, probe) ->
            val currentF = probe.currentF
            val targetF = probe.targetF
            if (currentF == null || targetF == null) {
                previous.remove(number)
                return@forEach
            }

            val before = previous[number]
            if (number !in alerted && before != null && before.targetF == targetF &&
                before.currentF < targetF && currentF >= targetF
            ) {
                val targetC = probe.targetC
                if (targetC != null) {
                    reached += ProbeTargetReached(number, targetC)
                    alerted += number
                }
            }
            previous[number] = Previous(currentF, targetF)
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
