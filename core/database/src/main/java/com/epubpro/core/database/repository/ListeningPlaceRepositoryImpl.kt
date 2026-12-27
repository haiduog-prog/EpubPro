package com.epubpro.core.database.repository

import com.epubpro.core.database.dao.ListeningPlaceDao
import com.epubpro.core.database.entity.ListeningPlaceEntity
import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.ListeningPlace
import com.epubpro.domain.repository.ListeningPlaceRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject

/**
 * Lưu chỗ nghe dở trong Room.
 *
 * @param dao Truy cập bảng `listening_places`.
 */
class ListeningPlaceRepositoryImpl @Inject constructor(
    private val dao: ListeningPlaceDao
) : ListeningPlaceRepository {
    override fun observe(bookId: String): Flow<ListeningPlace?> = dao.observe(bookId).map { it?.toDomain() }

    override fun observeAll(): Flow<List<ListeningPlace>> =
        dao.observeAll().map { places -> places.map { it.toDomain() } }

    override suspend fun get(bookId: String): ListeningPlace? = dao.get(bookId)?.toDomain()

    override suspend fun save(place: ListeningPlace) = dao.saveAndTouchBook(ListeningPlaceEntity.fromDomain(place))

    override suspend fun setSleepTimerStart(bookId: String, start: BookPoint?) =
        dao.setTimerStart(bookId, start?.chapterIndex, start?.paragraphIndex, start?.paragraphFraction)

    override suspend fun delete(bookId: String) = dao.delete(bookId)
}
