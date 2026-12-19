package com.epubpro.core.storage.worker

import com.epubpro.core.storage.network.ReadingProgressSyncManager
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.ChapterDescriptor
import com.epubpro.domain.model.ChapterNumberNormalizer
import com.epubpro.domain.model.ReadingProgress
import com.epubpro.domain.model.ReadingProgressSource
import com.epubpro.domain.model.ReadingProgressSyncPayload

/**
 * Dựng payload tiến độ đọc để đẩy lên server sau khi upload sách, dùng cùng cách chuẩn hóa số chương
 * với trình đọc EPUB (khử lệch bìa/mục lục) để không đẩy sai số chương.
 *
 * @param descriptors Danh sách mô tả chương dựng từ header chương của file EPUB.
 * @param progress Tiến độ đọc cục bộ hiện tại của sách.
 * @param book Thông tin sách cục bộ (có thể `null` nếu không đọc được).
 * @param bookId ID sách cục bộ trong Room.
 * @param novelId ID truyện trên server vừa gắn cho sách.
 * @param nowMs Thời điểm hiện tại (epoch millis), dùng khi `progress.updatedAt` không hợp lệ.
 * @return [ReadingProgressSyncPayload] đã chuẩn hóa, hoặc `null` nếu [descriptors] rỗng (không xác định được số chương).
 */
internal fun buildUploadProgressPayload(
    descriptors: List<ChapterDescriptor>,
    progress: ReadingProgress,
    book: Book?,
    bookId: String,
    novelId: String,
    nowMs: Long = System.currentTimeMillis()
): ReadingProgressSyncPayload? {
    if (descriptors.isEmpty()) return null
    return ReadingProgressSyncPayload(
        syncKey = ReadingProgressSyncManager.buildSyncKey(bookId, novelId),
        localBookId = bookId,
        onlineNovelId = novelId,
        bookTitle = book?.title,
        bookAuthor = book?.author,
        chapterNumber = ChapterNumberNormalizer.toCanonicalChapterNumber(
            chapters = descriptors,
            epubChapterIndex = progress.chapterIndex,
            onlineNovelId = novelId
        ),
        scrollTop = 0,
        chapterProgress = 0f,
        overallProgress = progress.progressPercentage.coerceIn(0f, 1f),
        totalChapters = ChapterNumberNormalizer.countContentChapters(descriptors, novelId),
        updatedAt = progress.updatedAt.takeIf { it > 0L } ?: nowMs,
        source = ReadingProgressSource.EPUB_READER
    )
}
