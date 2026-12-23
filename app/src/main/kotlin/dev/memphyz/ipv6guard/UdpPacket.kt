package dev.memphyz.ipv6guard

import java.nio.ByteBuffer

/** An IPv4 UDP packet. Addresses are kept as integers. */
class UdpPacket(
    val source: Int,
    val sourcePort: Int,
    val destination: Int,
    val destinationPort: Int,
    val payload: ByteArray,
) {
    fun reply(payload: ByteArray) =
        UdpPacket(destination, destinationPort, source, sourcePort, payload)

    fun toBytes(): ByteArray {
        val length = IP_HEADER + UDP_HEADER + payload.size
        val packet = ByteBuffer.allocate(length)
        packet.put(0x45).put(0).putShort(length.toShort())
        packet.putInt(0) // Identification, flags and fragment offset.
        packet.put(64).put(UDP).putShort(0)
        packet.putInt(source).putInt(destination)
        packet.putShort(10, checksum(packet.array(), IP_HEADER))
        packet.putShort(sourcePort.toShort()).putShort(destinationPort.toShort())
        packet.putShort((UDP_HEADER + payload.size).toShort())
        packet.putShort(0) // The UDP checksum is optional over IPv4.
        packet.put(payload)
        return packet.array()
    }

    companion object {
        private const val IP_HEADER = 20
        private const val UDP_HEADER = 8
        private const val UDP: Byte = 17

        /** Returns null for anything that is not a complete IPv4 UDP packet. */
        fun parse(data: ByteArray, length: Int): UdpPacket? {
            if (length < IP_HEADER + UDP_HEADER || data[0].toInt() shr 4 != 4) return null
            val packet = ByteBuffer.wrap(data, 0, length)
            val header = (data[0].toInt() and 0x0F) * 4
            val fragmented = packet.getShort(6).toInt() and 0x3FFF != 0
            if (header < IP_HEADER || data[9] != UDP || fragmented) return null
            if (header + UDP_HEADER > length) return null
            val end = header + (packet.getShort(header + 4).toInt() and 0xFFFF)
            if (end < header + UDP_HEADER || end > length) return null
            return UdpPacket(
                source = packet.getInt(12),
                sourcePort = packet.getShort(header).toInt() and 0xFFFF,
                destination = packet.getInt(16),
                destinationPort = packet.getShort(header + 2).toInt() and 0xFFFF,
                payload = data.copyOfRange(header + UDP_HEADER, end),
            )
        }

        private fun checksum(data: ByteArray, length: Int): Short {
            var sum = 0
            for (i in 0 until length step 2) {
                sum += ((data[i].toInt() and 0xFF) shl 8) or (data[i + 1].toInt() and 0xFF)
            }
            while (sum shr 16 != 0) sum = (sum and 0xFFFF) + (sum shr 16)
            return sum.inv().toShort()
        }
    }
}
