package com.epubpro.core.database.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.ListeningPlace

/**
 * Chỗ nghe dở của một sách. Ba cột `timer…` là chỗ bật hẹn giờ của lần nghe trước, cùng có hoặc cùng `null`.
 */
@Entity(tableName = "listening_places")
data class ListeningPlaceEntity(
    @PrimaryKey val bookId: String,
    val chapterIndex: Int,
    val paragraphIndex: Int,
    val paragraphFraction: Float,
    val bookProgress: Float,
    val totalChapters: Int,
    val updatedAt: Long,
    val timerChapterIndex: Int? = null,
    val timerParagraphIndex: Int? = null,
    val timerParagraphFraction: Float? = null,
    val sentenceKey: String? = null
) {
    /**
     * Đổi sang model của domain.
     *
     * @return Chỗ nghe; thiếu một cột `timer…` thì coi như không có chỗ bật hẹn giờ.
     */
    fun toDomain() = ListeningPlace(
        bookId = bookId,
        point = BookPoint(chapterIndex, paragraphIndex, paragraphFraction, sentenceKey),
        bookProgress = bookProgress,
        totalChapters = totalChapters,
        updatedAt = updatedAt,
        sleepTimerStart = timerChapterIndex?.let { chapter ->
            timerParagraphIndex?.let { BookPoint(chapter, it, timerParagraphFraction ?: 0f) }
        }
    )

    companion object {
        /**
         * Đổi từ model của domain.
         *
         * @param place Chỗ nghe cần lưu.
         * @return Dòng của bảng `listening_places`.
         */
        fun fromDomain(place: ListeningPlace) = ListeningPlaceEntity(
            bookId = place.bookId,
            chapterIndex = place.point.chapterIndex,
            paragraphIndex = place.point.paragraphIndex,
            paragraphFraction = place.point.paragraphFraction,
            bookProgress = place.bookProgress,
            totalChapters = place.totalChapters,
            updatedAt = place.updatedAt,
            timerChapterIndex = place.sleepTimerStart?.chapterIndex,
            timerParagraphIndex = place.sleepTimerStart?.paragraphIndex,
            timerParagraphFraction = place.sleepTimerStart?.paragraphFraction,
            sentenceKey = place.point.sentenceKey
        )
    }
}
