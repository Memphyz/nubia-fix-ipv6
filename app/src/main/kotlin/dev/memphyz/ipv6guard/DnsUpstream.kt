package dev.memphyz.ipv6guard

import android.net.Network
import android.net.VpnService
import android.os.SystemClock
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory

/**
 * Sends queries to the IPv4 DNS servers of the Wi-Fi, outside the tunnel. Like Android's
 * "automatic" private DNS, it encrypts when a server supports DNS over TLS.
 */
class DnsUpstream(
    private val service: VpnService,
    private val network: Network,
    private val servers: List<Inet4Address>,
) : Closeable {

    private val tlsRetryAt = ConcurrentHashMap<Inet4Address, Long>()
    private val connections = HashMap<Inet4Address, TlsConnection>()
    @Volatile private var closed = false

    /** Blocks until there is an answer; null when every server failed. */
    fun resolve(query: ByteArray): ByteArray? =
        servers.firstNotNullOfOrNull { overTls(it, query) }
            ?: servers.firstNotNullOfOrNull { overUdp(it, query) }

    override fun close() {
        closed = true
        synchronized(connections) {
            connections.values.forEach(TlsConnection::close)
            connections.clear()
        }
    }

    private fun overTls(server: Inet4Address, query: ByteArray): ByteArray? {
        // The server may drop an idle connection just as we use it, so try a new one once.
        repeat(2) {
            if (closed || SystemClock.elapsedRealtime() < (tlsRetryAt[server] ?: 0)) return null
            val connection = try {
                connection(server)
            } catch (_: IOException) {
                tlsRetryAt[server] = SystemClock.elapsedRealtime() + TLS_RETRY_MS
                return null
            }
            try {
                return connection.query(query)
            } catch (_: IOException) {
                connection.close()
            }
        }
        return null
    }

    private fun connection(server: Inet4Address): TlsConnection = synchronized(connections) {
        connections[server]?.takeIf { it.isOpen } ?: run {
            val plain = Socket()
            try {
                service.protect(plain)
                network.bindSocket(plain)
                plain.connect(InetSocketAddress(server, TLS_PORT), CONNECT_TIMEOUT_MS)
                plain.soTimeout = CONNECT_TIMEOUT_MS
                val factory = SSLSocketFactory.getDefault() as SSLSocketFactory
                val tls = factory.createSocket(plain, server.hostAddress, TLS_PORT, true) as SSLSocket
                tls.startHandshake()
                tls.soTimeout = IDLE_TIMEOUT_MS
                TlsConnection(tls).also { connections[server] = it }
            } catch (e: IOException) {
                plain.close()
                throw e
            }
        }
    }

    private fun overUdp(server: Inet4Address, query: ByteArray): ByteArray? {
        if (closed) return null
        return try {
            DatagramSocket().use { socket ->
                service.protect(socket)
                network.bindSocket(socket)
                socket.connect(InetSocketAddress(server, UDP_PORT))
                socket.soTimeout = UDP_TIMEOUT_MS
                socket.send(DatagramPacket(query, query.size))
                val reply = DatagramPacket(ByteArray(MAX_UDP_REPLY), MAX_UDP_REPLY)
                do socket.receive(reply) while (!matches(query, reply))
                reply.data.copyOf(reply.length)
            }
        } catch (_: IOException) {
            null
        }
    }

    private fun matches(query: ByteArray, reply: DatagramPacket) =
        reply.length >= 2 && reply.data[0] == query[0] && reply.data[1] == query[1]

    /** One connection shared by concurrent queries, told apart by their identifiers. */
    private class TlsConnection(private val socket: SSLSocket) : Closeable {
        private val pending = ConcurrentHashMap<Int, CompletableFuture<ByteArray>>()
        private var lastId = 0
        @Volatile var isOpen = true
            private set

        init {
            Thread(::readReplies, "dns-tls").start()
        }

        fun query(query: ByteArray): ByteArray {
            val reply = CompletableFuture<ByteArray>()
            val id = synchronized(this) {
                lastId = (lastId + 1) and 0xFFFF
                pending[lastId] = reply
                val frame = ByteArray(query.size + 2)
                query.copyInto(frame, 2)
                putShort(frame, 0, query.size)
                putShort(frame, 2, lastId)
                if (!isOpen) throw IOException("Connection closed")
                socket.outputStream.write(frame)
                lastId
            }
            try {
                val answer = reply.get(REPLY_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                query.copyInto(answer, 0, 0, 2)
                return answer
            } catch (e: ExecutionException) {
                throw IOException(e)
            } catch (e: TimeoutException) {
                throw IOException(e)
            } catch (e: InterruptedException) {
                throw IOException(e)
            } finally {
                pending.remove(id)
            }
        }

        private fun readReplies() {
            try {
                val input = DataInputStream(socket.inputStream.buffered())
                while (true) {
                    val message = ByteArray(input.readUnsignedShort())
                    input.readFully(message)
                    if (message.size < 12) continue
                    val id = ((message[0].toInt() and 0xFF) shl 8) or (message[1].toInt() and 0xFF)
                    pending.remove(id)?.complete(message)
                }
            } catch (_: IOException) {
                // Idle for too long, or the connection is gone.
            } finally {
                close()
            }
        }

        override fun close() {
            isOpen = false
            try {
                socket.close()
            } catch (_: IOException) {
            }
            pending.values.forEach { it.completeExceptionally(IOException("Connection closed")) }
        }

        private fun putShort(target: ByteArray, at: Int, value: Int) {
            target[at] = (value shr 8).toByte()
            target[at + 1] = value.toByte()
        }
    }

    private companion object {
        const val TLS_PORT = 853
        const val UDP_PORT = 53
        const val CONNECT_TIMEOUT_MS = 2_000
        const val REPLY_TIMEOUT_MS = 2_500L
        const val UDP_TIMEOUT_MS = 2_000
        const val IDLE_TIMEOUT_MS = 20_000
        const val TLS_RETRY_MS = 300_000L
        const val MAX_UDP_REPLY = 4_096
    }
}
