package com.epubpro.core.reader.tts

import com.epubpro.core.convert.HtmlConverter
import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.core.storage.ConvertDictionaryStore
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.Bookmark
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/**
 * Sắp các chỗ đã lưu theo thứ tự xuất hiện trong sách.
 *
 * @receiver Dấu trang hoặc đoạn tô màu của một cuốn sách.
 * @param chapterIndex Lấy chương của một chỗ đã lưu.
 * @param locator Lấy vị trí trong chương của một chỗ đã lưu.
 * @return Danh sách đã sắp; chỗ có vị trí sai dạng đứng đầu chương của nó.
 */
fun <T> List<T>.sortedByPlace(chapterIndex: (T) -> Int, locator: (T) -> String): List<T> {
    val positions = associateWith { EpubParagraphPosition.fromLocator(locator(it)) }
    return sortedWith(
        compareBy<T> { chapterIndex(it) }
            .thenBy { positions[it]?.index ?: 0 }
            .thenBy { positions[it]?.fraction ?: 0f }
    )
}

/** Đọc tên chương và câu trích ở các chỗ đã lưu, để nhận ra từng chỗ mà không phải mở sách. */
class SavedPlaceReader @Inject constructor(
    private val engine: EpubEngine,
    private val convertDictionaries: ConvertDictionaryStore
) {
    /**
     * Lấy tên các chương của sách.
     *
     * @param book Sách cần đọc.
     * @return Tên chương theo thứ tự trong sách; rỗng nếu là truyện tranh hoặc không đọc được file.
     */
    suspend fun chapterTitles(book: Book): List<String> = chapters(book).map { it.title }

    /**
     * Trích chữ ở chỗ đặt từng dấu trang, đọc lần lượt từng chương để danh sách hiện dần. Sách đang bật Convert thì trích
     * bản tiếng Việt như lúc đọc.
     *
     * @param book Sách chứa các dấu trang.
     * @param bookmarks Các dấu trang của [book].
     * @return Mỗi lần phát là câu trích theo ID dấu trang của một chương; chương không đọc được thì bị bỏ qua.
     */
    fun excerpts(book: Book, bookmarks: List<Bookmark>): Flow<Map<String, String>> = flow {
        val chapters = chapters(book)
        if (chapters.isEmpty()) return@flow
        val converter = if (convertDictionaries.isConvertEnabled(book.id)) {
            convertDictionaries.createConverter(book.id)
        } else {
            null
        }
        bookmarks.groupBy { it.chapterIndex }.forEach { (chapterIndex, places) ->
            val entryName = chapters.getOrNull(chapterIndex)?.entryName ?: return@forEach
            val html = readOrNull { engine.loadChapterHtml(File(book.filePath), entryName) } ?: return@forEach
            val shownHtml = converter?.let { runCatching { HtmlConverter.convert(html, it) }.getOrNull() } ?: html
            val positions = places.map { EpubParagraphPosition.fromLocator(it.cfi) ?: EpubParagraphPosition(0, 0f) }
            emit(places.map { it.id }.zip(ParagraphTextLocator.excerpts(shownHtml, positions, EXCERPT_MAX_CHARS)).toMap())
        }
    }.flowOn(Dispatchers.Default)

    /** Danh sách chương của EPUB; rỗng nếu là truyện tranh hoặc không đọc được file. */
    private suspend fun chapters(book: Book) =
        if (book.sourceFormat.isComic) {
            emptyList()
        } else {
            readOrNull { engine.extractChapterHeaders(File(book.filePath)) }.orEmpty()
        }

    /**
     * Đọc file sách, coi lỗi là không có dữ liệu vì danh sách chỗ đã lưu vẫn dùng được khi thiếu phần chữ.
     *
     * @param read Thao tác đọc.
     * @return Kết quả, hoặc `null` khi lỗi.
     */
    private suspend fun <T> readOrNull(read: suspend () -> T): T? = try {
        read()
    } catch (error: CancellationException) {
        throw error
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val EXCERPT_MAX_CHARS = 160
    }
}
