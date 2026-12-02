package com.openakorn.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChamberDriftAlertTrackerTest {
    private val tracker = ChamberDriftAlertTracker()
    private val config = ChamberAlertConfig(highC = 100.0, lowC = 20.0, dwellSeconds = 30, hysteresisC = 5.0)

    @Test fun alertsOnlyAfterContinuousDwellAndOnceUntilHysteresisReturn() {
        assertTrue(tracker.update(101.0, 1_000, 1_000, config).isEmpty())
        listOf(6_000L, 11_000L, 16_000L, 21_000L, 26_000L).forEach {
            assertTrue(tracker.update(102.0, it, it, config).isEmpty())
        }
        assertEquals(listOf(ChamberDriftEvent(Direction.HIGH, 100.0)), tracker.update(103.0, 31_000, 31_000, config))
        assertTrue(tracker.update(105.0, 32_000, 32_000, config).isEmpty())
        assertTrue(tracker.update(94.9, 33_000, 33_000, config).isEmpty())
        assertTrue(tracker.update(101.0, 34_000, 34_000, config).isEmpty())
        listOf(39_000L, 44_000L, 49_000L, 54_000L, 59_000L).forEach {
            assertTrue(tracker.update(101.0, it, it, config).isEmpty())
        }
        assertEquals(listOf(ChamberDriftEvent(Direction.HIGH, 100.0)), tracker.update(101.0, 64_000, 64_000, config))
    }

    @Test fun lowEventsUseDwellAndMissingOrStaleSamplesBreakPendingContinuity() {
        assertTrue(tracker.update(19.0, 1_000, 1_000, config).isEmpty())
        assertTrue(tracker.update(null, 6_000, 6_000, config).isEmpty())
        listOf(11_000L, 16_000L, 21_000L, 26_000L, 31_000L, 36_000L).forEach {
            assertTrue(tracker.update(19.0, it, it, config).isEmpty())
        }
        assertEquals(listOf(ChamberDriftEvent(Direction.LOW, 20.0)), tracker.update(18.0, 41_000, 41_000, config))
        tracker.breakContinuity()
        assertTrue(tracker.update(18.0, 62_000, 62_000, config).isEmpty())
    }

    @Test fun duplicateSamplesCannotSatisfyDwellAndDemoIsGatedByCaller() {
        tracker.update(101.0, 1_000, 1_000, config)
        assertTrue(tracker.update(101.0, 1_000, 1_000, config).isEmpty())
        listOf(6_000L, 11_000L, 16_000L, 21_000L, 26_000L).forEach {
            assertTrue(tracker.update(101.0, it, it, config).isEmpty())
        }
        assertEquals(listOf(ChamberDriftEvent(Direction.HIGH, 100.0)), tracker.update(101.0, 31_000, 31_000, config))
    }

    @Test fun invalidThresholdsDoNotAlert() {
        val invalid = config.copy(lowC = 99.5, highC = 100.0, hysteresisC = 10.0)
        assertTrue(tracker.update(110.0, 1_000, 40_000, invalid).isEmpty())
    }

    @Test fun liveAlertsRemainGatedUntilPhysicalProtocolValidation() {
        assertEquals(false, LIVE_CHAMBER_ALERTS_PROTOCOL_VALIDATED)
    }
}
