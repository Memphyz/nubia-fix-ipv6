package dev.memphyz.ipv6guard

import android.os.ParcelFileDescriptor
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import java.io.Closeable
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * Answers the DNS queries that reach the tunnel: blocked names get an empty address and the rest
 * go to [upstream]. No other traffic is routed here. It sleeps while there are no queries.
 */
class DnsFilter(
    private val tunnel: ParcelFileDescriptor,
    private val blocklist: Blocklist,
    private val upstream: DnsUpstream,
) : Closeable {

    // Closing a descriptor does not wake up a blocked read, so the pipe signals the end.
    private val stopPipe = Os.pipe()
    private val workers = ThreadPoolExecutor(
        MAX_WORKERS, MAX_WORKERS, 5, TimeUnit.SECONDS, LinkedBlockingQueue(MAX_QUEUED),
    ).apply { allowCoreThreadTimeOut(true) }
    private val reader = Thread(::readPackets, "dns-filter").apply { start() }

    override fun close() {
        try {
            Os.close(stopPipe[1])
        } catch (_: ErrnoException) {
        }
        workers.shutdownNow()
        // Closing a TLS connection writes to the network, which the main thread must not do.
        Thread(upstream::close, "dns-close").start()
        reader.join(1_000)
    }

    private fun readPackets() {
        val buffer = ByteArray(MAX_PACKET)
        val packets = StructPollfd().apply {
            fd = tunnel.fileDescriptor
            events = OsConstants.POLLIN.toShort()
        }
        val stop = StructPollfd().apply {
            fd = stopPipe[0]
            events = OsConstants.POLLIN.toShort()
        }
        try {
            while (true) {
                Os.poll(arrayOf(packets, stop), -1)
                if (stop.revents.toInt() != 0) return
                val length = Os.read(tunnel.fileDescriptor, buffer, 0, buffer.size)
                if (length > 0) handle(buffer, length)
            }
        } catch (e: ErrnoException) {
            Log.w(TAG, "The filter stopped reading", e)
        } finally {
            Os.close(stopPipe[0])
        }
    }

    private fun handle(buffer: ByteArray, length: Int) {
        val packet = UdpPacket.parse(buffer, length) ?: return
        if (packet.destinationPort != DNS_PORT) return
        val question = DnsMessages.readQuestion(packet.payload) ?: return
        if (question.name in BYPASS_NAMES || blocklist.contains(question.name)) {
            if (question.name !in BYPASS_NAMES) blockedCount.incrementAndGet()
            write(packet.reply(DnsMessages.blockedAnswer(packet.payload, question)))
            return
        }
        try {
            workers.execute {
                val answer = try {
                    upstream.resolve(packet.payload)
                } catch (e: RuntimeException) {
                    Log.w(TAG, "Could not resolve a name", e)
                    null
                }
                write(packet.reply(answer ?: DnsMessages.failureAnswer(packet.payload, question)))
            }
        } catch (_: RejectedExecutionException) {
            write(packet.reply(DnsMessages.failureAnswer(packet.payload, question)))
        }
    }

    private fun write(packet: UdpPacket) {
        val bytes = packet.toBytes()
        try {
            Os.write(tunnel.fileDescriptor, bytes, 0, bytes.size)
        } catch (e: ErrnoException) {
            Log.w(TAG, "Could not deliver an answer: ${e.message}")
        } catch (_: IOException) {
            // Interrupted while closing.
        } catch (_: IllegalStateException) {
            // The tunnel was closed while the answer was on its way.
        }
    }

    companion object {
        private const val TAG = "Ipv6Guard"
        private const val DNS_PORT = 53
        private const val MAX_PACKET = 32_767
        private const val MAX_WORKERS = 16
        private const val MAX_QUEUED = 256

        /** Names used to discover encrypted DNS, which would go around the filter. */
        private val BYPASS_NAMES = setOf("_dns.resolver.arpa", "use-application-dns.net")

        /** Blocked queries since the process started. */
        val blockedCount = AtomicInteger()
    }
}
