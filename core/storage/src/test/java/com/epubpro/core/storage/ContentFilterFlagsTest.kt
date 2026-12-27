package com.epubpro.core.storage

import android.content.Context
import com.epubpro.core.storage.backup.LibraryBackup
import com.epubpro.core.storage.backup.LibraryBackupCodec
import com.epubpro.core.storage.backup.mergeFilters
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock

/** Kiểm thử hai cờ mới của quy tắc lọc khi lưu cài đặt, sao lưu, gộp; và kho gợi ý đã bỏ qua. */
class ContentFilterFlagsTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val prefs = InMemoryPreferences()
    private val context = mock<Context> {
        on { getSharedPreferences(any(), any()) } doReturn prefs
    }

    private val flagged = ContentFilterPreferences(
        true,
        listOf(
            ContentFilterRule(id = "a", pattern = "AI", isCaseSensitive = true),
            ContentFilterRule(id = "b", pattern = "Cảm ơn", isWholeParagraph = true)
        )
    )

    @Test
    fun flagsSurviveSavingAndReading() {
        ReaderPreferencesManager(context).saveFilterPreferences(flagged)

        assertEquals(flagged, ReaderPreferencesManager(context).getFilterPreferences())
    }

    @Test
    fun rulesSavedWithoutFlagsStayAsBefore() {
        prefs.edit().putString("filter_rules_json", """[{"id":"a","pattern":"x"}]""").apply()
        ReaderPreferencesManager(context).getFilterPreferences().rules.forEach {
            assertFalse(it.isCaseSensitive || it.isWholeParagraph)
        }
    }

    @Test
    fun pronunciationSwitchAndBookScopeSurviveSaving() {
        val saved = ContentFilterPreferences(
            isFilterEnabled = false,
            rules = listOf(ContentFilterRule(id = "a", pattern = "HP", isSpeechOnly = true, bookId = "book")),
            isPronunciationEnabled = true
        )
        ReaderPreferencesManager(context).saveFilterPreferences(saved)

        assertEquals(saved, ReaderPreferencesManager(context).getFilterPreferences())
    }

    /** Bản cũ có một công tắc chung: cập nhật xong thì hai phần đều giữ như trước. */
    @Test
    fun oldSingleSwitchDecidesBoth() {
        listOf(true, false).forEach { isOn ->
            prefs.edit().putBoolean("content_filter_enabled", isOn).apply()
            val read = ReaderPreferencesManager(context).getFilterPreferences()
            assertEquals(isOn to isOn, read.isFilterEnabled to read.isPronunciationEnabled)
        }
    }

    @Test
    fun flagsSurviveBackupBothWaysAndOldBackupsHaveNone() {
        val encoded = LibraryBackupCodec.encode(
            LibraryBackup(createdAt = 1L, books = emptyList(), contentFilter = flagged)
        )

        assertEquals(
            flagged.rules.map { it.copy(id = "") },
            LibraryBackupCodec.decode(encoded).contentFilter.rules.map { it.copy(id = "") }
        )

        val old = JSONObject(encoded)
        val rules = old.getJSONObject("filter").getJSONArray("rules")
        for (index in 0 until rules.length()) {
            rules.getJSONObject(index).remove("caseSensitive")
            rules.getJSONObject(index).remove("wholeParagraph")
        }
        LibraryBackupCodec.decode(old.toString()).contentFilter.rules.forEach {
            assertFalse(it.isCaseSensitive || it.isWholeParagraph)
        }
    }

    @Test
    fun mergeKeepsRulesThatDifferOnlyInFlags() {
        val current = ContentFilterPreferences(true, listOf(ContentFilterRule(pattern = "ai")))
        val backedUp = ContentFilterPreferences(
            true,
            listOf(
                ContentFilterRule(pattern = "AI"),
                ContentFilterRule(pattern = "AI", isCaseSensitive = true),
                ContentFilterRule(pattern = "Ai", isCaseSensitive = true),
                ContentFilterRule(pattern = "ai", isWholeParagraph = true)
            )
        )

        val merged = mergeFilters(current, backedUp)

        assertEquals(listOf("ai", "AI", "Ai", "ai"), merged.rules.map { it.pattern })
        assertTrue(merged.rules.last().isWholeParagraph)
    }

    @Test
    fun dismissedSuggestionsAreKeptPerBookUntilCleared() = runBlocking {
        val store = DismissedSuggestionStore(mock<Context> { on { filesDir } doReturn folder.root })
        val items = listOf(DismissedSuggestion("Cầu phiếu", false), DismissedSuggestion("""Phiếu \d+""", true))

        store.add("a/b", items)
        store.add("a/b", items.take(1))
        store.add("c", items.take(1))

        assertEquals(items, store.read("a/b"))
        store.clear("a/b")
        assertTrue(store.read("a/b").isEmpty())
        assertEquals(items.take(1), store.read("c"))
    }
}
