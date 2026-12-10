package com.openakorn.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.roundToInt

class PitTargetAlertTrackerTest {
    private val tracker = PitTargetAlertTracker()

    @Test
    fun alertsOnceWhenFreshPitReadingCrossesTheUnchangedReportedTarget() {
        assertNull(tracker.update(reading(199, 200)))
        assertEquals(PitTargetReached(celsius(200), 200, "fahrenheit"), tracker.update(reading(200, 200)))
        assertNull(tracker.update(reading(201, 200)))
    }

    @Test
    fun firstSampleAlreadyAtTargetOrAboveDoesNotClaimAnObservedCrossing() {
        assertNull(tracker.update(reading(200, 200)))
        tracker.reset()
        assertNull(tracker.update(reading(201, 200)))
    }

    @Test
    fun targetChangesRequireAStableSampleAndCrossingOfTheNewValue() {
        tracker.update(reading(199, 200))
        assertNull(tracker.update(reading(201, 202)))
        assertEquals(PitTargetReached(celsius(202), 202, "fahrenheit"), tracker.update(reading(202, 202)))
    }

    @Test
    fun missingTargetAndBrokenContinuityDoNotInventCrossings() {
        tracker.update(reading(199, 200))
        assertNull(tracker.update(reading(201, null)))
        assertNull(tracker.update(reading(202, 200)))
        tracker.breakContinuity()
        assertNull(tracker.update(reading(203, 200)))
        assertNull(tracker.update(reading(199, 200)))
        assertEquals(PitTargetReached(celsius(200), 200, "fahrenheit"), tracker.update(reading(200, 200)))
    }

    @Test
    fun celsiusControllerCrossingUsesExactCelsiusRatherThanRoundedFahrenheit() {
        assertNull(tracker.update(reading(199, 199, "celsius", currentC = 92.0, targetC = 93.0)))
        assertEquals(
            PitTargetReached(93.0, 199, "celsius"),
            tracker.update(reading(199, 199, "celsius", currentC = 93.0, targetC = 93.0)),
        )
    }

    private fun reading(
        currentF: Int?,
        targetF: Int?,
        nativeUnit: String = "fahrenheit",
        currentC: Double? = currentF?.let(::celsius),
        targetC: Double? = targetF?.let(::celsius),
    ) = TelemetryReading(
        pit = ProbeReading(currentF, currentC, targetF, targetC),
        probe1 = ProbeReading(null, null, null, null),
        probe2 = ProbeReading(null, null, null, null),
        alarm = null,
        fanMode = null,
        fanPercent = null,
        frameSize = 20,
        nativeUnit = nativeUnit,
    )

    private fun celsius(value: Int): Double = (((value - 32) * 5.0 / 9.0) * 10.0).roundToInt() / 10.0
}
