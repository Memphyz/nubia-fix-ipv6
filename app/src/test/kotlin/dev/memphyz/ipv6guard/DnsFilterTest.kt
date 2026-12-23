package dev.memphyz.ipv6guard

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsFilterTest {

    private fun query(name: String, type: Int = 1): ByteArray {
        val labels = name.split('.').flatMap { listOf(it.length.toByte()) + it.toByteArray().toList() }
        return byteArrayOf(0x12, 0x34, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0) + labels +
            byteArrayOf(0, 0, type.toByte(), 0, 1)
    }

    @Test
    fun listedDomainCoversSubdomainsOnly() {
        val list = Blocklist(longArrayOf(Blocklist.hash("ads.example.com")).sortedArray())
        assertTrue(list.contains("ads.example.com"))
        assertTrue(list.contains("a.b.ads.example.com"))
        assertFalse(list.contains("example.com"))
        assertFalse(list.contains("badads.example.com"))
        assertFalse(list.contains(""))
    }

    @Test
    fun bundledListMatchesTheBuildTool() {
        val list = File("src/main/res/raw/blocklist.bin").inputStream().use(Blocklist::read)
        listOf("doubleclick.net", "googleads.g.doubleclick.net", "app-measurement.com").forEach {
            assertTrue(it, list.contains(it))
        }
        listOf("google.com", "g.whatsapp.net", "nubank.com.br", "itau.com.br").forEach {
            assertFalse(it, list.contains(it))
        }
    }

    @Test
    fun readsTheQuestionInLowercase() {
        val question = DnsMessages.readQuestion(query("WwW.Example.com", 28))!!
        assertEquals("www.example.com", question.name)
        assertEquals(28, question.type)
    }

    @Test
    fun rejectsBrokenMessages() {
        val good = query("www.example.com")
        for (size in 0 until good.size) assertNull(DnsMessages.readQuestion(good.copyOf(size)))
        assertNull(DnsMessages.readQuestion(good.copyOf().also { it[2] = 0x81.toByte() }))
        assertNull(DnsMessages.readQuestion(good.copyOf().also { it[12] = 0xC0.toByte() }))
    }

    @Test
    fun blockedAddressQueryGetsZeroAddress() {
        val query = query("ads.example.com")
        val answer = DnsMessages.blockedAnswer(query, DnsMessages.readQuestion(query)!!)
        assertEquals(query.size + 16, answer.size)
        assertArrayEquals(
            byteArrayOf(0x12, 0x34, 0x81.toByte(), 0x80.toByte(), 0, 1, 0, 1),
            answer.copyOf(8),
        )
        assertArrayEquals(byteArrayOf(0, 4, 0, 0, 0, 0), answer.copyOfRange(answer.size - 6, answer.size))
    }

    @Test
    fun otherBlockedQueriesGetNoRecords() {
        val query = query("ads.example.com", 28)
        val answer = DnsMessages.blockedAnswer(query, DnsMessages.readQuestion(query)!!)
        assertEquals(query.size, answer.size)
        assertEquals(0, answer[7].toInt())
    }

    @Test
    fun udpPacketsSurviveARoundTrip() {
        val sent = UdpPacket(0x0A000001, 40000, 0x0A000002, 53, byteArrayOf(1, 2, 3))
        val bytes = sent.toBytes()
        val read = UdpPacket.parse(bytes, bytes.size)!!
        assertEquals(40000, read.sourcePort)
        assertEquals(53, read.destinationPort)
        assertArrayEquals(sent.payload, read.payload)
        val reply = read.reply(byteArrayOf(9))
        assertEquals(0x0A000001, reply.destination)
        assertEquals(40000, reply.destinationPort)
        var sum = 0
        for (i in 0 until 20 step 2) {
            sum += ((bytes[i].toInt() and 0xFF) shl 8) or (bytes[i + 1].toInt() and 0xFF)
        }
        while (sum shr 16 != 0) sum = (sum and 0xFFFF) + (sum shr 16)
        assertEquals(0xFFFF, sum)
    }

    @Test
    fun ignoresOtherPackets() {
        val bytes = UdpPacket(1, 2, 3, 53, ByteArray(4)).toBytes()
        assertNotNull(UdpPacket.parse(bytes, bytes.size))
        assertNull(UdpPacket.parse(bytes, bytes.size - 1))
        assertNull(UdpPacket.parse(bytes.copyOf().also { it[9] = 6 }, bytes.size))
        assertNull(UdpPacket.parse(bytes.copyOf().also { it[0] = 0x60 }, bytes.size))
    }
}
