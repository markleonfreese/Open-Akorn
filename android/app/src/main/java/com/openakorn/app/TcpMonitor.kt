package com.openakorn.app

import java.io.EOFException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean

/** One explicit read-only TCP attempt. Callers may reconnect; this class has no command path. */
class TcpMonitor(
    private val privateIpv4: ByteArray,
    private val port: Int = AkornProtocol.TCP_PORT,
    private val frameSize: Int = AkornProtocol.DEFAULT_FRAME_SIZE,
    private val connectTimeoutMillis: Int = 5_000,
    private val readTimeoutMillis: Int = 2_000,
) {
    @Volatile private var socket: Socket? = null
    private val stopped = AtomicBoolean(false)

    init {
        require(privateIpv4.size == 4) { "An explicit IPv4 address is required" }
        require(frameSize == 20) { "Unsupported or ambiguous status frame size" }
    }

    fun run(
        shouldStop: () -> Boolean,
        onReading: (TelemetryReading) -> Unit,
        onUnavailable: (String) -> Unit,
    ) {
        if (stopped.get() || shouldStop()) return
        val connection = Socket()
        socket = connection
        try {
            if (stopped.get() || shouldStop()) return
            connection.connect(
                InetSocketAddress(InetAddress.getByAddress(privateIpv4), port),
                connectTimeoutMillis,
            )
            connection.soTimeout = readTimeoutMillis
            val input = connection.getInputStream()
            val frameReader = FixedFrameReader(frameSize)
            var lastFrameAtNanos = System.nanoTime()
            while (!isStopped(shouldStop)) {
                val frame = frameReader.next(input)
                if (frame == null) {
                    val quietMillis = (System.nanoTime() - lastFrameAtNanos) / 1_000_000L
                    if (quietMillis > FRESHNESS_TIMEOUT_MILLIS) throw SocketTimeoutException("No fresh status frame")
                    continue
                }
                lastFrameAtNanos = System.nanoTime()
                onReading(AkornProtocol.decodeTcp(frame, frameSize))
            }
        } catch (_: AmbiguousStatusProfileException) {
            if (!isStopped(shouldStop)) onUnavailable("ambiguous-status-profile")
        } catch (_: IllegalArgumentException) {
            if (!isStopped(shouldStop)) onUnavailable("invalid-status-frame")
        } catch (_: SocketTimeoutException) {
            if (!isStopped(shouldStop)) onUnavailable("tcp-status-stale")
        } catch (error: EOFException) {
            val errorCode = if (error.message?.contains("Truncated") == true) "truncated-status-frame" else "tcp-stream-closed"
            if (!isStopped(shouldStop)) onUnavailable(errorCode)
        } catch (_: Exception) {
            if (!isStopped(shouldStop)) onUnavailable("tcp-unavailable")
        } finally {
            try { connection.close() } catch (_: Exception) { }
            if (socket === connection) socket = null
        }
    }

    fun stop() {
        stopped.set(true)
        try { socket?.close() } catch (_: Exception) { }
    }

    private fun isStopped(shouldStop: () -> Boolean): Boolean = stopped.get() || shouldStop()

    private companion object {
        const val FRESHNESS_TIMEOUT_MILLIS = 5_000L
    }
}
