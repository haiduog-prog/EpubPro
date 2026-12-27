package com.epubpro.core.storage.sync

import com.epubpro.core.storage.ReaderPreferencesManager
import com.epubpro.core.storage.backup.filterKey
import com.epubpro.domain.model.AiRule
import com.epubpro.domain.model.AiRuleAction
import com.epubpro.domain.model.AiRuleScope
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.isJavaScriptCompatibleRegex
import com.epubpro.domain.repository.AiRuleRepository
import com.google.gson.JsonObject
import kotlinx.coroutines.flow.first
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Quy tắc lọc chữ và cách phát âm, dùng chung hoặc riêng từng sách. */
@Singleton
class FilterRuleSyncKind @Inject constructor(
    books: SyncBooks,
    private val preferences: ReaderPreferencesManager
) : BookItemsSyncKind<ContentFilterRule>(books) {
    override val name: String = "rule"

    override suspend fun all(): List<ContentFilterRule> = preferences.getFilterPreferences().rules

    override fun bookIdOf(item: ContentFilterRule): String? = item.bookId

    override fun identityOf(item: ContentFilterRule): String =
        filterKey(item.copy(bookId = null)).joinToString("\n")

    override fun encode(item: ContentFilterRule) = JsonObject().apply {
        addProperty("pattern", item.pattern)
        addProperty("replacement", item.replacement)
        addProperty("regex", item.isRegex)
        addProperty("enabled", item.isEnabled)
        addProperty("speech", item.isSpeechOnly)
        addProperty("case", item.isCaseSensitive)
        addProperty("whole", item.isWholeParagraph)
    }

    override fun decode(value: JsonObject, bookId: String?, existing: ContentFilterRule?): ContentFilterRule? {
        return ContentFilterRule(
            id = existing?.id ?: UUID.randomUUID().toString(),
            pattern = value.text("pattern")?.takeIf { it.isNotBlank() } ?: return null,
            replacement = value.text("replacement").orEmpty(),
            isRegex = value.flag("regex"),
            isEnabled = value.flag("enabled"),
            isSpeechOnly = value.flag("speech"),
            isCaseSensitive = value.flag("case"),
            isWholeParagraph = value.flag("whole"),
            bookId = bookId
        ).takeIf { !it.isRegex || isJavaScriptCompatibleRegex(it.pattern) }
    }

    override suspend fun save(item: ContentFilterRule) = preferences.updateFilterPreferences { current ->
        val isKnown = current.rules.any { it.id == item.id }
        current.copy(
            rules = if (isKnown) current.rules.map { if (it.id == item.id) item else it } else current.rules + item
        )
    }

    override suspend fun delete(item: ContentFilterRule) = preferences.updateFilterPreferences { current ->
        current.copy(rules = current.rules.filterNot { it.id == item.id })
    }
}

/** Quy tắc giữ hoặc thay từ khi AI viết lại, dùng chung hoặc riêng từng sách. */
@Singleton
class AiRuleSyncKind @Inject constructor(
    books: SyncBooks,
    private val rules: AiRuleRepository
) : BookItemsSyncKind<AiRule>(books) {
    override val name: String = "airule"

    override suspend fun all(): List<AiRule> = rules.observeAllRules().first()

    override fun bookIdOf(item: AiRule): String? = item.bookId.takeIf { item.scope == AiRuleScope.BOOK }

    override fun identityOf(item: AiRule): String = item.source

    override fun encode(item: AiRule) = JsonObject().apply {
        addProperty("source", item.source)
        addProperty("action", item.action.name)
        item.replacement?.let { addProperty("replacement", it) }
        addProperty("case", item.caseSensitive)
        addProperty(FIELD_UPDATED, item.updatedAt)
    }

    override fun decode(value: JsonObject, bookId: String?, existing: AiRule?): AiRule? {
        return AiRule(
            id = existing?.id ?: UUID.randomUUID().toString(),
            scope = if (bookId == null) AiRuleScope.GLOBAL else AiRuleScope.BOOK,
            bookId = bookId,
            source = value.text("source")?.takeIf { it.isNotBlank() } ?: return null,
            action = AiRuleAction.entries.firstOrNull { it.name == value.text("action") } ?: return null,
            replacement = value.text("replacement"),
            caseSensitive = value.flag("case"),
            updatedAt = value.long(FIELD_UPDATED)
        )
    }

    override suspend fun save(item: AiRule) = rules.upsertRule(item)

    override suspend fun delete(item: AiRule) = rules.deleteRule(item.id)

    private companion object {
        const val FIELD_UPDATED = "at"
    }
}
