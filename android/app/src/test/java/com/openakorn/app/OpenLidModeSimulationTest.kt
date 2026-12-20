package com.openakorn.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class OpenLidModeSimulationTest {
    @Test
    fun sharedOpenLidFixturesMatchTheAndroidStateMachine() {
        val root = File(requireNotNull(System.getProperty("openAkornRoot")))
        val rows = File(root, "simulation-fixtures/open-lid-mode.csv").readLines().drop(1)
        assertTrue(rows.isNotEmpty())
        val scenarios = rows.map { it.split(',')[0] }.distinct()
        assertEquals(13, scenarios.size)

        scenarios.forEach { scenario ->
            val simulation = OpenLidModeSimulation()
            rows.filter { it.split(',')[0] == scenario }.forEach { line ->
                val columns = line.split(',')
                assertEquals("$scenario fixture column count", 13, columns.size)
                val state = when (columns[1]) {
                    "begin" -> simulation.begin(
                        previousFanMode = columns[4].ifEmpty { null },
                        previousFanPercent = null,
                        profileKey = columns[5],
                        unit = columns[6],
                        targetC = columns[7].ifEmpty { null }?.toDouble(),
                        alarmActive = columns[10] == "true",
                    )
                    "observe" -> simulation.observe(
                        OpenLidSimulationSample(
                            elapsedMillis = columns[2].toLong(),
                            pitC = columns[3].toDouble(),
                            profileKey = columns[5].ifEmpty { "demo" },
                            unit = columns[6].ifEmpty { "celsius" },
                            targetC = columns[7].ifEmpty { "110" }.toDouble(),
                            fresh = columns[8] != "false",
                            connected = columns[9] != "false",
                            alarmActive = columns[10] == "true",
                        ),
                    )
                    "pause" -> simulation.requestSimulatedPause()
                    "ack" -> simulation.reportSimulatedPause(columns[11] == "true")
                    "override" -> simulation.operatorOverride()
                    "disconnect" -> simulation.loseConnection()
                    else -> error("Unknown shared Open Lid fixture action: ${columns[1]}")
                }
                assertEquals("$scenario ${columns[1]} at ${columns[2].ifEmpty { "start" }}", columns[12], state.name)
            }
        }
    }

    private fun begin(
        fanMode: String? = "auto",
        alarm: Boolean = false,
        unit: String = "celsius",
        targetC: Double? = 110.0,
    ) = OpenLidModeSimulation().apply {
        begin(fanMode, null, "demo-profile", unit, targetC, alarm)
    }

    private fun OpenLidModeSimulation.sample(
        second: Long,
        tempC: Double,
        profile: String = "demo-profile",
        unit: String = "celsius",
        targetC: Double? = 110.0,
        fresh: Boolean = true,
        connected: Boolean = true,
        alarm: Boolean = false,
    ) = observe(
        OpenLidSimulationSample(
            elapsedMillis = second * 1_000L,
            pitC = tempC,
            profileKey = profile,
            unit = unit,
            targetC = targetC,
            fresh = fresh,
            connected = connected,
            alarmActive = alarm,
        ),
    )

    private fun OpenLidModeSimulation.detectOpening() {
        sample(1, 110.0)
        sample(2, 109.0)
        sample(3, 108.0)
        assertEquals(OpenLidSimulationState.POSSIBLE_OPEN, sample(4, 107.0))
    }

    private fun OpenLidModeSimulation.confirmPause() {
        requestSimulatedPause()
        reportSimulatedPause(acknowledged = true)
        assertEquals(OpenLidSimulationState.PAUSE_CONFIRMED, state)
    }

    @Test
    fun onlyVerifiedAutoWithoutAnActiveAlarmCanStart() {
        assertEquals(OpenLidSimulationState.WATCHING, begin().state)
        assertEquals(OpenLidSimulationState.NOT_ELIGIBLE, begin("manual").state)
        assertEquals(OpenLidSimulationState.NOT_ELIGIBLE, begin(null).state)
        assertEquals(OpenLidSimulationState.ALARM_ACTIVE, begin(alarm = true).state)
    }

    @Test
    fun candidateOpeningNeedsThreeFreshFallingIntervalsAndThreeCelsiusTotalDrop() {
        val simulation = begin()
        assertEquals(OpenLidSimulationState.WATCHING, simulation.sample(1, 110.0))
        assertEquals(OpenLidSimulationState.WATCHING, simulation.sample(2, 109.0))
        assertEquals(OpenLidSimulationState.WATCHING, simulation.sample(3, 108.5))
        assertEquals(OpenLidSimulationState.POSSIBLE_OPEN, simulation.sample(4, 107.0))
    }

    @Test
    fun aSingleNoisyUptickDoesNotCompleteRecovery() {
        val simulation = begin()
        simulation.detectOpening()
        simulation.confirmPause()
        assertEquals(OpenLidSimulationState.PAUSE_CONFIRMED, simulation.sample(5, 108.0))
        assertEquals(OpenLidSimulationState.PAUSE_CONFIRMED, simulation.sample(6, 107.8))
    }

    @Test
    fun sustainedRiseRestoresTheSavedFanSettingWithoutWaitingForTargetOrStability() {
        val simulation = begin()
        simulation.detectOpening()
        simulation.confirmPause()
        assertEquals(OpenLidSimulationState.PAUSE_CONFIRMED, simulation.sample(5, 108.0))
        assertEquals(OpenLidSimulationState.PAUSE_CONFIRMED, simulation.sample(6, 109.0))
        assertEquals(OpenLidSimulationState.RESTORED, simulation.sample(7, 110.0))
        assertEquals("auto", simulation.previousFanMode)
        assertNull(simulation.previousFanPercent)
    }

    @Test
    fun duplicateTimestampDuringRecoveryDoesNotCountAsADistinctRise() {
        val simulation = begin()
        simulation.detectOpening()
        simulation.confirmPause()

        assertEquals(OpenLidSimulationState.PAUSE_CONFIRMED, simulation.sample(5, 108.0))
        assertEquals(OpenLidSimulationState.PAUSE_CONFIRMED, simulation.sample(5, 109.0))
        assertEquals(OpenLidSimulationState.PAUSE_CONFIRMED, simulation.sample(6, 109.0))
        assertEquals(OpenLidSimulationState.RESTORED, simulation.sample(7, 110.0))
    }

    @Test
    fun unacknowledgedPauseAndOperatorOverrideNeverRestoreAutomatically() {
        val unacknowledged = begin()
        unacknowledged.detectOpening()
        unacknowledged.requestSimulatedPause()
        assertEquals(OpenLidSimulationState.PAUSE_UNKNOWN, unacknowledged.reportSimulatedPause(false))
        assertEquals(OpenLidSimulationState.PAUSE_UNKNOWN, unacknowledged.sample(5, 108.0))
        assertEquals(OpenLidSimulationState.OVERRIDDEN, unacknowledged.operatorOverride())

        val lostAfterUnknownAck = begin()
        lostAfterUnknownAck.detectOpening()
        lostAfterUnknownAck.requestSimulatedPause()
        lostAfterUnknownAck.reportSimulatedPause(false)
        assertEquals(OpenLidSimulationState.LINK_LOST, lostAfterUnknownAck.loseConnection())

        val overridden = begin()
        overridden.detectOpening()
        overridden.confirmPause()
        assertEquals(OpenLidSimulationState.OVERRIDDEN, overridden.operatorOverride())
        assertEquals(OpenLidSimulationState.OVERRIDDEN, overridden.sample(5, 108.0))
    }

    @Test
    fun disconnectAndStaleOrInvalidSamplesFailClosed() {
        val disconnected = begin()
        disconnected.detectOpening()
        disconnected.confirmPause()
        assertEquals(OpenLidSimulationState.LINK_LOST, disconnected.loseConnection())

        val stale = begin()
        stale.detectOpening()
        stale.confirmPause()
        assertEquals(OpenLidSimulationState.UNKNOWN, stale.sample(5, 108.0, fresh = false))

        val invalid = begin()
        invalid.detectOpening()
        invalid.confirmPause()
        assertEquals(OpenLidSimulationState.UNKNOWN, invalid.sample(5, 108.0, connected = false))
    }

    @Test
    fun nonFiniteTemperatureSamplesCannotTriggerAutomaticHandback() {
        listOf(Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY).forEach { invalidTemperature ->
            val simulation = begin()
            simulation.detectOpening()
            simulation.confirmPause()

            assertEquals(OpenLidSimulationState.UNKNOWN, simulation.sample(5, invalidTemperature))
        }
    }

    @Test
    fun contextChangesAndLargeGapsNeverRestore() {
        val profile = begin()
        profile.detectOpening()
        profile.confirmPause()
        assertEquals(OpenLidSimulationState.UNKNOWN, profile.sample(5, 108.0, profile = "other"))

        val unit = begin()
        unit.detectOpening()
        unit.confirmPause()
        assertEquals(OpenLidSimulationState.UNKNOWN, unit.sample(5, 108.0, unit = "fahrenheit"))

        val target = begin()
        target.detectOpening()
        target.confirmPause()
        assertEquals(OpenLidSimulationState.UNKNOWN, target.sample(5, 108.0, targetC = 111.0))

        val gap = begin()
        gap.detectOpening()
        gap.confirmPause()
        assertEquals(OpenLidSimulationState.UNKNOWN, gap.sample(10, 108.0))
    }

    @Test
    fun duplicateSamplesDoNotAdvanceTheTrendAndAlarmRemainsIndependent() {
        val duplicate = begin()
        duplicate.sample(1, 110.0)
        duplicate.sample(2, 109.0)
        duplicate.sample(3, 108.0)
        assertEquals(OpenLidSimulationState.WATCHING, duplicate.sample(3, 107.0))
        assertEquals(OpenLidSimulationState.POSSIBLE_OPEN, duplicate.sample(4, 107.0))

        val alarm = begin()
        alarm.detectOpening()
        alarm.confirmPause()
        assertEquals(OpenLidSimulationState.ALARM_ACTIVE, alarm.sample(5, 108.0, alarm = true))
    }

    @Test
    fun negativeOrRegressingElapsedTimeFailsClosed() {
        val negative = begin()
        assertEquals(OpenLidSimulationState.UNKNOWN, negative.sample(-1, 110.0))

        val regressing = begin()
        regressing.detectOpening()
        regressing.confirmPause()
        assertEquals(OpenLidSimulationState.UNKNOWN, regressing.sample(3, 108.0))
    }
}
