package com.epubpro.core.ai

import com.epubpro.core.storage.AiPreferencesManager
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.domain.model.AiChapterCache
import com.epubpro.domain.model.AiChapterStatus
import com.epubpro.domain.model.AiRule
import com.epubpro.domain.model.AiRuleAction
import com.epubpro.domain.model.AiRuleScope
import com.epubpro.domain.model.StoryAnswerPart
import com.epubpro.domain.model.StoryPassage
import com.epubpro.domain.repository.AiChapterRepository
import com.epubpro.domain.repository.AiRuleRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.jsoup.Jsoup
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

data class AiPolishProgress(
    val completedParts: Int,
    val totalParts: Int
)

data class CachedAiChapter(
    val html: String,
    val createdWithOldConfiguration: Boolean
)

/**
 * Chỉ giữ những ý có nguồn thật sự nằm trong các đoạn đã gửi.
 *
 * @param parts Các ý và mã nguồn AI ghi.
 * @param allowedIds Mã các đoạn đã gửi.
 * @return Các ý với danh sách nguồn đã bỏ mã lạ; ý không còn nguồn nào bị bỏ.
 */
internal fun keepSourced(parts: List<Pair<String, List<String>>>, allowedIds: Set<String>): List<StoryAnswerPart> =
    parts.mapNotNull { (text, sources) ->
        sources.map { it.trim() }.filter { it in allowedIds }.distinct()
            .takeIf { it.isNotEmpty() }?.let { StoryAnswerPart(text, it) }
    }

@Singleton
class AiVietnameseService @Inject constructor(
    private val geminiClient: GeminiClient,
    private val preferencesManager: AiPreferencesManager,
    private val ruleRepository: AiRuleRepository,
    private val chapterRepository: AiChapterRepository,
    private val storageManager: EpubStorageManager
) {
    suspend fun testConnection(apiKey: String?, modelId: String) {
        val key = apiKey?.trim()?.takeIf { it.isNotEmpty() }
            ?: preferencesManager.getApiKey()
            ?: throw AiServiceException(AiErrorReason.MISSING_API_KEY)
        geminiClient.testConnection(key, modelId)
    }

    suspend fun loadCachedChapter(
        bookId: String,
        chapterIndex: Int,
        sourceHtml: String
    ): CachedAiChapter? = withContext(Dispatchers.IO) {
        val cache = chapterRepository.getChapterCache(bookId, chapterIndex)
            ?.takeIf { it.status == AiChapterStatus.COMPLETE }
            ?: return@withContext null
        if (cache.sourceHash != sha256(sourceHtml)) return@withContext null

        val html = storageManager.readAiChapter(cache.filePath)
            ?: return@withContext null
        val rules = effectiveRules(bookId)
        val currentConfigHash = configHash(preferencesManager.getSettings().modelId, rules)
        CachedAiChapter(
            html = html,
            createdWithOldConfiguration = cache.configHash != currentConfigHash
        )
    }

    suspend fun polishChapter(
        bookId: String,
        chapterIndex: Int,
        sourceHtml: String,
        onProgress: (AiPolishProgress) -> Unit
    ): String = withContext(Dispatchers.IO) {
        val apiKey = preferencesManager.getApiKey()
            ?: throw AiServiceException(AiErrorReason.MISSING_API_KEY)
        val settings = preferencesManager.getSettings()
        val rules = effectiveRules(bookId)
        val sourceHash = sha256(sourceHtml)
        val configHash = configHash(settings.modelId, rules)
        val processor = AiHtmlProcessor.parse(sourceHtml)
        if (processor.blocks.isEmpty()) {
            throw AiServiceException(AiErrorReason.NO_TEXT)
        }

        val chunks = AiTextChunker.chunk(processor.blocks)
        val snapshot = loadProgress(bookId, chapterIndex)
        val replacements = if (
            snapshot?.sourceHash == sourceHash &&
            snapshot.configHash == configHash
        ) {
            snapshot.replacements.toMutableMap()
        } else {
            mutableMapOf()
        }

        val rulesText = rules.joinToString(System.lineSeparator()) { rule ->
            when (rule.action) {
                AiRuleAction.KEEP -> "GIỮ NGUYÊN: ${rule.source}"
                AiRuleAction.REPLACE -> "THAY: ${rule.source} -> ${rule.replacement.orEmpty()}"
            }
        }

        var completedParts = chunks.count { chunk ->
            chunk.all { replacements.containsKey(it.id) }
        }
        onProgress(AiPolishProgress(completedParts, chunks.size))

        chunks.forEachIndexed { index, chunk ->
            if (chunk.all { replacements.containsKey(it.id) }) return@forEachIndexed

            val previousContext = processor.blocks
                .getOrNull(processor.blocks.indexOf(chunk.first()) - 1)
                ?.let { previous ->
                    replacements[previous.id]
                        ?.let { Jsoup.parseBodyFragment(it).text() }
                        ?: previous.plainText
                }

            val polished = polishChunkWithRetry(
                apiKey = apiKey,
                modelId = settings.modelId,
                chunk = chunk,
                previousContext = previousContext,
                rules = rules,
                rulesText = rulesText,
                processor = processor
            )
            replacements.putAll(polished)
            completedParts = index + 1

            storageManager.saveAiProgress(
                bookId,
                chapterIndex,
                progressJson(sourceHash, configHash, replacements)
            )
            chapterRepository.upsertChapterCache(
                cacheRecord(
                    bookId = bookId,
                    chapterIndex = chapterIndex,
                    sourceHash = sourceHash,
                    configHash = configHash,
                    modelId = settings.modelId,
                    status = AiChapterStatus.PARTIAL,
                    filePath = null,
                    completedParts = completedParts,
                    totalParts = chunks.size
                )
            )
            onProgress(AiPolishProgress(completedParts, chunks.size))
        }

        val polishedHtml = try {
            processor.render(replacements, rules)
        } catch (error: IllegalArgumentException) {
            storageManager.deleteAiProgress(bookId, chapterIndex)
            throw error.toAiServiceException()
        } catch (error: IllegalStateException) {
            storageManager.deleteAiProgress(bookId, chapterIndex)
            throw error.toAiServiceException()
        }
        val filePath = storageManager.saveAiChapter(bookId, chapterIndex, polishedHtml)
        storageManager.deleteAiProgress(bookId, chapterIndex)
        chapterRepository.upsertChapterCache(
            cacheRecord(
                bookId = bookId,
                chapterIndex = chapterIndex,
                sourceHash = sourceHash,
                configHash = configHash,
                modelId = settings.modelId,
                status = AiChapterStatus.COMPLETE,
                filePath = filePath,
                completedParts = chunks.size,
                totalParts = chunks.size
            )
        )
        polishedHtml
    }

    /**
     * Viết tóm tắt phần truyện đã đọc bằng model đang chọn. Lỗi tạm thời được thử lại một lần, trừ khi hết hạn mức.
     *
     * @param storyText Chữ đã đọc theo thứ tự truyện.
     * @return Các đoạn tóm tắt.
     * @throws AiServiceException Khi chưa có API key hoặc Gemini không trả được tóm tắt.
     */
    suspend fun summarizeStory(storyText: String): List<String> {
        return withRetry { apiKey, modelId -> geminiClient.summarize(apiKey, modelId, storyText) }
    }

    /**
     * Nhờ AI trả lời câu hỏi từ các đoạn đã đọc. Ý nào không dẫn được mã nguồn hợp lệ thì bị bỏ.
     *
     * @param question Câu hỏi của người đọc.
     * @param passages Các đoạn được phép dùng.
     * @param isEarliestKnown `true` khi chắc chắn không còn chữ nào chưa đọc đứng trước đoạn sớm nhất.
     * @return Các ý kèm nguồn; rỗng khi không đủ căn cứ.
     * @throws AiServiceException Khi chưa có API key hoặc Gemini không trả lời được.
     */
    suspend fun answerQuestion(
        question: String,
        passages: List<StoryPassage>,
        isEarliestKnown: Boolean
    ): List<StoryAnswerPart> {
        val ordered = passages.sortedWith(compareBy({ it.chapterIndex }, { it.paragraphIndex }, { it.fraction }))
            .map { Triple(it.id, it.chapterTitle, it.text) }
        val parts = withRetry { apiKey, modelId ->
            geminiClient.answer(apiKey, modelId, question, ordered, isEarliestKnown)
        }
        return keepSourced(parts, passages.map { it.id }.toSet())
    }

    /**
     * Chạy một lượt gọi Gemini; lỗi tạm thời được thử lại một lần, trừ khi hết hạn mức.
     *
     * @param call Lượt gọi với API key và model đang chọn.
     * @return Kết quả của [call].
     * @throws AiServiceException Khi chưa có API key hoặc cả hai lần đều lỗi.
     */
    private suspend fun <T> withRetry(call: suspend (apiKey: String, modelId: String) -> T): T {
        val apiKey = preferencesManager.getApiKey()
            ?: throw AiServiceException(AiErrorReason.MISSING_API_KEY)
        val modelId = preferencesManager.getSettings().modelId
        return try {
            call(apiKey, modelId)
        } catch (error: AiServiceException) {
            if (!error.retryable || error.reason == AiErrorReason.QUOTA_EXCEEDED) throw error
            delay(RETRY_DELAY_MS)
            call(apiKey, modelId)
        }
    }

    suspend fun deleteChapter(bookId: String, chapterIndex: Int) = withContext(Dispatchers.IO) {
        storageManager.deleteAiChapterCache(bookId, chapterIndex)
        chapterRepository.deleteChapterCache(bookId, chapterIndex)
    }

    private suspend fun polishChunkWithRetry(
        apiKey: String,
        modelId: String,
        chunk: List<AiTextBlock>,
        previousContext: String?,
        rules: List<AiRule>,
        rulesText: String,
        processor: AiHtmlProcessor
    ): Map<String, String> {
        var lastError: Throwable? = null
        repeat(MAX_ATTEMPTS) { attempt ->
            try {
                val replacements = geminiClient.polish(
                    apiKey = apiKey,
                    modelId = modelId,
                    blocks = chunk,
                    previousContext = previousContext,
                    rulesText = rulesText
                )
                processor.validateBatch(chunk, replacements, rules)
                return replacements
            } catch (error: CancellationException) {
                throw error
            } catch (error: AiServiceException) {
                if (!error.retryable) throw error
                lastError = error
            } catch (error: IllegalArgumentException) {
                lastError = error
            }
            if (attempt < MAX_ATTEMPTS - 1) {
                delay(RETRY_DELAY_MS * (attempt + 1))
            }
        }
        throw lastError.toAiServiceException()
    }

    /**
     * Đổi lỗi khi kiểm tra hoặc ghép bản AI thành lỗi có lý do để màn hình chọn được câu báo.
     *
     * @return Chính lỗi này nếu đã có lý do, ngược lại là lỗi vi phạm quy tắc hoặc lệch chương gốc.
     */
    private fun Throwable?.toAiServiceException(): AiServiceException = when (this) {
        is AiServiceException -> this
        is AiRuleViolationException -> AiServiceException(
            reason = AiErrorReason.RULE_VIOLATED,
            detail = term,
            cause = this
        )
        else -> AiServiceException(AiErrorReason.CONTENT_MISMATCH, cause = this)
    }

    private suspend fun effectiveRules(bookId: String): List<AiRule> {
        val rules = ruleRepository.getRulesForBook(bookId)
            .sortedWith(
                compareBy<AiRule> { if (it.scope == AiRuleScope.GLOBAL) 0 else 1 }
                    .thenBy { it.updatedAt }
            )
        return rules.associateBy { rule ->
            if (rule.caseSensitive) rule.source else rule.source.lowercase()
        }.values.toList()
    }

    private fun cacheRecord(
        bookId: String,
        chapterIndex: Int,
        sourceHash: String,
        configHash: String,
        modelId: String,
        status: AiChapterStatus,
        filePath: String?,
        completedParts: Int,
        totalParts: Int
    ) = AiChapterCache(
        id = "$bookId:$chapterIndex",
        bookId = bookId,
        chapterIndex = chapterIndex,
        sourceHash = sourceHash,
        configHash = configHash,
        status = status,
        filePath = filePath,
        modelId = modelId,
        completedParts = completedParts,
        totalParts = totalParts,
        updatedAt = System.currentTimeMillis()
    )

    private fun loadProgress(bookId: String, chapterIndex: Int): ProgressSnapshot? {
        val json = storageManager.readAiProgress(bookId, chapterIndex) ?: return null
        return runCatching {
            val root = JSONObject(json)
            val values = root.getJSONObject("replacements")
            val replacements = buildMap {
                values.keys().forEach { id -> put(id, values.getString(id)) }
            }
            ProgressSnapshot(
                sourceHash = root.getString("sourceHash"),
                configHash = root.getString("configHash"),
                replacements = replacements
            )
        }.getOrNull()
    }

    private fun progressJson(
        sourceHash: String,
        configHash: String,
        replacements: Map<String, String>
    ): String = JSONObject()
        .put("sourceHash", sourceHash)
        .put("configHash", configHash)
        .put("replacements", JSONObject(replacements))
        .toString()

    private fun configHash(modelId: String, rules: List<AiRule>): String {
        val canonicalRules = rules.joinToString("|") { rule ->
            listOf(
                rule.scope.name,
                rule.source,
                rule.action.name,
                rule.replacement.orEmpty(),
                rule.caseSensitive.toString()
            ).joinToString(":")
        }
        return sha256("$modelId|$PROMPT_VERSION|$canonicalRules")
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private data class ProgressSnapshot(
        val sourceHash: String,
        val configHash: String,
        val replacements: Map<String, String>
    )

    private companion object {
        const val PROMPT_VERSION = 1
        const val MAX_ATTEMPTS = 3
        const val RETRY_DELAY_MS = 700L
    }
}
