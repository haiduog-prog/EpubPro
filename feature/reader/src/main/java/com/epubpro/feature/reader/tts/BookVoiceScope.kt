package com.epubpro.feature.reader.tts

import com.epubpro.core.storage.BookVoiceProfileStore
import com.epubpro.core.storage.TtsPreferencesManager
import com.epubpro.domain.model.BookVoiceProfile
import com.epubpro.domain.model.TtsSettings
import com.epubpro.domain.repository.BookRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * Cho bảng thiết lập giọng biết sách đang mở dùng giọng riêng hay cài đặt chung.
 *
 * @property hasOwnVoice `true` khi sách đang có giọng riêng.
 * @property defaults Cài đặt chung của máy.
 * @property otherBooks Các sách khác có giọng riêng để chép.
 */
data class BookVoiceScope(
    val hasOwnVoice: Boolean = false,
    val defaults: TtsSettings = TtsSettings(),
    val otherBooks: List<BookVoiceSource> = emptyList()
)

/**
 * Một sách có giọng riêng để chép sang sách đang mở.
 *
 * @property title Tên sách.
 * @property profile Giọng riêng của sách đó.
 */
data class BookVoiceSource(val title: String, val profile: BookVoiceProfile)

/**
 * Theo dõi phạm vi giọng đọc của một sách.
 *
 * @param bookId ID sách, hoặc ID của phiên nghe truyện online.
 * @param preferences Cài đặt chung.
 * @param profiles Giọng riêng của các sách.
 * @param books Kho sách, để lấy tên những sách có giọng riêng.
 * @return Phạm vi hiện tại rồi mỗi lần đổi.
 */
internal fun observeBookVoiceScope(
    bookId: String,
    preferences: TtsPreferencesManager,
    profiles: BookVoiceProfileStore,
    books: BookRepository
): Flow<BookVoiceScope> =
    combine(preferences.settingsFlow, profiles.profiles, books.getAllBooks()) { defaults, all, shelf ->
        BookVoiceScope(
            hasOwnVoice = bookId in all,
            defaults = defaults,
            otherBooks = shelf.filter { it.id != bookId }
                .mapNotNull { book -> all[book.id]?.let { BookVoiceSource(book.title, it) } }
        )
    }.distinctUntilChanged()
