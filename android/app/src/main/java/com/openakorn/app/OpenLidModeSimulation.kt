package com.openakorn.app

/** States for a UI-only Open Lid Mode exercise. This type has no transport or command access. */
enum class OpenLidSimulationState {
    IDLE,
    WATCHING,
    POSSIBLE_OPEN,
    PAUSE_REQUESTED,
    PAUSE_CONFIRMED,
    PAUSE_UNKNOWN,
    RESTORED,
    NOT_ELIGIBLE,
    UNKNOWN,
    OVERRIDDEN,
    LINK_LOST,
    ALARM_ACTIVE,
}

data class OpenLidSimulationSample(
    val elapsedMillis: Long,
    val pitC: Double?,
    val profileKey: String,
    val unit: String,
    val targetC: Double?,
    val fresh: Boolean = true,
    val connected: Boolean = true,
    val alarmActive: Boolean = false,
)

/** Candidate trend rules are only exercised with synthetic readings; they are not validated for a grill. */
class OpenLidModeSimulation {
    var state: OpenLidSimulationState = OpenLidSimulationState.IDLE
        private set
    var previousFanMode: String? = null
        private set
    var previousFanPercent: Int? = null
        private set

    private var profileKey: String? = null
    private var unit: String? = null
    private var targetC: Double? = null
    private var lastElapsedMillis: Long? = null
    private var lastPitC: Double? = null
    private var fallingSamples = ArrayDeque<Double>()
    private var risingSamples = 0

    fun begin(
        previousFanMode: String?,
        previousFanPercent: Int?,
        profileKey: String,
        unit: String,
        targetC: Double?,
        alarmActive: Boolean,
    ): OpenLidSimulationState {
        reset()
        if (alarmActive) {
            state = OpenLidSimulationState.ALARM_ACTIVE
            return state
        }
        if (previousFanMode != "auto" || profileKey.isBlank() || unit !in setOf("celsius", "fahrenheit") ||
            targetC == null || !targetC.isFinite()
        ) {
            state = OpenLidSimulationState.NOT_ELIGIBLE
            return state
        }
        this.previousFanMode = previousFanMode
        this.previousFanPercent = previousFanPercent
        this.profileKey = profileKey
        this.unit = unit
        this.targetC = targetC
        state = OpenLidSimulationState.WATCHING
        return state
    }

    fun observe(sample: OpenLidSimulationSample): OpenLidSimulationState {
        if (state !in setOf(OpenLidSimulationState.WATCHING, OpenLidSimulationState.POSSIBLE_OPEN,
                OpenLidSimulationState.PAUSE_REQUESTED, OpenLidSimulationState.PAUSE_CONFIRMED,
                OpenLidSimulationState.PAUSE_UNKNOWN)) return state
        val previousAt = lastElapsedMillis
        if (sample.alarmActive) {
            state = OpenLidSimulationState.ALARM_ACTIVE
            return state
        }
        if (!sample.connected || !sample.fresh || sample.pitC == null || !sample.pitC.isFinite()) {
            state = OpenLidSimulationState.UNKNOWN
            return state
        }
        if (sample.elapsedMillis < 0) {
            state = OpenLidSimulationState.UNKNOWN
            return state
        }
        if (sample.profileKey != profileKey || sample.unit != unit || sample.targetC == null ||
            !sample.targetC.isFinite() || kotlin.math.abs(sample.targetC - targetC!!) > CONTEXT_EPSILON
        ) {
            state = OpenLidSimulationState.UNKNOWN
            return state
        }
        if (previousAt != null) {
            if (sample.elapsedMillis < previousAt) {
                state = OpenLidSimulationState.UNKNOWN
                return state
            }
            if (sample.elapsedMillis == previousAt) return state
            if (sample.elapsedMillis - previousAt > MAX_SAMPLE_GAP_MILLIS) {
                state = OpenLidSimulationState.UNKNOWN
                return state
            }
        }

        lastElapsedMillis = sample.elapsedMillis
        val previousPit = lastPitC
        lastPitC = sample.pitC
        if (state == OpenLidSimulationState.WATCHING) {
            if (previousPit == null || sample.pitC >= previousPit) {
                fallingSamples.clear()
            } else {
                if (fallingSamples.isEmpty()) fallingSamples.addLast(previousPit)
                fallingSamples.addLast(sample.pitC)
                while (fallingSamples.size > FALLING_INTERVALS + 1) fallingSamples.removeFirst()
                val drop = fallingSamples.first() - fallingSamples.last()
                if (fallingSamples.size == FALLING_INTERVALS + 1 && drop >= SIMULATED_DROP_THRESHOLD_C) {
                    state = OpenLidSimulationState.POSSIBLE_OPEN
                }
            }
        } else if (state == OpenLidSimulationState.PAUSE_CONFIRMED && previousPit != null) {
            risingSamples = if (sample.pitC > previousPit) risingSamples + 1 else 0
            if (risingSamples >= RISING_SAMPLES) state = OpenLidSimulationState.RESTORED
        }
        return state
    }

    fun requestSimulatedPause(): OpenLidSimulationState {
        if (state == OpenLidSimulationState.POSSIBLE_OPEN) state = OpenLidSimulationState.PAUSE_REQUESTED
        return state
    }

    fun reportSimulatedPause(acknowledged: Boolean): OpenLidSimulationState {
        if (state == OpenLidSimulationState.PAUSE_REQUESTED) {
            state = if (acknowledged) OpenLidSimulationState.PAUSE_CONFIRMED else OpenLidSimulationState.PAUSE_UNKNOWN
        }
        return state
    }

    fun operatorOverride(): OpenLidSimulationState {
        if (state in setOf(OpenLidSimulationState.WATCHING, OpenLidSimulationState.POSSIBLE_OPEN,
                OpenLidSimulationState.PAUSE_REQUESTED, OpenLidSimulationState.PAUSE_CONFIRMED,
                OpenLidSimulationState.PAUSE_UNKNOWN)
        ) state = OpenLidSimulationState.OVERRIDDEN
        return state
    }

    fun loseConnection(): OpenLidSimulationState {
        if (state in setOf(OpenLidSimulationState.WATCHING, OpenLidSimulationState.POSSIBLE_OPEN,
                OpenLidSimulationState.PAUSE_REQUESTED, OpenLidSimulationState.PAUSE_CONFIRMED,
                OpenLidSimulationState.PAUSE_UNKNOWN)
        ) state = OpenLidSimulationState.LINK_LOST
        return state
    }

    fun reset() {
        state = OpenLidSimulationState.IDLE
        previousFanMode = null
        previousFanPercent = null
        profileKey = null
        unit = null
        targetC = null
        lastElapsedMillis = null
        lastPitC = null
        fallingSamples.clear()
        risingSamples = 0
    }

    companion object {
        // Candidate demo sensitivity only. These values are not safe live thresholds.
        const val SIMULATED_DROP_THRESHOLD_C = 3.0
        const val FALLING_INTERVALS = 3
        const val RISING_SAMPLES = 3
        const val MAX_SAMPLE_GAP_MILLIS = 5_000L
        private const val CONTEXT_EPSILON = 0.01
    }
}
