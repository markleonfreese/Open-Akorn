package com.openakorn.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CookSessionCsvTest {
    @Test
    fun exportsUtcSamplesAndTemperaturesWithoutLocalIdentifiers() {
        val session = CookSession(
            id = "private-session-id",
            startedAtEpochMillis = 1_700_000_000_000,
            endedAtEpochMillis = null,
            source = "tcp",
            samples = listOf(
                TemperatureSample(
                    elapsedMillis = 0,
                    pit = probe(100.0, 110.0),
                    probe1 = probe(70.0, 80.0),
                    probe2 = ProbeReading(null, null, null, null),
                ),
                TemperatureSample(
                    elapsedMillis = 60_000,
                    pit = probe(120.0, 130.0),
                    probe1 = probe(90.0, 100.0),
                    probe2 = probe(100.0, 110.0),
                ),
            ),
        )

        val csv = CookSessionCsv.encode(listOf(session))
        val lines = csv.trimEnd().split("\r\n")
        assertEquals(
            "session_started_at_utc,sample_time_utc,transport,elapsed_seconds,pit_c,pit_target_c,probe1_c,probe1_target_c,probe2_c,probe2_target_c",
            lines.first(),
        )
        assertEquals(
            "2023-11-14T22:13:20Z,2023-11-14T22:13:20Z,Wi-Fi,0,100.0,110.0,70.0,80.0,,",
            lines[1],
        )
        assertTrue(lines[2].endsWith(",Wi-Fi,60,120.0,130.0,90.0,100.0,100.0,110.0"))
        assertFalse(csv.contains("private-session-id"))
        assertFalse(csv.contains("grill-name"))
        assertFalse(csv.contains("192.168."))
    }

    @Test
    fun emptyHistoryExportsOnlyCsvHeader() {
        assertEquals(
            "session_started_at_utc,sample_time_utc,transport,elapsed_seconds,pit_c,pit_target_c,probe1_c,probe1_target_c,probe2_c,probe2_target_c\r\n",
            CookSessionCsv.encode(emptyList()),
        )
    }

    private fun probe(current: Double, target: Double) = ProbeReading(
        currentF = null,
        currentC = current,
        targetF = null,
        targetC = target,
    )
}
