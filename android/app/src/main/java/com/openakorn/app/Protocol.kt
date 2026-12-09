package com.openakorn.app

import kotlin.math.roundToInt
import java.io.EOFException
import java.io.InputStream
import java.net.SocketTimeoutException

data class ProbeReading(
    val currentF: Int?,
    val currentC: Double?,
    val targetF: Int?,
    val targetC: Double?,
)

data class TelemetryReading(
    val pit: ProbeReading,
    val probe1: ProbeReading,
    val probe2: ProbeReading,
    val alarm: Boolean?,
    val fanMode: String?,
    val fanPercent: Int?,
    val frameSize: Int,
    val nativeUnit: String = "unknown",
    val controllerState: String? = null,
    val controllerErrorCode: String? = null,
    val timerRaw: String? = null,
    val controllerTimerMinutes: Int? = null,
    val fanRaw: Int? = null,
)

class AmbiguousStatusProfileException : IllegalArgumentException(
    "Legacy 16-byte community profile has unresolved native-unit semantics",
)

object AkornProtocol {
    const val STATUS_SERVICE_UUID = "0000aaaa-0000-1000-8000-00805f9b34fb"
    const val STATUS_CHARACTERISTIC_UUID = "0000bbb1-0000-1000-8000-00805f9b34fb"
    const val BLE_STATUS_HEADER_HEX = "00191400"
    const val TCP_PORT = 3333
    const val DEFAULT_FRAME_SIZE = 20
    const val MIN_BLE_MTU = 27

    private val bleHeader = byteArrayOf(0x00, 0x19, 0x14, 0x00)

    fun isAkornDeviceName(name: String?): Boolean =
        !name.isNullOrBlank() && name.startsWith("Akorn-") && name.length > "Akorn-".length

    fun decodeTcp(frame: ByteArray, frameSize: Int = DEFAULT_FRAME_SIZE): TelemetryReading =
        decodeFrame(frame, frameSize)

    fun decodeBle(notification: ByteArray): TelemetryReading {
        require(notification.size == 24) { "Unexpected BLE status length" }
        require(notification.copyOfRange(0, bleHeader.size).contentEquals(bleHeader)) {
            "Unexpected BLE status header"
        }
        return decodeFrame(notification.copyOfRange(bleHeader.size, notification.size), 20)
    }

    private fun decodeFrame(frame: ByteArray, frameSize: Int): TelemetryReading {
        if (frameSize == 16) throw AmbiguousStatusProfileException()
        require(frameSize == 20) { "Unsupported status frame size" }
        require(frame.size == frameSize) { "Unexpected status frame length" }
        var nativeUnit = "fahrenheit"
        var controllerState: String? = null
        var controllerErrorCode: String? = null
        val timerRaw: String?
        var controllerTimerMinutes: Int? = null
        val fanRaw: Int?
        if (frameSize == 20) {
            // APK 2.0.8 parser: bytes 14..15 are packed decimal status;
            // bytes 16..17 are fan setting (0=off, 1..149=percent, 150=auto).
            val statusDigits = frame.copyOfRange(14, 16).joinToString("") { "%02x".format(unsigned(it)) }
            val status = statusDigits.toIntOrNull(10)
                ?: throw IllegalArgumentException("Unknown packed controller status")
            nativeUnit = when ((status / 100) % 10) {
                0 -> "fahrenheit"
                1 -> "celsius"
                else -> throw IllegalArgumentException("Unknown native temperature unit")
            }
            controllerState = when (status / 1000) {
                0 -> "off"
                1 -> "on"
                else -> null
            }
            // The legacy APK renders these packed status digits as labels.
            // Preserve the code; dashboard clients add manual-attributed context.
            controllerErrorCode = when ((status / 10) % 10) {
                1 -> "ErH"
                2 -> "ErP"
                3 -> "ErF"
                else -> null
            }
            val timerValue = readUnsignedShort(frame, 4)
            timerRaw = "%04x".format(timerValue)
            if (timerValue != 0x1000) controllerTimerMinutes = timerValue
            fanRaw = readUnsignedShort(frame, 16)
        } else {
            require(unsigned(frame[4]) == 0 || unsigned(frame[4]) == 16) { "Unexpected legacy status byte" }
            require(unsigned(frame[5]) == 0) { "Unexpected legacy reserved byte" }
            timerRaw = null
            fanRaw = null
        }

        return TelemetryReading(
            pit = probe(frame, 0, nativeUnit),
            probe1 = probe(frame, 6, nativeUnit),
            probe2 = probe(frame, 10, nativeUnit),
            alarm = null,
            fanMode = reportedFanMode(fanRaw),
            fanPercent = reportedFanPercent(fanRaw),
            frameSize = frameSize,
            nativeUnit = nativeUnit,
            controllerState = controllerState,
            controllerErrorCode = controllerErrorCode,
            timerRaw = timerRaw,
            controllerTimerMinutes = controllerTimerMinutes,
            fanRaw = fanRaw,
        )
    }

    private fun reportedFanMode(value: Int?): String? {
        value ?: return null
        return when {
            value.toString(16).startsWith("1") -> "auto"
            value == 0 -> "off"
            value in 1..149 -> "manual"
            else -> null
        }
    }

    private fun reportedFanPercent(value: Int?): Int? = value?.let {
        it.takeIf { !it.toString(16).startsWith("1") && it in 1..149 }
    }

    private fun probe(frame: ByteArray, offset: Int, unit: String): ProbeReading {
        val current = temperature(readUnsignedShort(frame, offset), sentinel = 1000, unit = unit)
        val target = temperature(readUnsignedShort(frame, offset + 2), sentinel = 4096, unit = unit)
        return ProbeReading(
            currentF = asFahrenheit(current, unit),
            currentC = asCelsius(current, unit),
            targetF = asFahrenheit(target, unit),
            targetC = asCelsius(target, unit),
        )
    }

    private fun temperature(value: Int, sentinel: Int, unit: String): Int? {
        if (value == sentinel) return null
        require(value in 0..(if (unit == "celsius") 400 else 750)) { "Unexpected reported temperature" }
        return value
    }

    private fun asCelsius(value: Int?, unit: String): Double? = value?.let {
        if (unit == "celsius") return@let it.toDouble()
        (((it - 32) * 50.0 / 9.0).roundToInt() / 10.0)
    }

    private fun asFahrenheit(value: Int?, unit: String): Int? = value?.let {
        if (unit == "celsius") return@let (it * 9.0 / 5.0 + 32).roundToInt()
        it
    }

    private fun readUnsignedShort(bytes: ByteArray, offset: Int): Int =
        (unsigned(bytes[offset]) shl 8) or unsigned(bytes[offset + 1])

    private fun unsigned(value: Byte): Int = value.toInt() and 0xff

    fun fromHex(hex: String): ByteArray {
        require(hex.length % 2 == 0) { "Hex fixture must have an even length" }
        return ByteArray(hex.length / 2) { index ->
            hex.substring(index * 2, index * 2 + 2).toInt(16).toByte()
        }
    }
}

/**
 * Reassembles the fixed BLE envelope when a platform delivers it in chunks.
 * The wrapper and decoder remain strict: no byte-scanning or heuristic resync.
 */
class BleStatusFrameAssembler {
    private val header = AkornProtocol.fromHex(AkornProtocol.BLE_STATUS_HEADER_HEX)
    private val frameLength = header.size + AkornProtocol.DEFAULT_FRAME_SIZE
    private var buffered = byteArrayOf()

    @Synchronized
    fun accept(chunk: ByteArray): List<TelemetryReading> {
        if (chunk.isEmpty()) return emptyList()
        val incoming = buffered + chunk
        buffered = byteArrayOf()
        val readings = mutableListOf<TelemetryReading>()
        var offset = 0
        try {
            while (offset < incoming.size) {
                val available = incoming.size - offset
                val prefixLength = minOf(available, header.size)
                for (index in 0 until prefixLength) {
                    require(incoming[offset + index] == header[index]) {
                        "Unexpected BLE status header"
                    }
                }
                if (available < frameLength) {
                    buffered = incoming.copyOfRange(offset, incoming.size)
                    break
                }
                readings += AkornProtocol.decodeBle(
                    incoming.copyOfRange(offset, offset + frameLength),
                )
                offset += frameLength
            }
        } catch (error: IllegalArgumentException) {
            // Discard the entire partial batch so an invalid prefix cannot
            // contaminate the next notification or be silently resynchronised.
            buffered = byteArrayOf()
            throw error
        }
        return readings
    }

    @Synchronized
    fun reset() {
        buffered = byteArrayOf()
    }
}

/** Fixed-length stream reader that preserves a partial frame across socket timeouts. */
class FixedFrameReader(private val frameSize: Int) {
    private val buffer = ByteArray(frameSize)
    private var buffered = 0

    init {
        require(frameSize == 20) { "Unsupported or ambiguous status frame size" }
    }

    @Throws(EOFException::class)
    fun next(input: InputStream): ByteArray? {
        while (buffered < frameSize) {
            val read = try {
                input.read(buffer, buffered, frameSize - buffered)
            } catch (_: SocketTimeoutException) {
                return null
            }
            if (read < 0) {
                if (buffered == 0) throw EOFException("Status stream closed")
                throw EOFException("Truncated status frame")
            }
            if (read == 0) continue
            buffered += read
        }
        val complete = buffer.copyOf()
        buffered = 0
        return complete
    }
}
