package com.openakorn.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class ProbeTargetAlertTrackerTest {
    private val tracker = ProbeTargetAlertTracker()

    @Test
    fun alertsOnceWhenFreshProbeCrossesItsReportedTarget() {
        assertTrue(tracker.update(reading(probe1Current = 99, probe1Target = 100)).isEmpty())
        val reached = tracker.update(reading(probe1Current = 100, probe1Target = 100))
        assertEquals(listOf(ProbeTargetReached(1, celsius(100), 100, "fahrenheit")), reached)
        assertTrue(tracker.update(reading(probe1Current = 101, probe1Target = 100)).isEmpty())
    }

    @Test
    fun firstSampleAboveTargetDoesNotClaimAObservedCrossing() {
        assertTrue(tracker.update(reading(probe1Current = 110, probe1Target = 100)).isEmpty())
    }

    @Test
    fun targetChangesRequireAFullCrossingOfTheNewReportedTarget() {
        tracker.update(reading(probe1Current = 99, probe1Target = 100))
        assertTrue(tracker.update(reading(probe1Current = 101, probe1Target = 102)).isEmpty())
        assertEquals(
            listOf(ProbeTargetReached(1, celsius(102), 102, "fahrenheit")),
            tracker.update(reading(probe1Current = 102, probe1Target = 102)),
        )
    }

    @Test
    fun missingProbeBreaksContinuityAndNeverAlertsWithoutReportedTarget() {
        tracker.update(reading(probe1Current = 99, probe1Target = 100))
        tracker.update(reading(probe1Current = null, probe1Target = 100))
        assertTrue(tracker.update(reading(probe1Current = 101, probe1Target = 100)).isEmpty())
        assertTrue(tracker.update(reading(probe2Current = 99, probe2Target = null)).isEmpty())
    }

    @Test
    fun staleContinuityDoesNotInventCrossingsAndNewConnectionRearms() {
        tracker.update(reading(probe1Current = 99, probe1Target = 100))
        tracker.breakContinuity()
        assertTrue(tracker.update(reading(probe1Current = 100, probe1Target = 100)).isEmpty())
        tracker.reset()
        tracker.update(reading(probe1Current = 99, probe1Target = 100))
        assertEquals(1, tracker.update(reading(probe1Current = 100, probe1Target = 100)).size)
    }

    @Test
    fun celsiusControllerCrossingUsesExactCelsiusInsteadOfRoundedFahrenheit() {
        assertTrue(tracker.update(celsiusReading(92.9)).isEmpty())
        assertEquals(
            listOf(ProbeTargetReached(1, 93.0, 199, "celsius")),
            tracker.update(celsiusReading(93.0)),
        )
    }

    private fun reading(
        probe1Current: Int? = null,
        probe1Target: Int? = null,
        probe2Current: Int? = null,
        probe2Target: Int? = null,
    ) = TelemetryReading(
        pit = probe(225, 225),
        probe1 = probe(probe1Current, probe1Target),
        probe2 = probe(probe2Current, probe2Target),
        alarm = false,
        fanMode = "auto",
        fanPercent = null,
        frameSize = 20,
        nativeUnit = "fahrenheit",
    )

    private fun celsiusReading(probe1CurrentC: Double) = TelemetryReading(
        pit = probe(200, 200),
        probe1 = ProbeReading(199, probe1CurrentC, 199, 93.0),
        probe2 = probe(null, null),
        alarm = null,
        fanMode = null,
        fanPercent = null,
        frameSize = 20,
        nativeUnit = "celsius",
    )

    private fun probe(currentF: Int?, targetF: Int?): ProbeReading = ProbeReading(
        currentF = currentF,
        currentC = currentF?.let(::celsius),
        targetF = targetF,
        targetC = targetF?.let(::celsius),
    )

    private fun celsius(value: Int): Double = (((value - 32) * 5.0 / 9.0) * 10.0).roundToInt() / 10.0
}
