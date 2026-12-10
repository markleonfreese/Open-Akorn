package com.openakorn.app

data class PitTargetReached(
    val targetC: Double,
    val targetF: Int,
    val nativeUnit: String,
)

/** Detects one observed chamber-temperature crossing of the unchanged reported target per connection. */
class PitTargetAlertTracker {
    private data class Previous(val current: Double, val target: Double, val nativeUnit: String)

    private var previous: Previous? = null
    private var alerted = false

    fun update(reading: TelemetryReading): PitTargetReached? {
        val pit = reading.pit
        val current = when (reading.nativeUnit) {
            "celsius" -> pit.currentC
            "fahrenheit" -> pit.currentF?.toDouble()
            else -> null
        }
        val target = when (reading.nativeUnit) {
            "celsius" -> pit.targetC
            "fahrenheit" -> pit.targetF?.toDouble()
            else -> null
        }
        val targetF = pit.targetF
        if (current == null || target == null || targetF == null || !current.isFinite() || !target.isFinite()) {
            previous = null
            return null
        }

        val before = previous
        val reached = !alerted && before != null && before.nativeUnit == reading.nativeUnit && before.target == target &&
            before.current < target && current >= target
        previous = Previous(current, target, reading.nativeUnit)
        if (!reached) return null

        val targetC = pit.targetC ?: return null
        alerted = true
        return PitTargetReached(targetC, targetF, reading.nativeUnit)
    }

    /** Drops crossing continuity when readings become stale or the app backgrounds. */
    fun breakContinuity() {
        previous = null
    }

    /** Starts a new transport session and allows one target notice again. */
    fun reset() {
        previous = null
        alerted = false
    }
}
