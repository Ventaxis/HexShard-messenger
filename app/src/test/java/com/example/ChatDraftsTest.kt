package com.example

import com.example.data.ChatDrafts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Plain JUnit tests for the in-memory draft mirror shown in the chat list. */
class ChatDraftsTest {

    @Test
    fun setStoresTextAndBlankRemovesIt() {
        ChatDrafts.set(101, "привет")
        assertEquals("привет", ChatDrafts.drafts.value[101])

        ChatDrafts.set(101, "   ")
        assertNull(ChatDrafts.drafts.value[101])
    }

    @Test
    fun clearRemovesOnlyTheRequestedChat() {
        ChatDrafts.set(201, "a")
        ChatDrafts.set(202, "b")

        ChatDrafts.clear(201)

        assertNull(ChatDrafts.drafts.value[201])
        assertEquals("b", ChatDrafts.drafts.value[202])
        ChatDrafts.clear(202)
    }

    @Test
    fun differentChatsKeepIndependentDrafts() {
        ChatDrafts.set(301, "one")
        ChatDrafts.set(302, "two")

        assertEquals("one", ChatDrafts.drafts.value[301])
        assertEquals("two", ChatDrafts.drafts.value[302])
        ChatDrafts.clear(301)
        ChatDrafts.clear(302)
    }

    @Test
    fun clearAllDropsEveryDraftOnSignOut() {
        ChatDrafts.set(401, "a")
        ChatDrafts.set(402, "b")

        ChatDrafts.clearAll()

        assertNull(ChatDrafts.drafts.value[401])
        assertNull(ChatDrafts.drafts.value[402])
    }
}
