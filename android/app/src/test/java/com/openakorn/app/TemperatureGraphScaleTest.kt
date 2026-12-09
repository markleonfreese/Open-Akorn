package com.openakorn.app

import org.junit.Assert.assertEquals
import org.junit.Test

class TemperatureGraphScaleTest {
    @Test
    fun fitsTheAxisToTypicalPitAndProbeReadings() {
        val sample = TemperatureSample(
            elapsedMillis = 1_000,
            pit = ProbeReading(225, 107.2, 250, 121.1),
            probe1 = ProbeReading(70, 21.1, 160, 71.1),
            probe2 = null,
        )

        assertEquals(TemperatureGraphRange(10.0, 140.0), TemperatureGraphScale.from(listOf(sample)))
    }

    @Test
    fun usesReadableMinimumSpanAndClampsToPhysicalGraphBounds() {
        val nearZero = TemperatureSample(
            elapsedMillis = 1_000,
            pit = ProbeReading(32, 0.0, 32, 0.0),
            probe1 = null,
            probe2 = null,
        )
        val upperBound = TemperatureSample(
            elapsedMillis = 2_000,
            pit = ProbeReading(752, 400.0, 752, 400.0),
            probe1 = null,
            probe2 = null,
        )

        assertEquals(TemperatureGraphRange(0.0, 40.0), TemperatureGraphScale.from(listOf(nearZero)))
        assertEquals(TemperatureGraphRange(360.0, 400.0), TemperatureGraphScale.from(listOf(upperBound)))
    }

    @Test
    fun ignoresInvalidValuesAndUsesAUsefulEmptyDefault() {
        val invalid = TemperatureSample(
            elapsedMillis = 1_000,
            pit = ProbeReading(null, Double.NaN, null, 401.0),
            probe1 = null,
            probe2 = null,
        )

        assertEquals(TemperatureGraphRange(0.0, 100.0), TemperatureGraphScale.from(emptyList()))
        assertEquals(TemperatureGraphRange(0.0, 100.0), TemperatureGraphScale.from(listOf(invalid)))
    }
}
