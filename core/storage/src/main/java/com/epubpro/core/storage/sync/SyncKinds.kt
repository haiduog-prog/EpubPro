package com.epubpro.core.storage.sync

import com.epubpro.core.storage.BookVoiceCastStore
import com.epubpro.core.storage.BookVoiceProfileStore
import com.epubpro.core.storage.ConvertDictionaryStore
import com.epubpro.core.storage.ReaderPreferencesManager
import com.epubpro.domain.repository.AiRuleRepository
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.BookmarkRepository
import com.epubpro.domain.repository.ListeningPlaceRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import javax.inject.Inject
import javax.inject.Singleton

/** Mọi loại dữ liệu được đồng bộ và tín hiệu báo chúng vừa đổi trên máy. */
@Singleton
class SyncKinds @Inject constructor(
    val listening: ListeningSyncKind,
    val reading: ReadingPlaceSyncKind,
    val shelf: ShelfSyncKind,
    voices: VoiceProfileSyncKind,
    voiceCasts: VoiceCastSyncKind,
    bookmarkKind: BookmarkSyncKind,
    highlightKind: HighlightSyncKind,
    filterRules: FilterRuleSyncKind,
    aiRuleKind: AiRuleSyncKind,
    heard: ListeningMarksSyncKind,
    names: BookNamesSyncKind,
    settings: ReaderSettingsSyncKind,
    readShare: ReadShareSyncKind,
    readRanges: ReadRangeSyncKind,
    private val sharedReads: SharedReadStore,
    private val places: ListeningPlaceRepository,
    private val profiles: BookVoiceProfileStore,
    private val casts: BookVoiceCastStore,
    private val books: BookRepository,
    private val marks: BookmarkRepository,
    private val aiRules: AiRuleRepository,
    private val preferences: ReaderPreferencesManager,
    private val dictionaries: ConvertDictionaryStore
) {
    /** Theo thứ tự gửi: thứ người dùng cần ngay khi đổi máy đứng trước. */
    val all: List<SyncKind> = listOf(
        listening, reading, voices, voiceCasts, bookmarkKind, highlightKind, filterRules, aiRuleKind, names, settings,
        // Biết sách nào dùng chung rồi mới ghép phần đã đọc của sách đó.
        readShare, readRanges, heard, shelf
    )

    /**
     * Theo dõi thay đổi trên máy. Áp dụng dữ liệu nhận được cũng phát ở đây; sổ đã khớp nên không gửi lại gì.
     *
     * @return Phát mỗi lần có thứ gì đó đổi; `true` khi là chỗ đọc, thứ đổi theo từng trang nên không cần gửi ngay.
     */
    fun changes(): Flow<Boolean> = merge(
        books.getAllReadingProgress().drop(1).map { true },
        otherChanges().map { false }
    )

    /**
     * Theo dõi mọi thay đổi trừ chỗ đọc.
     *
     * @return Phát mỗi lần có thứ gì đó đổi.
     */
    private fun otherChanges(): Flow<Any?> = merge(
        places.observeAll().drop(1),
        profiles.profiles.drop(1),
        casts.changes.drop(1),
        books.getAllBooks().map { shelf -> shelf.map { Triple(it.id, it.title, it.onlineNovelId) } }
            .distinctUntilChanged().drop(1),
        marks.getAllBookmarks().drop(1),
        marks.getAllHighlights().drop(1),
        aiRules.observeAllRules().drop(1),
        preferences.settings.drop(1),
        preferences.filterPreferences.drop(1),
        dictionaries.revision.drop(1),
        sharedReads.changes.drop(1)
    )
}
