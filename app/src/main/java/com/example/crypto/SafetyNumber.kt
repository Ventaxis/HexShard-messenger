package com.example.crypto

import java.security.MessageDigest

/**
 * Human-comparable safety number for a peer identity (S-2, out-of-band verification).
 *
 * The code is derived from BOTH identity ECDH public keys of the conversation, so
 * both participants compute the same value while neither can make it match a
 * different key. It is independent of key order (the two DER-encoded keys are
 * sorted before hashing), so A↔B and B↔A always agree.
 *
 * 128 bits of SHA-256 are rendered as 8 groups of 4 uppercase hex characters —
 * short enough to read aloud or compare in person, long enough to make a
 * server-side key swap collide with probability 2^-128.
 */
object SafetyNumber {
    private const val DOMAIN = "hexshard-safety-number-v1"

    fun compute(myIdentityKey: ByteArray, peerIdentityKey: ByteArray): String {
        require(myIdentityKey.isNotEmpty() && peerIdentityKey.isNotEmpty()) { "Empty identity key" }
        val first: ByteArray
        val second: ByteArray
        if (compareUnsigned(myIdentityKey, peerIdentityKey) <= 0) {
            first = myIdentityKey
            second = peerIdentityKey
        } else {
            first = peerIdentityKey
            second = myIdentityKey
        }
        val md = MessageDigest.getInstance("SHA-256")
        md.update(DOMAIN.toByteArray(Charsets.UTF_8))
        md.update(first)
        md.update(second)
        val digest = md.digest()
        val sb = StringBuilder()
        for (i in 0 until 16) {
            if (i > 0 && i % 2 == 0) sb.append(' ')
            val v = digest[i].toInt() and 0xFF
            sb.append(HEX[v ushr 4]).append(HEX[v and 0x0F])
        }
        return sb.toString()
    }

    private fun compareUnsigned(a: ByteArray, b: ByteArray): Int {
        val len = minOf(a.size, b.size)
        for (i in 0 until len) {
            val x = a[i].toInt() and 0xFF
            val y = b[i].toInt() and 0xFF
            if (x != y) return x - y
        }
        return a.size - b.size
    }

    private val HEX = "0123456789ABCDEF".toCharArray()
}
