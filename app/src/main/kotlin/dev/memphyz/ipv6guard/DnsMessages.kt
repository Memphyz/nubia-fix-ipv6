package dev.memphyz.ipv6guard

import java.nio.ByteBuffer

/** The question of a DNS query. [end] is the offset right after it. */
class DnsQuestion(val name: String, val type: Int, val end: Int)

object DnsMessages {
    private const val HEADER = 12
    private const val TYPE_A = 1
    private const val SERVER_FAILURE = 2
    private const val BLOCKED_TTL_SECONDS = 300

    /** Returns null for anything that is not a plain query with one question. */
    fun readQuestion(message: ByteArray): DnsQuestion? {
        if (message.size < HEADER) return null
        val isQuery = message[2].toInt() and 0xF8 == 0
        if (!isQuery || message[4].toInt() != 0 || message[5].toInt() != 1) return null
        val name = StringBuilder()
        var at = HEADER
        while (true) {
            if (at >= message.size) return null
            val length = message[at++].toInt() and 0xFF
            if (length == 0) break
            if (length > 63 || at + length > message.size) return null
            if (name.isNotEmpty()) name.append('.')
            repeat(length) { name.append((message[at++].toInt() and 0xFF).toChar().lowercaseChar()) }
        }
        if (at + 4 > message.size) return null
        val type = ((message[at].toInt() and 0xFF) shl 8) or (message[at + 1].toInt() and 0xFF)
        return DnsQuestion(name.toString(), type, at + 4)
    }

    /** Answers 0.0.0.0 to A queries and "no records" to the rest, so apps fail at once. */
    fun blockedAnswer(query: ByteArray, question: DnsQuestion): ByteArray {
        val hasAddress = question.type == TYPE_A
        val reply = ByteBuffer.allocate(question.end + if (hasAddress) 16 else 0)
        putHeader(reply, query, question, answers = if (hasAddress) 1 else 0, code = 0)
        if (hasAddress) {
            reply.putShort((0xC000 or HEADER).toShort())
            reply.putShort(TYPE_A.toShort()).putShort(1)
            reply.putInt(BLOCKED_TTL_SECONDS)
            reply.putShort(4).putInt(0)
        }
        return reply.array()
    }

    fun failureAnswer(query: ByteArray, question: DnsQuestion): ByteArray {
        val reply = ByteBuffer.allocate(question.end)
        putHeader(reply, query, question, answers = 0, code = SERVER_FAILURE)
        return reply.array()
    }

    private fun putHeader(
        reply: ByteBuffer,
        query: ByteArray,
        question: DnsQuestion,
        answers: Int,
        code: Int,
    ) {
        reply.put(query, 0, question.end)
        reply.put(2, (0x80 or (query[2].toInt() and 0x01)).toByte())
        reply.put(3, (0x80 or code).toByte())
        reply.putShort(6, answers.toShort()).putShort(8, 0).putShort(10, 0)
    }
}
