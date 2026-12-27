package com.epubpro.core.storage.sync

import com.epubpro.core.database.dao.LibrarySyncDao
import com.epubpro.core.storage.WebNovelSourceStore
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.OtherDeviceBook
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Danh sách sách trên kệ của từng máy.
 *
 * Mỗi máy chỉ ghi mục của mình, nên không bao giờ xung đột và xóa sách trên máy này không xóa ở máy kia. Kệ của máy
 * khác không tự thêm vào kệ máy này, chỉ hiện ra để người dùng chọn cuốn cần lấy. File sách không được gửi đi.
 */
@Singleton
class ShelfSyncKind @Inject constructor(
    private val books: SyncBooks,
    private val repository: BookRepository,
    private val webSources: WebNovelSourceStore,
    private val dao: LibrarySyncDao,
    private val device: SyncDevice
) : SyncKind {
    override val name: String = NAME
    override val sendsDeletions: Boolean = true

    override suspend fun read(): LocalItems {
        val values = books.shelf().booksByKey.entries.associate { (key, copies) ->
            val book = copies.first()
            "${device.id}/${SyncBooks.sha256(key)}" to JsonObject().apply {
                addProperty(FIELD_KEY, key)
                addProperty("title", book.title)
                addProperty("author", book.displayAuthor)
                if (SyncBooks.novelIdOf(key) == null) {
                    book.onlineNovelId?.takeIf { it.isNotBlank() }?.let { addProperty("novel", it) }
                }
                webSources.get(book.id)?.let { addProperty("web", it.startUrl) }
            }
        }
        return LocalItems(values) { it.startsWith(device.id) }
    }

    override suspend fun apply(itemId: String, value: JsonObject?, deviceName: String): Boolean = true

    override suspend fun merge(
        itemId: String,
        base: JsonObject?,
        local: JsonObject?,
        remote: JsonObject?,
        deviceName: String
    ): MergeResult = MergeResult.KeepLocal

    /**
     * Theo dõi các sách có ở máy khác mà máy này chưa có.
     *
     * @param ownerId Tài khoản.
     * @return Danh sách xếp theo tên, mỗi cuốn một dòng dù có ở nhiều máy.
     */
    fun observeElsewhere(ownerId: String): Flow<List<OtherDeviceBook>> {
        val mine = repository.getAllBooks().map { shelf -> shelf.map { it.id to it.onlineNovelId } }
            .distinctUntilChanged()
        return combine(dao.observeItems(ownerId, NAME), mine) { rows, _ ->
            val known = books.shelf().booksByKey.keys
            rows.filterNot { it.itemId.startsWith(device.id) }
                .mapNotNull { row ->
                    (row.remoteValue?.let(JsonParser::parseString) as? JsonObject)?.let { row.deviceName to it }
                }
                .groupBy { (_, value) -> value.text(FIELD_KEY).orEmpty() }
                .filterKeys { it.isNotEmpty() && it !in known }
                .map { (key, copies) ->
                    val value = copies.first().second
                    OtherDeviceBook(
                        key = key,
                        title = value.text("title").orEmpty(),
                        author = value.text("author").orEmpty(),
                        deviceNames = copies.map { it.first }.filter { it.isNotBlank() }.distinct(),
                        onlineNovelId = SyncBooks.novelIdOf(key) ?: value.text("novel"),
                        webUrl = value.text("web")?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
                    )
                }
                .sortedBy { it.title.lowercase() }
        }.distinctUntilChanged()
    }

    private companion object {
        const val NAME = "shelf"
        const val FIELD_KEY = "key"
    }
}
