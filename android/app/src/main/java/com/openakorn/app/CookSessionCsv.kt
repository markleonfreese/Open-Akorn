package com.openakorn.app

import java.math.BigDecimal
import java.time.Instant

/** User-initiated CSV serialization of the local, bounded cook-session archive. */
object CookSessionCsv {
    private const val HEADER = "session_started_at_utc,sample_time_utc,transport,elapsed_seconds,pit_c,pit_target_c,probe1_c,probe1_target_c,probe2_c,probe2_target_c"

    fun encode(sessions: List<CookSession>): String = buildString {
        append(HEADER).append("\r\n")
        sessions.forEach { session ->
            val startedAt = timestamp(session.startedAtEpochMillis) ?: return@forEach
            val transport = when (session.source) {
                "tcp" -> "Wi-Fi"
                "ble" -> "Bluetooth"
                else -> return@forEach
            }
            session.samples.forEach sampleLoop@{ sample ->
                if (sample.elapsedMillis < 0) return@sampleLoop
                val sampleAt = runCatching {
                    timestamp(Math.addExact(session.startedAtEpochMillis, sample.elapsedMillis))
                }.getOrNull() ?: return@sampleLoop
                val elapsedSeconds = BigDecimal.valueOf(sample.elapsedMillis, 3)
                    .stripTrailingZeros().toPlainString()
                val fields = listOf(
                    startedAt,
                    sampleAt,
                    transport,
                    elapsedSeconds,
                    sample.pit?.currentC.csvNumber(),
                    sample.pit?.targetC.csvNumber(),
                    sample.probe1?.currentC.csvNumber(),
                    sample.probe1?.targetC.csvNumber(),
                    sample.probe2?.currentC.csvNumber(),
                    sample.probe2?.targetC.csvNumber(),
                )
                append(fields.joinToString(",")).append("\r\n")
            }
        }
    }

    private fun timestamp(epochMillis: Long): String? =
        runCatching { Instant.ofEpochMilli(epochMillis).toString() }.getOrNull()

    private fun Double?.csvNumber(): String = this?.takeIf { it.isFinite() }?.toString() ?: ""
}
