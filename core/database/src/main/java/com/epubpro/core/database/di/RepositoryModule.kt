package com.epubpro.core.database.di

import com.epubpro.core.database.repository.AiChapterRepositoryImpl
import com.epubpro.core.database.repository.AiRuleRepositoryImpl
import com.epubpro.core.database.repository.BookRepositoryImpl
import com.epubpro.core.database.repository.BookmarkRepositoryImpl
import com.epubpro.core.database.repository.ListeningPlaceRepositoryImpl
import com.epubpro.core.database.repository.ReadRangeRepositoryImpl
import com.epubpro.core.database.repository.SearchRepositoryImpl
import com.epubpro.core.database.repository.StoryCheckRepositoryImpl
import com.epubpro.core.database.repository.StoryQuestionRepositoryImpl
import com.epubpro.domain.repository.AiChapterRepository
import com.epubpro.domain.repository.AiRuleRepository
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.BookmarkRepository
import com.epubpro.domain.repository.ListeningPlaceRepository
import com.epubpro.domain.repository.ReadRangeRepository
import com.epubpro.domain.repository.SearchRepository
import com.epubpro.domain.repository.StoryCheckRepository
import com.epubpro.domain.repository.StoryQuestionRepository
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {

    @Binds
    @Singleton
    abstract fun bindBookRepository(
        impl: BookRepositoryImpl
    ): BookRepository

    @Binds
    @Singleton
    abstract fun bindBookmarkRepository(
        impl: BookmarkRepositoryImpl
    ): BookmarkRepository

    @Binds
    @Singleton
    abstract fun bindSearchRepository(
        impl: SearchRepositoryImpl
    ): SearchRepository

    @Binds
    @Singleton
    abstract fun bindAiRuleRepository(
        impl: AiRuleRepositoryImpl
    ): AiRuleRepository

    @Binds
    @Singleton
    abstract fun bindAiChapterRepository(
        impl: AiChapterRepositoryImpl
    ): AiChapterRepository

    /**
     * Gắn kho chỗ nghe với bản lưu trong Room.
     *
     * @param impl Bản lưu trong Room.
     * @return Kho dùng chung.
     */
    @Binds
    @Singleton
    abstract fun bindListeningPlaceRepository(
        impl: ListeningPlaceRepositoryImpl
    ): ListeningPlaceRepository

    /**
     * Gắn kho phần đã đọc với bản lưu trong Room.
     *
     * @param impl Bản lưu trong Room.
     * @return Kho dùng chung.
     */
    @Binds
    @Singleton
    abstract fun bindReadRangeRepository(impl: ReadRangeRepositoryImpl): ReadRangeRepository

    /**
     * Gắn kho hỏi đáp với bản lưu trong Room.
     *
     * @param impl Bản lưu trong Room.
     * @return Kho dùng chung.
     */
    @Binds
    @Singleton
    abstract fun bindStoryQuestionRepository(impl: StoryQuestionRepositoryImpl): StoryQuestionRepository

    /**
     * Gắn kho kết quả soát lỗi với bản lưu trong Room.
     *
     * @param impl Bản lưu trong Room.
     * @return Kho dùng chung.
     */
    @Binds
    @Singleton
    abstract fun bindStoryCheckRepository(impl: StoryCheckRepositoryImpl): StoryCheckRepository
}
