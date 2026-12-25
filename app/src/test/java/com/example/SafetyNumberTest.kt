package com.example

import com.example.crypto.SafetyNumber
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SafetyNumberTest {
    private val alice = ByteArray(65) { (it * 7 + 3).toByte() }
    private val bob = ByteArray(65) { (it * 13 + 11).toByte() }

    @Test
    fun `both directions produce the same code`() {
        assertEquals(SafetyNumber.compute(alice, bob), SafetyNumber.compute(bob, alice))
    }

    @Test
    fun `code format is 8 groups of 4 uppercase hex characters`() {
        val code = SafetyNumber.compute(alice, bob)
        val groups = code.split(" ")
        assertEquals(8, groups.size)
        groups.forEach { group ->
            assertEquals(4, group.length)
            group.forEach { ch -> assertTrue(ch.isDigit() || ch in 'A'..'F') }
        }
        assertEquals(code, SafetyNumber.compute(alice, bob))
    }

    @Test
    fun `different keys produce a different code`() {
        val mallory = alice.copyOf().also { it[10] = (it[10].toInt() xor 0xFF).toByte() }
        assertNotEquals(SafetyNumber.compute(alice, bob), SafetyNumber.compute(alice, mallory))
    }

    @Test(expected = IllegalArgumentException::class)
    fun `empty key is rejected`() {
        SafetyNumber.compute(ByteArray(0), bob)
    }
}
