package com.epubpro.core.database

import androidx.room.Database
import androidx.room.RoomDatabase
import com.epubpro.core.database.dao.AiChapterDao
import com.epubpro.core.database.dao.AiRuleDao
import com.epubpro.core.database.dao.BookBibleDao
import com.epubpro.core.database.dao.BookDao
import com.epubpro.core.database.dao.BookmarkDao
import com.epubpro.core.database.dao.LibrarySyncDao
import com.epubpro.core.database.dao.ListeningPlaceDao
import com.epubpro.core.database.dao.SearchDao
import com.epubpro.core.database.dao.StoryInsightDao
import com.epubpro.core.database.dao.WebNovelChapterDao
import com.epubpro.core.database.entity.*

@Database(
    entities = [
        BookEntity::class,
        ReadingProgressEntity::class,
        BookmarkEntity::class,
        HighlightEntity::class,
        BookSearchEntity::class,
        AiRuleEntity::class,
        AiChapterCacheEntity::class,
        BookBibleEditionEntity::class,
        BookBibleSubmissionEntity::class,
        BookBibleSnapshotEntity::class,
        BookBibleTimelineEntity::class,
        WebNovelChapterEntity::class,
        ListeningPlaceEntity::class,
        SyncItemEntity::class,
        SyncBookKeyEntity::class,
        ListeningOfferEntity::class,
        ReadRangeEntity::class,
        StoryQuestionEntity::class,
        StoryCheckEntity::class
    ],
    version = 12,
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun bookDao(): BookDao
    abstract fun bookmarkDao(): BookmarkDao
    abstract fun searchDao(): SearchDao
    abstract fun aiRuleDao(): AiRuleDao
    abstract fun aiChapterDao(): AiChapterDao
    abstract fun bookBibleDao(): BookBibleDao

    /** @return DAO các chương truyện web đang chờ gộp vào EPUB. */
    abstract fun webNovelChapterDao(): WebNovelChapterDao

    /** @return DAO chỗ nghe dở của từng sách. */
    abstract fun listeningPlaceDao(): ListeningPlaceDao

    /** @return DAO sổ đồng bộ giữa các máy. */
    abstract fun librarySyncDao(): LibrarySyncDao

    /** @return DAO phần đã đọc, lịch sử hỏi đáp và kết quả soát lỗi. */
    abstract fun storyInsightDao(): StoryInsightDao
}
