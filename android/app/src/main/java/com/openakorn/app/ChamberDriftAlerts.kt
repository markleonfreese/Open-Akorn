package com.openakorn.app

data class ChamberAlertConfig(
    val highC: Double = 300.0,
    val lowC: Double = 60.0,
    val dwellSeconds: Int = 120,
    val hysteresisC: Double = 5.0,
) {
    fun isValid(): Boolean = highC in 0.0..400.0 && lowC in -17.8..399.0 &&
        highC - lowC >= 1.0 && dwellSeconds in 30..3600 && hysteresisC in 0.0..50.0 &&
        highC - hysteresisC > lowC && lowC + hysteresisC < highC
}

/** Live alerts stay gated until physical unit/profile semantics pass the owner cold-grill check. */
const val LIVE_CHAMBER_ALERTS_PROTOCOL_VALIDATED = false

data class ChamberDriftEvent(val direction: Direction, val thresholdC: Double)

enum class Direction { HIGH, LOW }

/** Requires distinct fresh samples, a continuous dwell, and a hysteresis return before rearming. */
class ChamberDriftAlertTracker {
    private data class Candidate(val startedAt: Long)
    private var highCandidate: Candidate? = null
    private var lowCandidate: Candidate? = null
    private var highLatched = false
    private var lowLatched = false
    private var lastSampleAt: Long? = null

    fun update(currentC: Double?, sampleAtMillis: Long?, nowMillis: Long, config: ChamberAlertConfig): List<ChamberDriftEvent> {
        if (!config.isValid() || currentC == null || !currentC.isFinite() || currentC !in -17.8..400.0 || sampleAtMillis == null) {
            breakContinuity()
            return emptyList()
        }
        if (sampleAtMillis == lastSampleAt) return emptyList()
        if (sampleAtMillis > nowMillis || nowMillis - sampleAtMillis > 5_000L) {
            breakContinuity()
            return emptyList()
        }
        val previousAt = lastSampleAt
        lastSampleAt = sampleAtMillis
        val tooLongGap = previousAt != null && sampleAtMillis - previousAt > 5_000L
        if (tooLongGap) {
            highCandidate = null
            lowCandidate = null
        }
        if (highLatched && currentC <= config.highC - config.hysteresisC) highLatched = false
        if (lowLatched && currentC >= config.lowC + config.hysteresisC) lowLatched = false

        val events = mutableListOf<ChamberDriftEvent>()
        highCandidate = candidate(currentC >= config.highC && !highLatched, highCandidate, sampleAtMillis)
        highCandidate?.takeIf { sampleAtMillis - it.startedAt >= config.dwellSeconds * 1000L }?.let {
            events += ChamberDriftEvent(Direction.HIGH, config.highC)
            highLatched = true
            highCandidate = null
        }
        lowCandidate = candidate(currentC <= config.lowC && !lowLatched, lowCandidate, sampleAtMillis)
        lowCandidate?.takeIf { sampleAtMillis - it.startedAt >= config.dwellSeconds * 1000L }?.let {
            events += ChamberDriftEvent(Direction.LOW, config.lowC)
            lowLatched = true
            lowCandidate = null
        }
        return events
    }

    fun breakContinuity() {
        highCandidate = null
        lowCandidate = null
        lastSampleAt = null
    }

    fun reset() {
        breakContinuity()
        highLatched = false
        lowLatched = false
    }

    private fun candidate(active: Boolean, current: Candidate?, sampleAt: Long): Candidate? {
        if (!active) return null
        return current ?: Candidate(sampleAt)
    }
}
