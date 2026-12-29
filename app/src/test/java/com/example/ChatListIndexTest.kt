package com.example

import com.example.util.ChatListIndex
import org.junit.Assert.assertEquals
import org.junit.Test

/** Plain JUnit tests for the chat LazyColumn index math used by reply jumps. */
class ChatListIndexTest {

    @Test
    fun firstMessageOfFirstGroupIsAfterLoadEarlierAndDateHeader() {
        // [load earlier][date][msg0][msg1][date][msg2]
        assertEquals(2, ChatListIndex.indexOf(listOf(2, 1), targetGroup = 0, positionInGroup = 0))
        assertEquals(3, ChatListIndex.indexOf(listOf(2, 1), targetGroup = 0, positionInGroup = 1))
    }

    @Test
    fun secondGroupStartsAfterPreviousGroupAndItsDateHeader() {
        // index = 1 (load) + 1 (date) + 2 (msgs) + 1 (date) = 5
        assertEquals(5, ChatListIndex.indexOf(listOf(2, 1), targetGroup = 1, positionInGroup = 0))
    }

    @Test
    fun worksWithoutLoadEarlierSlot() {
        assertEquals(1, ChatListIndex.indexOf(listOf(2, 1), targetGroup = 0, positionInGroup = 0, hasLoadEarlierSlot = false))
        assertEquals(4, ChatListIndex.indexOf(listOf(2, 1), targetGroup = 1, positionInGroup = 0, hasLoadEarlierSlot = false))
    }

    @Test
    fun outOfRangeReturnsMinusOne() {
        assertEquals(-1, ChatListIndex.indexOf(listOf(2), targetGroup = 1, positionInGroup = 0))
        assertEquals(-1, ChatListIndex.indexOf(listOf(2), targetGroup = 0, positionInGroup = 2))
        assertEquals(-1, ChatListIndex.indexOf(emptyList(), targetGroup = 0, positionInGroup = 0))
        assertEquals(-1, ChatListIndex.indexOf(listOf(2), targetGroup = -1, positionInGroup = 0))
    }
}
