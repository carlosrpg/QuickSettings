package com.carlosrpg.cherry.quicksettings.agent

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * A small WebSocket client (RFC 6455) over TLS: text messages out, text or binary messages in, which is all a
 * live model session needs. The app has no HTTP library, and this keeps it that way. [send] may be called from any
 * thread; [receive] from one reader thread. [close] from any thread also unblocks the reader.
 */
class WebSocket private constructor(private val socket: Socket, input: InputStream, output: OutputStream) : Closeable {
    private val input = DataInputStream(input)
    private val output = BufferedOutputStream(output, BUFFER)
    private val random = SecureRandom()

    /** Why the server closed the connection (its close frame's reason), when it said. */
    @Volatile var closeReason: String? = null
        private set

    fun send(text: String) = frame(OP_TEXT, text.toByteArray(Charsets.UTF_8))

    /** The next whole message as text; null once the connection is closed. Pings are answered here. */
    fun receive(): String? {
        val message = ByteArrayOutputStream()
        while (true) {
            val (fin, opcode, payload) = readFrame() ?: return null
            when (opcode) {
                OP_PING -> frame(OP_PONG, payload)
                OP_PONG -> Unit
                OP_CLOSE -> {
                    if (payload.size > 2) closeReason = "${((payload[0].toInt() and 0xFF) shl 8) or (payload[1].toInt() and 0xFF)}: ${String(payload, 2, payload.size - 2, Charsets.UTF_8)}"
                    runCatching { frame(OP_CLOSE, ByteArray(0)) }
                    runCatching { socket.close() }
                    return null
                }
                else -> {
                    message.write(payload)
                    if (fin) return message.toString(Charsets.UTF_8.name())
                }
            }
        }
    }

    override fun close() {
        runCatching { frame(OP_CLOSE, byteArrayOf(0x03, 0xE8.toByte())) } // 1000: normal
        runCatching { socket.close() }
    }

    private fun readFrame(): Triple<Boolean, Int, ByteArray>? = try {
        val b0 = input.readUnsignedByte()
        val b1 = input.readUnsignedByte()
        val length = when (val l = b1 and 0x7F) {
            126 -> input.readUnsignedShort().toLong()
            127 -> input.readLong()
            else -> l.toLong()
        }
        if (length > MAX_MESSAGE) throw IOException("message of $length bytes")
        val mask = if (b1 and 0x80 != 0) ByteArray(4).also(input::readFully) else null
        val payload = ByteArray(length.toInt()).also(input::readFully)
        if (mask != null) for (i in payload.indices) payload[i] = (payload[i].toInt() xor mask[i % 4].toInt()).toByte()
        Triple(b0 and 0x80 != 0, b0 and 0x0F, payload)
    } catch (e: IOException) {
        if (socket.isClosed) null else throw e
    }

    /** One whole frame, masked as a client's must be. */
    @Synchronized
    private fun frame(opcode: Int, payload: ByteArray) {
        output.write(0x80 or opcode)
        when {
            payload.size < 126 -> output.write(0x80 or payload.size)
            payload.size < 65_536 -> { output.write(0x80 or 126); output.write(payload.size shr 8); output.write(payload.size and 0xFF) }
            else -> { output.write(0x80 or 127); for (shift in 56 downTo 0 step 8) output.write(((payload.size.toLong() shr shift) and 0xFF).toInt()) }
        }
        val mask = ByteArray(4).also(random::nextBytes)
        output.write(mask)
        val masked = ByteArray(payload.size) { (payload[it].toInt() xor mask[it % 4].toInt()).toByte() }
        output.write(masked)
        output.flush()
    }

    companion object {
        private const val OP_TEXT = 0x1
        private const val OP_CLOSE = 0x8
        private const val OP_PING = 0x9
        private const val OP_PONG = 0xA
        private const val BUFFER = 16 * 1024
        private const val MAX_MESSAGE = 16L * 1024 * 1024
        private const val GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11"

        /** Opens a `wss://` [url]: TCP, TLS with the host's name checked, then the upgrade handshake. Blocking. */
        fun connect(url: String, timeoutMs: Int = 10_000): WebSocket {
            val uri = URI(url)
            require(uri.scheme == "wss") { "only wss:// is supported" }
            val host = uri.host
            val port = if (uri.port > 0) uri.port else 443
            val plain = Socket().apply { connect(InetSocketAddress(host, port), timeoutMs); soTimeout = timeoutMs; tcpNoDelay = true }
            val socket = (SSLSocketFactory.getDefault() as SSLSocketFactory).createSocket(plain, host, port, true) as SSLSocket
            try {
                socket.startHandshake()
                // A bare SSLSocket checks the certificate chain but not that it was issued for this host.
                if (!HttpsURLConnection.getDefaultHostnameVerifier().verify(host, socket.session)) throw IOException("certificate is not for $host")
                val key = Base64.getEncoder().encodeToString(ByteArray(16).also(SecureRandom()::nextBytes))
                val path = (uri.rawPath ?: "/").ifEmpty { "/" } + (uri.rawQuery?.let { "?$it" } ?: "")
                val out = socket.outputStream
                out.write(
                    ("GET $path HTTP/1.1\r\nHost: $host\r\nUpgrade: websocket\r\nConnection: Upgrade\r\n" +
                        "Sec-WebSocket-Key: $key\r\nSec-WebSocket-Version: 13\r\n\r\n").toByteArray(Charsets.US_ASCII)
                )
                out.flush()
                val input = BufferedInputStream(socket.inputStream, BUFFER)
                val status = readLine(input)
                val headers = generateSequence { readLine(input).takeIf { it.isNotEmpty() } }.toList()
                if (status.split(' ').getOrNull(1) != "101") throw IOException("WebSocket refused: $status")
                val accept = headers.firstOrNull { it.startsWith("sec-websocket-accept:", ignoreCase = true) }?.substringAfter(':')?.trim()
                val expected = Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-1").digest((key + GUID).toByteArray(Charsets.US_ASCII)))
                if (accept != expected) throw IOException("WebSocket handshake not accepted")
                // From here a read waits as long as the conversation does; closing the socket ends it.
                socket.soTimeout = 0
                return WebSocket(socket, input, out)
            } catch (e: Exception) {
                runCatching { socket.close() }
                throw e
            }
        }

        private fun readLine(input: InputStream): String {
            val line = StringBuilder()
            while (true) {
                val c = input.read()
                if (c < 0) throw IOException("connection closed during the handshake")
                if (c == '\n'.code) return line.toString().trimEnd('\r')
                line.append(c.toChar())
            }
        }
    }
}
