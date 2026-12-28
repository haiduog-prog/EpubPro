package com.epubpro.core.database.repository

import com.epubpro.core.database.dao.StoryInsightDao
import com.epubpro.core.database.entity.ReadRangeEntity
import com.epubpro.core.database.entity.StoryCheckEntity
import com.epubpro.core.database.entity.StoryQuestionEntity
import com.epubpro.domain.model.IssueConfidence
import com.epubpro.domain.model.ReadChapter
import com.epubpro.domain.model.ReadRange
import com.epubpro.domain.model.StoryAnswerPart
import com.epubpro.domain.model.StoryCheck
import com.epubpro.domain.model.StoryIssue
import com.epubpro.domain.model.StoryIssueStatus
import com.epubpro.domain.model.StoryIssueType
import com.epubpro.domain.model.StoryPassage
import com.epubpro.domain.model.StoryQuestion
import com.epubpro.domain.repository.ReadRangeRepository
import com.epubpro.domain.repository.StoryCheckRepository
import com.epubpro.domain.repository.StoryQuestionRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import javax.inject.Inject

/**
 * Lưu phần đã đọc trong Room.
 *
 * @param dao Truy cập bảng `read_ranges`.
 */
class ReadRangeRepositoryImpl @Inject constructor(private val dao: StoryInsightDao) : ReadRangeRepository {
    override suspend fun add(bookId: String, chapterIndex: Int, chapterTitle: String, range: ReadRange) =
        dao.updateReadRange(bookId, chapterIndex) { row ->
            // Chương ở vị trí này đã là chương khác thì khoảng cũ không còn nghĩa.
            val old = row?.takeIf { it.chapterTitle.isEmpty() || chapterTitle.isEmpty() || it.chapterTitle == chapterTitle }
            val before = decodeRanges(old?.ranges.orEmpty())
            val merged = ReadChapter.merge(before, range)
            ReadRangeEntity(bookId, chapterIndex, chapterTitle.ifEmpty { old?.chapterTitle.orEmpty() }, encodeRanges(merged))
                .takeIf { it != row }
        }

    override suspend fun markWhole(bookId: String, chapterTitles: Map<Int, String>) {
        if (!dao.hasBook(bookId)) return
        dao.saveReadRanges(
            chapterTitles.map { (index, title) ->
                ReadRangeEntity(bookId, index, title, encodeRanges(listOf(ReadRange.WHOLE_CHAPTER)))
            }
        )
    }

    override suspend fun get(bookId: String): Map<Int, ReadChapter> =
        dao.getReadRanges(bookId).associate { it.chapterIndex to toChapter(it) }

    override suspend fun replace(bookId: String, chapters: List<ReadChapter>) = dao.replaceReadRanges(
        bookId,
        chapters.filter { it.ranges.isNotEmpty() }.map { toEntity(bookId, it) }
    )

    override suspend fun mergeIn(bookId: String, chapters: List<ReadChapter>) = dao.updateReadRanges(bookId) { rows ->
        val current = rows.associateBy { it.chapterIndex }
        chapters.filter { it.ranges.isNotEmpty() }.mapNotNull { added ->
            val row = current[added.chapterIndex]
            val merged = if (row == null) added else toChapter(row).joinedWith(added)
            merged?.let { toEntity(bookId, it) }?.takeIf { it != row }
        }
    }

    private companion object {
        /**
         * Đọc một dòng của bảng.
         *
         * @param row Dòng `read_ranges`.
         * @return Phần đã đọc của chương.
         */
        fun toChapter(row: ReadRangeEntity) = ReadChapter(row.chapterIndex, row.chapterTitle, decodeRanges(row.ranges))

        /**
         * Đổi phần đã đọc thành dòng của bảng.
         *
         * @param bookId ID sách.
         * @param chapter Phần đã đọc của chương.
         * @return Dòng `read_ranges`.
         */
        fun toEntity(bookId: String, chapter: ReadChapter) =
            ReadRangeEntity(bookId, chapter.chapterIndex, chapter.chapterTitle, encodeRanges(chapter.ranges))
    }
}

/**
 * Đổi các khoảng thành chữ để lưu.
 *
 * @param ranges Các khoảng.
 * @return Các cặp `đầu:cuối` cách nhau bằng `;`, cuối trống là hết chương.
 */
internal fun encodeRanges(ranges: List<ReadRange>): String = ranges.joinToString(";") { range ->
    "${range.start}:${if (range.end >= ReadRange.CHAPTER_END) "" else range.end}"
}

/**
 * Đọc lại chữ của [encodeRanges]; cặp hỏng bị bỏ qua.
 *
 * @param text Chữ đã lưu.
 * @return Các khoảng.
 */
internal fun decodeRanges(text: String): List<ReadRange> = text.split(';').mapNotNull { pair ->
    val start = pair.substringBefore(':', "").toDoubleOrNull() ?: return@mapNotNull null
    val end = pair.substringAfter(':', "")
    ReadRange(start, if (end.isEmpty()) ReadRange.CHAPTER_END else end.toDoubleOrNull() ?: return@mapNotNull null)
}

/**
 * Lưu lịch sử hỏi đáp trong Room.
 *
 * @param dao Truy cập bảng `story_questions`.
 */
class StoryQuestionRepositoryImpl @Inject constructor(private val dao: StoryInsightDao) : StoryQuestionRepository {
    override fun observe(bookId: String): Flow<List<StoryQuestion>> =
        dao.observeQuestions(bookId).map { rows -> rows.map(::toQuestion) }

    override suspend fun save(question: StoryQuestion): Long {
        if (!dao.hasBook(question.bookId)) return 0L
        val id = dao.insertQuestion(toEntity(question))
        dao.trimQuestions(question.bookId, MAX_QUESTIONS)
        return id
    }

    override suspend fun delete(id: Long) = dao.deleteQuestion(id)

    override suspend fun clear(bookId: String) = dao.clearQuestions(bookId)

    private companion object {
        /** Số câu hỏi giữ lại cho mỗi sách. */
        const val MAX_QUESTIONS = 50
    }
}

/**
 * Đổi câu hỏi thành dòng của bảng.
 *
 * @param question Câu hỏi.
 * @return Dòng `story_questions`.
 */
internal fun toEntity(question: StoryQuestion): StoryQuestionEntity {
    val passages = JSONArray()
    question.passages.forEach {
        passages.put(
            JSONObject().put("id", it.id).put("chapter", it.chapterIndex).put("title", it.chapterTitle)
                .put("paragraph", it.paragraphIndex).put("fraction", it.fraction.toDouble()).put("text", it.text)
        )
    }
    val answer = JSONArray()
    question.answer.forEach { answer.put(JSONObject().put("text", it.text).put("sources", JSONArray(it.sourceIds))) }
    return StoryQuestionEntity(
        id = question.id,
        bookId = question.bookId,
        question = question.question,
        passages = passages.toString(),
        answer = answer.toString(),
        isAskedAi = question.isAskedAi,
        isCoverageComplete = question.isCoverageComplete,
        isAboutFirstTime = question.isAboutFirstTime,
        askedAt = question.askedAt
    )
}

/**
 * Đọc lại dòng của [toEntity].
 *
 * @param row Dòng `story_questions`.
 * @return Câu hỏi.
 */
internal fun toQuestion(row: StoryQuestionEntity) = StoryQuestion(
    id = row.id,
    bookId = row.bookId,
    question = row.question,
    passages = objects(row.passages).map {
        StoryPassage(
            id = it.getString("id"),
            chapterIndex = it.getInt("chapter"),
            chapterTitle = it.getString("title"),
            paragraphIndex = it.getInt("paragraph"),
            fraction = it.getDouble("fraction").toFloat(),
            text = it.getString("text")
        )
    },
    answer = objects(row.answer).map { part ->
        val sources = part.getJSONArray("sources")
        StoryAnswerPart(part.getString("text"), List(sources.length()) { sources.getString(it) })
    },
    isAskedAi = row.isAskedAi,
    isCoverageComplete = row.isCoverageComplete,
    isAboutFirstTime = row.isAboutFirstTime,
    askedAt = row.askedAt
)

/**
 * Lưu kết quả soát lỗi trong Room.
 *
 * @param dao Truy cập bảng `story_checks`.
 */
class StoryCheckRepositoryImpl @Inject constructor(private val dao: StoryInsightDao) : StoryCheckRepository {
    override fun observe(bookId: String): Flow<StoryCheck?> = dao.observeCheck(bookId).map { it?.let(::toCheck) }

    override suspend fun get(bookId: String): StoryCheck? = dao.getCheck(bookId)?.let(::toCheck)

    override suspend fun save(check: StoryCheck) = dao.saveCheck(toEntity(check))
}

/**
 * Đổi kết quả soát thành dòng của bảng.
 *
 * @param check Kết quả soát.
 * @return Dòng `story_checks`.
 */
internal fun toEntity(check: StoryCheck): StoryCheckEntity {
    val issues = JSONArray()
    check.issues.forEach {
        issues.put(
            JSONObject().put("key", it.key).put("type", it.type.name).put("chapter", it.chapterIndex)
                .put("title", it.chapterTitle).put("excerpt", it.excerpt).put("first", it.first).put("second", it.second)
                .put("related", it.relatedChapterIndex ?: JSONObject.NULL)
                .put("confidence", it.confidence.name).put("status", it.status.name)
        )
    }
    return StoryCheckEntity(check.bookId, check.signature, check.chapterCount, issues.toString(), check.checkedAt)
}

/**
 * Đọc lại dòng của [toEntity]; loại lỗi mà bản app này không biết thì bỏ qua.
 *
 * @param row Dòng `story_checks`.
 * @return Kết quả soát.
 */
internal fun toCheck(row: StoryCheckEntity) = StoryCheck(
    bookId = row.bookId,
    signature = row.signature,
    chapterCount = row.chapterCount,
    issues = objects(row.issues).mapNotNull { item ->
        StoryIssue(
            key = item.getString("key"),
            type = StoryIssueType.entries.find { it.name == item.getString("type") } ?: return@mapNotNull null,
            chapterIndex = item.getInt("chapter"),
            chapterTitle = item.getString("title"),
            excerpt = item.getString("excerpt"),
            first = item.getInt("first"),
            second = item.getInt("second"),
            relatedChapterIndex = if (item.isNull("related")) null else item.getInt("related"),
            confidence = IssueConfidence.entries.find { it.name == item.getString("confidence") } ?: IssueConfidence.LOW,
            status = StoryIssueStatus.entries.find { it.name == item.getString("status") } ?: StoryIssueStatus.NEW
        )
    },
    checkedAt = row.checkedAt
)

/**
 * Tách mảng JSON thành các đối tượng.
 *
 * @param json Mảng do app tự ghi.
 * @return Các đối tượng theo thứ tự.
 */
private fun objects(json: String): List<JSONObject> = JSONArray(json).let { array ->
    List(array.length()) { array.getJSONObject(it) }
}
