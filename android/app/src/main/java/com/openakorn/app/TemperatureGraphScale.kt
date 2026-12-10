package com.openakorn.app

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

data class TemperatureGraphRange(val minimumC: Double, val maximumC: Double)

/** Shared vertical range for current readings and targets in the graph. */
object TemperatureGraphScale {
    fun from(samples: List<TemperatureSample>): TemperatureGraphRange {
        val values = mutableListOf<Double>()
        samples.forEach { sample ->
            listOf(sample.pit, sample.probe1, sample.probe2).forEach { reading ->
                listOfNotNull(reading?.currentC, reading?.targetC)
                    .filterTo(values) { it.isFinite() && it in 0.0..400.0 }
            }
        }
        if (values.isEmpty()) return TemperatureGraphRange(0.0, 100.0)

        val minimum = max(0.0, floor(values.minOrNull()!! / 10.0) * 10.0 - 10.0)
        val maximum = min(400.0, ceil(values.maxOrNull()!! / 10.0) * 10.0 + 10.0)
        if (maximum - minimum >= 40.0) return TemperatureGraphRange(minimum, maximum)

        val center = (minimum + maximum) / 2.0
        var expandedMinimum = max(0.0, floor((center - 20.0) / 10.0) * 10.0)
        val expandedMaximum = min(400.0, expandedMinimum + 40.0)
        if (expandedMaximum - expandedMinimum < 40.0) {
            expandedMinimum = max(0.0, expandedMaximum - 40.0)
        }
        return TemperatureGraphRange(expandedMinimum, expandedMaximum)
    }
}
