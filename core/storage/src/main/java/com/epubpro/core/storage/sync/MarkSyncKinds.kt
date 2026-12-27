package com.epubpro.core.storage.sync

import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.model.Highlight
import com.epubpro.domain.repository.BookmarkRepository
import com.google.gson.JsonObject
import com.google.gson.JsonPrimitive
import kotlinx.coroutines.flow.first
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/** Dấu trang; hai dấu trang là một khi cùng chương và cùng vị trí. */
@Singleton
class BookmarkSyncKind @Inject constructor(
    books: SyncBooks,
    private val marks: BookmarkRepository
) : BookItemsSyncKind<Bookmark>(books) {
    override val name: String = "bookmark"

    override suspend fun all(): List<Bookmark> = marks.getAllBookmarks().first()

    override suspend fun ofBook(bookId: String?): List<Bookmark> =
        bookId?.let { marks.getBookmarksForBook(it).first() }.orEmpty()

    override fun bookIdOf(item: Bookmark): String = item.bookId

    override fun chapterOf(item: Bookmark): Int = item.chapterIndex

    override fun identityOf(item: Bookmark): String = item.cfi

    override fun encode(item: Bookmark) = JsonObject().apply {
        addProperty(FIELD_CHAPTER, item.chapterIndex)
        addProperty("title", item.chapterTitle)
        addProperty("place", item.cfi)
        addProperty(FIELD_CREATED, item.createdAt)
    }

    override fun decode(value: JsonObject, bookId: String?, existing: Bookmark?): Bookmark? {
        return Bookmark(
            id = existing?.id ?: UUID.randomUUID().toString(),
            bookId = bookId ?: return null,
            chapterIndex = value.int(FIELD_CHAPTER),
            chapterTitle = value.text("title").orEmpty(),
            cfi = value.text("place") ?: return null,
            createdAt = value.long(FIELD_CREATED)
        )
    }

    override suspend fun save(item: Bookmark) = marks.addBookmark(item)

    override suspend fun delete(item: Bookmark) = marks.deleteBookmark(item.id)
}

/** Đoạn tô màu kèm ghi chú; hai đoạn là một khi cùng nằm một chỗ. Ghi chú bị sửa ở cả hai máy thì giữ cả hai bản. */
@Singleton
class HighlightSyncKind @Inject constructor(
    books: SyncBooks,
    private val marks: BookmarkRepository
) : BookItemsSyncKind<Highlight>(books) {
    override val name: String = "highlight"

    override suspend fun all(): List<Highlight> = marks.getAllHighlights().first()

    override suspend fun ofBook(bookId: String?): List<Highlight> =
        bookId?.let { marks.getHighlightsForBook(it).first() }.orEmpty()

    override fun bookIdOf(item: Highlight): String = item.bookId

    override fun chapterOf(item: Highlight): Int = item.chapterIndex

    override fun identityOf(item: Highlight): String = "${item.startCfi}\n${item.endCfi}"

    override fun encode(item: Highlight) = JsonObject().apply {
        addProperty(FIELD_CHAPTER, item.chapterIndex)
        addProperty("start", item.startCfi)
        addProperty("end", item.endCfi)
        addProperty("text", item.selectedText)
        addProperty("color", item.colorHex)
        item.note?.let { addProperty(FIELD_NOTE, it) }
        addProperty(FIELD_CREATED, item.createdAt)
    }

    override fun decode(value: JsonObject, bookId: String?, existing: Highlight?): Highlight? {
        return Highlight(
            id = existing?.id ?: UUID.randomUUID().toString(),
            bookId = bookId ?: return null,
            chapterIndex = value.int(FIELD_CHAPTER),
            startCfi = value.text("start") ?: return null,
            endCfi = value.text("end") ?: return null,
            selectedText = value.text("text") ?: return null,
            colorHex = value.text("color") ?: return null,
            note = value.text(FIELD_NOTE)?.takeIf { it.isNotBlank() },
            createdAt = value.long(FIELD_CREATED)
        )
    }

    override suspend fun save(item: Highlight) = marks.addHighlight(item)

    override suspend fun delete(item: Highlight) = marks.deleteHighlight(item.id)

    override suspend fun merge(
        itemId: String,
        base: JsonObject?,
        local: JsonObject?,
        remote: JsonObject?,
        deviceName: String
    ): MergeResult {
        val merged = mergeByField(base, local, remote)
        val here = local?.text(FIELD_NOTE)
        val there = remote?.text(FIELD_NOTE)
        val old = base?.text(FIELD_NOTE)
        if (merged !is MergeResult.Merged || here == null || there == null || here == old || there == old) return merged
        val value = merged.value?.deepCopy() ?: return merged
        value.add(FIELD_NOTE, JsonPrimitive(joinNotes(here, there, deviceName)))
        return MergeResult.Merged(value)
    }

    internal companion object {
        private const val FIELD_NOTE = "note"

        /**
         * Nối hai bản ghi chú bị sửa đồng thời, để không bản nào mất.
         *
         * @param here Ghi chú trên máy này.
         * @param there Ghi chú của máy khác.
         * @param deviceName Tên máy khác, rỗng khi không rõ.
         * @return Cả hai bản; bản này đã nằm trong bản kia thì chỉ giữ bản dài hơn.
         */
        fun joinNotes(here: String, there: String, deviceName: String): String = when {
            here in there -> there
            there in here -> here
            else -> "$here\n\n— ${deviceName.ifBlank { "…" }} —\n$there"
        }
    }
}

private const val FIELD_CHAPTER = "chapter"
private const val FIELD_CREATED = "created"
