package com.epubpro.core.database.entity

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Phần đã đọc của một chương. [ranges] là các cặp `đầu:cuối` cách nhau bằng dấu `;`.
 */
@Entity(
    tableName = "read_ranges",
    primaryKeys = ["bookId", "chapterIndex"],
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class ReadRangeEntity(
    val bookId: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val ranges: String
)

/** Một câu đã hỏi về truyện; [passages] và [answer] là JSON. */
@Entity(
    tableName = "story_questions",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("bookId")]
)
data class StoryQuestionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val bookId: String,
    val question: String,
    val passages: String,
    val answer: String,
    val isAskedAi: Boolean,
    val isCoverageComplete: Boolean,
    val isAboutFirstTime: Boolean,
    val askedAt: Long
)

/** Kết quả soát lỗi gần nhất của một sách; [issues] là JSON. */
@Entity(
    tableName = "story_checks",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class StoryCheckEntity(
    @PrimaryKey val bookId: String,
    val signature: String,
    val chapterCount: Int,
    val issues: String,
    val checkedAt: Long
)
