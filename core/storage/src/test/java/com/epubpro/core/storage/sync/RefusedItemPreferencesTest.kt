package com.epubpro.core.storage.sync

import com.epubpro.core.storage.InMemoryPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm tra nơi nhớ các bản bị máy chủ từ chối. */
class RefusedItemPreferencesTest {
    private val prefs = InMemoryPreferences()

    @Test
    fun `items survive a restart and stay with their account`() {
        val items = setOf(
            RefusedItem("highlight", "novel:a/3/ff|x", "too_large", "abc"),
            RefusedItem("voice", "epub:b", "", "def")
        )
        RefusedItemPreferences(prefs).saveRefused("toi", items)

        val reopened = RefusedItemPreferences(prefs)
        assertEquals(items, reopened.refusedOf("toi"))
        assertTrue(reopened.refusedOf("nguoi-khac").isEmpty())
        reopened.saveRefused("toi", emptySet())
        assertTrue(reopened.refusedOf("toi").isEmpty())
    }
}
