package com.epubpro.core.database.repository

import com.epubpro.core.database.dao.AiChapterDao
import com.epubpro.core.database.dao.AiRuleDao
import com.epubpro.core.database.dao.BookDao
import com.epubpro.core.database.dao.BookmarkDao
import com.epubpro.core.database.dao.IndexedChapterText
import com.epubpro.core.database.dao.SearchDao
import com.epubpro.core.database.entity.*
import com.epubpro.domain.model.*
import com.epubpro.domain.repository.AiChapterRepository
import com.epubpro.domain.repository.AiRuleRepository
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.BookmarkRepository
import com.epubpro.domain.repository.SearchRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import javax.inject.Inject

class BookRepositoryImpl @Inject constructor(
    private val bookDao: BookDao
) : BookRepository {
    override fun getAllBooks(): Flow<List<Book>> =
        bookDao.getAllBooks().map { entities -> entities.map { it.toDomain() } }

    override suspend fun getBookById(id: String): Book? =
        bookDao.getBookById(id)?.toDomain()

    override suspend fun insertBook(book: Book) =
        bookDao.insertBook(BookEntity.fromDomain(book))

    override suspend fun deleteBook(id: String) =
        bookDao.deleteBook(id)

    override suspend fun updateLastRead(id: String, timestamp: Long) =
        bookDao.updateLastRead(id, timestamp)

    override suspend fun updateCoverPathIfMissing(id: String, filePath: String, coverPath: String): Boolean =
        bookDao.updateCoverPathIfMissing(id, filePath, coverPath) > 0

    override suspend fun updateDetails(id: String, title: String, author: String, coverPath: String?) =
        bookDao.updateDetails(id, title, author, coverPath)

    override suspend fun updateOnlineNovelId(id: String, onlineNovelId: String): Boolean =
        bookDao.updateOnlineNovelId(id, onlineNovelId) > 0

    override fun getReadingProgress(bookId: String): Flow<ReadingProgress?> =
        bookDao.getReadingProgress(bookId).map { it?.toDomain() }

    override fun getAllReadingProgress(): Flow<List<ReadingProgress>> =
        bookDao.getAllReadingProgress().map { list -> list.map { it.toDomain() } }

    override suspend fun saveReadingProgress(progress: ReadingProgress) =
        bookDao.saveProgressAndLastRead(ReadingProgressEntity.fromDomain(progress))

    override suspend fun getLatestReadBook(): Book? =
        bookDao.getLatestReadBook()?.toDomain()

    override suspend fun getReadingProgressDirect(bookId: String): ReadingProgress? =
        bookDao.getReadingProgressDirect(bookId)?.toDomain()
}

class BookmarkRepositoryImpl @Inject constructor(
    private val bookmarkDao: BookmarkDao
) : BookmarkRepository {
    override fun getBookmarksForBook(bookId: String): Flow<List<Bookmark>> =
        bookmarkDao.getBookmarksForBook(bookId).map { list -> list.map { it.toDomain() } }

    override fun getAllBookmarks(): Flow<List<Bookmark>> =
        bookmarkDao.getAllBookmarks().map { list -> list.map { it.toDomain() } }

    override suspend fun addBookmark(bookmark: Bookmark) =
        bookmarkDao.addBookmark(BookmarkEntity.fromDomain(bookmark))

    override suspend fun deleteBookmark(id: String) =
        bookmarkDao.deleteBookmark(id)

    override fun getHighlightsForBook(bookId: String): Flow<List<Highlight>> =
        bookmarkDao.getHighlightsForBook(bookId).map { list -> list.map { it.toDomain() } }

    override fun getAllHighlights(): Flow<List<Highlight>> =
        bookmarkDao.getAllHighlights().map { list -> list.map { it.toDomain() } }

    override suspend fun addHighlight(highlight: Highlight) =
        bookmarkDao.addHighlight(HighlightEntity.fromDomain(highlight))

    override suspend fun deleteHighlight(id: String) =
        bookmarkDao.deleteHighlight(id)
}

class SearchRepositoryImpl @Inject constructor(
    private val searchDao: SearchDao
) : SearchRepository {
    /**
     * Quét chữ của từng chương thay vì dùng `MATCH`: bộ tách từ của FTS4 phân biệt "đêm" với "Đêm" và không
     * hiểu từ khóa gõ thiếu dấu.
     */
    override fun searchInBook(bookId: String, query: String): Flow<BookSearchProgress> = flow {
        val textQuery = BookTextQuery.of(query)
        if (textQuery == null) {
            emit(BookSearchProgress(isFinished = true))
            return@flow
        }
        val chapters = orderedChapters(bookId)
        if (chapters.isEmpty()) {
            emit(BookSearchProgress(isFinished = true, isIndexed = false))
            return@flow
        }

        val matches = mutableListOf<SearchResultItem>()
        for (batch in chapters.chunked(SEARCH_BATCH_SIZE)) {
            val texts = readFirstParts(batch)
            for ((chapterIndex, rowId) in batch) {
                val chapter = texts[rowId] ?: continue
                val text = BookTextQuery.normalize(readRemainingText(chapter))
                textQuery.findIn(text, limit = MAX_SEARCH_RESULTS - matches.size).mapTo(matches) { start ->
                    val snippet = textQuery.snippetAt(text, start)
                    SearchResultItem(
                        bookId = bookId,
                        chapterIndex = chapterIndex,
                        chapterTitle = chapter.chapterTitle,
                        snippet = snippet.text,
                        matchStart = snippet.matchStart,
                        matchLength = textQuery.matchLength
                    )
                }
            }
            if (matches.size >= MAX_SEARCH_RESULTS) break
            emit(BookSearchProgress(matches = matches.toList()))
        }
        emit(
            BookSearchProgress(
                matches = matches.toList(),
                isFinished = true,
                reachedLimit = matches.size >= MAX_SEARCH_RESULTS
            )
        )
    }.flowOn(Dispatchers.Default)

    override fun readIndexedChapters(bookId: String, chapters: IntRange): Flow<IndexedChapter> = flow {
        val wanted = orderedChapters(bookId).filter { (index, _) -> index in chapters }
        for (batch in wanted.chunked(SEARCH_BATCH_SIZE)) {
            val texts = readFirstParts(batch)
            for ((chapterIndex, rowId) in batch) {
                val chapter = texts[rowId] ?: continue
                emit(IndexedChapter(chapterIndex, chapter.chapterTitle, readRemainingText(chapter)))
            }
        }
    }
        .flowOn(Dispatchers.Default)
        // Không đệm trước: nếu đệm, người thu dừng sớm vẫn bị đọc thêm các lô sau.
        .buffer(Channel.RENDEZVOUS)

    /**
     * Liệt kê các chương đã lập chỉ mục theo thứ tự truyện, mỗi chương một dòng.
     *
     * @param bookId ID sách.
     * @return Cặp chỉ số chương và `rowId` trong chỉ mục.
     */
    private suspend fun orderedChapters(bookId: String): List<Pair<Int, Long>> =
        searchDao.getIndexedChapters(bookId)
            .mapNotNull { row -> row.chapterIndex.toIntOrNull()?.let { index -> index to row.rowId } }
            // Lần đánh chỉ mục bị ngắt giữa chừng có thể ghi lại một chương hai lần.
            .distinctBy { (index, _) -> index }
            .sortedBy { (index, _) -> index }

    /**
     * Đọc phần đầu của một lô chương.
     *
     * @param batch Cặp chỉ số chương và `rowId`.
     * @return Phần đầu của từng chương theo `rowId`.
     */
    private suspend fun readFirstParts(batch: List<Pair<Int, Long>>): Map<Long, IndexedChapterText> =
        searchDao.getChapterTexts(batch.map { it.second }, start = 1, length = TEXT_PART_LENGTH)
            .associateBy { it.rowId }

    /**
     * Đọc nốt chương dài hơn một phần (sách gộp cả truyện vào một chương).
     *
     * @param chapter Phần đầu của chương.
     * @return Toàn bộ nội dung chương.
     */
    private suspend fun readRemainingText(chapter: IndexedChapterText): String {
        if (chapter.text.length < TEXT_PART_LENGTH) return chapter.text
        val fullText = StringBuilder(chapter.text)
        var start = 1 + TEXT_PART_LENGTH
        while (true) {
            val part = searchDao.getChapterTexts(listOf(chapter.rowId), start, TEXT_PART_LENGTH)
                .firstOrNull()?.text.orEmpty()
            fullText.append(part)
            if (part.length < TEXT_PART_LENGTH) return fullText.toString()
            start += TEXT_PART_LENGTH
        }
    }

    private companion object {
        /** Số chương đọc mỗi lượt; đủ nhỏ để kết quả đầu hiện sớm và hủy được khi người đọc gõ tiếp. */
        const val SEARCH_BATCH_SIZE = 20
        const val MAX_SEARCH_RESULTS = 300
        const val TEXT_PART_LENGTH = 300_000
    }

    override suspend fun getIndexedChapterIndices(bookId: String): Set<Int> =
        searchDao.getIndexedChapters(bookId).mapNotNullTo(HashSet()) { it.chapterIndex.toIntOrNull() }

    override suspend fun clearIndexForBook(bookId: String) =
        searchDao.clearIndexForBook(bookId)

    override suspend fun indexBookContent(
        bookId: String,
        chapters: List<Pair<Int, Pair<String, String>>>
    ) {
        val entities = chapters.map { (index, titleAndText) ->
            BookSearchEntity(
                bookId = bookId,
                chapterIndex = index.toString(),
                chapterTitle = titleAndText.first,
                textContent = titleAndText.second
            )
        }
        searchDao.insertSearchIndex(entities)
    }
}
class AiRuleRepositoryImpl @Inject constructor(
    private val aiRuleDao: AiRuleDao
) : AiRuleRepository {
    override fun observeRulesForBook(bookId: String): Flow<List<AiRule>> =
        aiRuleDao.observeRulesForBook(bookId).map { rules -> rules.mapNotNull { it.toDomainOrNull() } }

    override suspend fun getRulesForBook(bookId: String): List<AiRule> =
        aiRuleDao.getRulesForBook(bookId).mapNotNull { it.toDomainOrNull() }

    override fun observeAllRules(): Flow<List<AiRule>> =
        aiRuleDao.observeAllRules().map { rules -> rules.mapNotNull { it.toDomainOrNull() } }

    override suspend fun upsertRule(rule: AiRule) =
        aiRuleDao.upsertRule(AiRuleEntity.fromDomain(rule))

    override suspend fun deleteRule(ruleId: String) =
        aiRuleDao.deleteRule(ruleId)
}

class AiChapterRepositoryImpl @Inject constructor(
    private val aiChapterDao: AiChapterDao
) : AiChapterRepository {
    override suspend fun getChapterCache(bookId: String, chapterIndex: Int): AiChapterCache? =
        aiChapterDao.getChapterCache(bookId, chapterIndex)?.toDomain()

    override suspend fun upsertChapterCache(cache: AiChapterCache) =
        aiChapterDao.upsertChapterCache(AiChapterCacheEntity.fromDomain(cache))

    override suspend fun deleteChapterCache(bookId: String, chapterIndex: Int) =
        aiChapterDao.deleteChapterCache(bookId, chapterIndex)

    override suspend fun deleteBookCaches(bookId: String) =
        aiChapterDao.deleteBookCaches(bookId)
}
