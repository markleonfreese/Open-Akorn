package com.openakorn.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.File

class ProtocolFixtureTest {
    @Test
    fun bluetoothDiscoveryOnlyOffersNamedAkornDevices() {
        assertEquals(true, AkornProtocol.isAkornDeviceName("Akorn-AutoKamado"))
        assertEquals(false, AkornProtocol.isAkornDeviceName("Akorn-"))
        assertEquals(false, AkornProtocol.isAkornDeviceName("Headphones"))
        assertEquals(false, AkornProtocol.isAkornDeviceName(null))
    }

    @Test
    fun sharedProtocolFixturesMatchTheNormalizedContract() {
        val root = File(requireNotNull(System.getProperty("openAkornRoot")))
        val rows = File(root, "protocol-fixtures/status.csv").readLines().drop(1)
        assertEquals(13, rows.size)

        rows.forEach { line ->
            val columns = line.split(',')
            val name = columns[0]
            val provenance = columns[1]
            val transport = columns[2]
            val frameSize = columns[3].toInt()
            val payload = AkornProtocol.fromHex(columns[4])
            assertEquals(
                "$name provenance",
                true,
                provenance in setOf("synthetic-apk-derived-2.0.8", "community-report", "synthetic-invalid"),
            )
            if (columns[5] != "true") {
                assertEquals(
                    "$name rejected fixture must not claim APK-derived validity",
                    false,
                    provenance == "synthetic-apk-derived-2.0.8",
                )
                assertThrows("$name should be rejected", IllegalArgumentException::class.java) {
                    if (transport == "ble") AkornProtocol.decodeBle(payload)
                    else AkornProtocol.decodeTcp(payload, frameSize)
                }
                return@forEach
            }

            assertEquals("$name valid fixture must be synthetic", "synthetic-apk-derived-2.0.8", provenance)

            val reading = if (transport == "ble") AkornProtocol.decodeBle(payload)
            else AkornProtocol.decodeTcp(payload, frameSize)
            assertEquals("$name pit current", nullableInt(columns[6]), reading.pit.currentF)
            assertEquals("$name pit target", nullableInt(columns[7]), reading.pit.targetF)
            assertEquals("$name probe 1 current", nullableInt(columns[8]), reading.probe1.currentF)
            assertEquals("$name probe 1 target", nullableInt(columns[9]), reading.probe1.targetF)
            assertEquals("$name probe 2 current", nullableInt(columns[10]), reading.probe2.currentF)
            assertEquals("$name probe 2 target", nullableInt(columns[11]), reading.probe2.targetF)
            assertEquals("$name native unit", columns[12].ifEmpty { null }, reading.nativeUnit)
            assertEquals("$name controller state", columns[13].ifEmpty { null }, reading.controllerState)
            assertEquals("$name timer raw", columns[14].ifEmpty { null }, reading.timerRaw)
            assertEquals("$name alarm", columns[15].ifEmpty { null }?.toBoolean(), reading.alarm)
            assertEquals("$name fan mode", columns[16].ifEmpty { null }, reading.fanMode)
            assertEquals("$name fan percent", nullableInt(columns[17]), reading.fanPercent)
            assertEquals("$name fan raw", nullableInt(columns[20]), reading.fanRaw)
            assertEquals("$name controller timer minutes", nullableInt(columns[18]), reading.controllerTimerMinutes)
            assertEquals("$name controller message code", columns[19].ifEmpty { null }, reading.controllerErrorCode)
        }
    }

    @Test
    fun bleFrameAssemblerMatchesSharedSyntheticChunkFixtures() {
        val root = File(requireNotNull(System.getProperty("openAkornRoot")))
        val rows = File(root, "protocol-fixtures/ble-notifications.csv").readLines().drop(1)
        assertEquals(7, rows.size)
        val assemblers = mutableMapOf<String, BleStatusFrameAssembler>()

        rows.forEach { line ->
            val columns = line.split(',')
            val session = columns[0]
            val provenance = columns[2]
            val chunk = AkornProtocol.fromHex(columns[3])
            val expectedCount = columns[4]
            val expectedUnits = columns.getOrNull(5)?.takeIf { it.isNotEmpty() }
            val assembler = assemblers.getOrPut(session) { BleStatusFrameAssembler() }
            assertEquals(true, provenance in setOf("synthetic-apk-derived-2.0.8", "synthetic-invalid"))

            if (expectedCount == "error") {
                assertThrows("$session must fail closed", IllegalArgumentException::class.java) {
                    assembler.accept(chunk)
                }
            } else {
                val readings = assembler.accept(chunk)
                assertEquals("$session frame count", expectedCount.toInt(), readings.size)
                if (expectedUnits != null) {
                    assertEquals(expectedUnits.split('|'), readings.map { it.nativeUnit })
                }
            }
        }
    }

    @Test
    fun bleFrameAssemblerClearsInvalidPartialDataBeforeNextFrame() {
        val assembler = BleStatusFrameAssembler()
        assertThrows(IllegalArgumentException::class.java) {
            assembler.accept(byteArrayOf(0xff.toByte()))
        }
        assertEquals(1, assembler.accept(
            AkornProtocol.fromHex(AkornProtocol.BLE_STATUS_HEADER_HEX + "006900e110000045006003e81000100010321100"),
        ).size)
    }

    @Test
    fun bleFrameAssemblerResetDiscardsPreviousSessionFragment() {
        val assembler = BleStatusFrameAssembler()
        val frame = AkornProtocol.fromHex(
            AkornProtocol.BLE_STATUS_HEADER_HEX + "006900e110000045006003e81000100010321100",
        )
        assertEquals(0, assembler.accept(frame.copyOfRange(0, 15)).size)

        assembler.reset()

        assertEquals(listOf(AkornProtocol.decodeBle(frame)), assembler.accept(frame))
    }

    @Test
    fun androidDemoLoadsTheNamedSyntheticTcpFixture() {
        val root = File(requireNotNull(System.getProperty("openAkornRoot")))
        val reading = File(root, "protocol-fixtures/status.csv").useLines { lines ->
            DemoFixtureLoader.loadDefaultTcp(lines)
        }

        assertNotNull(reading)
        assertEquals(40.6, reading!!.pit.currentC!!, 0.0)
        assertEquals(107.2, reading.pit.targetC!!, 0.0)
        assertEquals("fahrenheit", reading.nativeUnit)
    }

    @Test
    fun celsiusConversionMatchesPythonRoundingForSharedValues() {
        val value = AkornProtocol.decodeTcp(
            AkornProtocol.fromHex("006900e110000045006003e81000100010321100"),
        )
        assertEquals(40.6, value.pit.currentC!!, 0.0)
        assertEquals(107.2, value.pit.targetC!!, 0.0)
        assertEquals(20.6, value.probe1.currentC!!, 0.0)
    }

    @Test
    fun nativeCelsiusFixtureIsNotConvertedTwice() {
        val value = AkornProtocol.decodeTcp(
            AkornProtocol.fromHex("0064006e10000014002303e81000113210321100"),
        )
        assertEquals("celsius", value.nativeUnit)
        assertEquals("on", value.controllerState)
        assertEquals(100.0, value.pit.currentC!!, 0.0)
        assertEquals(212, value.pit.currentF)
        assertEquals(20.0, value.probe1.currentC!!, 0.0)
        assertEquals(null, value.alarm)
        assertEquals("auto", value.fanMode)
    }

    @Test
    fun legacySixteenByteCandidateFailsClosedWhenNativeUnitIsUnknown() {
        assertThrows(AmbiguousStatusProfileException::class.java) {
            AkornProtocol.decodeTcp(AkornProtocol.fromHex("006900e110000045006003e810001000"), 16)
        }
        assertThrows(IllegalArgumentException::class.java) { FixedFrameReader(16) }
    }

    private fun nullableInt(value: String): Int? = value.ifEmpty { null }?.toInt()
}
