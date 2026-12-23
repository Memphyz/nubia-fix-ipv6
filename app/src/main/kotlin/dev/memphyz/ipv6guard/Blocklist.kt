package dev.memphyz.ipv6guard

import java.io.InputStream
import java.nio.ByteBuffer

/** Sorted 64-bit hashes of blocked domains; a listed domain also covers its subdomains. */
class Blocklist(private val hashes: LongArray) {

    /** [name] must be lowercase and have no trailing dot. */
    fun contains(name: String): Boolean {
        // Hashing backwards gives the hash of every parent domain in a single pass.
        var hash = OFFSET
        for (i in name.indices.reversed()) {
            if (name[i] == '.' && hashes.binarySearch(hash) >= 0) return true
            hash = step(hash, name[i])
        }
        return hashes.binarySearch(hash) >= 0
    }

    companion object {
        private const val OFFSET = -0x340d631b7bdddcdbL
        private const val PRIME = 0x100000001b3L

        private fun step(hash: Long, char: Char) = (hash xor char.code.toLong()) * PRIME

        /** FNV-1a over the name read backwards; must match tools/BuildBlocklist.java. */
        fun hash(name: String) = name.reversed().fold(OFFSET, ::step)

        fun read(input: InputStream): Blocklist {
            val longs = ByteBuffer.wrap(input.readBytes()).asLongBuffer()
            return Blocklist(LongArray(longs.remaining()).also { longs.get(it) })
        }
    }
}
