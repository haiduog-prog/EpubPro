package com.epubpro.feature.reader

import com.epubpro.core.convert.ChineseTextDetector
import com.epubpro.core.convert.HanVietConverter
import com.epubpro.core.convert.HtmlConverter
import com.epubpro.core.storage.WebNovelContinueMode
import com.epubpro.core.storage.NextWebChapter
import com.epubpro.core.storage.WebNovelNextChapterLoader
import com.epubpro.core.storage.WebNovelPreferencesStore
import com.epubpro.core.storage.WebNovelSitePaceStore
import com.epubpro.core.storage.WebNovelSourceStore
import com.epubpro.core.storage.network.ReadingProgressSyncManager
import com.epubpro.domain.model.ChapterDescriptor
import com.epubpro.domain.model.ChapterNumberNormalizer
import com.epubpro.domain.model.ReadingParagraphAnchor
import com.epubpro.domain.model.ReadingProgressSource
import com.epubpro.domain.model.ReadingProgressSyncPayload
import com.epubpro.domain.model.ReadingProgressSyncTrigger
import com.epubpro.domain.repository.LibrarySyncCoordinator
import com.epubpro.domain.repository.ListeningOffer
import com.epubpro.domain.repository.ListeningPlaceRepository
import com.epubpro.domain.repository.OnlineReadingProgressRepository
import com.epubpro.domain.repository.ReadingProgressSyncCoordinator
import com.epubpro.core.storage.worker.WebNovelDownloadScheduler
import com.epubpro.core.storage.worker.WebNovelDownloadState
import com.epubpro.core.storage.worker.WebNovelDownloadWorker
import com.epubpro.core.designsystem.R
import com.epubpro.core.designsystem.components.VoicePreview
import com.epubpro.core.designsystem.components.VoicePreviewStatus
import com.epubpro.core.designsystem.components.statusOf
import com.epubpro.core.storage.ConvertDictionaryStore
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import android.content.Context
import android.os.SystemClock
import android.content.Intent
import android.util.Log
import android.util.LruCache
import androidx.annotation.StringRes
import androidx.compose.runtime.Stable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.core.ai.AiVietnameseService
import com.epubpro.core.reader.engine.EpubCacheFingerprint
import com.epubpro.core.reader.engine.EpubInternalLinkResolver
import com.epubpro.core.reader.engine.EpubLinkTarget
import com.epubpro.core.reader.engine.EpubChapterHeader
import com.epubpro.core.reader.engine.EpubEngine
import com.epubpro.core.reader.filter.EpubHtmlSanitizer
import com.epubpro.core.reader.filter.SanitizedEpubHtml
import com.epubpro.core.reader.tts.EpubParagraphPosition
import com.epubpro.core.reader.tts.ListeningPageHold
import com.epubpro.core.reader.tts.ParagraphTextLocator
import com.epubpro.core.reader.tts.TtsOpenBookContract
import com.epubpro.core.reader.tts.TtsService
import com.epubpro.core.reader.tts.ReadingSample
import com.epubpro.core.reader.tts.TtsTextParser
import com.epubpro.core.reader.tts.WebParagraphAnchorMap
import com.epubpro.core.reader.tts.WebParagraphAnchorMapper
import com.epubpro.core.reader.tts.sortedByPlace
import com.epubpro.core.reader.tts.TtsWidgetContract
import com.epubpro.core.storage.AiPreferencesManager
import com.epubpro.core.storage.EpubStorageManager
import com.epubpro.core.storage.ReaderPreferencesManager
import com.epubpro.core.storage.ReaderResumeSnapshotStore
import com.epubpro.core.storage.TtsPlaybackSnapshot
import com.epubpro.core.storage.BookVoiceCastStore
import com.epubpro.domain.model.ReadRange
import com.epubpro.domain.model.StoryPassage
import com.epubpro.domain.model.StoryQuestion
import com.epubpro.domain.repository.ReadRangeRepository
import com.epubpro.feature.reader.ask.AskSelection
import com.epubpro.feature.reader.ask.PageReadTracker
import com.epubpro.feature.reader.ask.ShownPage
import com.epubpro.feature.reader.ask.StoryAskFactory
import com.epubpro.feature.reader.ask.alignWithChapters
import com.epubpro.feature.reader.ask.StoryAskSource
import com.epubpro.feature.reader.ask.StoryAskState
import com.epubpro.domain.model.StoryIssue
import com.epubpro.domain.model.StoryIssueStatus
import com.epubpro.domain.repository.StoryCheckRepository
import com.epubpro.feature.reader.check.ParagraphRemap
import com.epubpro.feature.reader.check.StoryCheckBook
import com.epubpro.feature.reader.check.StoryCheckFactory
import com.epubpro.feature.reader.check.StoryCheckState
import com.epubpro.core.storage.BookVoiceProfileStore
import com.epubpro.feature.reader.tts.BookVoiceScope
import com.epubpro.feature.reader.tts.observeBookVoiceScope
import com.epubpro.core.storage.ListeningHistoryStore
import com.epubpro.domain.model.CharacterVoice
import com.epubpro.feature.reader.cast.CastEditor
import com.epubpro.feature.reader.cast.CastNameSource
import com.epubpro.feature.reader.cast.CastSheetState
import com.epubpro.feature.reader.cast.NameCandidate
import com.epubpro.feature.reader.cast.StoryMark
import com.epubpro.feature.reader.cast.StoryNameFinder
import com.epubpro.core.storage.TtsPlaybackSnapshotStore
import com.epubpro.core.storage.TtsPreferencesManager
import com.epubpro.core.storage.TtsWidgetPlaybackStatus
import com.epubpro.core.storage.TtsWidgetState
import com.epubpro.core.storage.TtsWidgetStateStore
import com.epubpro.domain.model.AiRule
import com.epubpro.domain.model.AiRuleAction
import com.epubpro.domain.model.AiRuleScope
import com.epubpro.domain.model.AiSettings
import com.epubpro.domain.model.Book
import com.epubpro.domain.model.BookBibleSource
import com.epubpro.domain.model.BookBibleSourceType
import com.epubpro.domain.model.Bookmark
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.Highlight
import com.epubpro.domain.model.ReaderSettings
import com.epubpro.domain.model.ReadingProgress
import com.epubpro.domain.model.BookPoint
import com.epubpro.domain.model.ListeningMark
import com.epubpro.domain.model.ListeningPlace
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.model.TtsPlayerState
import com.epubpro.domain.model.TtsSettings
import com.epubpro.domain.model.withoutClock
import com.epubpro.domain.model.findReplaceRule
import com.epubpro.domain.model.withEnabledReplaceRule
import com.epubpro.domain.repository.AiRuleRepository
import com.epubpro.domain.repository.BookBibleRepository
import com.epubpro.domain.repository.BookRepository
import com.epubpro.domain.repository.BookSearchIndexer
import com.epubpro.domain.repository.SearchRepository
import com.epubpro.domain.repository.BookmarkRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.UUID
import javax.inject.Inject
import org.jsoup.Jsoup
import kotlin.math.abs
import com.epubpro.core.storage.DismissedSuggestion
import com.epubpro.core.storage.DismissedSuggestionStore
import com.epubpro.feature.reader.recap.AiRecapState
import com.epubpro.feature.reader.recap.RecapChapter
import com.epubpro.feature.reader.suggest.JunkLineFinder
import com.epubpro.feature.reader.suggest.ReadingFinder
import com.epubpro.feature.reader.suggest.SuggestionTab
import com.epubpro.feature.reader.suggest.withReadingRules
import com.epubpro.feature.reader.suggest.SuggestionSheetState
import com.epubpro.feature.reader.suggest.rulesRevivedByEnabling
import com.epubpro.feature.reader.suggest.withJunkRules
import com.epubpro.feature.reader.recap.StoryRecap
import com.epubpro.feature.reader.recap.StoryRecapBuilder
import com.epubpro.feature.reader.recap.StoryRecapState
import com.epubpro.feature.reader.recap.daysAwayForComeBack
import com.epubpro.feature.reader.recap.spokenParts
import com.epubpro.feature.reader.webview.ReaderTextPosition
import com.epubpro.feature.reader.webview.ReaderTextSelection
import com.epubpro.feature.reader.who.CharacterIntroFinder
import com.epubpro.feature.reader.who.CharacterIntroState
import com.epubpro.feature.reader.who.CharacterQuote
import com.epubpro.feature.reader.who.CharacterSearchMode
import com.epubpro.feature.reader.who.StoryNameMatcher

/** Đợi chừng này sau khi mở sách rồi mới soát lỗi ở nền. */
private const val STORY_CHECK_DELAY_MS = 20_000L

/** Tăng khi đổi quy tắc soát, để sách đã soát được soát lại. */
private const val STORY_CHECK_VERSION = 1

/** Số ký tự đầu của đoạn trích dùng để tìm lại chỗ lỗi. */
private const val ISSUE_MATCH_LENGTH = 60

private const val WIDGET_TEXT_MAX_CHARS = 800
private const val SANITIZED_CHAPTER_CACHE_MAX_BYTES = 4 * 1024 * 1024
private const val CONVERT_DETECTION_SAMPLE = 8000

/** Phần nhắc lại lấy thêm tối đa chừng này chương trước chương đang đọc. */

/** Còn từng này chương chưa đọc thì tự tải thêm chương cho truyện lưu từ web. */
private const val AUTO_APPEND_REMAINING_CHAPTERS = 2

/** Thời gian chờ chương vừa lưu từ trình duyệt xuất hiện trong mục lục. */
private const val ADVANCE_GRACE_MS = 4_000L

/** Số chương tải trước với trang hạn chế tốc độ. */
private const val STRICT_SITE_CHAPTERS = 3

/**
 * Quyết định có tự tải thêm chương truyện web không.
 *
 * @param mode Chế độ tải tiếp người dùng chọn.
 * @param chapterIndex Chương đang đọc (0-based).
 * @param chapterCount Số chương hiện có.
 * @return true nếu cần tải.
 */
internal fun shouldAutoLoadWebChapters(mode: WebNovelContinueMode, chapterIndex: Int, chapterCount: Int): Boolean =
    chapterCount > 0 && when (mode) {
        WebNovelContinueMode.MANUAL -> false
        WebNovelContinueMode.NEAR_END -> chapterIndex >= chapterCount - AUTO_APPEND_REMAINING_CHAPTERS
        WebNovelContinueMode.ALL -> true
    }

/**
 * Giá trị `totalPagesInChapter` khi chương vừa commit trong DOM nhưng JS chưa đo xong số trang.
 * UI không hiển thị "Trang x / y" và tiến độ chỉ tính đến đầu chương trong trạng thái này.
 */
internal const val UNKNOWN_TOTAL_PAGES = 0

/** Đọc cách chỗ nhảy tới từ chừng này chương trở lên thì không mời quay về chỗ cũ nữa. */
private const val RETURN_POINT_CHAPTER_DISTANCE = 2

enum class ReaderContentVersion {
    ORIGINAL,
    AI
}

/**
 * Gợi ý chuyển chương khi phát hiện tiến độ mới hơn từ backend/thiết bị khác (`GET /api/v1/reader/me/state`).
 *
 * @property chapterNumber Số chương 1-based mới hơn trên server.
 * @property targetEpubChapterIndex Chỉ số chương 0-based tương ứng trong file EPUB hiện tại.
 * @property paragraphAnchor Mốc đoạn web trong chương đích (nếu server có) để mở đúng đoạn sau khi chuyển.
 * @property locator Vị trí trong chương đích của sách riêng, nhận từ máy khác; `null` với truyện trên server.
 */
data class RemoteReadingProgressPrompt(
    val chapterNumber: Int,
    val targetEpubChapterIndex: Int,
    val paragraphAnchor: ReadingParagraphAnchor? = null,
    val locator: String? = null
)

/**
 * Mở sách thất bại vì một lý do app biết rõ và nói được cho người đọc.
 *
 * @property messageRes Câu hiển thị trên màn lỗi của Reader.
 */
private class ReaderLoadException(
    @StringRes val messageRes: Int
) : Exception()

data class ReaderUiState(
    val book: Book? = null,
    val chapters: List<EpubChapterHeader> = emptyList(),
    val currentChapterIndex: Int = 0,
    val currentChapterHtml: String = "",
    val sanitizedCurrentChapterHtml: SanitizedEpubHtml? = null,
    val previousChapterHtml: String? = null,
    val nextChapterHtml: String? = null,
    val sanitizedPreviousChapterHtml: SanitizedEpubHtml? = null,
    val sanitizedNextChapterHtml: SanitizedEpubHtml? = null,
    val currentPageInChapter: Int = 1,
    val initialPageRequest: Int = 1,
    val totalPagesInChapter: Int = 1,
    val firstVisibleParagraphIndex: Int = 0,
    /** Phần của [firstVisibleParagraphIndex] đã nằm ở các trang trước trang đang xem (`0f..1f`). */
    val firstVisibleParagraphFraction: Float = 0f,
    val currentCfi: String = "",
    val chapterReloadToken: Int = 0,
    val settings: ReaderSettings = ReaderSettings(),
    val showControls: Boolean = true,
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val isTtsSpeaking: Boolean = false,
    val showTtsSetupBottomSheet: Boolean = false,
    val showTtsPlayerScreen: Boolean = false,
    /** Các chỗ đã nghe tới, mới nhất trước; `null` khi bảng lịch sử nghe đang đóng. */
    val listeningHistory: List<ListeningMark>? = null,
    /** Bảng "Giọng nhân vật"; `null` khi không mở. */
    val castSheet: CastSheetState? = null,
    val ttsSettings: TtsSettings = TtsSettings(),
    val ttsPlayerState: TtsPlayerState = TtsPlayerState.Idle,
    val showAiBottomSheet: Boolean = false,
    val aiSettings: AiSettings = AiSettings(),
    val aiRules: List<AiRule> = emptyList(),
    val aiChapterHtml: String? = null,
    val contentVersion: ReaderContentVersion = ReaderContentVersion.ORIGINAL,
    val aiCreatedWithOldConfiguration: Boolean = false,
    val isAiProcessing: Boolean = false,
    val aiCompletedParts: Int = 0,
    val aiTotalParts: Int = 0,
    val aiError: String? = null,
    val isTestingAiConnection: Boolean = false,
    val aiConnectionMessage: String? = null,
    val filterPreferences: ContentFilterPreferences = ContentFilterPreferences(),
    val replaceTextPattern: String? = null,
    val convertEnabled: Boolean = false,
    val convertedChapterHtml: String? = null,
    val sanitizedConvertedChapterHtml: SanitizedEpubHtml? = null,
    val showConvertSheet: Boolean = false,
    val convertNames: List<Pair<String, String>> = emptyList(),
    val convertHasDictionary: Boolean = false,
    val convertSuggested: Boolean = false,
    @androidx.annotation.StringRes val convertMessageRes: Int? = null,
    @androidx.annotation.StringRes val bookmarkMessageRes: Int? = null,
    val isWebNovel: Boolean = false,
    val isAppendingChapters: Boolean = false,
    @androidx.annotation.StringRes val webNovelMessageRes: Int? = null,
    val webNovelMessageArg: Int = 0,
    val webNovelFailedUrl: String? = null,
    val isLoadingNextWebChapter: Boolean = false,
    val webVerifyUrl: String? = null,
    val remoteSyncPrompt: RemoteReadingProgressPrompt? = null,
    val returnPoint: ReaderReturnPoint? = null,
    val bookHighlights: List<Highlight> = emptyList(),
    val bookBookmarks: List<Bookmark> = emptyList(),
    val bookmarkExcerpts: Map<String, String> = emptyMap(),
    val openedHighlightId: String? = null,
    /** Số ngày đã nghỉ khi quay lại sách; `null` thì không hiện thẻ nhắc. */
    val daysSinceLastRead: Int? = null,
    /** Chỗ nghe dở xa chỗ đang đọc, mời chuyển tới lúc vừa mở sách; `null` thì không hiện thẻ. */
    val listeningOffer: ListeningPlace? = null,
    /** Bảng "Trước đó có gì?"; `null` khi đang đóng. */
    val storyRecap: StoryRecapState? = null,
    val isRecapSpeaking: Boolean = false,
    /** Bảng "Người này là ai?"; `null` khi đang đóng. */
    val characterIntro: CharacterIntroState? = null,
    /** Bảng "Gợi ý cho sách này"; `null` khi đang đóng. */
    val suggestionSheet: SuggestionSheetState? = null
) {
    /** Đoạn đã tô mà người đọc vừa chạm vào để xem hoặc sửa ghi chú; `null` khi không mở đoạn nào. */
    val openedHighlight: Highlight?
        get() = openedHighlightId?.let { id -> bookHighlights.firstOrNull { it.id == id } }

    /**
     * Chỗ để quay về sau khi nhảy bằng mục lục hoặc tìm kiếm. Đọc tiếp qua vài chương ở chỗ mới thì coi như
     * đã chuyển hẳn sang đó, không mời quay về nữa.
     */
    val activeReturnPoint: ReaderReturnPoint?
        get() = returnPoint?.takeIf {
            abs(currentChapterIndex - it.jumpTargetChapterIndex) < RETURN_POINT_CHAPTER_DISTANCE
        }

    /** true khi đang hiển thị bản Convert Hán-Việt của chương hiện tại. */
    val isShowingConverted: Boolean
        get() = contentVersion == ReaderContentVersion.ORIGINAL && convertEnabled && convertedChapterHtml != null

    /** true khi HTML hiển thị trùng bản gốc, nên được dùng bản đã sanitize sẵn trong cache. */
    val usesOriginalHtml: Boolean
        get() = contentVersion == ReaderContentVersion.ORIGINAL && !isShowingConverted

    /**
     * HTML đã sanitize khớp đúng bản đang hiển thị. Bản Convert cũng phải có bản sanitize sẵn để key
     * commit chương kề trong WebView trùng với key nạp chương mới, tránh reload trang.
     */
    val preSanitizedDisplayedHtml: SanitizedEpubHtml?
        get() = when {
            usesOriginalHtml -> sanitizedCurrentChapterHtml
            isShowingConverted -> sanitizedConvertedChapterHtml
            else -> null
        }

    val displayedChapterHtml: String
        get() = when {
            contentVersion == ReaderContentVersion.AI -> aiChapterHtml ?: currentChapterHtml
            isShowingConverted -> convertedChapterHtml ?: currentChapterHtml
            else -> currentChapterHtml
        }
}

/**
 * Tính state ngay khi WebView đã thay DOM sang chương kề (không reload): đổi chỉ số chương, xoay HTML của
 * chương vừa rời thành preview chiều ngược lại, đánh dấu số trang chưa đo. Hàm thuần để kiểm thử.
 *
 * Preview dùng đúng dạng HTML mà chương vừa rời sẽ hiển thị khi được nạp lại (gốc hoặc Convert, không
 * phải AI) để key commit trong WebView khớp key nạp chương, tránh reload.
 *
 * @param state State hiện tại của reader.
 * @param direction Hướng chuyển: dương là chương sau, âm là chương trước.
 * @param leavingHtmlIsCurrent `false` khi lần nạp chương trước chưa xong, tức `currentChapterHtml` chưa
 *        phải HTML của chương đang rời; khi đó không xoay preview mà để trống để JS dùng đường fallback.
 * @return State mới, hoặc `null` nếu [direction] bằng 0 hoặc chương đích nằm ngoài danh sách.
 */
internal fun commitAdjacentChapterState(
    state: ReaderUiState,
    direction: Int,
    leavingHtmlIsCurrent: Boolean
): ReaderUiState? {
    if (direction == 0) return null
    val forward = direction > 0
    val targetIndex = state.currentChapterIndex + if (forward) 1 else -1
    if (targetIndex !in state.chapters.indices) return null

    val leavingIsConverted = state.convertEnabled && state.convertedChapterHtml != null
    val leavingHtml = when {
        !leavingHtmlIsCurrent -> null
        leavingIsConverted -> state.convertedChapterHtml
        else -> state.currentChapterHtml
    }
    val leavingSanitized = when {
        !leavingHtmlIsCurrent -> null
        leavingIsConverted -> state.sanitizedConvertedChapterHtml
        else -> state.sanitizedCurrentChapterHtml
    }

    return state.copy(
        currentChapterIndex = targetIndex,
        previousChapterHtml = if (forward) leavingHtml else null,
        sanitizedPreviousChapterHtml = if (forward) leavingSanitized else null,
        nextChapterHtml = if (forward) null else leavingHtml,
        sanitizedNextChapterHtml = if (forward) null else leavingSanitized,
        currentPageInChapter = 1,
        initialPageRequest = if (forward) 1 else Int.MAX_VALUE,
        totalPagesInChapter = UNKNOWN_TOTAL_PAGES,
        firstVisibleParagraphIndex = 0,
        firstVisibleParagraphFraction = 0f,
        currentCfi = ""
    )
}

/**
 * Giữ lại vị trí trang và preview chương kề khi HTML của chương đã commit trong DOM vừa nạp xong ở nền.
 * JS là nguồn sự thật cho vị trí lúc này; nếu ghi đè, nhãn trang quay về 1/1 và preview trong JS bị
 * xóa trắng. Hàm thuần để kiểm thử.
 *
 * @param loaded State sau khi áp HTML mới (đã đặt lại các trường vị trí theo luồng nạp chương thường).
 * @param latest State mới nhất trước khi áp, chứa vị trí JS đã báo và preview đã xoay vòng.
 * @return [loaded] với 5 trường vị trí và 4 trường preview lấy từ [latest].
 */
internal fun keepCommittedChapterPosition(loaded: ReaderUiState, latest: ReaderUiState): ReaderUiState =
    loaded.copy(
        previousChapterHtml = latest.previousChapterHtml,
        nextChapterHtml = latest.nextChapterHtml,
        sanitizedPreviousChapterHtml = latest.sanitizedPreviousChapterHtml,
        sanitizedNextChapterHtml = latest.sanitizedNextChapterHtml,
        currentPageInChapter = latest.currentPageInChapter,
        initialPageRequest = latest.initialPageRequest,
        totalPagesInChapter = latest.totalPagesInChapter,
        firstVisibleParagraphIndex = latest.firstVisibleParagraphIndex,
        firstVisibleParagraphFraction = latest.firstVisibleParagraphFraction,
        currentCfi = latest.currentCfi
    )

/**
 * Lấy chapter override hợp lệ từ navigation request, độc lập với việc có mở màn hình TTS hay không.
 *
 * @param chapterIndex Chỉ số chapter nhận từ navigation, có thể là null hoặc giá trị sentinel âm.
 * @return Chỉ số chapter không âm nếu hợp lệ; ngược lại trả về null.
 */
internal fun resolveRequestedChapterIndex(chapterIndex: Int?): Int? =
    chapterIndex?.takeIf { it >= 0 }

/**
 * Tính tỷ lệ tiến độ đọc dựa trên chapter hiện tại và trang hiện tại trong chapter.
 *
 * @param state Trạng thái reader chứa chapter, trang hiện tại và tổng số trang.
 * @return Tiến độ trong khoảng từ 0.0 đến 1.0; trang cuối của sách trả về 1.0. Khi tổng số trang
 *         chưa đo ([UNKNOWN_TOTAL_PAGES]) chỉ tính đến đầu chương, không bao giờ coi là đọc xong.
 */
internal fun calculateReaderProgress(state: ReaderUiState): Float {
    if (state.chapters.isEmpty()) return 0f

    val totalChapters = state.chapters.size
    val currentChapter = state.currentChapterIndex.coerceIn(0, totalChapters - 1)
    if (state.totalPagesInChapter <= UNKNOWN_TOTAL_PAGES) {
        return (currentChapter / totalChapters.toFloat()).coerceIn(0f, 1f)
    }
    val totalPages = state.totalPagesInChapter.coerceAtLeast(1)
    val currentPage = state.currentPageInChapter.coerceIn(1, totalPages)
    val pageProgress = if (totalPages == 1) {
        if (currentChapter == totalChapters - 1 && currentPage == 1) 1f else 0f
    } else {
        (currentPage - 1).toFloat() / (totalPages - 1)
    }
    return ((currentChapter + pageProgress) / totalChapters.toFloat())
        .coerceIn(0f, 1f)
}

/**
 * Kiểm tra trạng thái reader hiện tại đã đủ thông tin tin cậy để ghi tiến độ đọc xuống DB hay chưa.
 *
 * Khi tổng số trang của chương chưa đo xong ([UNKNOWN_TOTAL_PAGES]), dù lật ngang hay cuộn dọc:
 * - Lần lưu định kỳ (`isFlush = false`) luôn chờ JS báo số trang thật rồi mới ghi, tránh ghi tạm `pageIndex = 1`
 *   khi vừa lùi về trang cuối chương trước.
 * - Lần lưu khẩn khi thoát màn đọc (`isFlush = true`) vẫn cho phép ghi nếu đang mở từ trang đầu chương
 *   (`initialPageRequest <= 1`) để giữ được chương vừa chuyển tới, nhưng bỏ qua nếu đang chờ mở ở trang cuối
 *   (`initialPageRequest > 1`) để không ghi đè thành trang 1 hoặc giá trị sentinel `Int.MAX_VALUE`.
 *
 * @param state Trạng thái UI hiện tại của màn đọc sách.
 * @param isFlush `true` khi ghi ngay lúc reader đi vào nền/dispose, `false` khi lưu định kỳ có debounce.
 * @return `true` nếu an toàn để lưu tiến độ; `false` nếu cần bỏ qua.
 */
internal fun shouldPersistReadingProgress(state: ReaderUiState, isFlush: Boolean = false): Boolean {
    if (state.isLoading || state.chapters.isEmpty()) return false
    if (state.totalPagesInChapter <= UNKNOWN_TOTAL_PAGES) {
        return isFlush && state.initialPageRequest <= 1
    }
    return true
}

/**
 * Bật bộ lọc và thêm selection dưới dạng rule literal, đồng thời tái sử dụng rule trùng đã có.
 *
 * @param selectedText Văn bản người dùng chọn trong màn đọc.
 * @return Cấu hình bộ lọc mới; giữ nguyên cấu hình nếu selection rỗng.
 */
internal fun ContentFilterPreferences.withEnabledLiteralRule(
    selectedText: String
): ContentFilterPreferences = withEnabledReplaceRule(pattern = selectedText, replacement = "", isRegex = false)

private data class ChapterHtmlBundle(
    val current: String,
    val previous: String?,
    val next: String?
)

// @Stable: mọi thứ công khai đổi được đều là StateFlow. Nhờ vậy Compose giữ lại các lambda gọi ViewModel này, và
// trang đọc cùng các thanh không vẽ lại mỗi khi một phần khác của màn đổi.
@Stable
@HiltViewModel
class ReaderViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val bookRepository: BookRepository,
    private val bookmarkRepository: BookmarkRepository,
    private val storageManager: EpubStorageManager,
    private val epubEngine: EpubEngine,
    private val preferencesManager: ReaderPreferencesManager,
    private val ttsPreferencesManager: TtsPreferencesManager,
    private val aiPreferencesManager: AiPreferencesManager,
    private val aiVietnameseService: AiVietnameseService,
    private val aiRuleRepository: AiRuleRepository,
    private val savedStateHandle: SavedStateHandle,
    private val widgetStateStore: TtsWidgetStateStore,
    private val playbackSnapshotStore: TtsPlaybackSnapshotStore,
    private val listeningHistoryStore: ListeningHistoryStore,
    private val listeningPlaces: ListeningPlaceRepository,
    private val librarySync: LibrarySyncCoordinator,
    private val voiceCastStore: BookVoiceCastStore,
    private val voiceProfiles: BookVoiceProfileStore,
    private val dismissedSuggestionStore: DismissedSuggestionStore,
    private val resumeSnapshotStore: ReaderResumeSnapshotStore,
    private val bookBibleRepository: BookBibleRepository,
    private val convertStore: ConvertDictionaryStore,
    private val webNovelSourceStore: WebNovelSourceStore,
    private val webNovelScheduler: WebNovelDownloadScheduler,
    private val webNovelPreferences: WebNovelPreferencesStore,
    private val webNextChapterLoader: WebNovelNextChapterLoader,
    private val webPaceStore: WebNovelSitePaceStore,
    private val readingProgressSyncCoordinator: ReadingProgressSyncCoordinator,
    private val onlineReadingProgressRepository: OnlineReadingProgressRepository,
    private val searchRepository: SearchRepository,
    private val searchIndexer: BookSearchIndexer,
    private val readRanges: ReadRangeRepository,
    storyAskFactory: StoryAskFactory,
    storyCheckFactory: StoryCheckFactory,
    storyChecks: StoryCheckRepository
) : ViewModel() {

    val bookId: String = checkNotNull(savedStateHandle["bookId"])
    private val requestedChapterIndex: Int? = resolveRequestedChapterIndex(
        savedStateHandle.get<Int>(TtsOpenBookContract.NAV_ARGUMENT_CHAPTER_INDEX)
    )
    private var bookFile: File? = null
    private var chapterLoadJob: Job? = null
    private var adjacentPreloadJob: Job? = null
    private var chapterPrefetchJob: Job? = null
    private var aiProcessingJob: Job? = null
    private var progressSaveJob: Job? = null
    private var widgetProjectionJob: Job? = null
    private var resumeSnapshotJob: Job? = null
    private var progressSaveVersion: Long = 0L
    private var lastSyncedChapterIndex: Int? = null
    /**
     * Đang kiểm tra (hoặc đang hỏi người dùng về) tiến độ mới hơn trên server lúc mở sách: chỉ lưu Room,
     * chưa đẩy lên server, để vị trí đầu sách/vị trí cũ không ghi đè tiến độ mới hơn từ web.
     */
    @Volatile
    private var holdRemoteSync = false
    /**
     * Vị trí của lần gần nhất đã lưu và đẩy lên server. Lưu lại đúng vị trí này (ví dụ app vào nền khi người đọc
     * chưa lật trang) sẽ đóng dấu thời gian mới cho vị trí cũ và đè tiến độ mới hơn đọc ở thiết bị khác, nên bỏ qua.
     */
    @Volatile
    private var lastPushedPosition: PushedReaderPosition? = null

    /**
     * Đang mở tới mốc đọc lấy từ server (web/thiết bị khác). Trang app dừng thường bắt đầu sớm hơn mốc đó,
     * nên vị trí báo về lần đầu sau khi mở không được đẩy ngược lên đè mốc chính xác của server;
     * chỉ đẩy khi người đọc tự lật trang.
     */
    @Volatile
    private var adoptingRemotePosition = false
    private var chapterNavigationGeneration: Int = 0
    /** Chương đích của lần nạp chương gần nhất, chỉ có nghĩa khi [chapterLoadJob] còn chạy. */
    private var pendingChapterIndex: Int? = null
    private var cachedTtsChunks: Pair<String, List<TtsChunk>>? = null

    private var recapJob: Job? = null
    private var aiRecapJob: Job? = null
    /** Tóm tắt AI gần nhất kèm model và chữ đã gửi; mở lại bảng ở cùng chỗ thì không gọi lại để khỏi tốn hạn mức. */
    private var lastAiRecap: Pair<Pair<String, String>, List<String>>? = null
    private var characterIntroJob: Job? = null
    private var suggestionJob: Job? = null
    /** Số thứ tự lần nghe phần nhắc lại, để lời gọi lại của lần cũ không đổi nút của lần mới. */
    private var recapSpeechGeneration = 0
    private var castScanJob: Job? = null
    private var castWatchJob: Job? = null
    private var castEditJob: Job? = null
    private var castPreviewGeneration = 0
    private var suggestionPreviewGeneration = 0
    private var isComeBackChecked = false

    /** Không cho trang do giọng đọc lật ghi đè chỗ đang đọc. Vị trí tính bằng chương và mốc đoạn đầu trang. */
    private val listeningPageHold = ListeningPageHold<Pair<Int, String>>(SystemClock::elapsedRealtime)

    /** Điểm người đọc chọn để nghe, giữ lại trong lúc họ thiết lập giọng đọc lần đầu. */
    private var pendingListenPosition: ReaderTextPosition? = null
    /** Bảng ánh xạ đoạn EPUB ↔ mốc đoạn web của HTML chương đang hiển thị (khóa là HTML). */
    @Volatile
    private var cachedWebAnchorMap: Pair<String, WebParagraphAnchorMap>? = null
    /** Job dựng bảng ánh xạ ở nền; chỉ đọc/ghi trên main thread. */
    private var webAnchorMapJob: Job? = null
    private var webAnchorMapJobHtml: String? = null
    /** Mốc đoạn web cần áp dụng khi chương [PendingRemoteAnchor.epubChapterIndex] nạp xong. */
    private var pendingRemoteAnchor: PendingRemoteAnchor? = null
    /** Chỗ cần mở trong chương sắp nạp, đặt khi nhảy từ tìm kiếm hoặc quay về chỗ vừa đọc. */
    private var pendingOpenTarget: PendingOpenTarget? = null

    private val sanitizedChapterCache = object : LruCache<String, SanitizedEpubHtml>(
        SANITIZED_CHAPTER_CACHE_MAX_BYTES
    ) {
        override fun sizeOf(key: String, value: SanitizedEpubHtml): Int {
            return (value.rawHtml.length * 2).coerceAtLeast(1)
        }
    }

    private val _uiState = MutableStateFlow(
        ReaderUiState(
            settings = preferencesManager.getSettings(),
            filterPreferences = preferencesManager.getFilterPreferences().forDisplay(),
            showTtsPlayerScreen = savedStateHandle.get<Boolean>(STATE_SHOW_TTS_PLAYER) == true
        )
    )
    val uiState: StateFlow<ReaderUiState> = _uiState.asStateFlow()

    /** Sách đang dùng giọng riêng hay cài đặt chung, cho bảng thiết lập giọng. */
    val voiceScope: StateFlow<BookVoiceScope?> =
        observeBookVoiceScope(bookId, ttsPreferencesManager, voiceProfiles, bookRepository)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(LISTENING_PLACE_STOP_TIMEOUT_MS), null)

    private val storyAskController = storyAskFactory.create(viewModelScope, bookId, ::storyAskSource)

    /** Bảng "Hỏi về truyện", `null` khi đang đóng; để riêng khỏi [uiState] vì chỉ bảng đó cần tới. */
    val storyAsk: StateFlow<StoryAskState?> = storyAskController.state

    private val storyCheckController = storyCheckFactory.create(
        viewModelScope, bookId, ::storyCheckBook, ::chapterParagraphs, ::onChapterReplaced
    )

    /** Bảng "Soát lỗi truyện", `null` khi đang đóng. */
    val storyCheck: StateFlow<StoryCheckState?> = storyCheckController.state

    /** Số chỗ có vẻ lỗi chưa bỏ qua và chưa báo, để hiện trong menu. */
    val storyIssueCount: StateFlow<Int> = storyChecks.observe(bookId)
        .map { check -> check?.issues.orEmpty().count { it.status == StoryIssueStatus.NEW } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(LISTENING_PLACE_STOP_TIMEOUT_MS), 0)

    private val readingPace = ReadingPaceTracker(preferencesManager.readingPace)
    private val _minutesLeftInChapter = MutableStateFlow<Int?>(null)

    /** Số phút ước lượng để đọc hết chương, `null` khi chưa tính được hoặc đang nghe. */
    val minutesLeftInChapter: StateFlow<Int?> = _minutesLeftInChapter.asStateFlow()

    private val _autoScroll = MutableStateFlow(AutoScrollState())

    /** Trạng thái tự cuộn, để riêng khỏi [uiState] vì chỉ trang đọc và thanh tự cuộn cần tới. */
    val autoScroll: StateFlow<AutoScrollState> = _autoScroll.asStateFlow()

    /** Chỗ nghe dở đã lưu của sách, để riêng khỏi [uiState] vì chỉ màn nghe cần tới. */
    val listeningPlace: StateFlow<ListeningPlace?> = listeningPlaces.observe(bookId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(LISTENING_PLACE_STOP_TIMEOUT_MS), null)

    /** Chỗ nghe trên máy khác đang chờ chọn, vì máy này đang nghe hoặc cũng vừa nghe tới chỗ khác. */
    val otherDeviceOffer: StateFlow<ListeningOffer?> = librarySync.observeOffer(bookId)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(LISTENING_PLACE_STOP_TIMEOUT_MS), null)

    /** Bộ convert đã nạp cho sách này; null khi chưa dùng hoặc từ điển vừa thay đổi. */
    private var hanVietConverter: HanVietConverter? = null

    private var appendJob: Job? = null
    private var nextWebChapterJob: Job? = null

    /** Người đọc đang chờ chương kế: sang chương ngay khi sách có thêm chương (ví dụ vừa lưu từ trình duyệt). */
    private var advanceWhenAvailable = false

    /** Số chương tại lần tự tải thêm gần nhất, để mỗi mốc chỉ tự tải một lần. */
    private var autoAppendChapterCount = -1

    init {
        _uiState.update {
            it.copy(
                convertEnabled = convertStore.isConvertEnabled(bookId),
                convertHasDictionary = convertStore.hasBaseDictionary(),
                isWebNovel = webNovelSourceStore.get(bookId) != null
            )
        }
        viewModelScope.launch {
            // Người dùng vừa bật Book Bible cho sách (từ màn Book Bible mở trên Reader): gửi luôn chương đang
            // đọc thay vì đợi tới lần chuyển chương sau. Bỏ giá trị đầu tiên vì đó là trạng thái sẵn có.
            bookBibleRepository.observeSubmissionEnabled(BookBibleSource(BookBibleSourceType.LOCAL_EPUB, bookId))
                .distinctUntilChanged()
                .drop(1)
                .collect { enabled ->
                    val state = _uiState.value
                    val book = state.book ?: return@collect
                    if (!enabled || state.currentChapterHtml.isBlank()) return@collect
                    enqueueBookBibleChapter(
                        book = book,
                        chapterIndex = state.currentChapterIndex,
                        chapterTitle = state.chapters.getOrNull(state.currentChapterIndex)?.title
                            ?: context.getString(R.string.reader_chapter_number_format, state.currentChapterIndex + 1),
                        originalHtml = state.currentChapterHtml
                    )
                }
        }
        viewModelScope.launch { trackReadingPace() }
        viewModelScope.launch { trackReadPages() }
        viewModelScope.launch {
            // Sách mới nhập hoặc vừa thêm chương thì soát lỗi ở nền, đợi một lúc để không giành máy lúc vừa mở sách.
            _uiState.map { state -> state.book?.filePath to state.chapters.size }.distinctUntilChanged()
                .collectLatest { (path, count) ->
                    if (path == null || count == 0) return@collectLatest
                    delay(STORY_CHECK_DELAY_MS)
                    storyCheckController.scanIfChanged()
                }
        }
        viewModelScope.launch {
            // Truyện lưu từ web: tự tải thêm chương ở nền theo chế độ người dùng chọn trong cài đặt.
            combine(
                _uiState.map { it.currentChapterIndex to it.chapters.size }.distinctUntilChanged(),
                webNovelPreferences.preferences.map { it.mode }.distinctUntilChanged()
            ) { (index, size), mode -> Triple(index, size, mode) }
                .collect { (index, size, mode) ->
                    if (shouldAutoLoadWebChapters(mode, index, size)) loadMoreWebChapters(auto = true)
                }
        }
        viewModelScope.launch {
            combine(bookRepository.getAllBooks(), _uiState.map { it.book?.filePath }.distinctUntilChanged()) { books, path -> books to path }
                .collect { (books, currentPath) ->
                val updated = books.firstOrNull { it.id == bookId } ?: return@collect
                if (webNovelSourceStore.get(bookId) == null) return@collect
                withContext(Dispatchers.IO) { webNovelSourceStore.reconcileReplacement(bookId, updated.filePath) }
                if (currentPath != null && currentPath != updated.filePath) {
                    refreshAppendedChapters()
                    advanceIfRequested()
                }
            }
        }
        viewModelScope.launch {
            // Từ điển hoặc Name thay đổi: convert lại chương hiện tại, giữ nguyên trang đang đọc.
            convertStore.revision.drop(1).collect {
                hanVietConverter = null
                _uiState.update { it.copy(convertHasDictionary = convertStore.hasBaseDictionary()) }
                refreshConvertedChapter()
            }
        }

        viewModelScope.launch {
            bookmarkRepository.getHighlightsForBook(bookId).collect { highlights ->
                _uiState.update { it.copy(bookHighlights = highlights.sortedByPlace(Highlight::chapterIndex, Highlight::startCfi)) }
            }
        }

        viewModelScope.launch {
            bookmarkRepository.getBookmarksForBook(bookId).collect { bookmarks ->
                _uiState.update { it.copy(bookBookmarks = bookmarks.sortedByPlace(Bookmark::chapterIndex, Bookmark::cfi)) }
            }
        }

        viewModelScope.launch {
            preferencesManager.settings.collect { settings ->
                _uiState.update { it.copy(settings = settings) }
            }
        }

        viewModelScope.launch {
            // Quy tắc chỉ đổi cách phát âm không đụng tới trang, nên không làm trang phải nạp lại.
            preferencesManager.filterPreferences.collect { filterPrefs ->
                _uiState.update { it.copy(filterPreferences = filterPrefs.forDisplay()) }
            }
        }

        viewModelScope.launch {
            voiceProfiles.observeSettings(bookId).collect { settings ->
                _uiState.update { it.copy(ttsSettings = settings) }
            }
        }

        viewModelScope.launch {
            TtsService.playerState.collect { state ->
                when (state) {
                    is TtsPlayerState.Preparing -> listeningPageHold.onSpeakingChanged(state.bookId == bookId)
                    is TtsPlayerState.Playing -> listeningPageHold.onSpeakingChanged(state.bookId == bookId)
                    // Đang nạp chương kế, chưa biết của sách nào: giữ nguyên.
                    is TtsPlayerState.Loading -> Unit
                    else -> listeningPageHold.onSpeakingChanged(false)
                }
                val stateToEmit = when (state) {
                    is TtsPlayerState.Preparing -> if (state.bookId == bookId) state else TtsPlayerState.Idle
                    is TtsPlayerState.Playing -> if (state.bookId == bookId) state else TtsPlayerState.Idle
                    is TtsPlayerState.Paused -> if (state.bookId == bookId) state else TtsPlayerState.Idle
                    is TtsPlayerState.Completed -> if (state.bookId == bookId) state else TtsPlayerState.Idle
                    is TtsPlayerState.Error -> if (state.bookId == bookId) state else TtsPlayerState.Idle
                    else -> state
                }

                if (stateToEmit is TtsPlayerState.Completed) {
                    _uiState.update {
                        it.copy(
                            ttsPlayerState = TtsPlayerState.Idle,
                            isTtsSpeaking = false
                        )
                    }
                    ttsPreferencesManager.saveLastTtsChunkIndex(
                        bookId,
                        stateToEmit.chapterIndex,
                        0
                    )
                } else {
                    val playbackChapterIndex = when (stateToEmit) {
                        is TtsPlayerState.Preparing -> stateToEmit.chapterIndex
                        is TtsPlayerState.Playing -> stateToEmit.chapterIndex
                        is TtsPlayerState.Paused -> stateToEmit.chapterIndex
                        else -> null
                    }
                    val currentPlaybackChunk = when (stateToEmit) {
                        is TtsPlayerState.Preparing -> stateToEmit.currentChunk
                        is TtsPlayerState.Playing -> stateToEmit.currentChunk
                        is TtsPlayerState.Paused -> stateToEmit.currentChunk
                        else -> null
                    }
                    if (playbackChapterIndex != null &&
                        playbackChapterIndex != _uiState.value.currentChapterIndex &&
                        playbackChapterIndex in _uiState.value.chapters.indices
                    ) {
                        onChapterSelected(playbackChapterIndex)
                    }
                    if (playbackChapterIndex != null && currentPlaybackChunk != null) {
                        ttsPreferencesManager.saveLastTtsChunkIndex(
                            bookId,
                            playbackChapterIndex,
                            currentPlaybackChunk.paragraphIndex
                        )
                    }

                    val isSpeaking = stateToEmit is TtsPlayerState.Playing || stateToEmit is TtsPlayerState.Preparing
                    // Giọng đọc tự lật trang theo câu, không thể cùng lúc với tự cuộn.
                    if (isSpeaking && !_uiState.value.isTtsSpeaking) stopAutoScroll()
                    _uiState.update {
                        it.copy(
                            ttsPlayerState = stateToEmit.withoutClock(),
                            isTtsSpeaking = isSpeaking,
                            daysSinceLastRead = it.daysSinceLastRead.takeUnless { _ -> isSpeaking },
                            listeningOffer = it.listeningOffer.takeUnless { _ -> isSpeaking }
                        )
                    }
                }
            }
        }

        viewModelScope.launch {
            aiPreferencesManager.settingsFlow.collect { settings ->
                _uiState.update { it.copy(aiSettings = settings) }
                refreshCurrentAiCache()
            }
        }

        viewModelScope.launch {
            aiRuleRepository.observeRulesForBook(bookId).collect { rules ->
                _uiState.update { it.copy(aiRules = rules) }
                refreshCurrentAiCache()
            }
        }
        viewModelScope.launch {
            librarySync.arrivedPlaces.filter { it == bookId }.collect { offerArrivedPlace() }
        }
        viewModelScope.launch {
            librarySync.arrivedReading.filter { it.bookId == bookId }.collect(::offerArrivedReading)
        }
        librarySync.requestSync()
        loadBookData()
    }

    private fun loadBookData() {
        chapterLoadJob?.cancel()
        adjacentPreloadJob?.cancel()
        aiProcessingJob?.cancel()
        resumeSnapshotJob?.cancel()
        chapterPrefetchJob?.cancel()
        val loadGen = ++chapterNavigationGeneration
        viewModelScope.launch {
            try {
                val book = bookRepository.getBookById(bookId)
                    ?: throw ReaderLoadException(R.string.reader_load_book_missing)
                bookRepository.updateLastRead(bookId, System.currentTimeMillis())
                val file = storageManager.getBookFile(book.filePath)
                if (!file.isFile) throw ReaderLoadException(R.string.reader_load_file_missing)
                bookFile = file
                val fingerprint = withContext(Dispatchers.IO) {
                    com.epubpro.core.reader.engine.EpubCacheFingerprint.fromFile(file)
                }
                val headers = epubEngine.extractChapterHeaders(file)
                if (headers.isEmpty()) throw ReaderLoadException(R.string.reader_load_structure_error)

                val savedProgress = bookRepository.getReadingProgress(bookId).firstOrNull()
                val requestedIndex = requestedChapterIndex?.takeIf { it in headers.indices }
                val requestedLocator = pendingRequestedLocator().takeIf { requestedIndex != null }
                val listeningPlace = findListeningPlace(book, headers)
                val listeningStart = listeningPlace?.point?.takeIf {
                    requestedIndex == null && isStartListeningPending()
                }
                // Trang mở ở chỗ nghe dở để giọng đọc chạy từ đó, không phải người đọc lật tới.
                if (listeningStart != null) listeningPageHold.holdFor(ListeningPageHold.OPENING_MS)
                val openLocator = requestedLocator ?: listeningStart?.toLocator()
                val initialIndex = requestedIndex
                    ?: listeningStart?.chapterIndex
                    ?: (savedProgress?.chapterIndex ?: 0)
                        .coerceIn(0, (headers.size - 1).coerceAtLeast(0))
                val canRestoreSavedLocation =
                    openLocator == null && savedProgress?.chapterIndex == initialIndex
                val initialPage = if (canRestoreSavedLocation) {
                    (savedProgress?.pageIndex ?: 1).coerceAtLeast(1)
                } else {
                    1
                }
                val initialCfi = openLocator
                    ?: savedProgress?.currentCfi.takeIf { canRestoreSavedLocation }.orEmpty()
                val shouldOpenTtsPlayer = consumeOpenTtsPlayerRequest()
                val savedSettings = preferencesManager.getSettings()

                val entryName = headers[initialIndex].entryName
                val cachedSnapshot = withContext(Dispatchers.IO) {
                    resumeSnapshotStore.loadSnapshot(
                        bookId = bookId,
                        expectedChapterIndex = initialIndex,
                        expectedEntryName = entryName,
                        canonicalPath = fingerprint.canonicalPath,
                        fileLength = fingerprint.fileLength,
                        lastModified = fingerprint.lastModified
                    )
                }
                val snapshotSanitizedHtml = cachedSnapshot?.let { snapshot ->
                    withContext(Dispatchers.Default) {
                        SanitizedEpubHtml.restoreFromSnapshot(
                            html = snapshot.sanitizedHtml,
                            sourceHash = snapshot.sourceHash,
                            actualSourceHtml = snapshot.normalizedHtml,
                            sanitizerVersion = snapshot.sanitizerVersion
                        )
                    }
                }
                val sanitizedCacheKey = sanitizedChapterCacheKey(fingerprint, entryName)
                snapshotSanitizedHtml?.let { sanitizedChapterCache.put(sanitizedCacheKey, it) }
                val restoredSanitizedHtml = snapshotSanitizedHtml ?: sanitizedChapterCache.get(sanitizedCacheKey)
                val currentHtml = cachedSnapshot?.normalizedHtml ?: epubEngine.loadChapterHtml(file, entryName)
                if (currentHtml.isBlank()) throw ReaderLoadException(R.string.reader_empty_chapter_error)
                val convertedHtml = convertChapterHtml(currentHtml)
                val suggestConvert = convertedHtml == null && !_uiState.value.convertEnabled &&
                    withContext(Dispatchers.Default) { looksChinese(currentHtml) }

                // Chỉ xét một lần; book được đọc trước updateLastRead nên lastReadAt là mốc của lần trước.
                val daysAway = if (isComeBackChecked) {
                    null
                } else {
                    daysAwayForComeBack(
                        lastReadAt = book.lastReadAt,
                        progressUpdatedAt = savedProgress?.updatedAt ?: 0L,
                        now = System.currentTimeMillis(),
                        openedAtRequestedPlace = requestedChapterIndex != null || listeningStart != null,
                        isAtBookStart = initialIndex == 0 && initialPage <= 1 &&
                            parseParagraphLocator(initialCfi) == 0 && parseParagraphFraction(initialCfi) == 0f
                    )
                }
                val listeningOffer = listeningPlace?.takeIf {
                    !isComeBackChecked && requestedChapterIndex == null && listeningStart == null &&
                        it.updatedAt > (savedProgress?.updatedAt ?: 0L) &&
                        (it.sleepTimerStart != null ||
                            it.point.isAwayFrom(initialIndex, parseParagraphLocator(initialCfi)))
                }
                isComeBackChecked = true

                // EMIT CURRENT CHAPTER IMMEDIATELY
                _uiState.update {
                    it.copy(
                        book = book,
                        chapters = headers,
                        currentChapterIndex = initialIndex,
                        currentChapterHtml = currentHtml,
                        sanitizedCurrentChapterHtml = restoredSanitizedHtml,
                        previousChapterHtml = null,
                        nextChapterHtml = null,
                        sanitizedPreviousChapterHtml = null,
                        sanitizedNextChapterHtml = null,
                        aiChapterHtml = null,
                        contentVersion = ReaderContentVersion.ORIGINAL,
                        aiCreatedWithOldConfiguration = false,
                        convertedChapterHtml = convertedHtml?.html,
                        sanitizedConvertedChapterHtml = convertedHtml?.sanitized,
                        convertSuggested = suggestConvert,
                        currentPageInChapter = initialPage,
                        initialPageRequest = initialPage,
                        // Chưa đo cho tới khi JS báo: để mặc định 1 trang thì chương cuối bị tính là đọc xong.
                        totalPagesInChapter = UNKNOWN_TOTAL_PAGES,
                        firstVisibleParagraphIndex = parseParagraphLocator(initialCfi),
                        firstVisibleParagraphFraction = parseParagraphFraction(initialCfi),
                        currentCfi = initialCfi,
                        settings = savedSettings,
                        showTtsPlayerScreen = it.showTtsPlayerScreen || shouldOpenTtsPlayer,
                        daysSinceLastRead = daysAway.takeUnless { _ -> it.isTtsSpeaking },
                        listeningOffer = listeningOffer.takeUnless { _ -> it.isTtsSpeaking },
                        isLoading = false,
                        loadError = null
                    )
                }

                // Đã mở tới dấu trang: lần nạp sau (tiến trình bị hủy rồi mở lại) dùng tiến độ đã lưu.
                if (requestedLocator != null) savedStateHandle[STATE_LOCATOR_CONSUMED] = true

                if (cachedSnapshot == null || restoredSanitizedHtml == null) {
                    scheduleResumeSnapshot(
                        fingerprint = fingerprint,
                        chapterIndex = initialIndex,
                        entryName = entryName,
                        normalizedHtml = currentHtml,
                        generation = loadGen
                    )
                }

                enqueueBookBibleChapter(
                    book = book,
                    chapterIndex = initialIndex,
                    chapterTitle = headers.getOrNull(initialIndex)?.title ?: context.getString(R.string.reader_chapter_number_format, initialIndex + 1),
                    originalHtml = currentHtml
                )

                // Kiểm tra ngầm tiến độ mới hơn từ backend nếu EPUB gắn với truyện online
                if (requestedChapterIndex == null && listeningStart == null && !book.onlineNovelId.isNullOrBlank()) {
                    checkRemoteReadingProgress(
                        onlineNovelId = book.onlineNovelId!!,
                        headers = headers,
                        currentEpubIndex = initialIndex,
                        localUpdatedAt = savedProgress?.updatedAt ?: 0L
                    )
                }

                // Asynchronously preload adjacent chapters and AI cache in background
                adjacentPreloadJob?.cancel()
                adjacentPreloadJob = viewModelScope.launch(Dispatchers.IO) {
                    val prev = headers.getOrNull(initialIndex - 1)?.let { header ->
                        runCatching { epubEngine.loadChapterHtml(file, header.entryName) }
                            .getOrNull()
                            ?.also { html ->
                                runCatching {
                                    sanitizeAndCacheChapter(fingerprint, header.entryName, html)
                                }
                            }
                    }
                    val next = headers.getOrNull(initialIndex + 1)?.let { header ->
                        runCatching { epubEngine.loadChapterHtml(file, header.entryName) }
                            .getOrNull()
                            ?.also { html ->
                                runCatching {
                                    sanitizeAndCacheChapter(fingerprint, header.entryName, html)
                                }
                            }
                    }
                    val cachedAi = aiVietnameseService.loadCachedChapter(bookId, initialIndex, currentHtml)
                    val convertedPrev = convertChapterHtml(prev)
                    val convertedNext = convertChapterHtml(next)

                    if (chapterNavigationGeneration == loadGen && _uiState.value.currentChapterIndex == initialIndex) {
                        _uiState.update {
                            it.copy(
                                previousChapterHtml = convertedPrev?.html ?: prev,
                                nextChapterHtml = convertedNext?.html ?: next,
                                // Bản preview đã convert dùng HTML sanitize của chính nó, không dùng cache bản gốc.
                                sanitizedPreviousChapterHtml = convertedPrev?.sanitized ?: headers
                                    .getOrNull(initialIndex - 1)
                                    ?.let { sanitizedChapterCache.get(sanitizedChapterCacheKey(fingerprint, it.entryName)) },
                                sanitizedNextChapterHtml = convertedNext?.sanitized ?: headers
                                    .getOrNull(initialIndex + 1)
                                    ?.let { sanitizedChapterCache.get(sanitizedChapterCacheKey(fingerprint, it.entryName)) },
                                aiChapterHtml = cachedAi?.html,
                                aiCreatedWithOldConfiguration = cachedAi?.createdWithOldConfiguration == true
                            )
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("EpubPro_VM", "Failed to load book $bookId", error)
                val messageRes = (error as? ReaderLoadException)?.messageRes ?: R.string.reader_load_content_error
                _uiState.update {
                    it.copy(
                        isLoading = false,
                        loadError = context.getString(messageRes)
                    )
                }
            }
        }
    }

    /**
     * Tìm chỗ nghe dở để mời nghe tiếp. Sách tải từ truyện online có thể đã được nghe online xa hơn trước đó, khi ấy
     * dùng chỗ nghe online quy về chương của file EPUB.
     *
     * @param book Sách đang mở.
     * @param headers Danh sách chương của EPUB.
     * @return Chỗ nghe dở theo chương của EPUB, hoặc `null` khi chưa nghe lần nào hay đã nghe hết.
     */
    private suspend fun findListeningPlace(book: Book, headers: List<EpubChapterHeader>): ListeningPlace? {
        val local = listeningPlaces.get(bookId)
        val onlineNovelId = book.onlineNovelId?.takeIf { it.isNotBlank() }
        val online = onlineNovelId?.let { listeningPlaces.get(OnlineBookId.of(it)) }
        if (online == null || online.updatedAt <= (local?.updatedAt ?: 0L)) {
            val point = local?.resumePoint(headers.size) ?: return null
            return local.copy(point = point)
        }
        if (online.isFinished) return null
        val descriptors = headers.map { ChapterDescriptor(it.index, it.title, it.entryName, it.countsAsServerChapter) }
        val chapterIndex = ChapterNumberNormalizer.toEpubChapterIndex(
            descriptors,
            online.point.chapterIndex + 1,
            onlineNovelId
        )
        // Đoạn của bản online và của EPUB chia khác nhau nên chỉ khớp theo chương; giọng đọc tự tìm lại câu.
        return online.copy(
            bookId = bookId,
            point = BookPoint(chapterIndex, paragraphIndex = 0, sentenceKey = online.point.sentenceKey),
            totalChapters = headers.size,
            sleepTimerStart = null
        )
    }

    /** Mời nghe tiếp khi chỗ nghe của máy khác về tới lúc sách đang mở. */
    private suspend fun offerArrivedPlace() {
        // Đang nạp sách thì có thể đã đọc chỗ nghe cũ: đợi xong rồi xét lại.
        val state = _uiState.first { !it.isLoading }
        val book = state.book ?: return
        val place = findListeningPlace(book, state.chapters)
            ?.takeIf { it.point.isAwayFrom(state.currentChapterIndex, state.firstVisibleParagraphIndex) } ?: return
        _uiState.update { it.copy(listeningOffer = place.takeUnless { _ -> it.isTtsSpeaking }) }
    }

    /**
     * Hỏi người đọc khi chỗ đọc của máy khác về tới lúc sách đang mở; trang không tự nhảy.
     *
     * @param place Chỗ đọc ở máy khác.
     */
    private suspend fun offerArrivedReading(place: ReadingProgress) {
        val state = _uiState.first { !it.isLoading }
        val isHere = place.chapterIndex == state.currentChapterIndex &&
            parseParagraphLocator(place.currentCfi) == state.firstVisibleParagraphIndex
        if (isHere || place.chapterIndex !in state.chapters.indices || state.isTtsSpeaking) return
        _uiState.update {
            it.copy(
                remoteSyncPrompt = RemoteReadingProgressPrompt(
                    chapterNumber = place.chapterIndex + 1,
                    targetEpubChapterIndex = place.chapterIndex,
                    locator = place.currentCfi
                )
            )
        }
    }

    /** Đóng thẻ chỗ nghe của máy khác; chỗ nghe trên máy này được giữ. */
    fun dismissOtherDeviceOffer() = librarySync.dismissOffer(bookId)

    /** Mở trang tới chỗ nghe của máy khác, không phát tiếng. */
    fun readAtOtherDevicePlace() {
        val point = otherDeviceOffer.value?.place?.point ?: return
        dismissOtherDeviceOffer()
        openSavedPlace(point.chapterIndex, point.toLocator())
    }

    /**
     * Nghe từ chỗ nghe của máy khác.
     *
     * @param ttsService Service TTS đích.
     */
    fun listenAtOtherDevicePlace(ttsService: TtsService?) {
        val point = otherDeviceOffer.value?.place?.point ?: return
        dismissOtherDeviceOffer()
        listenAt(point, ttsService)
    }

    /** Đóng thẻ mời nghe tiếp. */
    fun dismissListeningOffer() {
        _uiState.update { it.copy(listeningOffer = null) }
    }

    /** Mở trang tới chỗ nghe dở, không phát tiếng. */
    fun readAtListeningPlace() {
        val point = _uiState.value.listeningOffer?.point ?: return
        dismissListeningOffer()
        openSavedPlace(point.chapterIndex, point.toLocator())
    }

    /**
     * Nghe từ một chỗ đã lưu; trang đọc tự chuyển theo giọng.
     *
     * @param point Chỗ bắt đầu nghe.
     * @param ttsService Service TTS đích.
     */
    fun listenAt(point: BookPoint, ttsService: TtsService?) {
        dismissListeningOffer()
        ttsService?.listenFrom(bookId, point)
    }

    /**
     * Nghe lại từ lúc bật hẹn giờ của lần nghe trước rồi thôi mời.
     *
     * @param start Chỗ đã bật hẹn giờ.
     * @param ttsService Service TTS đích.
     */
    fun listenFromSleepTimerStart(start: BookPoint, ttsService: TtsService?) {
        listenAt(start, ttsService)
        ttsService?.forgetSleepTimerStart(bookId)
    }

    fun retryLoad() {
        _uiState.update { it.copy(isLoading = true, loadError = null) }
        loadBookData()
    }

    fun onChapterSelected(
        index: Int,
        openAtLastPage: Boolean = false,
        listenFrom: ReaderTextPosition? = null,
        ttsService: TtsService? = null
    ) {
        // Người dùng tự chuyển chương thì không còn chờ chương kế của truyện web.
        advanceWhenAvailable = false
        pendingOpenTarget = null
        loadChapter(
            index = index,
            openAtLastPage = openAtLastPage,
            listenFrom = listenFrom,
            ttsService = ttsService,
            preserveCommittedPosition = false
        )
    }

    /**
     * Mở chương chọn từ mục lục và nhớ chỗ đang đọc để quay về được.
     *
     * @param index Vị trí chương trong sách.
     */
    fun onTocChapterSelected(index: Int) {
        _uiState.update { it.copy(returnPoint = it.returnPointForJump(index, isBrowsing = false)) }
        onChapterSelected(index)
    }

    /**
     * Xử lý liên kết `<a href="...">` mà người đọc bấm trong chương EPUB hiện tại.
     *
     * Liên kết nội bộ sang chương khác sẽ tự mở chương đích (và định vị tới `#fragment` nếu có) kèm lưu điểm quay về.
     * Liên kết neo trong cùng chương hoặc URL ngoài được trả về để UI thực hiện cuộn/mở trình duyệt.
     *
     * @param href Giá trị thuộc tính `href` thô từ thẻ `<a>`.
     * @return [EpubLinkTarget.SameChapterFragment] nếu cần cuộn tới neo trong chương hiện tại,
     *         [EpubLinkTarget.ExternalUrl] nếu cần mở trình duyệt ngoài, hoặc `null` nếu đã chuyển chương
     *         hoặc liên kết không hợp lệ.
     */
    fun openEpubLink(href: String): EpubLinkTarget? {
        val state = _uiState.value
        val currentHeader = state.chapters.getOrNull(state.currentChapterIndex) ?: return null
        val target = EpubInternalLinkResolver.resolve(
            href = href,
            currentEntryName = currentHeader.entryName,
            chapters = state.chapters
        ) ?: return null

        return when (target) {
            is EpubLinkTarget.ExternalUrl -> target
            is EpubLinkTarget.SameChapterFragment -> {
                _uiState.update { it.copy(returnPoint = it.returnPointForJump(state.currentChapterIndex, isBrowsing = false)) }
                target
            }
            is EpubLinkTarget.InternalChapter -> {
                if (target.chapterIndex !in state.chapters.indices) return null
                if (target.chapterIndex == state.currentChapterIndex) {
                    val fragment = target.fragment ?: return null
                    _uiState.update { it.copy(returnPoint = it.returnPointForJump(state.currentChapterIndex, isBrowsing = false)) }
                    EpubLinkTarget.SameChapterFragment(fragment)
                } else {
                    _uiState.update { it.copy(returnPoint = it.returnPointForJump(target.chapterIndex, isBrowsing = false)) }
                    val fragment = target.fragment
                    if (fragment != null) {
                        openChapterAt(target.chapterIndex) { html ->
                            ParagraphTextLocator.locateAnchor(html, fragment)
                        }
                    } else {
                        onChapterSelected(target.chapterIndex)
                    }
                    null
                }
            }
        }
    }

    /**
     * Mở đúng đoạn chứa một chỗ khớp tìm kiếm; không tìm lại được đoạn thì mở đầu chương.
     *
     * @param jump Chỗ khớp cần mở.
     */
    fun openTextMatch(jump: ReaderTextJump) {
        _uiState.update { it.copy(returnPoint = it.returnPointForJump(jump.chapterIndex, isBrowsing = true)) }
        openChapterAt(jump.chapterIndex) { html ->
            ParagraphTextLocator.locate(html, jump.snippet, jump.matchStart, jump.matchLength)
        }
    }

    /**
     * Mở một dấu trang hoặc đoạn tô màu của sách và nhớ chỗ đang đọc để quay về được.
     *
     * @param chapterIndex Chương của chỗ đã lưu.
     * @param locator Vị trí đã lưu trong chương; sai dạng thì mở đầu chương.
     */
    fun openSavedPlace(chapterIndex: Int, locator: String) {
        if (chapterIndex !in _uiState.value.chapters.indices) return
        _uiState.update { it.copy(returnPoint = it.returnPointForJump(chapterIndex, isBrowsing = true)) }
        openChapterAt(chapterIndex) { EpubParagraphPosition.fromLocator(locator) }
    }

    /** Trạng thái lúc bắt đầu kéo thanh trang; trong lúc kéo, trang đang hiện đổi liên tục. */
    private var pageJumpOrigin: ReaderUiState? = null

    /** Ghi nhận chỗ đang đọc trước khi người đọc kéo thanh trang. */
    fun onPageJumpStarted() {
        pageJumpOrigin = _uiState.value
    }

    /**
     * Kết thúc kéo thanh trang: nếu đã sang trang khác thì nhớ chỗ cũ để quay về được.
     *
     * @param page Trang dừng lại, tính từ 1.
     */
    fun onPageJumpFinished(page: Int) {
        val origin = pageJumpOrigin ?: return
        pageJumpOrigin = null
        if (page == origin.currentPageInChapter) return
        _uiState.update {
            if (it.currentChapterIndex != origin.currentChapterIndex) it
            else it.copy(returnPoint = origin.returnPointForPageJump(page))
        }
    }

    /** Quay về chỗ đang đọc trước lần nhảy gần nhất. */
    fun returnToReadingPoint() {
        val point = _uiState.value.returnPoint ?: return
        _uiState.update { it.copy(returnPoint = null) }
        openChapterAt(point.chapterIndex) {
            EpubParagraphPosition(point.paragraphIndex, point.paragraphFraction)
        }
    }

    /**
     * Nạp chương và mở tại một vị trí tính từ nội dung chương.
     *
     * @param index Vị trí chương trong sách.
     * @param locate Tìm vị trí từ HTML gốc của chương, chạy ngoài main thread; `null` là đầu chương.
     */
    private fun openChapterAt(index: Int, locate: (html: String) -> EpubParagraphPosition?) {
        advanceWhenAvailable = false
        pendingRemoteAnchor = null
        pendingOpenTarget = PendingOpenTarget(index, locate)
        loadChapter(
            index = index,
            openAtLastPage = false,
            listenFrom = null,
            ttsService = null,
            preserveCommittedPosition = false
        )
    }

    /**
     * Lấy và xóa vị trí đang chờ mở của chương vừa nạp.
     *
     * @param epubChapterIndex Chương đang nạp.
     * @param originalHtml HTML gốc của chương.
     * @return Vị trí cần mở, hoặc `null` nếu không có yêu cầu cho chương này hay không tìm thấy chỗ.
     */
    private suspend fun consumePendingOpenTarget(epubChapterIndex: Int, originalHtml: String): EpubParagraphPosition? {
        val target = pendingOpenTarget ?: return null
        pendingOpenTarget = null
        if (target.chapterIndex != epubChapterIndex) return null
        return withContext(Dispatchers.Default) { target.locate(originalHtml) }
    }

    /**
     * Xử lý khi WebView đã thay DOM sang chương kề ngay tại chỗ (không reload). Cập nhật chỉ số chương
     * đồng bộ để số liệu trang mà JS báo về sau đó được gán đúng chương, xoay preview của chương vừa rời
     * thành preview chiều ngược lại, đánh dấu tổng số trang là "chưa đo" (`0`), rồi mới nạp HTML chương
     * mới ở nền mà không ghi đè vị trí trang JS đã báo.
     *
     * @param direction Hướng chuyển chương: số dương là chương sau, số âm là chương trước.
     */
    fun onAdjacentChapterCommitted(direction: Int) {
        if (_uiState.value.isLoading) return
        // Nếu lần nạp chương trước còn chạy, currentChapterHtml chưa phải HTML của chương đang rời.
        val leavingHtmlIsCurrent = chapterLoadJob?.isActive != true
        var committed: ReaderUiState? = null
        _uiState.update { current ->
            commitAdjacentChapterState(current, direction, leavingHtmlIsCurrent)
                .also { committed = it }
                ?: current
        }
        val committedState = committed ?: return

        loadChapter(
            index = committedState.currentChapterIndex,
            openAtLastPage = direction < 0,
            listenFrom = null,
            ttsService = null,
            preserveCommittedPosition = true
        )
    }

    /**
     * Nạp HTML chương [index] ở nền và cập nhật state reader.
     *
     * @param index Chỉ số chương cần nạp.
     * @param openAtLastPage `true` để WebView mở ở trang cuối khi phải nạp lại document.
     * @param listenFrom Chỗ bắt đầu nghe ngay sau khi nạp xong, hoặc `null` nếu chỉ mở chương.
     * @param ttsService Service TTS đang bind, dùng khi có [listenFrom].
     * @param preserveCommittedPosition `true` khi chương đã được commit trong DOM: giữ nguyên các trường vị
     *        trí trang và preview chương kề hiện có thay vì đặt lại, vì JS là nguồn sự thật cho vị trí.
     */
    private fun loadChapter(
        index: Int,
        openAtLastPage: Boolean,
        listenFrom: ReaderTextPosition?,
        ttsService: TtsService?,
        preserveCommittedPosition: Boolean
    ) {
        val state = _uiState.value
        val file = bookFile
        if (file != null && index in 0 until state.chapters.size) {
            chapterLoadJob?.cancel()
            adjacentPreloadJob?.cancel()
            aiProcessingJob?.cancel()
            resumeSnapshotJob?.cancel()
            progressSaveJob?.cancel()
            widgetProjectionJob?.cancel()
            progressSaveVersion++
            val requestedContentVersion = state.contentVersion
            val loadGen = ++chapterNavigationGeneration

            pendingChapterIndex = index
            chapterLoadJob = viewModelScope.launch {
                val entryName = state.chapters[index].entryName
                val currentHtml = epubEngine.loadChapterHtml(file, entryName)

                val fingerprint = withContext(Dispatchers.IO) {
                    EpubCacheFingerprint.fromFile(file)
                }
                val preSanitizedHtml = sanitizedChapterCache.get(
                    sanitizedChapterCacheKey(fingerprint, entryName)
                )
                val convertedHtml = convertChapterHtml(currentHtml)
                val openPosition = consumePendingOpenTarget(index, currentHtml) ?: consumePendingRemoteAnchor(
                    epubChapterIndex = index,
                    displayedHtml = if (state.convertEnabled && convertedHtml != null) convertedHtml.html else currentHtml
                )

                _uiState.update {
                    val reset = it.copy(
                        currentChapterIndex = index,
                        daysSinceLastRead = null,
                        listeningOffer = null,
                        currentChapterHtml = currentHtml,
                        sanitizedCurrentChapterHtml = preSanitizedHtml,
                        previousChapterHtml = null,
                        nextChapterHtml = null,
                        sanitizedPreviousChapterHtml = null,
                        sanitizedNextChapterHtml = null,
                        aiChapterHtml = null,
                        contentVersion = ReaderContentVersion.ORIGINAL,
                        aiCreatedWithOldConfiguration = false,
                        convertedChapterHtml = convertedHtml?.html,
                        sanitizedConvertedChapterHtml = convertedHtml?.sanitized,
                        isAiProcessing = false,
                        aiCompletedParts = 0,
                        aiTotalParts = 0,
                        aiError = null,
                        currentPageInChapter = 1,
                        initialPageRequest = if (openAtLastPage) Int.MAX_VALUE else 1,
                        // Chưa đo cho tới khi JS báo số trang của document mới; tránh nhãn nháy "1 / 1".
                        totalPagesInChapter = UNKNOWN_TOTAL_PAGES,
                        firstVisibleParagraphIndex = openPosition?.index ?: listenFrom?.paragraphIndex ?: 0,
                        firstVisibleParagraphFraction = openPosition?.fraction ?: listenFrom?.fraction ?: 0f,
                        chapterReloadToken = if (preserveCommittedPosition) {
                            it.chapterReloadToken
                        } else {
                            it.chapterReloadToken + 1
                        },
                        isLoading = false,
                        ttsPlayerState = if (listenFrom != null && ttsService != null) {
                            TtsPlayerState.Loading
                        } else {
                            it.ttsPlayerState
                        }
                    )
                    if (preserveCommittedPosition) keepCommittedChapterPosition(reset, it) else reset
                }

                if (preserveCommittedPosition && shouldPersistReadingProgress(_uiState.value)) {
                    // Số liệu trang có thể đã về trước khi HTML nạp xong; lưu lại để widget dùng đúng HTML chương mới.
                    saveProgress(triggerOverride = ReadingProgressSyncTrigger.IMMEDIATE)
                }

                scheduleResumeSnapshot(
                    fingerprint = fingerprint,
                    chapterIndex = index,
                    entryName = entryName,
                    normalizedHtml = currentHtml,
                    generation = loadGen
                )

                state.book?.let { book ->
                    enqueueBookBibleChapter(
                        book = book,
                        chapterIndex = index,
                        chapterTitle = state.chapters.getOrNull(index)?.title ?: context.getString(R.string.reader_chapter_number_format, index + 1),
                        originalHtml = currentHtml
                    )
                }

                if (listenFrom != null) startTtsServicePlayback(ttsService, listenFrom)

                // Asynchronously preload adjacent preview chapters and AI cache in background
                adjacentPreloadJob = viewModelScope.launch(Dispatchers.IO) {
                    val prev = state.chapters.getOrNull(index - 1)?.let { header ->
                        runCatching { epubEngine.loadChapterHtml(file, header.entryName) }
                            .getOrNull()
                            ?.also { html ->
                                runCatching {
                                    sanitizeAndCacheChapter(fingerprint, header.entryName, html)
                                }
                            }
                    }
                    val next = state.chapters.getOrNull(index + 1)?.let { header ->
                        runCatching { epubEngine.loadChapterHtml(file, header.entryName) }
                            .getOrNull()
                            ?.also { html ->
                                runCatching {
                                    sanitizeAndCacheChapter(fingerprint, header.entryName, html)
                                }
                            }
                    }
                    val cachedAi = aiVietnameseService.loadCachedChapter(bookId, index, currentHtml)
                    val convertedPrev = convertChapterHtml(prev)
                    val convertedNext = convertChapterHtml(next)

                    if (chapterNavigationGeneration == loadGen && _uiState.value.currentChapterIndex == index) {
                        _uiState.update {
                            it.copy(
                                previousChapterHtml = convertedPrev?.html ?: prev,
                                nextChapterHtml = convertedNext?.html ?: next,
                                sanitizedPreviousChapterHtml = convertedPrev?.sanitized ?: state.chapters
                                    .getOrNull(index - 1)
                                    ?.let { sanitizedChapterCache.get(sanitizedChapterCacheKey(fingerprint, it.entryName)) },
                                sanitizedNextChapterHtml = convertedNext?.sanitized ?: state.chapters
                                    .getOrNull(index + 1)
                                    ?.let { sanitizedChapterCache.get(sanitizedChapterCacheKey(fingerprint, it.entryName)) },
                                aiChapterHtml = cachedAi?.html,
                                contentVersion = if (
                                    requestedContentVersion == ReaderContentVersion.AI && cachedAi != null
                                ) {
                                    ReaderContentVersion.AI
                                } else {
                                    ReaderContentVersion.ORIGINAL
                                },
                                aiCreatedWithOldConfiguration = cachedAi?.createdWithOldConfiguration == true
                            )
                        }
                    }
                }
            }
        }
    }

    /**
     * Sang chương sau. Với truyện web đang ở chương cuối đã có, lấy chương kế từ trang nguồn rồi tự sang.
     */
    fun nextChapter() {
        val target = chapterNavigationBaseIndex() + 1
        val state = _uiState.value
        if (state.isWebNovel && state.chapters.isNotEmpty() && target > state.chapters.lastIndex) requestNextWebChapter()
        else onChapterSelected(target)
    }

    /** Lấy chương kế tiếp của truyện web; nếu trang đòi xác minh thì đề nghị mở trình duyệt. */
    private fun requestNextWebChapter() {
        if (nextWebChapterJob?.isActive == true) return
        advanceWhenAvailable = true
        flushPendingProgress()
        _uiState.update { it.copy(isLoadingNextWebChapter = true, webVerifyUrl = null) }
        nextWebChapterJob = viewModelScope.launch {
            val result = try {
                webNextChapterLoader.load(bookId, _uiState.value.chapters.size)
            } finally {
                _uiState.update { it.copy(isLoadingNextWebChapter = false) }
            }
            when (result) {
                NextWebChapter.Added -> {
                    refreshAppendedChapters()
                    advanceIfRequested()
                }
                NextWebChapter.NoMore -> {
                    advanceWhenAvailable = false
                    stopAutoScroll()
                    _uiState.update { it.copy(webNovelMessageRes = R.string.web_novel_no_new_chapters) }
                }
                // Giữ cờ chờ: chương được lưu từ trình duyệt sẽ tự mở khi quay lại.
                is NextWebChapter.NeedsBrowser -> _uiState.update { it.copy(webVerifyUrl = result.url) }
                NextWebChapter.Failed -> {
                    advanceWhenAvailable = false
                    stopAutoScroll()
                    _uiState.update {
                        it.copy(
                            webNovelMessageRes = R.string.web_novel_download_failed,
                            webNovelFailedUrl = webNovelSourceStore.get(bookId)?.lastChapterUrl
                        )
                    }
                }
            }
        }
    }

    /** Sang chương kế nếu người đọc đang chờ và sách đã có chương đó. */
    private fun advanceIfRequested() {
        val next = chapterNavigationBaseIndex() + 1
        if (!advanceWhenAvailable || next !in _uiState.value.chapters.indices) return
        advanceWhenAvailable = false
        nextWebChapterJob?.cancel()
        _uiState.update { it.copy(webVerifyUrl = null, isLoadingNextWebChapter = false) }
        onChapterSelected(next)
    }

    /**
     * Reader hiện lại (ví dụ người dùng quay về từ trình duyệt). Nếu chương kế không được lưu trong ít giây thì thôi
     * chờ, để lần tải nền sau này không tự chuyển chương khi người dùng đang đọc.
     */
    fun onReaderShown() {
        if (!advanceWhenAvailable || nextWebChapterJob?.isActive == true) return
        viewModelScope.launch {
            delay(ADVANCE_GRACE_MS)
            if (nextWebChapterJob?.isActive != true) advanceWhenAvailable = false
        }
    }

    /** Hủy việc chờ chương kế tiếp. */
    fun cancelNextWebChapter() {
        advanceWhenAvailable = false
        stopAutoScroll()
        nextWebChapterJob?.cancel()
        _uiState.update { it.copy(isLoadingNextWebChapter = false, webVerifyUrl = null) }
    }

    /** Đóng hộp thoại xác minh khi người dùng chuyển sang trình duyệt; vẫn chờ chương được lưu. */
    fun onVerifyPageOpened() {
        _uiState.update { it.copy(webVerifyUrl = null) }
    }

    fun previousChapter() {
        onChapterSelected(chapterNavigationBaseIndex() - 1, openAtLastPage = true)
    }

    /**
     * Kiểm tra còn chương kề theo hướng yêu cầu hay không, tính từ chương đích đang nạp. Dùng trước khi
     * yêu cầu chuyển chương có màn che, để không tạo màn che cho yêu cầu không dẫn tới lần nạp nào
     * (màn che khi đó phải chờ hết thời gian mới gỡ).
     *
     * @param forward `true` để kiểm tra chương sau, `false` để kiểm tra chương trước.
     * @return `true` nếu chương đích nằm trong danh sách chương.
     */
    fun canGoToAdjacentChapter(forward: Boolean): Boolean {
        val target = chapterNavigationBaseIndex() + if (forward) 1 else -1
        return target in _uiState.value.chapters.indices
    }

    /**
     * Chương làm mốc cho thao tác chuyển chương kế tiếp. `currentChapterIndex` chỉ cập nhật khi HTML nạp
     * xong, nên khi bấm chuyển chương liên tục phải tính từ chương đích đang nạp, nếu không các lần bấm
     * trong lúc nạp đều trỏ về cùng một chương.
     *
     * @return Chỉ số chương đích đang nạp, hoặc `currentChapterIndex` nếu không có lần nạp nào đang chạy.
     */
    private fun chapterNavigationBaseIndex(): Int =
        pendingChapterIndex.takeIf { chapterLoadJob?.isActive == true }
            ?: _uiState.value.currentChapterIndex

    /**
     * Nạp trước và sanitize chương đích ngay khi gesture vượt ngưỡng chuyển chương.
     *
     * @param index Chỉ số chương cần chuẩn bị trong danh sách chương hiện tại.
     */
    fun prefetchChapter(index: Int) {
        val state = _uiState.value
        val file = bookFile ?: return
        val header = state.chapters.getOrNull(index) ?: return
        if (index == state.currentChapterIndex) return

        chapterPrefetchJob?.cancel()
        chapterPrefetchJob = viewModelScope.launch(Dispatchers.IO) {
            val fingerprint = EpubCacheFingerprint.fromFile(file)
            val normalizedHtml = runCatching {
                epubEngine.loadChapterHtml(file, header.entryName)
            }.getOrNull() ?: return@launch
            if (!isActive) return@launch
            sanitizeAndCacheChapter(fingerprint, header.entryName, normalizedHtml)
        }
    }

    /**
     * Cập nhật và lưu vị trí do trang đang hiển thị báo về.
     *
     * @param currentPage Trang hiện tại, tính từ 1.
     * @param totalPages Tổng số trang của chương.
     * @param firstVisibleChunkIndex Chỉ số đoạn đầu trang.
     * @param reloadToken Lần nạp chương mà trang đang giữ; khác lần nạp hiện tại nghĩa là trang của chương cũ.
     */
    fun updatePageMetrics(currentPage: Int, totalPages: Int, firstVisibleChunkIndex: Int, reloadToken: Int) {
        val currentState = _uiState.value
        if (currentState.isLoading || reloadToken != currentState.chapterReloadToken) return

        // Save the visible chunk index for TTS resuming
        if (!currentState.chapters.isEmpty()) {
            ttsPreferencesManager.saveLastTtsChunkIndex(
                bookId,
                currentState.currentChapterIndex,
                firstVisibleChunkIndex
            )
        }

        if (
            currentState.currentPageInChapter == currentPage &&
            currentState.totalPagesInChapter == totalPages &&
            currentState.initialPageRequest == currentPage &&
            currentState.firstVisibleParagraphIndex == firstVisibleChunkIndex
        ) {
            return
        }
        _uiState.update {
            it.copy(
                currentPageInChapter = currentPage,
                initialPageRequest = currentPage,
                totalPagesInChapter = totalPages,
                firstVisibleParagraphIndex = firstVisibleChunkIndex,
                // JS báo locator kèm phần đoạn qua onCfiChanged ngay trước; giữ lại nếu cùng đoạn.
                currentCfi = if (isParagraphLocatorFor(it.currentCfi, firstVisibleChunkIndex)) {
                    it.currentCfi
                } else {
                    paragraphLocator(firstVisibleChunkIndex)
                },
                firstVisibleParagraphFraction = if (isParagraphLocatorFor(it.currentCfi, firstVisibleChunkIndex)) {
                    parseParagraphFraction(it.currentCfi)
                } else {
                    0f
                }
            )
        }
        saveProgress()
    }

    private suspend fun loadChapterBundle(
        file: File,
        headers: List<EpubChapterHeader>,
        index: Int
    ): ChapterHtmlBundle {
        val current = epubEngine.loadChapterHtml(file, headers[index].entryName)
        val previous = headers.getOrNull(index - 1)?.let { header ->
            runCatching { epubEngine.loadChapterHtml(file, header.entryName) }.getOrNull()
        }
        val next = headers.getOrNull(index + 1)?.let { header ->
            runCatching { epubEngine.loadChapterHtml(file, header.entryName) }.getOrNull()
        }
        return ChapterHtmlBundle(current, previous, next)
    }

    fun updateSettings(newSettings: ReaderSettings) {
        preferencesManager.saveSettings(newSettings)
    }

    fun toggleControls() {
        _uiState.update {
            // Người đọc bật thanh điều khiển thì bỏ thẻ nhắc.
            it.copy(
                showControls = !it.showControls,
                daysSinceLastRead = it.daysSinceLastRead.takeIf { _ -> it.showControls },
                listeningOffer = it.listeningOffer.takeIf { _ -> it.showControls }
            )
        }
    }

    /** Đóng thẻ nhắc quay lại. */
    fun dismissComeBackCard() {
        _uiState.update { it.copy(daysSinceLastRead = null) }
    }

    /** Mở bảng "Trước đó có gì?" và dựng nội dung từ chữ đứng trước trang đang xem. */
    fun openStoryRecap() {
        val stateAtClick = _uiState.value
        if (stateAtClick.chapters.isEmpty()) return
        // Đang nạp chương thì chỉ số chương và HTML chưa khớp nhau, phải đợi để không lấy nhầm chữ chưa đọc.
        val pendingLoad = chapterLoadJob?.takeIf { it.isActive }
        recapJob?.cancel()
        aiRecapJob?.cancel()
        _uiState.update { it.copy(storyRecap = StoryRecapState.Loading, daysSinceLastRead = null) }
        recapJob = viewModelScope.launch {
            val result = try {
                pendingLoad?.join()
                buildStoryRecap(if (pendingLoad == null) stateAtClick else _uiState.value)
                    ?.let { recap ->
                        val saved = lastAiRecap?.takeIf { it.first == aiRecapKey(recap) }?.second
                        StoryRecapState.Ready(recap, saved?.let(AiRecapState::Ready) ?: AiRecapState.Idle)
                    } ?: StoryRecapState.NotEnough
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("EpubPro_VM", "Failed to build story recap", error)
                StoryRecapState.Failed
            }
            _uiState.update {
                it.copy(storyRecap = result)
            }
        }
    }

    /**
     * Đóng bảng nhắc lại, hủy việc đang dựng và dừng đọc nếu đang đọc.
     *
     * @param ttsService Service TTS đang bind.
     */
    fun closeStoryRecap(ttsService: TtsService?) {
        recapJob?.cancel()
        aiRecapJob?.cancel()
        stopRecapSpeech(ttsService)
        _uiState.update { it.copy(storyRecap = null) }
    }

    /**
     * Nhờ Gemini tóm tắt phần đã đọc. Chưa có API key thì đóng bảng nhắc lại và mở cấu hình AI.
     *
     * @param ttsService Service TTS đang bind.
     */
    fun summarizeWithAi(ttsService: TtsService?) {
        val ready = _uiState.value.storyRecap as? StoryRecapState.Ready ?: return
        if (ready.ai is AiRecapState.Loading) return
        if (!_uiState.value.aiSettings.hasApiKey) {
            closeStoryRecap(ttsService)
            openAiBottomSheet()
            _uiState.update { it.copy(aiError = context.getString(R.string.ai_error_missing_key)) }
            return
        }
        val key = aiRecapKey(ready.recap)
        aiRecapJob?.cancel()
        showAiRecap(AiRecapState.Loading)
        aiRecapJob = viewModelScope.launch {
            val result = try {
                val paragraphs = aiVietnameseService.summarizeStory(ready.recap.sourceText)
                lastAiRecap = key to paragraphs
                AiRecapState.Ready(paragraphs)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("EpubPro_VM", "Failed to summarize story with AI", error)
                AiRecapState.Failed(context.aiErrorText(error, R.string.reader_recap_ai_failed))
            }
            showAiRecap(result)
        }
    }

    /**
     * Khóa nhận ra bản tóm tắt AI đã có: model đang chọn và chữ đã gửi.
     *
     * @param recap Phần nhắc lại đang mở.
     * @return Khóa so sánh.
     */
    private fun aiRecapKey(recap: StoryRecap): Pair<String, String> =
        aiPreferencesManager.getSettings().modelId to recap.sourceText

    /**
     * Đổi trạng thái phần AI của bảng nhắc lại đang mở.
     *
     * @param ai Trạng thái mới.
     */
    private fun showAiRecap(ai: AiRecapState) {
        _uiState.update { state ->
            val ready = state.storyRecap as? StoryRecapState.Ready ?: return@update state
            state.copy(storyRecap = ready.copy(ai = ai))
        }
    }

    /**
     * Nghe phần nhắc lại bằng giọng đang chọn, đang nghe thì dừng. Có tóm tắt AI thì đọc tóm tắt đó.
     *
     * @param ttsService Service TTS đang bind.
     */
    fun toggleRecapSpeech(ttsService: TtsService) {
        if (_uiState.value.isRecapSpeaking) {
            stopRecapSpeech(ttsService)
            return
        }
        val ready = _uiState.value.storyRecap as? StoryRecapState.Ready ?: return
        val generation = ++recapSpeechGeneration
        _uiState.update { it.copy(isRecapSpeaking = true) }
        val preferences = preferencesManager.getFilterPreferences()
        val sentences = (ready.ai as? AiRecapState.Ready)?.let { spokenParts(it.paragraphs, preferences, bookId) }
            ?: ready.recap.spokenSentences(preferences, bookId)
        ttsService.speakPreview(sentences, voiceProfiles.settingsFor(bookId)) {
            if (generation == recapSpeechGeneration) _uiState.update { it.copy(isRecapSpeaking = false) }
        }
    }

    /**
     * Dừng đọc phần nhắc lại nếu đang đọc.
     *
     * @param ttsService Service TTS đang bind.
     */
    fun stopRecapSpeech(ttsService: TtsService?) {
        if (!_uiState.value.isRecapSpeaking) return
        recapSpeechGeneration++
        ttsService?.stopPreview()
        _uiState.update { it.copy(isRecapSpeaking = false) }
    }

    /**
     * Gom chữ đã đọc của chương đang xem và vài chương trước rồi chọn câu trích.
     *
     * @param state Vị trí đọc dùng làm mốc cắt.
     * @return Phần nhắc lại, hoặc `null` khi chưa đủ chữ.
     * @throws Exception Lỗi nạp chương trước, khi vì thiếu chương đó mà không đủ chữ.
     */
    private suspend fun buildStoryRecap(state: ReaderUiState): StoryRecap? {
        val file = bookFile ?: return null
        val current = state.currentChapterIndex
        val chapterOf = { index: Int, sentences: List<TtsChunk> ->
            val title = state.chapters[index].title.ifBlank {
                context.getString(R.string.reader_chapter_number_format, index + 1)
            }
            RecapChapter(title, sentences)
        }
        var loadError: Exception? = null
        return withContext(Dispatchers.Default) {
            val previous = StoryRecapBuilder.previousChapters(current) { index ->
                try {
                    val html = loadRecapChapterHtml(file, state.chapters[index].entryName, index, state.contentVersion)
                    chapterOf(index, StoryRecapBuilder.sentences(html, state.filterPreferences))
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // Một chương hỏng không được làm mất phần nhắc lại của các chương còn lại.
                    Log.w("EpubPro_VM", "Skipped chapter $index in story recap", error)
                    loadError = error
                    null
                }
            }
            val read = StoryRecapBuilder.sentencesBeforePage(
                StoryRecapBuilder.sentences(state.displayedChapterHtml, state.filterPreferences),
                state.firstVisibleParagraphIndex,
                state.firstVisibleParagraphFraction
            )
            StoryRecapBuilder.build(previous + chapterOf(current, read)) ?: loadError?.let { throw it }
        }
    }

    /** Mở bảng "Gợi ý cho sách này" và quét sách ở nền để tìm dòng rác và từ đọc sai. */
    fun openSuggestionSheet() {
        val stateAtClick = _uiState.value
        if (stateAtClick.chapters.isEmpty()) return
        // Đang nạp chương thì bản đang đọc chưa chắc đã đúng, đợi nạp xong rồi mới quét.
        val pendingLoad = chapterLoadJob?.takeIf { it.isActive }
        suggestionJob?.cancel()
        _uiState.update { it.copy(suggestionSheet = SuggestionSheetState(), daysSinceLastRead = null) }
        suggestionJob = viewModelScope.launch {
            try {
                pendingLoad?.join()
                scanSuggestions(if (pendingLoad == null) stateAtClick else _uiState.value)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("EpubPro_VM", "Failed to scan for suggestions", error)
                updateSuggestionSheet { it.copy(isScanning = false, failed = true) }
            }
        }
    }

    /**
     * Quét từng chương theo đúng bản đang đọc, một lượt cho cả hai loại gợi ý; chương hỏng được bỏ qua.
     *
     * @param state Sách và bản đang đọc.
     * @throws IllegalStateException Khi chưa có file sách hoặc không đọc được chương nào.
     */
    private suspend fun scanSuggestions(state: ReaderUiState) {
        val file = checkNotNull(bookFile)
        val preferences = preferencesManager.getFilterPreferences()
        val dismissed = dismissedSuggestionStore.read(bookId)
        val finder = JunkLineFinder(preferences, dismissed)
        val readingFinder = ReadingFinder(preferences, dismissed, bookId)
        val sample = JunkLineFinder.sampleChapters(state.chapters.size)
        updateSuggestionSheet { it.copy(total = sample.size, chapterCount = state.chapters.size) }
        var readChapters = 0
        sample.forEachIndexed { position, index ->
            val header = state.chapters[index]
            try {
                val html = loadRecapChapterHtml(file, header.entryName, index, state.contentVersion)
                withContext(Dispatchers.Default) {
                    val paragraphs = TtsTextParser.paragraphTexts(html)
                    finder.addChapter(header.title, paragraphs)
                    val readCount = when {
                        index < state.currentChapterIndex -> paragraphs.size
                        index == state.currentChapterIndex -> state.firstVisibleParagraphIndex
                        else -> 0
                    }
                    readingFinder.addChapter(paragraphs, readCount)
                }
                readChapters++
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.w("EpubPro_VM", "Skipping unreadable chapter $index while scanning", error)
            }
            updateSuggestionSheet { it.copy(scanned = position + 1) }
        }
        check(readChapters > 0) { "No readable chapter" }
        // Từ điển nặng nên chỉ nạp khi cần; không có thì chữ Hán vẫn được gợi ý, chỉ để trống cách đọc.
        val converter = try {
            if (readingFinder.hasHan) hanVietConverter ?: convertStore.createConverter(bookId) else null
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Log.w("EpubPro_VM", "No Han-Viet dictionary for suggestions", error)
            null
        }
        val (items, readings) = withContext(Dispatchers.Default) {
            finder.suggestions() to readingFinder.suggestions { run ->
                converter?.convert(run, sentenceStart = false)?.text
                    ?.takeIf { text -> text.codePoints().noneMatch(Character::isIdeographic) }
            }
        }
        updateSuggestionSheet { it.copy(isScanning = false, items = items, readings = readings) }
    }

    /**
     * Đóng bảng gợi ý, hủy việc đang quét và dừng nghe thử.
     *
     * @param ttsService Service TTS đang bind.
     */
    fun closeSuggestionSheet(ttsService: TtsService?) {
        suggestionJob?.cancel()
        stopSuggestionPreview(ttsService)
        _uiState.update { it.copy(suggestionSheet = null) }
    }

    /**
     * Chọn hoặc bỏ chọn một gợi ý của tab đang mở.
     *
     * @param key Khóa của gợi ý.
     */
    fun toggleSuggestion(key: String) = updateSuggestionSheet {
        fun Set<String>.toggled() = if (key in this) this - key else this + key
        if (it.tab == SuggestionTab.JUNK) {
            it.copy(selected = it.selected.toggled())
        } else {
            it.copy(selectedReadings = it.selectedReadings.toggled())
        }
    }

    /**
     * Đổi tab của bảng gợi ý; dòng đang nghe thử bị dừng vì không còn thấy nút dừng.
     *
     * @param tab Tab mới.
     * @param ttsService Service TTS đang bind.
     */
    fun selectSuggestionTab(tab: SuggestionTab, ttsService: TtsService?) {
        stopSuggestionPreview(ttsService)
        updateSuggestionSheet { it.copy(tab = tab) }
    }

    /**
     * Ghi cách đọc người đọc đang gõ; gõ vào ô vốn trống thì chọn luôn dòng đó.
     *
     * @param key Khóa của gợi ý.
     * @param text Chữ trong ô.
     */
    fun editReading(key: String, text: String) = updateSuggestionSheet { sheet ->
        val wasBlank = sheet.readings.firstOrNull { it.key == key }?.let { sheet.readingText(it).isBlank() } == true
        sheet.copy(
            edited = sheet.edited + (key to text),
            selectedReadings = if (wasBlank && text.isNotBlank()) sheet.selectedReadings + key else sheet.selectedReadings
        )
    }

    /**
     * Nghe thử cách đọc của một dòng; đang nghe dòng đó thì dừng. Sách đang đọc sẽ tạm dừng.
     *
     * @param key Khóa của gợi ý.
     * @param ttsService Service TTS đang bind.
     */
    fun toggleSuggestionPreview(key: String, ttsService: TtsService?) {
        val sheet = _uiState.value.suggestionSheet ?: return
        if (sheet.previewingKey == key) {
            stopSuggestionPreview(ttsService)
            return
        }
        val item = sheet.readings.firstOrNull { it.key == key } ?: return
        val reading = sheet.readingText(item)
        if (reading.isBlank()) return
        ttsService ?: return
        val wasPlaying = TtsService.playerState.value.let {
            it is TtsPlayerState.Playing || it is TtsPlayerState.Preparing || it is TtsPlayerState.Loading
        }
        val generation = ++suggestionPreviewGeneration
        updateSuggestionSheet {
            it.copy(previewingKey = key, canResumeBook = it.canResumeBook || wasPlaying)
        }
        ttsService.speakPreview(listOf(item.previewText(reading)), voiceProfiles.settingsFor(bookId)) {
            if (generation == suggestionPreviewGeneration) updateSuggestionSheet { it.copy(previewingKey = null) }
        }
    }

    /**
     * Dừng nghe thử cách đọc nếu đang nghe.
     *
     * @param ttsService Service TTS đang bind.
     */
    fun stopSuggestionPreview(ttsService: TtsService?) {
        if (_uiState.value.suggestionSheet?.previewingKey == null) return
        suggestionPreviewGeneration++
        ttsService?.stopPreview()
        updateSuggestionSheet { it.copy(previewingKey = null) }
    }

    /**
     * Nghe tiếp sách sau khi nghe thử cách đọc.
     *
     * @param ttsService Service TTS đang bind.
     */
    fun resumeBookAfterSuggestionPreview(ttsService: TtsService?) {
        stopSuggestionPreview(ttsService)
        updateSuggestionSheet { it.copy(canResumeBook = false) }
        ttsService?.resume()
    }

    /** Áp dụng các gợi ý đã chọn; phần tương ứng đang tắt mà còn quy tắc cũ thì hỏi trước. */
    fun applySuggestions() {
        val isSpeech = _uiState.value.suggestionSheet?.tab == SuggestionTab.READING
        val revived = preferencesManager.getFilterPreferences().rulesRevivedByEnabling(isSpeech)
        if (revived > 0) {
            updateSuggestionSheet { it.copy(revivedRules = revived) }
        } else {
            confirmApplySuggestions(keepOldRules = true)
        }
    }

    /**
     * Thêm quy tắc cho các gợi ý đã chọn của tab đang mở: xóa cả đoạn (dòng rác) hoặc đổi cách đọc. Trang cập nhật
     * như khi thêm quy tắc từ vùng bôi đen.
     *
     * @param keepOldRules `false` thì tắt riêng từng quy tắc cũ.
     */
    fun confirmApplySuggestions(keepOldRules: Boolean) {
        val sheet = _uiState.value.suggestionSheet ?: return
        if (sheet.tab == SuggestionTab.JUNK) {
            val chosen = sheet.items.filter { it.key in sheet.selected }
            if (chosen.isEmpty()) return
            preferencesManager.updateFilterPreferences { it.withJunkRules(chosen, keepOldRules) }
            updateSuggestionSheet {
                it.copy(
                    items = it.items - chosen.toSet(),
                    selected = emptySet(),
                    appliedCount = chosen.size,
                    revivedRules = 0
                )
            }
        } else {
            val chosen = sheet.applicableReadings
            if (chosen.isEmpty()) return
            val rules = chosen.map { it to it.replacementFor(sheet.readingText(it)) }
            preferencesManager.updateFilterPreferences { it.withReadingRules(rules, keepOldRules) }
            updateSuggestionSheet {
                it.copy(
                    readings = it.readings - chosen.toSet(),
                    selectedReadings = it.selectedReadings - chosen.map { item -> item.key }.toSet(),
                    appliedReadingCount = chosen.size,
                    revivedRules = 0
                )
            }
        }
    }

    /** Đóng câu hỏi về quy tắc cũ, chưa áp dụng gì. */
    fun cancelApplySuggestions() = updateSuggestionSheet { it.copy(revivedRules = 0) }

    /** Bỏ qua các gợi ý đã chọn của tab đang mở để lần quét sau không hiện lại. */
    fun dismissSelectedSuggestions() {
        val sheet = _uiState.value.suggestionSheet ?: return
        val junk = if (sheet.tab == SuggestionTab.JUNK) sheet.items.filter { it.key in sheet.selected } else emptyList()
        val readings = if (sheet.tab == SuggestionTab.READING) {
            sheet.readings.filter { it.key in sheet.selectedReadings }
        } else {
            emptyList()
        }
        val dismissed = junk.map { DismissedSuggestion(it.pattern, it.isRegex) } +
            readings.map { DismissedSuggestion(it.pattern, it.isRegex, isReading = true) }
        if (dismissed.isEmpty()) return
        viewModelScope.launch {
            val saved = try {
                // Vẫn lưu xong khi người đọc rời màn ngay sau khi bấm.
                withContext(NonCancellable) { dismissedSuggestionStore.add(bookId, dismissed) }
                true
            } catch (error: IOException) {
                Log.e("EpubPro_VM", "Failed to save dismissed suggestions", error)
                false
            }
            updateSuggestionSheet {
                if (saved) {
                    it.copy(
                        items = it.items - junk.toSet(),
                        selected = it.selected - junk.map { item -> item.key }.toSet(),
                        readings = it.readings - readings.toSet(),
                        selectedReadings = it.selectedReadings - readings.map { item -> item.key }.toSet(),
                        saveFailed = false
                    )
                } else {
                    it.copy(saveFailed = true)
                }
            }
        }
    }

    /**
     * Sửa bảng gợi ý nếu đang mở.
     *
     * @param transform Nhận trạng thái hiện tại, trả trạng thái mới.
     */
    private fun updateSuggestionSheet(transform: (SuggestionSheetState) -> SuggestionSheetState) {
        _uiState.update { state ->
            state.suggestionSheet?.let { state.copy(suggestionSheet = transform(it)) } ?: state
        }
    }

    /**
     * Mở bảng "Giọng nhân vật": hiện bảng đã lưu và quét phần đã đọc để gợi ý tên.
     *
     * @param canAssign Giọng đang chọn gán được giọng nhân vật; `false` thì bảng chỉ giải thích nên không quét.
     */
    fun openCastSheet(canAssign: Boolean) {
        val stateAtClick = _uiState.value
        if (stateAtClick.chapters.isEmpty()) return
        castScanJob?.cancel()
        castWatchJob?.cancel()
        _uiState.update { it.copy(castSheet = CastSheetState(isSearching = canAssign)) }
        castWatchJob = viewModelScope.launch {
            voiceCastStore.observe(bookId).collect { cast -> updateCastSheet { it.copy(cast = cast) } }
        }
        if (!canAssign) return
        // Đang nạp chương thì chỉ số chương và HTML chưa khớp nhau, phải đợi để không lấy nhầm chữ chưa đọc.
        val pendingLoad = chapterLoadJob?.takeIf { it.isActive }
        castScanJob = viewModelScope.launch {
            val suggestions = try {
                pendingLoad?.join()
                findStoryNames(if (pendingLoad == null) stateAtClick else _uiState.value)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("EpubPro_VM", "Failed to scan character names", error)
                null
            }
            updateCastSheet {
                it.copy(isSearching = false, searchFailed = suggestions == null, suggestions = suggestions.orEmpty())
            }
        }
    }

    /**
     * Đóng bảng giọng nhân vật, hủy việc đang quét và dừng nghe thử.
     *
     * @param ttsService Service TTS đang bind.
     */
    fun closeCastSheet(ttsService: TtsService?) {
        castScanJob?.cancel()
        castWatchJob?.cancel()
        stopCastPreview(ttsService)
        _uiState.update { it.copy(castSheet = null) }
    }

    /**
     * Gán giọng cho một nhân vật.
     *
     * @param name Tên nhân vật.
     * @param voiceId Giọng mới; `null` là giống giọng lời thoại.
     */
    fun assignCastVoice(name: String, voiceId: String?) = editCast { CastEditor.assignVoice(it, name, voiceId) }

    /**
     * Gộp hai tên là một người.
     *
     * @param source Tên thành cách gọi khác.
     * @param target Tên giữ lại.
     */
    fun mergeCastNames(source: String, target: String) = editCast { CastEditor.merge(it, source, target) }

    /**
     * Tách một cách gọi khác thành người riêng.
     *
     * @param alias Cách gọi cần tách.
     */
    fun splitCastAlias(alias: String) = editCast { CastEditor.split(it, alias) }

    /**
     * Bỏ một người khỏi danh sách và không gợi ý lại khi bảng còn mở.
     *
     * @param name Tên người cần bỏ.
     */
    fun removeCastName(name: String) {
        val person = _uiState.value.castSheet?.cast?.firstOrNull { it.name == name }
        val keys = (person?.allNames ?: listOf(name)).map(CharacterVoice::nameKey)
        updateCastSheet { it.copy(hidden = it.hidden + keys) }
        editCast { CastEditor.remove(it, name) }
    }

    /**
     * Thêm một nhân vật bị sót.
     *
     * @param name Tên người đọc gõ.
     */
    fun addCastName(name: String) {
        updateCastSheet { it.copy(hidden = it.hidden - CharacterVoice.nameKey(name)) }
        editCast { CastEditor.add(it, name) }
    }

    /**
     * Nghe thử một giọng cho nhân vật, không cần gán trước; đang nghe đúng giọng đó thì dừng. Sách đang đọc sẽ tạm dừng.
     *
     * @param name Tên nhân vật.
     * @param voiceId Giọng cần nghe; `null` là giọng nhân vật dùng khi chưa có giọng riêng.
     * @param ttsService Service TTS đang bind.
     */
    fun toggleCastPreview(name: String, voiceId: String?, ttsService: TtsService?) {
        val sheet = _uiState.value.castSheet ?: return
        if (sheet.preview.statusOf(name, voiceId) != VoicePreviewStatus.IDLE) {
            stopCastPreview(ttsService)
            return
        }
        ttsService ?: return
        val wasPlaying = TtsService.playerState.value.let {
            // Loading: đang sang chương, nghe thử lúc này cũng làm sách tạm dừng.
            it is TtsPlayerState.Playing || it is TtsPlayerState.Preparing || it is TtsPlayerState.Loading
        }
        val generation = ++castPreviewGeneration
        updateCastSheet {
            it.copy(preview = VoicePreview(name, voiceId), canResumeBook = it.canResumeBook || wasPlaying)
        }
        val settings = voiceProfiles.settingsFor(bookId)
        ttsService.speakPreview(
            sentences = listOf(context.getString(R.string.reader_cast_sample, name)),
            settings = settings.withDialogueVoice(voiceId, settings.dialogueVoiceId),
            onStarted = {
                if (generation == castPreviewGeneration) {
                    updateCastSheet { it.copy(preview = it.preview?.copy(isLoading = false)) }
                }
            }
        ) {
            if (generation == castPreviewGeneration) updateCastSheet { it.copy(preview = null) }
        }
    }

    /**
     * Dừng nghe thử giọng nhân vật nếu đang nghe.
     *
     * @param ttsService Service TTS đang bind.
     */
    fun stopCastPreview(ttsService: TtsService?) {
        if (_uiState.value.castSheet?.preview == null) return
        castPreviewGeneration++
        ttsService?.stopPreview()
        updateCastSheet { it.copy(preview = null) }
    }

    /**
     * Nghe tiếp sách sau khi nghe thử.
     *
     * @param ttsService Service TTS đang bind.
     */
    fun resumeBookAfterCastPreview(ttsService: TtsService?) {
        stopCastPreview(ttsService)
        updateCastSheet { it.copy(canResumeBook = false) }
        ttsService?.resume()
    }

    /**
     * Sửa trạng thái bảng giọng nhân vật nếu bảng còn mở.
     *
     * @param transform Phép sửa.
     */
    private fun updateCastSheet(transform: (CastSheetState) -> CastSheetState) {
        _uiState.update { state -> state.castSheet?.let { state.copy(castSheet = transform(it)) } ?: state }
    }

    /**
     * Sửa bảng nhân vật đã lưu của sách; không ghi được thì báo trên bảng.
     *
     * @param transform Nhận bảng đang lưu, trả bảng mới.
     */
    private fun editCast(transform: (List<CharacterVoice>) -> List<CharacterVoice>) {
        val previousEdit = castEditJob
        castEditJob = viewModelScope.launch {
            // Lưu theo đúng thứ tự bấm, và vẫn lưu xong khi người đọc rời màn ngay sau đó.
            val saved = withContext(NonCancellable) {
                previousEdit?.join()
                runCatching { voiceCastStore.update(bookId, transform) }.isSuccess
            }
            updateCastSheet { it.copy(saveFailed = !saved) }
        }
    }

    /**
     * Quét phần đã đọc hoặc đã nghe để gợi ý tên nhân vật.
     *
     * @param state Bản đang đọc và chỗ đang xem.
     * @return Tên gợi ý.
     * @throws IllegalStateException Khi chưa có file sách.
     */
    private suspend fun findStoryNames(state: ReaderUiState): List<NameCandidate> {
        val file = checkNotNull(bookFile)
        val mark = CastNameSource.mark(
            state.ttsPlayerState,
            bookId,
            StoryMark(state.currentChapterIndex, state.firstVisibleParagraphIndex, state.firstVisibleParagraphFraction)
        )
        val paragraphs = CastNameSource.paragraphsBefore(mark) { index ->
            val header = state.chapters.getOrNull(index)
            val html = when {
                header == null -> ""
                index == state.currentChapterIndex -> state.displayedChapterHtml
                else -> loadRecapChapterHtml(file, header.entryName, index, state.contentVersion)
            }
            withContext(Dispatchers.Default) { StoryRecapBuilder.sentences(html, state.filterPreferences) }
        }
        return withContext(Dispatchers.Default) { StoryNameFinder.find(paragraphs) }
    }

    /** Mở bảng "Hỏi về truyện". */
    fun openStoryAsk() {
        if (_uiState.value.chapters.isEmpty()) return
        dismissComeBackCard()
        storyAskController.open()
    }

    /**
     * Mở bảng "Hỏi về truyện" cho đoạn đang bôi đen.
     *
     * @param selectedText Chữ được bôi đen.
     * @param selection Vị trí vùng chọn; `null` khi không định vị được.
     */
    fun openStoryAskAbout(selectedText: String, selection: ReaderTextSelection?) {
        val text = selection?.text ?: selectedText
        if (text.isBlank()) return
        val end = selection?.end?.let { ReadRange.position(it.paragraphIndex, it.fraction) }
        // Đang nạp chương khác thì vùng chọn không còn ứng với chương đang ghi trong trạng thái.
        val isSettled = chapterLoadJob?.isActive != true
        dismissComeBackCard()
        storyAskController.open(AskSelection(text, _uiState.value.currentChapterIndex, end.takeIf { isSettled }))
    }

    /** Đóng bảng "Hỏi về truyện". */
    fun closeStoryAsk() = storyAskController.close()

    /**
     * Hỏi một câu về phần đã đọc.
     *
     * @param question Câu hỏi.
     */
    fun askStory(question: String) = storyAskController.ask(question)

    /**
     * Cho phép hoặc thôi gửi đoạn đã đọc cho AI ở sách này. Chưa có API key thì mở cấu hình AI.
     *
     * @param allowed Lựa chọn mới.
     */
    fun allowAskAi(allowed: Boolean) {
        if (storyAskController.setAiAllowed(allowed)) return
        closeStoryAsk()
        openAiBottomSheet()
        _uiState.update { it.copy(aiError = context.getString(R.string.ai_error_missing_key)) }
    }

    /**
     * Bật hoặc tắt dùng chung phần đã đọc của sách này với các máy cùng tài khoản.
     *
     * @param isShared Lựa chọn mới.
     */
    fun shareReadHistory(isShared: Boolean) = storyAskController.setShared(isShared)

    /** Ghi nhận người đọc đã đọc hết phần trước trang này. */
    fun markEarlierRead() = storyAskController.markEarlierRead()

    /**
     * Xem lại một câu đã hỏi.
     *
     * @param question Câu trong lịch sử.
     */
    fun showStoryQuestion(question: StoryQuestion) = storyAskController.show(question)

    /**
     * Xóa một câu đã hỏi.
     *
     * @param question Câu cần xóa.
     */
    fun deleteStoryQuestion(question: StoryQuestion) = storyAskController.delete(question)

    /** Xóa mọi câu đã hỏi của sách này. */
    fun clearStoryQuestions() = storyAskController.clearHistory()

    /**
     * Đóng bảng rồi mở tới chỗ của đoạn làm nguồn, vẫn quay về được chỗ đang đọc.
     *
     * @param passage Đoạn người đọc bấm vào.
     */
    fun openStoryPassage(passage: StoryPassage) {
        closeStoryAsk()
        openSavedPlace(passage.chapterIndex, ReaderTextPosition(passage.paragraphIndex, passage.fraction).toLocator())
    }

    /**
     * Lấy bản sách và chỗ đang đọc cho phần hỏi đáp, chờ chương đang nạp xong để không lấy nhầm vị trí.
     *
     * @return Bản sách, `null` khi chưa mở được.
     */
    private suspend fun storyAskSource(): StoryAskSource? {
        chapterLoadJob?.takeIf { it.isActive }?.join()
        val state = _uiState.value
        val file = bookFile ?: return null
        if (state.chapters.isEmpty()) return null
        return StoryAskSource(
            titles = state.chapters.map { it.title },
            currentIndex = state.currentChapterIndex,
            pageStart = ReadRange.position(state.firstVisibleParagraphIndex, state.firstVisibleParagraphFraction),
            isAtBookEnd = state.currentChapterIndex == state.chapters.lastIndex &&
                state.totalPagesInChapter > 0 && state.currentPageInChapter >= state.totalPagesInChapter,
            isConverted = state.convertEnabled && state.convertedChapterHtml != null,
            isAiVersion = state.contentVersion == ReaderContentVersion.AI,
            displayTitle = { index ->
                state.chapters.getOrNull(index)?.title.orEmpty().ifBlank {
                    context.getString(R.string.reader_chapter_number_format, index + 1)
                }
            },
            loadSentences = { index ->
                val html = loadRecapChapterHtml(file, state.chapters[index].entryName, index, state.contentVersion)
                withContext(Dispatchers.Default) { StoryRecapBuilder.sentences(html, state.filterPreferences) }
            }
        )
    }

    /** Mở bảng "Soát lỗi truyện". */
    fun openStoryCheck() {
        if (_uiState.value.chapters.isEmpty()) return
        dismissComeBackCard()
        storyCheckController.open()
    }

    /** Đóng bảng "Soát lỗi truyện". */
    fun closeStoryCheck() = storyCheckController.close()

    /** Soát lại cả sách. */
    fun rescanStory() = storyCheckController.rescan()

    /**
     * Bỏ qua một phát hiện, hoặc đưa nó trở lại danh sách.
     *
     * @param issue Phát hiện.
     * @param isIgnored `true` để bỏ qua.
     */
    fun setStoryIssueIgnored(issue: StoryIssue, isIgnored: Boolean) = storyCheckController.setIgnored(issue, isIgnored)

    /**
     * Cho xem góp ý sẽ gửi về một lỗi.
     *
     * @param issue Lỗi muốn báo.
     */
    fun previewStoryReport(issue: StoryIssue) = storyCheckController.previewReport(issue)

    /** Gửi góp ý đang xem. */
    fun sendStoryReport() = storyCheckController.sendReport()

    /** Thôi không gửi góp ý. */
    fun cancelStoryReport() = storyCheckController.cancelReport()

    /**
     * Tải bản trên trang của chương có lỗi để so.
     *
     * @param issue Lỗi của chương.
     */
    fun reloadStoryChapter(issue: StoryIssue) = storyCheckController.reload(issue)

    /** Thay chương bằng bản vừa so. */
    fun acceptReloadedChapter() = storyCheckController.acceptReload()

    /** Giữ bản đang có của chương. */
    fun cancelReloadedChapter() = storyCheckController.cancelReload()

    /**
     * Đóng bảng rồi mở tới chỗ có vẻ lỗi, vẫn quay về được chỗ đang đọc.
     *
     * @param issue Phát hiện.
     */
    fun openStoryIssue(issue: StoryIssue) {
        closeStoryCheck()
        if (issue.excerpt.isBlank()) {
            openSavedPlace(issue.chapterIndex, "")
        } else {
            openTextMatch(ReaderTextJump(issue.chapterIndex, issue.excerpt, 0, minOf(issue.excerpt.length, ISSUE_MATCH_LENGTH)))
        }
    }

    /**
     * Lấy bản sách đang mở cho phần soát lỗi.
     *
     * @return Bản sách, `null` khi chưa mở được.
     */
    private suspend fun storyCheckBook(): StoryCheckBook? {
        val file = bookFile ?: return null
        val state = _uiState.value
        val novelId = state.book?.onlineNovelId?.takeIf { it.isNotBlank() }
        val descriptors = state.chapters.map { ChapterDescriptor(it.index, it.title, it.entryName, it.countsAsServerChapter) }
        val size = withContext(Dispatchers.IO) { file.length() }
        return StoryCheckBook(
            title = state.book?.title.orEmpty(),
            signature = "$STORY_CHECK_VERSION:${file.name}:$size:${descriptors.size}",
            chapterCount = descriptors.size,
            readChapters = alignWithChapters(readRanges.get(bookId), state.chapters.map { it.title })
                .filterValues { it.isWhole }.keys,
            serverNovelId = novelId,
            serverChapterNumber = { ChapterNumberNormalizer.toCanonicalChapterNumber(descriptors, it, novelId) },
            isWebNovel = state.isWebNovel
        )
    }

    /**
     * Đọc chữ từng đoạn của một chương trong file hiện tại, cùng cách chia đoạn với vị trí đọc.
     *
     * @param chapterIndex Vị trí chương.
     * @return Các đoạn.
     * @throws Exception Khi không đọc được chương.
     */
    private suspend fun chapterParagraphs(chapterIndex: Int): List<String> {
        val html = epubEngine.loadChapterHtml(checkNotNull(bookFile), _uiState.value.chapters[chapterIndex].entryName)
        return withContext(Dispatchers.Default) { TtsTextParser.paragraphTexts(html) }
    }

    /**
     * Dời mọi vị trí đã lưu trong một chương sang bản vừa thay, rồi nạp lại nếu đang mở gần đó.
     *
     * @param chapterIndex Chương vừa thay.
     * @param oldParagraphs Chữ từng đoạn của bản cũ.
     */
    private suspend fun onChapterReplaced(chapterIndex: Int, oldParagraphs: List<String>) {
        refreshAppendedChapters()
        val remap = ParagraphRemap(oldParagraphs, chapterParagraphs(chapterIndex))
        bookmarkRepository.getBookmarksForBook(bookId).first().filter { it.chapterIndex == chapterIndex }.forEach {
            bookmarkRepository.addBookmark(it.copy(cfi = remap.map(it.cfi)))
        }
        bookmarkRepository.getHighlightsForBook(bookId).first().filter { it.chapterIndex == chapterIndex }.forEach {
            bookmarkRepository.addHighlight(it.copy(startCfi = remap.map(it.startCfi), endCfi = remap.map(it.endCfi)))
        }
        listeningPlaces.get(bookId)?.takeIf { it.point.chapterIndex == chapterIndex }?.let { place ->
            val point = remap.map(EpubParagraphPosition(place.point.paragraphIndex, place.point.paragraphFraction))
            listeningPlaces.save(
                place.copy(point = place.point.copy(paragraphIndex = point.index, paragraphFraction = point.fraction))
            )
        }
        // Đọc dở bản cũ thì không biết đã đọc phần nào của bản mới; đã đọc trọn thì vẫn coi là đã đọc.
        val read = readRanges.get(bookId)
        if (read[chapterIndex]?.isWhole == false) readRanges.replace(bookId, (read - chapterIndex).values.toList())

        val state = _uiState.value
        if (abs(state.currentChapterIndex - chapterIndex) > 1) return
        val here = EpubParagraphPosition(state.firstVisibleParagraphIndex, state.firstVisibleParagraphFraction)
        val target = if (state.currentChapterIndex == chapterIndex) remap.map(here) else here
        openChapterAt(state.currentChapterIndex) { target }
    }

    /** Ghi lại những trang đã đọc xong, để phần hỏi đáp chỉ dùng chữ người đọc đã thấy. */
    private suspend fun trackReadPages() {
        val tracker = PageReadTracker()
        _uiState.filter { !it.isLoading }.map { state ->
            state.chapters.getOrNull(state.currentChapterIndex)?.title to ShownPage(
                chapterIndex = state.currentChapterIndex,
                page = state.currentPageInChapter,
                totalPages = state.totalPagesInChapter,
                position = ReadRange.position(state.firstVisibleParagraphIndex, state.firstVisibleParagraphFraction)
            )
        }.distinctUntilChanged().collect { (title, page) ->
            if (title == null) return@collect
            val (chapterIndex, range) = tracker.onPage(page, SystemClock.elapsedRealtime()) ?: return@collect
            val readTitle = _uiState.value.chapters.getOrNull(chapterIndex)?.title.orEmpty()
            readRanges.add(bookId, chapterIndex, readTitle, range)
        }
    }

    /**
     * Mở bảng "Người này là ai?" cho chữ đang bôi đen, chỉ tra trong phần đứng trước chỗ bôi đen.
     *
     * @param selectedText Chữ được bôi đen.
     * @param selection Vị trí vùng chọn; `null` khi không định vị được, lúc đó lấy đầu trang làm mốc.
     */
    fun openCharacterIntro(selectedText: String, selection: ReaderTextSelection?) {
        val stateAtClick = _uiState.value
        if (stateAtClick.chapters.isEmpty()) return
        characterIntroJob?.cancel()
        val matcher = StoryNameMatcher.from(selectedText.ifBlank { selection?.text.orEmpty() })
        if (matcher == null) {
            _uiState.update { it.copy(characterIntro = CharacterIntroState.NotAName, daysSinceLastRead = null) }
            return
        }
        // Đang nạp chương thì chỉ số chương và HTML chưa khớp nhau, phải đợi để không lấy nhầm chữ chưa đọc.
        val pendingLoad = chapterLoadJob?.takeIf { it.isActive }
        _uiState.update { it.copy(characterIntro = CharacterIntroState.Loading(), daysSinceLastRead = null) }
        characterIntroJob = viewModelScope.launch {
            val result = try {
                pendingLoad?.join()
                val state = if (pendingLoad == null) stateAtClick else _uiState.value
                // Chương đã đổi thì vùng chọn thuộc chương cũ, không dùng làm mốc cho chương mới.
                val mark = selection?.start?.takeIf { state.currentChapterIndex == stateAtClick.currentChapterIndex }
                    ?: ReaderTextPosition(state.firstVisibleParagraphIndex, state.firstVisibleParagraphFraction)
                findCharacterIntro(matcher, state, mark)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("EpubPro_VM", "Failed to look up character", error)
                CharacterIntroState.Failed
            }
            _uiState.update { it.copy(characterIntro = result) }
        }
    }

    /** Đóng bảng "Người này là ai?" và hủy việc đang tìm. */
    fun closeCharacterIntro() {
        characterIntroJob?.cancel()
        _uiState.update { it.copy(characterIntro = null) }
    }

    /**
     * Đóng bảng rồi mở tới chỗ của câu trích, vẫn quay về được chỗ đang đọc.
     *
     * @param quote Câu người đọc bấm vào.
     */
    fun openCharacterQuote(quote: CharacterQuote) {
        closeCharacterIntro()
        openSavedPlace(quote.chapterIndex, ReaderTextPosition(quote.paragraphIndex, quote.fraction).toLocator())
    }

    /**
     * Lập nốt chỉ mục nếu cần rồi tra tên trong phần đã đọc.
     *
     * @param matcher Tên cần tra.
     * @param state Bản đang đọc và chương đang xem.
     * @param mark Mốc chặn lộ truyện trong chương đang xem.
     * @return Trạng thái để hiển thị.
     */
    private suspend fun findCharacterIntro(
        matcher: StoryNameMatcher,
        state: ReaderUiState,
        mark: ReaderTextPosition
    ): CharacterIntroState {
        val file = bookFile ?: return CharacterIntroState.Failed
        val mode = when {
            // Kể cả khi đang đọc bản AI: chỉ mục của sách này là chữ Hán nên không tra được tên tiếng Việt.
            state.convertEnabled && state.convertedChapterHtml != null -> CharacterSearchMode.CONVERTED
            state.contentVersion == ReaderContentVersion.AI -> CharacterSearchMode.AI
            else -> CharacterSearchMode.ORIGINAL
        }
        if (mode != CharacterSearchMode.CONVERTED && !isIndexedBefore(state.currentChapterIndex)) {
            searchIndexer.fillGaps(bookId).collect { progress ->
                showCharacterIntroProgress(progress.indexedChapters, progress.totalChapters, isIndexing = true)
            }
            // Lập không xong thì không biết tên đã xuất hiện hay chưa, đừng báo là lần đầu.
            if (!isIndexedBefore(state.currentChapterIndex)) return CharacterIntroState.Failed
            _uiState.update { it.copy(characterIntro = CharacterIntroState.Loading()) }
        }
        val finder = CharacterIntroFinder(
            chapterTitle = { index ->
                state.chapters[index].title.ifBlank {
                    context.getString(R.string.reader_chapter_number_format, index + 1)
                }
            },
            loadSentences = { index ->
                val html = loadRecapChapterHtml(file, state.chapters[index].entryName, index, state.contentVersion)
                withContext(Dispatchers.Default) { StoryRecapBuilder.sentences(html, state.filterPreferences) }
            },
            indexedChapters = { range -> searchRepository.readIndexedChapters(bookId, range) }
        )
        val currentSentences = withContext(Dispatchers.Default) {
            StoryRecapBuilder.sentences(state.displayedChapterHtml, state.filterPreferences)
        }
        val intro = finder.find(
            matcher = matcher,
            mode = mode,
            currentIndex = state.currentChapterIndex,
            currentSentences = currentSentences,
            mark = mark,
            displayRules = state.filterPreferences,
            onProgress = { scanned, total -> showCharacterIntroProgress(scanned, total, isIndexing = false) }
        )
        val isAiVersion = state.contentVersion == ReaderContentVersion.AI
        return intro?.let { CharacterIntroState.Ready(it, isAiVersion) }
            ?: CharacterIntroState.FirstSeenHere(isAiVersion)
    }

    /**
     * Cho biết các chương trước một chương đã có đủ dữ liệu tìm kiếm hay chưa.
     *
     * @param chapterIndex Chương đang đọc.
     * @return `true` khi đủ, kể cả khi không có chương nào đứng trước.
     */
    private suspend fun isIndexedBefore(chapterIndex: Int): Boolean =
        chapterIndex == 0 || searchRepository.getIndexedChapterIndices(bookId).containsAll((0 until chapterIndex).toList())

    /**
     * Cập nhật tiến độ trên bảng đang tìm.
     *
     * @param done Số chương đã xong.
     * @param total Tổng số chương.
     * @param isIndexing `true` khi đang lập dữ liệu tìm kiếm.
     */
    private fun showCharacterIntroProgress(done: Int, total: Int, isIndexing: Boolean) {
        _uiState.update { it.copy(characterIntro = CharacterIntroState.Loading(done, total, isIndexing)) }
    }

    /**
     * Nạp một chương trước theo đúng bản đang đọc: AI đã lưu, Convert, hoặc gốc.
     *
     * @param file File sách.
     * @param entryName Tên mục của chương trong file sách.
     * @param index Vị trí chương trong sách.
     * @param version Bản nội dung đang đọc.
     * @return HTML của chương.
     */
    private suspend fun loadRecapChapterHtml(
        file: File,
        entryName: String,
        index: Int,
        version: ReaderContentVersion
    ): String {
        val original = epubEngine.loadChapterHtml(file, entryName)
        val polished = if (version == ReaderContentVersion.AI) {
            withContext(Dispatchers.IO) { aiVietnameseService.loadCachedChapter(bookId, index, original)?.html }
        } else {
            null
        }
        return polished ?: convertChapterHtml(original)?.html ?: original
    }

    /**
     * Bật tự cuộn (hoặc tự lật trang khi đọc kiểu lật ngang), đang bật thì tắt. Đang nghe thì tạm dừng giọng đọc, vì
     * hai bên cùng đưa trang đi.
     *
     * @param ttsService Service TTS đang bind.
     */
    fun toggleAutoScroll(ttsService: TtsService?) {
        if (_autoScroll.value.isOn) {
            stopAutoScroll()
            return
        }
        val savedSpeed = preferencesManager.autoScrollWordsPerMinute
        val speed = startingWordsPerMinute(savedSpeed, readingPace.charactersPerMinute)
        preferencesManager.autoScrollWordsPerMinute = speed
        if (_uiState.value.isTtsSpeaking) ttsService?.pause()
        _autoScroll.value = AutoScrollState(
            isOn = true,
            wordsPerMinute = speed,
            messageRes = R.string.reader_auto_scroll_hint.takeIf { savedSpeed == 0 }
        )
        _uiState.update { it.copy(showControls = false) }
    }

    /** Tạm dừng tự cuộn, giữ thanh điều khiển để người đọc bấm tiếp tục. */
    fun pauseAutoScroll() {
        _autoScroll.update { it.copy(isPaused = it.isOn) }
    }

    /** Chạy tiếp và ẩn thanh công cụ, vì thanh công cụ đang mở thì trang đứng yên. */
    fun resumeAutoScroll() {
        _autoScroll.update { it.copy(isPaused = false) }
        _uiState.update { it.copy(showControls = false) }
    }

    /**
     * Đổi tốc độ tự cuộn và nhớ cho lần sau.
     *
     * @param steps Số nấc: dương là nhanh hơn, âm là chậm hơn.
     */
    fun changeAutoScrollSpeed(steps: Int) {
        _autoScroll.update { it.changeSpeed(steps) }
        preferencesManager.autoScrollWordsPerMinute = _autoScroll.value.wordsPerMinute
    }

    /** Tắt tự cuộn. */
    fun stopAutoScroll() {
        _autoScroll.update { it.copy(isOn = false, isPaused = false) }
    }

    /** Tự cuộn đã đi hết chương cuối của sách. */
    fun onAutoScrollFinished() {
        stopAutoScroll()
        _autoScroll.update { it.copy(messageRes = R.string.reader_auto_scroll_finished) }
    }

    /** Lời nhắn của tự cuộn đã hiện xong. */
    fun consumeAutoScrollMessage() {
        _autoScroll.update { it.copy(messageRes = null) }
    }

    /**
     * Cập nhật locator chính xác của đầu trang.
     *
     * @param cfi Locator của đoạn đầu trang.
     * @param reloadToken Lần nạp chương mà trang đang giữ, như ở [updatePageMetrics].
     */
    fun updateCfiPosition(cfi: String, reloadToken: Int) {
        val state = _uiState.value
        if (state.isLoading || reloadToken != state.chapterReloadToken) return
        _uiState.update {
            if (isParagraphLocatorFor(cfi, it.firstVisibleParagraphIndex)) {
                it.copy(currentCfi = cfi, firstVisibleParagraphFraction = parseParagraphFraction(cfi))
            } else {
                it.copy(currentCfi = cfi)
            }
        }
        saveProgress()
    }

    /**
     * Cho biết trang đang hiện có phải do giọng đọc đưa tới không; nếu phải thì không ghi làm chỗ đọc.
     *
     * @param state Trạng thái reader hiện tại.
     * @return `true` khi không được lưu.
     */
    private fun isPageHeldByListening(state: ReaderUiState): Boolean =
        listeningPageHold.isHeld(state.currentChapterIndex to state.currentCfi)

    /** Màn đọc hiện lại sau khi ở nền: trang giọng đọc vừa đưa tới lúc này mới báo vị trí, chưa được ghi ngay. */
    fun onReaderShownAgain() = listeningPageHold.onScreenShown()

    private fun saveProgress(triggerOverride: ReadingProgressSyncTrigger? = null) {
        if (isPageHeldByListening(_uiState.value)) return
        val saveVersion = ++progressSaveVersion
        progressSaveJob?.cancel()
        progressSaveJob = viewModelScope.launch {
            if (!shouldPersistReadingProgress(_uiState.value, isFlush = false)) {
                return@launch
            }
            kotlinx.coroutines.delay(200) // 200ms debounce cho ghi Room cục bộ
            if (saveVersion != progressSaveVersion) return@launch
            val state = _uiState.value
            if (!shouldPersistReadingProgress(state, isFlush = false)) {
                return@launch
            }

            if (isPageHeldByListening(state)) return@launch
            val position = PushedReaderPosition.of(state)
            if (triggerOverride == null && position == lastPushedPosition) return@launch
            if (triggerOverride == null && adoptingRemotePosition) {
                // Vị trí vừa mở theo server: chỉ ghi Room, coi như đã đẩy để lần lật trang sau mới đẩy.
                adoptingRemotePosition = false
                lastPushedPosition = position
                lastSyncedChapterIndex = state.currentChapterIndex
                bookRepository.saveReadingProgress(
                    ReadingProgress(
                        bookId = bookId,
                        currentCfi = state.currentCfi,
                        chapterIndex = state.currentChapterIndex,
                        pageIndex = state.currentPageInChapter,
                        progressPercentage = calculateReaderProgress(state),
                        totalChapters = state.chapters.size,
                        updatedAt = System.currentTimeMillis()
                    )
                )
                return@launch
            }

            val now = System.currentTimeMillis()
            val overallProgress = calculateReaderProgress(state)
            val localProgress = ReadingProgress(
                bookId = bookId,
                currentCfi = state.currentCfi,
                chapterIndex = state.currentChapterIndex,
                pageIndex = state.currentPageInChapter,
                progressPercentage = overallProgress,
                totalChapters = state.chapters.size,
                updatedAt = now
            )
            bookRepository.saveReadingProgress(localProgress)

            if (holdRemoteSync) {
                // lastSyncedChapterIndex giữ nguyên để lần lưu đầu sau khi nhả giữ được đẩy ngay.
                scheduleWidgetProjection(state, overallProgress, saveVersion)
                return@launch
            }

            // Dựng sẵn bảng ánh xạ để payload luôn có mốc đoạn web: PUT thiếu mốc sẽ làm server xóa mốc cũ.
            ensureWebAnchorMap(state)

            val chapterChanged = lastSyncedChapterIndex != state.currentChapterIndex
            lastSyncedChapterIndex = state.currentChapterIndex
            val effectiveTrigger = triggerOverride ?: if (chapterChanged) {
                ReadingProgressSyncTrigger.IMMEDIATE
            } else {
                ReadingProgressSyncTrigger.DEBOUNCED
            }
            readingProgressSyncCoordinator.scheduleSync(
                syncPayload = buildSyncPayload(state, overallProgress, now),
                trigger = effectiveTrigger
            )
            lastPushedPosition = position

            scheduleWidgetProjection(state, overallProgress, saveVersion)
        }
    }

    /** Học tốc độ đọc theo từng lần lật trang và cập nhật [minutesLeftInChapter]. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private suspend fun trackReadingPace() {
        val characters = _uiState.map { it.currentChapterIndex to it.displayedChapterHtml }
            .distinctUntilChanged()
            .mapLatest { (chapterIndex, html) -> chapterIndex to countReadableCharacters(html) }
            .flowOn(Dispatchers.Default)
        val pages = combine(_uiState, _autoScroll) { state, auto ->
            ReadingPage(
                chapterIndex = state.currentChapterIndex,
                page = state.currentPageInChapter,
                totalPages = state.totalPagesInChapter,
                isListening = state.isTtsSpeaking,
                autoCharactersPerMinute = auto.charactersPerMinute.takeIf { auto.isOn }
            )
        }.distinctUntilChanged()
        combine(characters, pages, ::Pair).collect { (counted, page) ->
            // Vừa sang chương: số ký tự của chương cũ không dùng cho trang của chương mới.
            val count = counted.second.takeIf { counted.first == page.chapterIndex } ?: 0
            if (readingPace.onPage(page, count, SystemClock.elapsedRealtime())) {
                preferencesManager.readingPace = readingPace.charactersPerMinute
            }
            _minutesLeftInChapter.value = readingPace.minutesLeft(page, count)
        }
    }

    /** Gọi khi app xuống nền: dừng tự cuộn và không tính thời gian vắng mặt vào tốc độ đọc. */
    fun onReaderHidden() {
        pauseAutoScroll()
        readingPace.leave()
        flushPendingProgress()
    }

    /**
     * Ghi ngay progress cuối cùng vào Room và đẩy đồng bộ lên backend trên scope toàn ứng dụng
     * (bỏ qua debounce, không bị hủy khi `ViewModel.onCleared()` chạy lúc đóng màn hình đọc).
     */
    fun flushPendingProgress() {
        val state = _uiState.value
        if (!shouldPersistReadingProgress(state, isFlush = true)) return
        if (isPageHeldByListening(state)) return
        // Chưa rõ server có tiến độ mới hơn không: không đẩy vị trí lúc mở sách đè lên server.
        // Room đã được saveProgress() ghi theo từng lần lật trang.
        if (holdRemoteSync) return
        // Chưa lật trang kể từ lần đẩy trước: không đóng dấu thời gian mới cho vị trí cũ.
        val position = PushedReaderPosition.of(state)
        if (position == lastPushedPosition) return
        // Vừa mở theo mốc server mà chưa lật trang: server đang giữ mốc chính xác hơn.
        if (adoptingRemotePosition) return

        progressSaveVersion++
        progressSaveJob?.cancel()
        val now = System.currentTimeMillis()
        val overallProgress = calculateReaderProgress(state)
        val localProgress = ReadingProgress(
            bookId = bookId,
            currentCfi = state.currentCfi,
            chapterIndex = state.currentChapterIndex,
            pageIndex = state.currentPageInChapter,
            progressPercentage = overallProgress,
            totalChapters = state.chapters.size,
            updatedAt = now
        )
        lastSyncedChapterIndex = state.currentChapterIndex
        readingProgressSyncCoordinator.persistLocalAndScheduleSync(
            localProgress = localProgress,
            syncPayload = buildSyncPayload(state, overallProgress, now),
            trigger = ReadingProgressSyncTrigger.IMMEDIATE
        )
        lastPushedPosition = position
    }

    /**
     * Tạo payload đồng bộ tiến độ đọc với số chương 1-based chuẩn (đã khử lệch bìa/mục lục của EPUB),
     * tỷ lệ tiến độ trong chương và đoạn text neo để đồng bộ chính xác với web/app khác.
     *
     * @param state Trạng thái reader hiện tại.
     * @param overallProgress Tỷ lệ tiến độ tổng thể của cuốn sách (`0f..1f`).
     * @param updatedAt Thời điểm ghi nhận (UTC epoch millis).
     * @return [ReadingProgressSyncPayload] đã chuẩn hóa.
     */
    private fun buildSyncPayload(
        state: ReaderUiState,
        overallProgress: Float,
        updatedAt: Long
    ): ReadingProgressSyncPayload {
        val descriptors = state.chapters.map { header ->
            ChapterDescriptor(
                index = header.index,
                title = header.title,
                entryName = header.entryName,
                countsAsServerChapter = header.countsAsServerChapter
            )
        }
        val canonicalChapterNumber = ChapterNumberNormalizer.toCanonicalChapterNumber(
            chapters = descriptors,
            epubChapterIndex = state.currentChapterIndex,
            onlineNovelId = state.book?.onlineNovelId
        )
        val contentTotalChapters = ChapterNumberNormalizer.countContentChapters(
            descriptors,
            state.book?.onlineNovelId
        )
        val chapterProgress = if (state.totalPagesInChapter > 0) {
            ((state.currentPageInChapter - 1).coerceAtLeast(0).toFloat() / state.totalPagesInChapter.toFloat())
                .coerceIn(0f, 1f)
        } else {
            0f
        }
        val paragraphIndex = state.firstVisibleParagraphIndex.takeIf { it >= 0 }
        val anchorText = resolveAnchorText(state, paragraphIndex)
        val webAnchor = paragraphIndex?.let { resolveWebParagraphAnchor(state, it) }

        return ReadingProgressSyncPayload(
            syncKey = ReadingProgressSyncManager.buildSyncKey(bookId, state.book?.onlineNovelId),
            localBookId = bookId,
            onlineNovelId = state.book?.onlineNovelId,
            bookTitle = state.book?.title,
            bookAuthor = state.book?.author,
            chapterNumber = canonicalChapterNumber,
            chapterProgress = chapterProgress,
            overallProgress = overallProgress.coerceIn(0f, 1f),
            totalChapters = contentTotalChapters,
            paragraphIndex = webAnchor?.index ?: paragraphIndex,
            paragraphOffset = webAnchor?.offset,
            anchorText = anchorText,
            updatedAt = updatedAt,
            source = ReadingProgressSource.EPUB_READER
        )
    }

    /**
     * Kiểm tra ngầm tiến độ đọc trên server (`/api/v1/reader/me/state`) cho sách có `onlineNovelId`.
     * Nếu server có tiến độ mới hơn ở chương khác, hiển thị hộp thoại gợi ý chuyển chương.
     */
    private fun checkRemoteReadingProgress(
        onlineNovelId: String,
        headers: List<EpubChapterHeader>,
        currentEpubIndex: Int,
        localUpdatedAt: Long
    ) {
        val paragraphAtOpen = _uiState.value.firstVisibleParagraphIndex
        holdRemoteSync = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                checkRemoteReadingProgressLocked(onlineNovelId, headers, currentEpubIndex, localUpdatedAt, paragraphAtOpen)
            } finally {
                // Khi đang hiện hộp thoại, giữ tới lúc người dùng chọn (accept/dismiss).
                if (_uiState.value.remoteSyncPrompt == null) releaseRemoteSyncHold()
            }
        }
    }

    /**
     * Kiểm tra lại tiến độ trên server khi màn đọc quay lại foreground (sau `ON_STOP` → `ON_START`),
     * để tiến độ đọc thêm trên web trong lúc app ở nền được áp dụng giống lúc mở sách:
     * cùng chương thì nhảy tới đúng đoạn, khác chương thì hiện hộp thoại gợi ý chuyển.
     *
     * Bỏ qua khi sách không gắn truyện online, đang nạp, đang có kiểm tra/hộp thoại khác,
     * hoặc TTS đang giữ vị trí đọc. Kéo `/me/state` bỏ qua cooldown vì cache có thể có trước lúc đọc trên web.
     */
    fun recheckRemoteProgressOnForeground() {
        val state = _uiState.value
        val onlineNovelId = state.book?.onlineNovelId
        if (onlineNovelId.isNullOrBlank() || state.isLoading || state.chapters.isEmpty()) return
        if (holdRemoteSync || state.remoteSyncPrompt != null) return
        if (TtsService.isPlaybackProjectionOwned()) return

        val headers = state.chapters
        val currentEpubIndex = state.currentChapterIndex
        val paragraphAtCheck = state.firstVisibleParagraphIndex
        holdRemoteSync = true
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val localUpdatedAt = bookRepository.getReadingProgress(bookId).firstOrNull()?.updatedAt ?: 0L
                checkRemoteReadingProgressLocked(
                    onlineNovelId = onlineNovelId,
                    headers = headers,
                    currentEpubIndex = currentEpubIndex,
                    localUpdatedAt = localUpdatedAt,
                    paragraphAtOpen = paragraphAtCheck,
                    forcePull = true
                )
            } finally {
                if (_uiState.value.remoteSyncPrompt == null) releaseRemoteSyncHold()
            }
        }
    }

    /**
     * Phần thân của [checkRemoteReadingProgress], chạy trong lúc [holdRemoteSync] đang bật.
     *
     * @param onlineNovelId ID truyện online gắn với sách.
     * @param headers Danh sách chương của EPUB.
     * @param currentEpubIndex Chỉ số chương EPUB đang mở.
     * @param localUpdatedAt Thời điểm cập nhật tiến độ cục bộ (epoch millis).
     * @param paragraphAtOpen Đoạn đang hiển thị lúc bắt đầu kiểm tra.
     * @param forcePull `true` để bỏ qua cooldown 30 giây của `/me/state`.
     */
    private suspend fun checkRemoteReadingProgressLocked(
        onlineNovelId: String,
        headers: List<EpubChapterHeader>,
        currentEpubIndex: Int,
        localUpdatedAt: Long,
        paragraphAtOpen: Int,
        forcePull: Boolean = false
    ) {
        val remote = runCatching {
            readingProgressSyncCoordinator.pullProgressForNovel(onlineNovelId, force = forcePull)
        }.getOrNull()
            // Không kéo được từ server (mất mạng, chưa đăng nhập): vẫn còn chỗ đọc online lưu trên máy này.
            ?: onlineReadingProgressRepository.getProgress(onlineNovelId)?.toRemoteReadingProgress()
            ?: return

        if (remote.updatedAt <= localUpdatedAt) return

        val descriptors = headers.map { header ->
            ChapterDescriptor(
                index = header.index,
                title = header.title,
                entryName = header.entryName,
                countsAsServerChapter = header.countsAsServerChapter
            )
        }
        val currentCanonical = ChapterNumberNormalizer.toCanonicalChapterNumber(
            descriptors,
            currentEpubIndex,
            onlineNovelId
        )
        val remoteAnchor = ReadingParagraphAnchor.fromNullable(remote.paragraphIndex, remote.paragraphOffset)
        if (remote.chapterNumber == currentCanonical) {
            if (remoteAnchor != null) {
                applyRemoteAnchorInCurrentChapter(currentEpubIndex, remoteAnchor, paragraphAtOpen)
            }
            return
        }

        val targetEpubIndex = ChapterNumberNormalizer.toEpubChapterIndex(
            descriptors,
            remote.chapterNumber,
            onlineNovelId
        )
        if (targetEpubIndex == currentEpubIndex || targetEpubIndex !in headers.indices) return

        _uiState.update {
            // Người đọc đã tự chuyển chương trong lúc chờ server: gợi ý dựa trên chương cũ không còn đúng.
            if (it.currentChapterIndex != currentEpubIndex) return@update it
            it.copy(
                remoteSyncPrompt = RemoteReadingProgressPrompt(
                    chapterNumber = remote.chapterNumber,
                    targetEpubChapterIndex = targetEpubIndex,
                    paragraphAnchor = remoteAnchor
                )
            )
        }
    }

    /**
     * Đồng ý chuyển sang chương mới hơn từ gợi ý đồng bộ máy chủ.
     */
    fun acceptRemoteSyncPrompt() {
        val prompt = _uiState.value.remoteSyncPrompt ?: return
        _uiState.update { it.copy(remoteSyncPrompt = null) }
        releaseRemoteSyncHold()
        if (prompt.locator != null) {
            openSavedPlace(prompt.targetEpubChapterIndex, prompt.locator)
            return
        }
        pendingRemoteAnchor = prompt.paragraphAnchor?.let {
            PendingRemoteAnchor(epubChapterIndex = prompt.targetEpubChapterIndex, anchor = it)
        }
        adoptingRemotePosition = prompt.paragraphAnchor != null
        onChapterSelected(prompt.targetEpubChapterIndex)
    }

    /**
     * Mở đúng đoạn web mới hơn từ server khi người đọc đang ở cùng chương và chưa tự di chuyển.
     * Nạp lại chương tại đoạn EPUB tương ứng (WebView ưu tiên đoạn hơn số trang).
     *
     * @param epubChapterIndex Chỉ số chương EPUB lúc kiểm tra server.
     * @param anchor Mốc đoạn web từ server.
     * @param paragraphAtOpen Đoạn đang hiển thị lúc bắt đầu kiểm tra, để biết người đọc đã cuộn hay chưa.
     */
    private suspend fun applyRemoteAnchorInCurrentChapter(
        epubChapterIndex: Int,
        anchor: ReadingParagraphAnchor,
        paragraphAtOpen: Int
    ) {
        val state = _uiState.value
        if (state.currentChapterIndex != epubChapterIndex || !supportsWebParagraphAnchor(state)) return
        val html = state.displayedChapterHtml
        val map = webAnchorMapFor(html)
        val target = map.toEpubPosition(anchor) ?: return
        var applied = false
        _uiState.update {
            val moved = it.firstVisibleParagraphIndex != target.index ||
                abs(it.firstVisibleParagraphFraction - target.fraction) > SAME_POSITION_FRACTION_TOLERANCE
            val unchanged = it.currentChapterIndex == epubChapterIndex &&
                it.displayedChapterHtml == html &&
                it.firstVisibleParagraphIndex == paragraphAtOpen &&
                moved
            applied = unchanged
            if (!unchanged) {
                it
            } else {
                it.copy(
                    firstVisibleParagraphIndex = target.index,
                    firstVisibleParagraphFraction = target.fraction,
                    chapterReloadToken = it.chapterReloadToken + 1
                )
            }
        }
        if (applied) adoptingRemotePosition = true
    }

    /**
     * Lấy mốc đoạn web đang chờ cho chương vừa nạp và đổi sang đoạn EPUB để mở đúng chỗ.
     *
     * @param epubChapterIndex Chỉ số chương EPUB đang nạp.
     * @param displayedHtml HTML chương sẽ hiển thị sau khi nạp.
     * @return Vị trí trong đoạn EPUB cần mở, hoặc `null` nếu không có mốc chờ cho chương này.
     */
    private suspend fun consumePendingRemoteAnchor(
        epubChapterIndex: Int,
        displayedHtml: String
    ): EpubParagraphPosition? {
        val pending = pendingRemoteAnchor ?: return null
        pendingRemoteAnchor = null
        if (pending.epubChapterIndex != epubChapterIndex || displayedHtml.isBlank()) return null
        return webAnchorMapFor(displayedHtml).toEpubPosition(pending.anchor)
    }

    /**
     * Đổi đoạn EPUB đang hiển thị thành mốc đoạn web để gửi kèm `PUT /me/progress`.
     *
     * Không tính mốc với bản AI (số đoạn khác nội dung server). Nếu bảng ánh xạ của chương chưa sẵn sàng,
     * dựng ở nền cho lần lưu sau; riêng đầu chương (đoạn 0, trang 1) luôn là mốc `0/0`.
     * Với đoạn đang hiển thị đầu tiên, phần đoạn đã nằm ở trang trước ([ReaderUiState.firstVisibleParagraphFraction])
     * được đổi thành `paragraph_offset` để web mở đúng dòng đầu trang của app.
     *
     * @param state Trạng thái reader hiện tại.
     * @param paragraphIndex Chỉ số đoạn EPUB đầu tiên đang hiển thị.
     * @return Mốc đoạn web, hoặc `null` nếu chưa tính được.
     */
    private fun resolveWebParagraphAnchor(state: ReaderUiState, paragraphIndex: Int): ReadingParagraphAnchor? {
        if (state.book?.onlineNovelId.isNullOrBlank() || !supportsWebParagraphAnchor(state)) return null
        val html = state.displayedChapterHtml
        if (html.isBlank()) return null
        val cached = cachedWebAnchorMap?.takeIf { it.first == html }?.second
        val fraction = if (paragraphIndex == state.firstVisibleParagraphIndex) state.firstVisibleParagraphFraction else 0f
        if (cached != null) return cached.toWebAnchor(paragraphIndex, fraction)
        prepareWebAnchorMap(html)
        return if (paragraphIndex == 0 && state.currentPageInChapter <= 1) ReadingParagraphAnchor.START else null
    }

    /**
     * Mốc đoạn web chỉ khớp khi HTML hiển thị giữ nguyên cấu trúc đoạn của EPUB gốc (bản gốc hoặc Convert).
     *
     * @param state Trạng thái reader hiện tại.
     * @return `true` nếu được tính/khôi phục mốc đoạn web.
     */
    private fun supportsWebParagraphAnchor(state: ReaderUiState): Boolean =
        state.contentVersion != ReaderContentVersion.AI

    /**
     * Dựng (hoặc lấy từ cache) bảng ánh xạ của chương đang hiển thị trước khi tạo payload đồng bộ,
     * để [resolveWebParagraphAnchor] không phải trả `null` vì bảng chưa sẵn sàng.
     * Không làm gì với sách không gắn truyện online hoặc bản AI.
     *
     * @param state Trạng thái reader sẽ dùng để tạo payload.
     */
    private suspend fun ensureWebAnchorMap(state: ReaderUiState) {
        if (state.book?.onlineNovelId.isNullOrBlank() || !supportsWebParagraphAnchor(state)) return
        val html = state.displayedChapterHtml
        if (html.isNotBlank()) webAnchorMapFor(html)
    }

    /**
     * Dựng bảng ánh xạ cho [html] ở nền (bỏ qua nếu đã có hoặc đang dựng cho đúng HTML này).
     * Chỉ gọi trên main thread: [webAnchorMapJob] và [webAnchorMapJobHtml] không được đồng bộ giữa các luồng.
     *
     * @param html HTML chương đang hiển thị.
     */
    private fun prepareWebAnchorMap(html: String) {
        if (webAnchorMapJob?.isActive == true && webAnchorMapJobHtml == html) return
        webAnchorMapJob?.cancel()
        webAnchorMapJobHtml = html
        webAnchorMapJob = viewModelScope.launch { webAnchorMapFor(html) }
    }

    /**
     * Lấy bảng ánh xạ của [html] từ cache hoặc dựng mới trên [Dispatchers.Default].
     *
     * @param html HTML chương.
     * @return Bảng ánh xạ đoạn EPUB ↔ mốc đoạn web.
     */
    private suspend fun webAnchorMapFor(html: String): WebParagraphAnchorMap {
        cachedWebAnchorMap?.takeIf { it.first == html }?.let { return it.second }
        val map = withContext(Dispatchers.Default) { WebParagraphAnchorMapper.build(html) }
        cachedWebAnchorMap = html to map
        return map
    }

    /**
     * Bỏ qua gợi ý đồng bộ tiến độ từ máy chủ và giữ nguyên vị trí đọc hiện tại.
     */
    fun dismissRemoteSyncPrompt() {
        _uiState.update { it.copy(remoteSyncPrompt = null) }
        releaseRemoteSyncHold()
        // Người đọc chọn giữ vị trí trên máy: đẩy ngay để server không còn giữ tiến độ cũ hơn.
        saveProgress(triggerOverride = ReadingProgressSyncTrigger.IMMEDIATE)
    }

    /**
     * Nhả cờ [holdRemoteSync] sau khi kiểm tra tiến độ server xong (hoặc người dùng đã trả lời hộp thoại),
     * để các lần lưu tiếp theo lại được đẩy lên server.
     */
    private fun releaseRemoteSyncHold() {
        holdRemoteSync = false
    }

    /**
     * Trích xuất đoạn text ngắn từ cache chunk TTS (nếu đã phân tích cho HTML hiện tại) làm điểm neo đồng bộ.
     */
    private fun resolveAnchorText(state: ReaderUiState, paragraphIndex: Int?): String? {
        if (paragraphIndex == null) return null
        val cached = cachedTtsChunks?.takeIf { it.first == state.displayedChapterHtml }?.second ?: return null
        val rawText = cached.getOrNull(paragraphIndex)?.text ?: return null
        return ChapterNumberNormalizer.buildAnchorText(rawText)
    }

    private fun scheduleWidgetProjection(state: ReaderUiState, overallProgress: Float, saveVersion: Long) {
        widgetProjectionJob?.cancel()
        widgetProjectionJob = viewModelScope.launch(Dispatchers.IO) {
            kotlinx.coroutines.delay(500) // 500ms debounce for heavier widget projection
            if (saveVersion != progressSaveVersion || TtsService.isPlaybackProjectionOwned()) {
                return@launch
            }

            val currentChapterTitle =
                state.chapters.getOrNull(state.currentChapterIndex)?.title.orEmpty()
            val coverPath = state.book?.coverPath
            val paragraphIndex = state.firstVisibleParagraphIndex.coerceAtLeast(0)
            val displayedChapterHtml = state.displayedChapterHtml
            val bookTitle = state.book?.title.orEmpty()
            val isTtsSpeaking = state.isTtsSpeaking
            val preferAiContent = state.contentVersion == ReaderContentVersion.AI

            // Memoized TtsChunk parsing to avoid repeated Jsoup DOM allocations
            val chapterChunks = if (cachedTtsChunks?.first == displayedChapterHtml) {
                cachedTtsChunks!!.second
            } else {
                val parsed = TtsTextParser.parseHtmlToChunks(displayedChapterHtml)
                cachedTtsChunks = displayedChapterHtml to parsed
                parsed
            }

            val totalParagraphs = chapterChunks
                .maxOfOrNull { it.paragraphIndex + 1 }
                ?.coerceAtLeast(1)
                ?: 1
            val pageText = buildWidgetParagraphText(
                chunks = chapterChunks,
                paragraphIndex = paragraphIndex,
                fallbackHtml = displayedChapterHtml
            )

            if (saveVersion != progressSaveVersion || TtsService.isPlaybackProjectionOwned()) {
                return@launch
            }

            playbackSnapshotStore.saveSnapshot(
                TtsPlaybackSnapshot(
                    bookId = bookId,
                    chapterIndex = state.currentChapterIndex,
                    paragraphIndex = paragraphIndex,
                    sentenceIndex = 0,
                    timelinePositionMs = 0L,
                    preferAiContent = preferAiContent,
                    isReadingPlace = true
                )
            )

            widgetStateStore.saveState(
                TtsWidgetState(
                    bookTitle = bookTitle,
                    chapterTitle = currentChapterTitle,
                    playbackStatus = if (isTtsSpeaking) TtsWidgetPlaybackStatus.PLAYING else TtsWidgetPlaybackStatus.IDLE,
                    progress = overallProgress,
                    positionMs = 0L,
                    durationMs = 0L,
                    hasSnapshot = true,
                    coverPath = coverPath,
                    paragraphIndex = paragraphIndex,
                    totalParagraphs = totalParagraphs,
                    paragraphText = pageText
                )
            )
            context.sendBroadcast(Intent(TtsWidgetContract.ACTION_STATE_CHANGED).setPackage(context.packageName))
        }
    }


    /**
     * Chuẩn hóa, băm và ghi snapshot chương trên dispatcher nền sau khi current đã được hiển thị.
     *
     * @param fingerprint Dấu vân tay của tệp EPUB.
     * @param chapterIndex Chỉ số chương cần lưu.
     * @param entryName Tên entry chương.
     * @param normalizedHtml HTML đã chuẩn hóa của chương.
     * @param generation Thế hệ điều hướng dùng để loại bỏ kết quả cũ.
     */
    private fun scheduleResumeSnapshot(
        fingerprint: com.epubpro.core.reader.engine.EpubCacheFingerprint,
        chapterIndex: Int,
        entryName: String,
        normalizedHtml: String,
        generation: Int
    ) {
        resumeSnapshotJob?.cancel()
        resumeSnapshotJob = viewModelScope.launch(Dispatchers.Default) {
            val sanitizedHtml = EpubHtmlSanitizer.sanitize(normalizedHtml)
            sanitizedChapterCache.put(
                sanitizedChapterCacheKey(fingerprint, entryName),
                sanitizedHtml
            )
            val sourceHash = com.epubpro.core.storage.ReaderResumeSnapshot.computeContentHash(normalizedHtml)
            if (generation != chapterNavigationGeneration || !isActive) return@launch
            withContext(Dispatchers.IO) {
                resumeSnapshotStore.saveSnapshot(
                    com.epubpro.core.storage.ReaderResumeSnapshot(
                        bookId = bookId,
                        chapterIndex = chapterIndex,
                        entryName = entryName,
                        canonicalPath = fingerprint.canonicalPath,
                        fileLength = fingerprint.fileLength,
                        lastModified = fingerprint.lastModified,
                        sourceHash = sourceHash,
                        normalizedHtml = normalizedHtml,
                        sanitizedHtml = sanitizedHtml.rawHtml
                    )
                )
            }
        }
    }

    /**
     * Tạo khóa cache sanitizer gắn với đúng phiên bản tệp EPUB và entry chương.
     *
     * @param fingerprint Dấu vân tay hiện tại của tệp EPUB.
     * @param entryName Tên entry chương trong EPUB.
     * @return Khóa ổn định dùng cho cache RAM giới hạn dung lượng.
     */
    private fun sanitizedChapterCacheKey(
        fingerprint: EpubCacheFingerprint,
        entryName: String
    ): String {
        return EpubCacheFingerprint.computeSha256(
            fingerprint.canonicalPath + "|" + fingerprint.fileLength + "|" +
                fingerprint.lastModified + "|" + entryName + "|" +
                EpubHtmlSanitizer.CURRENT_SANITIZER_VERSION
        )
    }

    /**
     * Làm sạch HTML trên dispatcher CPU và lưu kết quả vào cache RAM giới hạn dung lượng.
     *
     * @param fingerprint Dấu vân tay hiện tại của tệp EPUB.
     * @param entryName Tên entry chương.
     * @param normalizedHtml HTML đã chuẩn hóa cần sanitize.
     * @return HTML đã sanitize an toàn.
     */
    private suspend fun sanitizeAndCacheChapter(
        fingerprint: EpubCacheFingerprint,
        entryName: String,
        normalizedHtml: String
    ): SanitizedEpubHtml {
        val sanitizedHtml = withContext(Dispatchers.Default) {
            EpubHtmlSanitizer.sanitize(normalizedHtml)
        }
        sanitizedChapterCache.put(
            sanitizedChapterCacheKey(fingerprint, entryName),
            sanitizedHtml
        )
        return sanitizedHtml
    }

    private fun parseParagraphLocator(locator: String): Int {
        return locator
            .removePrefix(PARAGRAPH_LOCATOR_PREFIX)
            .substringBefore(PARAGRAPH_FRACTION_SEPARATOR)
            .toIntOrNull()
            ?.takeIf { locator.startsWith(PARAGRAPH_LOCATOR_PREFIX) }
            ?.coerceAtLeast(0)
            ?: 0
    }

    private fun paragraphLocator(index: Int): String =
        PARAGRAPH_LOCATOR_PREFIX + index.coerceAtLeast(0)

    /**
     * Đọc phần đoạn đã đọc trong locator `epubpro:paragraph:N@F` (do WebView báo).
     *
     * @param locator Locator vị trí đọc, có thể là dạng cũ `epubpro:paragraph:N` không kèm phần đoạn.
     * @return Phần đoạn `0f..1f`; `0f` nếu locator không có phần đoạn hoặc không hợp lệ.
     */
    private fun parseParagraphFraction(locator: String): Float {
        if (!locator.startsWith(PARAGRAPH_LOCATOR_PREFIX)) return 0f
        val fraction = locator.substringAfter(PARAGRAPH_FRACTION_SEPARATOR, "").toFloatOrNull() ?: return 0f
        return if (fraction.isNaN()) 0f else fraction.coerceIn(0f, 1f)
    }

    /**
     * Kiểm tra locator có trỏ tới đúng đoạn [index] hay không.
     *
     * @param locator Locator vị trí đọc.
     * @param index Chỉ số đoạn EPUB/TTS cần so.
     * @return `true` nếu locator là dạng đoạn và cùng chỉ số đoạn.
     */
    private fun isParagraphLocatorFor(locator: String, index: Int): Boolean =
        locator.startsWith(PARAGRAPH_LOCATOR_PREFIX) && parseParagraphLocator(locator) == index.coerceAtLeast(0)

    private fun buildWidgetParagraphText(
        chunks: List<TtsChunk>,
        paragraphIndex: Int,
        fallbackHtml: String
    ): String {
        val paragraphText = chunks
            .filter { it.paragraphIndex == paragraphIndex }
            .joinToString(" ") { it.text.trim() }
            .trim()
        if (paragraphText.isNotBlank()) return paragraphText.take(WIDGET_TEXT_MAX_CHARS)

        return runCatching {
            android.text.Html.fromHtml(
                fallbackHtml,
                android.text.Html.FROM_HTML_MODE_LEGACY
            ).toString().trim().take(WIDGET_TEXT_MAX_CHARS)
        }.getOrDefault("")
    }

    /**
     * Bấm nút dấu trang: trang chưa có dấu thì đánh dấu, có rồi thì bỏ.
     *
     * @param bookmarksOnPage Các dấu trang nằm trên trang đang hiện.
     */
    fun toggleBookmark(bookmarksOnPage: List<Bookmark>) {
        if (bookmarksOnPage.isEmpty()) {
            addBookmark()
            return
        }
        viewModelScope.launch {
            bookmarksOnPage.forEach { bookmarkRepository.deleteBookmark(it.id) }
            _uiState.update { it.copy(bookmarkMessageRes = R.string.reader_bookmark_removed) }
        }
    }

    private var bookmarkExcerptJob: Job? = null

    /**
     * Nạp câu trích của các dấu trang chưa có, từng chương một, để danh sách phân biệt được các dấu cùng chương.
     * Gọi khi danh sách dấu trang hiện ra.
     */
    fun loadBookmarkExcerpts() {
        val file = bookFile ?: return
        bookmarkExcerptJob?.cancel()
        bookmarkExcerptJob = viewModelScope.launch {
            val state = _uiState.value
            val missing = state.bookBookmarks.filter { it.id !in state.bookmarkExcerpts }
            missing.groupBy { it.chapterIndex }.forEach { (chapterIndex, bookmarks) ->
                val entryName = state.chapters.getOrNull(chapterIndex)?.entryName ?: return@forEach
                val excerpts = try {
                    val html = withContext(Dispatchers.IO) { epubEngine.loadChapterHtml(file, entryName) }
                    val shownHtml = convertChapterHtml(html)?.html ?: html
                    withContext(Dispatchers.Default) {
                        val positions = bookmarks.map {
                            EpubParagraphPosition(parseParagraphLocator(it.cfi), parseParagraphFraction(it.cfi))
                        }
                        ParagraphTextLocator.excerpts(shownHtml, positions, BOOKMARK_EXCERPT_MAX_CHARS)
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // Không đọc được chương thì danh sách vẫn hiện tên chương và thời điểm lưu.
                    Log.w("EpubPro_VM", "Failed to load bookmark excerpts of chapter $chapterIndex", error)
                    return@forEach
                }
                _uiState.update { current ->
                    current.copy(bookmarkExcerpts = current.bookmarkExcerpts + bookmarks.map { it.id }.zip(excerpts))
                }
            }
        }
    }

    /**
     * Lưu dấu trang tại vị trí đang đọc và báo kết quả qua [ReaderUiState.bookmarkMessageRes].
     */
    private fun addBookmark() {
        val state = _uiState.value
        if (state.isLoading || state.chapters.isEmpty()) return
        viewModelScope.launch {
            val chapterTitle = state.chapters.getOrNull(state.currentChapterIndex)?.title
                ?: context.getString(R.string.reader_chapter_number_format, state.currentChapterIndex + 1)
            val bookmark = Bookmark(
                id = UUID.randomUUID().toString(),
                bookId = bookId,
                chapterIndex = state.currentChapterIndex,
                chapterTitle = chapterTitle,
                cfi = state.currentCfi.ifBlank { paragraphLocator(state.firstVisibleParagraphIndex) },
                createdAt = System.currentTimeMillis()
            )
            val messageRes = try {
                bookmarkRepository.addBookmark(bookmark)
                R.string.reader_bookmark_saved
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("EpubPro_VM", "Failed to save bookmark for book $bookId", error)
                R.string.reader_bookmark_save_error
            }
            _uiState.update { it.copy(bookmarkMessageRes = messageRes) }
        }
    }

    /** Xóa thông báo lưu dấu trang đã hiển thị. */
    fun consumeBookmarkMessage() {
        _uiState.update { it.copy(bookmarkMessageRes = null) }
    }

    /**
     * Lưu vùng đang bôi đen thành một đoạn highlight của chương hiện tại.
     *
     * @param selection Vùng chọn do trang báo, hoặc `null` khi trang không định vị được (sẽ báo người đọc chọn lại).
     */
    fun highlightSelection(selection: ReaderTextSelection?) {
        if (selection == null) {
            showSelectionNotLocated()
            return
        }
        saveHighlight(
            Highlight(
                id = UUID.randomUUID().toString(),
                bookId = bookId,
                chapterIndex = _uiState.value.currentChapterIndex,
                startCfi = selection.start.toLocator(),
                endCfi = selection.end.toLocator(),
                selectedText = selection.text,
                colorHex = DEFAULT_HIGHLIGHT_COLOR,
                note = null,
                createdAt = System.currentTimeMillis()
            )
        )
    }

    /**
     * Mở bảng xem và ghi chú cho đoạn highlight vừa chạm.
     *
     * @param highlightId ID đoạn highlight.
     */
    fun openHighlight(highlightId: String) {
        _uiState.update { it.copy(openedHighlightId = highlightId) }
    }

    /**
     * Đóng bảng của đoạn highlight và lưu ghi chú nếu có sửa.
     *
     * @param highlight Đoạn đang mở.
     * @param note Ghi chú hiện tại; để trống là không có ghi chú.
     */
    fun closeHighlight(highlight: Highlight, note: String) {
        _uiState.update { it.copy(openedHighlightId = null) }
        val updated = highlight.copy(note = note.trim().ifEmpty { null })
        if (updated != highlight) saveHighlight(updated)
    }

    /**
     * Ghi đoạn highlight vào cơ sở dữ liệu, báo người đọc nếu không ghi được.
     *
     * @param highlight Đoạn cần ghi; trùng ID thì ghi đè đoạn cũ.
     */
    private fun saveHighlight(highlight: Highlight) {
        viewModelScope.launch {
            try {
                bookmarkRepository.addHighlight(highlight)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Log.e("EpubPro_VM", "Failed to save highlight for book $bookId", error)
                _uiState.update { it.copy(bookmarkMessageRes = R.string.reader_highlight_save_error) }
            }
        }
    }

    /**
     * Xóa một đoạn highlight và đóng bảng của nó.
     *
     * @param highlightId ID đoạn cần xóa.
     */
    fun deleteHighlight(highlightId: String) {
        _uiState.update { it.copy(openedHighlightId = null) }
        viewModelScope.launch { bookmarkRepository.deleteHighlight(highlightId) }
    }

    /** Báo người đọc rằng trang không xác định được chỗ vừa chọn nằm ở đoạn nào. */
    private fun showSelectionNotLocated() {
        _uiState.update { it.copy(bookmarkMessageRes = R.string.reader_selection_not_located) }
    }

    /**
     * Mở BottomSheet thay thế từ ngữ với văn bản được chọn.
     *
     * @param selectedText Chuỗi văn bản người dùng vừa bôi đen trong WebView.
     */
    fun openReplaceTextBottomSheet(selectedText: String) {
        _uiState.update { it.copy(replaceTextPattern = selectedText.trim()) }
    }

    /**
     * Đóng BottomSheet thay thế từ ngữ.
     */
    fun dismissReplaceTextBottomSheet() {
        _uiState.update { it.copy(replaceTextPattern = null) }
    }

    /**
     * Lưu quy tắc thay thế từ ngữ vào cấu hình bộ lọc và áp dụng ngay lập tức cho Reader.
     *
     * @param pattern Chuỗi từ/câu gốc cần tìm kiếm.
     * @param replacement Chuỗi mới thay thế (để trống nếu muốn xóa).
     * @param isRegex `true` nếu mẫu tìm kiếm là biểu thức chính quy.
     * @param isSpeechOnly `true` nếu chỉ đổi cách giọng đọc phát âm, chữ trên trang giữ nguyên.
     * @param isBookOnly `true` nếu cách đọc chỉ dùng cho sách đang mở.
     */
    fun saveReplaceRule(
        pattern: String,
        replacement: String,
        isRegex: Boolean,
        isSpeechOnly: Boolean,
        isBookOnly: Boolean
    ) {
        preferencesManager.updateFilterPreferences { preferences ->
            preferences.withEnabledReplaceRule(
                pattern = pattern,
                replacement = replacement,
                isRegex = isRegex,
                isSpeechOnly = isSpeechOnly,
                bookId = bookId.takeIf { isBookOnly }
            )
        }
        dismissReplaceTextBottomSheet()
    }

    /**
     * Tìm quy tắc sẽ bị thay nếu lưu bảng thay thế với các lựa chọn này.
     *
     * @param pattern Từ gốc.
     * @param isRegex `true` nếu là biểu thức chính quy.
     * @param isSpeechOnly `true` nếu chỉ đổi cách phát âm.
     * @param isBookOnly `true` nếu chỉ dùng cho sách đang mở.
     * @return Quy tắc đang có, hoặc `null`.
     */
    fun existingReplaceRule(
        pattern: String,
        isRegex: Boolean,
        isSpeechOnly: Boolean,
        isBookOnly: Boolean
    ): ContentFilterRule? = preferencesManager.getFilterPreferences()
        .findReplaceRule(pattern, isRegex, isSpeechOnly, bookId.takeIf { isBookOnly })

    /**
     * Đọc thử một cách phát âm bằng giọng của sách; sách đang nghe thì tạm dừng.
     *
     * @param text Cách đọc cần nghe.
     * @param ttsService Service TTS đang bind.
     */
    fun previewPronunciation(text: String, ttsService: TtsService?) {
        if (text.isBlank()) return
        ttsService?.tryReading(text.trim(), voiceProfiles.settingsFor(bookId))
    }

    /**
     * Tìm câu trong chương đang mở có chứa một từ, gần chỗ đang đọc nhất.
     *
     * @param word Từ gốc.
     * @return Câu tìm được, hoặc `null`.
     */
    suspend fun findReadingSample(word: String): ReadingSample? {
        val state = _uiState.value
        return withContext(Dispatchers.Default) {
            ReadingSample.find(
                chunks = TtsTextParser.parseHtmlToChunks(state.displayedChapterHtml),
                word = word,
                preferences = preferencesManager.getFilterPreferences(),
                from = ReadRange.position(state.firstVisibleParagraphIndex, state.firstVisibleParagraphFraction)
            )
        }
    }

    /**
     * Đọc thử cả câu bằng giọng của sách, trước hoặc sau khi đổi cách đọc; không lưu gì.
     *
     * @param sample Câu cần đọc.
     * @param word Từ gốc.
     * @param reading Cách đọc cần thử, `null` để đọc như hiện tại.
     * @param isBookOnly `true` nếu cách đọc chỉ dùng cho sách đang mở.
     * @param ttsService Service TTS đang bind.
     */
    fun previewReadingSample(
        sample: ReadingSample,
        word: String,
        reading: String?,
        isBookOnly: Boolean,
        ttsService: TtsService?
    ) {
        val current = preferencesManager.getFilterPreferences()
        val rules = if (reading == null) {
            current
        } else {
            current.withEnabledReplaceRule(word, reading, isSpeechOnly = true, bookId = bookId.takeIf { isBookOnly })
        }
        ttsService?.tryReading(sample, rules, bookId, voiceProfiles.settingsFor(bookId))
    }

    /**
     * Thêm đoạn văn bản đang chọn vào content filter hoặc mở hộp thoại thay thế từ ngữ.
     *
     * @param selectedText Văn bản được chọn trong WebView.
     */
    fun addSelectionToContentFilter(selectedText: String) {
        openReplaceTextBottomSheet(selectedText)
    }

    /**
     * Mở bảng Convert Hán-Việt và nạp danh sách Name của truyện.
     */
    fun openConvertSheet() {
        _uiState.update { it.copy(showConvertSheet = true, convertSuggested = false) }
        viewModelScope.launch {
            val names = convertStore.bookNames(bookId)
            _uiState.update { it.copy(convertNames = names, convertHasDictionary = convertStore.hasBaseDictionary()) }
        }
    }

    /** Đóng bảng Convert Hán-Việt. */
    fun dismissConvertSheet() {
        _uiState.update { it.copy(showConvertSheet = false) }
    }

    /** Đánh dấu gợi ý bật Convert đã hiển thị, để không lặp lại trong phiên đọc này. */
    fun consumeConvertSuggestion() {
        _uiState.update { it.copy(convertSuggested = false) }
    }

    /**
     * Tải thêm chương cho truyện lưu từ web. Mục lục được cập nhật bởi luồng theo dõi đường dẫn file sách
     * (khi database chuyển sang EPUB mới), không nạp lại trang đang đọc.
     *
     * @param auto true khi tự kích hoạt theo chế độ tải tiếp trong cài đặt: chỉ chạy một lần mỗi mốc và không bật hộp thoại lỗi.
     */
    fun loadMoreWebChapters(auto: Boolean = false) {
        val state = _uiState.value
        if (!state.isWebNovel || appendJob?.isActive == true || state.chapters.isEmpty()) return
        if (auto && autoAppendChapterCount == state.chapters.size) return
        autoAppendChapterCount = state.chapters.size
        val preferences = webNovelPreferences.preferences.value
        val siteUrl = webNovelSourceStore.get(bookId)?.lastChapterUrl
        if (auto && siteUrl != null && webPaceStore.needsBrowser(siteUrl)) {
            prefetchNextWebChapter()
            return
        }
        val chapterLimit = when {
            // Trang hạn chế tốc độ: chỉ tải trước vài chương.
            auto && siteUrl != null && webPaceStore.isStrict(siteUrl) -> STRICT_SITE_CHAPTERS
            auto && preferences.mode == WebNovelContinueMode.ALL -> WebNovelDownloadWorker.MAX_CHAPTERS
            else -> preferences.batchSize
        }
        // Ghi vị trí mới nhất trước khi worker thay file, để bản mới giữ đúng chương/trang đang đọc.
        flushPendingProgress()
        appendJob = viewModelScope.launch {
            _uiState.update { it.copy(isAppendingChapters = true) }
            var waitingNotified = false
            val result = try {
                val workId = withContext(Dispatchers.IO) { webNovelScheduler.enqueueAppend(bookId, chapterLimit, skipCooldown = !auto) }
                webNovelScheduler.observe(workId).first { workState ->
                    // Chỉ báo chờ mạng một lần cho mỗi lượt tải, tránh Toast lặp theo từng lần WorkInfo thay đổi.
                    if (workState is WebNovelDownloadState.Running && workState.waitingForNetwork && !waitingNotified) {
                        waitingNotified = true
                        _uiState.update { it.copy(webNovelMessageRes = R.string.reader_web_waiting_network) }
                    }
                    workState !is WebNovelDownloadState.Running || workState.coolingDown
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                WebNovelDownloadState.Failed
            } finally {
                _uiState.update { it.copy(isAppendingChapters = false) }
            }
            when {
                result is WebNovelDownloadState.Succeeded && result.newChapters > 0 ->
                    _uiState.update {
                        // Tự tải bị gián đoạn vẫn chỉ báo Toast số chương đã thêm; hộp thoại lỗi dành cho thao tác thủ công.
                        it.copy(webNovelMessageRes = if (result.interrupted && !auto) R.string.reader_web_partial else R.string.reader_web_chapters_added, webNovelMessageArg = result.newChapters, webNovelFailedUrl = result.failedUrl)
                    }
                result is WebNovelDownloadState.Succeeded ->
                    if (!auto) _uiState.update { it.copy(webNovelMessageRes = R.string.web_novel_no_new_chapters) }
                auto -> Unit
                result is WebNovelDownloadState.Running ->
                    _uiState.update { it.copy(webNovelMessageRes = R.string.reader_web_cooling) }
                else -> {
                    val failed = result as? WebNovelDownloadState.FailedAt
                    val messageRes = if (failed?.loginRequired == true) R.string.web_novel_login_required else R.string.web_novel_download_failed
                    _uiState.update { it.copy(webNovelMessageRes = messageRes, webNovelFailedUrl = failed?.url) }
                }
            }
        }
    }

    /**
     * Lấy trước đúng một chương bằng trình duyệt ẩn, cho trang không trả nội dung khi gọi ngầm. Lỗi được bỏ qua:
     * người đọc bấm chương sau sẽ được hướng dẫn xác minh.
     */
    private fun prefetchNextWebChapter() {
        appendJob = viewModelScope.launch {
            webNextChapterLoader.load(bookId, _uiState.value.chapters.size)
        }
    }

    /** Xóa thông báo tải thêm chương đã hiển thị. */
    fun consumeWebNovelMessage() {
        _uiState.update { it.copy(webNovelMessageRes = null, webNovelFailedUrl = null) }
    }

    /**
     * Cập nhật sách/mục lục sang file EPUB mới sau khi tải thêm chương. Các chương cũ giữ nguyên tên entry và
     * nội dung nên chương đang đọc không cần nạp lại; chỉ nạp preview chương kế để vuốt qua ranh giới mượt.
     */
    private suspend fun refreshAppendedChapters() {
        val book = bookRepository.getBookById(bookId) ?: return
        val file = storageManager.getBookFile(book.filePath)
        if (!file.isFile) return
        val headers = runCatching { epubEngine.extractChapterHeaders(file) }.getOrNull() ?: return
        bookFile = file
        _uiState.update { it.copy(book = book, chapters = headers) }

        val index = _uiState.value.currentChapterIndex
        val header = headers.getOrNull(index + 1) ?: return
        val html = withContext(Dispatchers.IO) {
            runCatching { epubEngine.loadChapterHtml(file, header.entryName) }.getOrNull()
        } ?: return
        val converted = convertChapterHtml(html)
        val sanitized = converted?.sanitized ?: run {
            val fingerprint = withContext(Dispatchers.IO) { EpubCacheFingerprint.fromFile(file) }
            sanitizeAndCacheChapter(fingerprint, header.entryName, html)
        }
        _uiState.update {
            if (it.currentChapterIndex != index || it.nextChapterHtml != null) it
            else it.copy(nextChapterHtml = converted?.html ?: html, sanitizedNextChapterHtml = sanitized)
        }
    }

    /** Xóa thông báo Convert đã hiển thị. */
    fun consumeConvertMessage() {
        _uiState.update { it.copy(convertMessageRes = null) }
    }

    /**
     * Bật/tắt Convert cho sách và nạp lại chương hiện tại theo chế độ mới.
     *
     * @param enabled Trạng thái mới.
     */
    fun setConvertEnabled(enabled: Boolean) {
        if (enabled && !convertStore.hasBaseDictionary()) {
            _uiState.update { it.copy(convertMessageRes = R.string.convert_no_dictionary) }
            return
        }
        convertStore.setConvertEnabled(bookId, enabled)
        hanVietConverter = null
        _uiState.update { it.copy(convertEnabled = enabled, convertSuggested = false) }
        onChapterSelected(_uiState.value.currentChapterIndex)
    }

    /**
     * Thêm hoặc sửa một Name của truyện; chương hiện tại được convert lại qua [ConvertDictionaryStore.revision].
     *
     * @param source Chữ Hán.
     * @param target Tên tiếng Việt.
     */
    fun saveConvertName(source: String, target: String) {
        viewModelScope.launch {
            convertStore.saveBookName(bookId, source, target)
            _uiState.update { it.copy(convertNames = convertStore.bookNames(bookId)) }
        }
    }

    /**
     * Xóa một Name của truyện.
     *
     * @param source Chữ Hán cần xóa.
     */
    fun deleteConvertName(source: String) {
        viewModelScope.launch {
            convertStore.deleteBookName(bookId, source)
            _uiState.update { it.copy(convertNames = convertStore.bookNames(bookId)) }
        }
    }

    /**
     * Bản Convert của một chương kèm HTML đã sanitize tương ứng.
     *
     * @property html HTML đã convert (dùng cho hiển thị và TTS).
     * @property sanitized Kết quả sanitize của [html], truyền vào WebView như bản gốc dùng cache sanitize.
     */
    private data class ConvertedChapter(val html: String, val sanitized: SanitizedEpubHtml)

    /**
     * Convert HTML chương nếu sách đang bật Convert và sanitize luôn bản kết quả.
     *
     * Sanitize ở đây (thay vì để WebView tự làm) giúp key commit chương kề và key nạp chương mới cùng
     * tính trên một chuỗi đã sanitize, nên WebView giữ được DOM khi vuốt qua ranh giới chương.
     * Book Bible và cache AI vẫn dùng bản gốc nên hàm này chỉ phục vụ hiển thị và TTS.
     *
     * @param html HTML gốc, có thể null.
     * @return Bản convert, hoặc null nếu không bật/không có từ điển/convert lỗi.
     */
    private suspend fun convertChapterHtml(html: String?): ConvertedChapter? {
        if (html.isNullOrBlank() || !_uiState.value.convertEnabled) return null
        val converter = hanVietConverter ?: convertStore.createConverter(bookId)?.also { hanVietConverter = it }
            ?: return null
        return withContext(Dispatchers.Default) {
            try {
                val converted = HtmlConverter.convert(html, converter)
                ConvertedChapter(converted, EpubHtmlSanitizer.sanitize(converted))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                null
            }
        }
    }

    /** Convert lại chương hiện tại sau khi từ điển đổi, giữ trang đang đọc. */
    private suspend fun refreshConvertedChapter() {
        val state = _uiState.value
        if (!state.convertEnabled || state.currentChapterHtml.isBlank()) return
        val converted = convertChapterHtml(state.currentChapterHtml) ?: return
        _uiState.update {
            if (it.currentChapterHtml != state.currentChapterHtml) it
            else it.copy(
                convertedChapterHtml = converted.html,
                sanitizedConvertedChapterHtml = converted.sanitized,
                initialPageRequest = it.currentPageInChapter
            )
        }
    }

    /**
     * Ước lượng chương là tiếng Trung từ mẫu văn bản đã bỏ thẻ HTML.
     *
     * @param html HTML chương.
     * @return true nếu nên gợi ý bật Convert.
     */
    private fun looksChinese(html: String): Boolean =
        ChineseTextDetector.isLikelyChinese(html.take(CONVERT_DETECTION_SAMPLE).replace(Regex("<[^>]*>"), " "))

    fun openAiBottomSheet() {
        _uiState.update {
            it.copy(showAiBottomSheet = true, aiError = null, aiConnectionMessage = null)
        }
    }

    fun dismissAiBottomSheet() {
        _uiState.update { it.copy(showAiBottomSheet = false) }
    }

    fun saveAiConfiguration(apiKey: String?, modelId: String) {
        runCatching { aiPreferencesManager.saveConfiguration(apiKey, modelId) }
            .onSuccess {
                _uiState.update {
                    it.copy(aiConnectionMessage = context.getString(R.string.ai_config_saved), aiError = null)
                }
            }
            .onFailure { error ->
                Log.e("EpubPro_VM", "Failed to save AI configuration", error)
                _uiState.update { it.copy(aiError = context.getString(R.string.ai_config_save_failed)) }
            }
    }

    fun clearAiApiKey() {
        aiPreferencesManager.clearApiKey()
        _uiState.update {
            it.copy(aiConnectionMessage = context.getString(R.string.ai_api_key_cleared), aiError = null)
        }
    }

    fun testAiConnection(apiKey: String?, modelId: String) {
        viewModelScope.launch {
            _uiState.update {
                it.copy(isTestingAiConnection = true, aiConnectionMessage = null, aiError = null)
            }
            runCatching { aiVietnameseService.testConnection(apiKey, modelId) }
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            isTestingAiConnection = false,
                            aiConnectionMessage = context.getString(R.string.ai_connection_ok)
                        )
                    }
                }
                .onFailure { error ->
                    Log.w("EpubPro_VM", "Gemini connection test failed", error)
                    _uiState.update {
                        it.copy(
                            isTestingAiConnection = false,
                            aiError = context.aiErrorText(error, R.string.ai_error_connection)
                        )
                    }
                }
        }
    }

    fun setContentVersion(version: ReaderContentVersion) {
        val state = _uiState.value
        if (version == ReaderContentVersion.AI && state.aiChapterHtml == null) return
        // Cùng phiên bản thì HTML không đổi, WebView không nạp lại và JS sẽ không báo số trang mới.
        if (version == state.contentVersion) return
        _uiState.update {
            it.copy(
                contentVersion = version,
                initialPageRequest = 1,
                currentPageInChapter = 1,
                // Chưa đo cho tới khi document mới báo số trang; tránh nhãn nháy "1 / 1".
                totalPagesInChapter = UNKNOWN_TOTAL_PAGES,
                firstVisibleParagraphIndex = 0,
                firstVisibleParagraphFraction = 0f,
                currentCfi = ""
            )
        }
    }

    fun startAiPolish() {
        val state = _uiState.value
        if (!state.aiSettings.hasApiKey) {
            _uiState.update { it.copy(aiError = context.getString(R.string.ai_error_missing_key)) }
            return
        }
        if (state.currentChapterHtml.isBlank() || state.isAiProcessing) return

        val chapterIndex = state.currentChapterIndex
        val sourceHtml = state.currentChapterHtml
        aiProcessingJob?.cancel()
        aiProcessingJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isAiProcessing = true,
                    aiCompletedParts = 0,
                    aiTotalParts = 0,
                    aiError = null
                )
            }
            try {
                val html = aiVietnameseService.polishChapter(
                    bookId = bookId,
                    chapterIndex = chapterIndex,
                    sourceHtml = sourceHtml
                ) { progress ->
                    if (_uiState.value.currentChapterIndex == chapterIndex) {
                        _uiState.update {
                            it.copy(
                                aiCompletedParts = progress.completedParts,
                                aiTotalParts = progress.totalParts
                            )
                        }
                    }
                }
                if (_uiState.value.currentChapterIndex == chapterIndex) {
                    _uiState.update {
                        it.copy(
                            aiChapterHtml = html,
                            contentVersion = ReaderContentVersion.AI,
                            aiCreatedWithOldConfiguration = false,
                            isAiProcessing = false,
                            aiError = null
                        )
                    }
                }
            } catch (error: CancellationException) {
                if (_uiState.value.currentChapterIndex == chapterIndex) {
                    _uiState.update { it.copy(isAiProcessing = false) }
                }
                throw error
            } catch (error: Exception) {
                Log.w("EpubPro_VM", "Failed to polish chapter $chapterIndex of book $bookId", error)
                if (_uiState.value.currentChapterIndex == chapterIndex) {
                    _uiState.update {
                        it.copy(
                            isAiProcessing = false,
                            aiError = context.aiErrorText(error, R.string.ai_error_polish_failed)
                        )
                    }
                }
            }
        }
    }

    fun cancelAiPolish() {
        aiProcessingJob?.cancel()
        _uiState.update { it.copy(isAiProcessing = false) }
    }

    fun deleteCurrentAiChapter() {
        val chapterIndex = _uiState.value.currentChapterIndex
        viewModelScope.launch {
            aiVietnameseService.deleteChapter(bookId, chapterIndex)
            if (_uiState.value.currentChapterIndex == chapterIndex) {
                _uiState.update {
                    it.copy(
                        aiChapterHtml = null,
                        contentVersion = ReaderContentVersion.ORIGINAL,
                        aiCreatedWithOldConfiguration = false,
                        aiCompletedParts = 0,
                        aiTotalParts = 0,
                        aiError = null
                    )
                }
            }
        }
    }

    fun saveAiRule(
        ruleId: String?,
        scope: AiRuleScope,
        source: String,
        action: AiRuleAction,
        replacement: String?,
        caseSensitive: Boolean
    ) {
        val normalizedSource = source.trim()
        val normalizedReplacement = replacement?.trim()
        if (normalizedSource.isBlank()) {
            _uiState.update { it.copy(aiError = context.getString(R.string.ai_rule_error_term_empty)) }
            return
        }
        if (action == AiRuleAction.REPLACE && normalizedReplacement.isNullOrBlank()) {
            _uiState.update { it.copy(aiError = context.getString(R.string.ai_rule_error_replacement_empty)) }
            return
        }

        val duplicate = _uiState.value.aiRules.any { existing ->
            existing.id != ruleId &&
                    existing.scope == scope &&
                    existing.source.equals(normalizedSource, ignoreCase = !caseSensitive)
        }
        if (duplicate) {
            _uiState.update { it.copy(aiError = context.getString(R.string.ai_rule_error_duplicate)) }
            return
        }

        viewModelScope.launch {
            aiRuleRepository.upsertRule(
                AiRule(
                    id = ruleId ?: UUID.randomUUID().toString(),
                    scope = scope,
                    bookId = if (scope == AiRuleScope.BOOK) bookId else null,
                    source = normalizedSource,
                    action = action,
                    replacement = normalizedReplacement.takeIf { action == AiRuleAction.REPLACE },
                    caseSensitive = caseSensitive,
                    updatedAt = System.currentTimeMillis()
                )
            )
            _uiState.update { it.copy(aiError = null) }
        }
    }

    fun deleteAiRule(ruleId: String) {
        viewModelScope.launch {
            aiRuleRepository.deleteRule(ruleId)
            _uiState.update { it.copy(aiError = null) }
        }
    }

    private suspend fun refreshCurrentAiCache() {
        val state = _uiState.value
        if (state.currentChapterHtml.isBlank() || state.isLoading || state.isAiProcessing) return
        val cached = aiVietnameseService.loadCachedChapter(
            bookId,
            state.currentChapterIndex,
            state.currentChapterHtml
        )
        if (_uiState.value.currentChapterIndex == state.currentChapterIndex) {
            _uiState.update {
                it.copy(
                    aiChapterHtml = cached?.html,
                    contentVersion = if (
                        it.contentVersion == ReaderContentVersion.AI && cached != null
                    ) {
                        ReaderContentVersion.AI
                    } else {
                        ReaderContentVersion.ORIGINAL
                    },
                    aiCreatedWithOldConfiguration = cached?.createdWithOldConfiguration == true
                )
            }
        }
    }

    /**
     * Lấy vị trí được yêu cầu mở kèm route (từ dấu trang/highlight) nếu chưa dùng.
     *
     * @return Locator đoạn hợp lệ, hoặc `null` nếu route không yêu cầu, sai định dạng hoặc đã mở rồi.
     */
    private fun pendingRequestedLocator(): String? {
        if (savedStateHandle.get<Boolean>(STATE_LOCATOR_CONSUMED) == true) return null
        return savedStateHandle.get<String>(ARG_LOCATOR)
            ?.takeIf { it.startsWith(PARAGRAPH_LOCATOR_PREFIX) }
    }

    private fun consumeOpenTtsPlayerRequest(): Boolean {
        if (savedStateHandle.get<Boolean>(TtsOpenBookContract.NAV_ARGUMENT_OPEN_TTS_PLAYER) != true) {
            return false
        }
        if (savedStateHandle.get<Boolean>(STATE_TTS_PLAYER_REQUEST_CONSUMED) == true) {
            return false
        }
        savedStateHandle[STATE_TTS_PLAYER_REQUEST_CONSUMED] = true
        savedStateHandle[STATE_SHOW_TTS_PLAYER] = true
        return true
    }

    /**
     * Cho biết Reader có được mở bằng nút Nghe mà chưa phát lần nào không.
     *
     * @return `true` khi còn chờ phát.
     */
    private fun isStartListeningPending(): Boolean =
        savedStateHandle.get<Boolean>(ARG_START_LISTENING) == true &&
            savedStateHandle.get<Boolean>(STATE_START_LISTENING_CONSUMED) != true

    /**
     * Phát ngay nếu Reader được mở bằng nút Nghe ngoài kệ sách. Chỉ làm một lần cho mỗi lần mở, để việc xoay màn
     * hình hay tiến trình bị tạo lại không tự phát tiếng.
     *
     * @param ttsService Service TTS đã kết nối.
     */
    fun startListeningIfRequested(ttsService: TtsService) {
        if (!isStartListeningPending()) return
        savedStateHandle[STATE_START_LISTENING_CONSUMED] = true

        val state = _uiState.value
        // Trang chưa kịp báo vị trí nên lấy thẳng từ tiến độ đã lưu, đúng cả khi tiến độ vừa đổi từ nơi khác.
        val savedPosition = ReaderTextPosition(
            paragraphIndex = state.firstVisibleParagraphIndex,
            fraction = state.firstVisibleParagraphFraction
        )
        if (!voiceProfiles.settingsFor(bookId).isConfigured) {
            pendingListenPosition = savedPosition
            openTtsSetupBottomSheet()
            return
        }
        setTtsPlayerVisible(true)
        when (state.ttsPlayerState) {
            is TtsPlayerState.Preparing, is TtsPlayerState.Playing -> Unit
            is TtsPlayerState.Paused -> ttsService.resume()
            else -> startTtsServicePlayback(ttsService, savedPosition, isResuming = true)
        }
    }

    fun onTtsIconButtonClicked() {
        val ttsSettings = voiceProfiles.settingsFor(bookId)
        if (!ttsSettings.isConfigured) {
            _uiState.update { it.copy(showTtsSetupBottomSheet = true) }
        } else {
            setTtsPlayerVisible(true)
        }
    }

    /**
     * Nghe từ câu chứa điểm đã chọn mà vẫn ở lại trang đang đọc. Chưa thiết lập giọng thì mở phần thiết lập
     * trước rồi nghe từ đúng điểm đó.
     *
     * @param position Điểm bắt đầu nghe, hoặc `null` khi trang không định vị được chỗ đã chọn.
     * @param ttsService Service TTS đích.
     */
    fun listenFrom(position: ReaderTextPosition?, ttsService: TtsService?) {
        if (position == null) {
            showSelectionNotLocated()
            return
        }
        if (voiceProfiles.settingsFor(bookId).isConfigured) {
            startTtsServicePlayback(ttsService, position)
        } else {
            pendingListenPosition = position
            openTtsSetupBottomSheet()
        }
    }

    /** Mở bảng lịch sử nghe của sách. */
    fun openListeningHistory() {
        viewModelScope.launch {
            val marks = listeningHistoryStore.read(bookId).asReversed()
            // File sách có thể đã được thay bằng bản ít chương hơn.
            _uiState.update { state ->
                state.copy(listeningHistory = marks.filter { it.chapterIndex in state.chapters.indices })
            }
        }
    }

    /** Đóng bảng lịch sử nghe. */
    fun closeListeningHistory() {
        _uiState.update { it.copy(listeningHistory = null) }
    }

    /**
     * Nghe lại từ một chỗ trong lịch sử. Chỗ đang nghe được ghi lại trước, để nhảy nhầm vẫn quay về được.
     *
     * @param mark Chỗ cần nghe lại.
     * @param ttsService Service TTS đích.
     */
    fun listenAgainFrom(mark: ListeningMark, ttsService: TtsService?) {
        closeListeningHistory()
        ttsService?.rememberListeningPlace()
        val position = ReaderTextPosition(paragraphIndex = mark.paragraphIndex, fraction = mark.fraction)
        if (mark.chapterIndex == _uiState.value.currentChapterIndex) {
            startTtsServicePlayback(ttsService, position)
            return
        }
        // Còn phát chương cũ thì Reader sẽ bị kéo ngược về chương đó ngay khi vừa mở chương mới.
        ttsService?.pause()
        onChapterSelected(mark.chapterIndex, listenFrom = position, ttsService = ttsService)
    }

    fun dismissTtsSetupBottomSheet() {
        pendingListenPosition = null
        _uiState.update { it.copy(showTtsSetupBottomSheet = false) }
    }

    fun openTtsSetupBottomSheet() {
        _uiState.update { it.copy(showTtsSetupBottomSheet = true) }
    }

    fun openTtsPlayerScreen() {
        setTtsPlayerVisible(true)
    }

    fun closeTtsPlayerScreen() {
        setTtsPlayerVisible(false)
    }

    /**
     * Lưu giọng vừa chọn trong bảng thiết lập rồi nghe.
     *
     * @param newSettings Cài đặt vừa chọn.
     * @param isBookOnly `true` để chỉ áp dụng cho sách này, `false` để đổi cài đặt chung.
     * @param ttsService Service TTS đích.
     */
    fun onStartListeningFromSetup(newSettings: TtsSettings, isBookOnly: Boolean, ttsService: TtsService?) {
        voiceProfiles.saveSettings(bookId, newSettings, isBookOnly)
        savedStateHandle[STATE_SHOW_TTS_PLAYER] = true
        _uiState.update {
            it.copy(
                ttsSettings = newSettings,
                showTtsSetupBottomSheet = false,
                showTtsPlayerScreen = true
            )
        }
        ttsService?.refreshSettings()
        val startPosition = pendingListenPosition
        pendingListenPosition = null
        startTtsServicePlayback(ttsService, startPosition)
    }

    /**
     * Phát chương đang hiện.
     *
     * @param ttsService Service TTS đích.
     * @param startPosition Điểm bắt đầu nghe; `null` thì nghe tiếp từ chỗ đã lưu của chương.
     * @param isResuming `true` khi nghe tiếp chỗ dở, `false` khi người đọc chọn đích danh một câu.
     */
    fun startTtsServicePlayback(
        ttsService: TtsService?,
        startPosition: ReaderTextPosition? = null,
        isResuming: Boolean = false
    ) {
        val state = _uiState.value
        val html = state.displayedChapterHtml
        val cachedChunks = cachedTtsChunks?.takeIf { it.first == html }?.second
        if (cachedChunks != null) {
            loadTtsContent(state, cachedChunks, ttsService, startPosition, isResuming)
            return
        }

        viewModelScope.launch(Dispatchers.Default) {
            val chunks = TtsTextParser.parseHtmlToChunks(html)
            cachedTtsChunks = html to chunks
            withContext(Dispatchers.Main.immediate) {
                if (_uiState.value.currentChapterIndex == state.currentChapterIndex &&
                    _uiState.value.displayedChapterHtml == html
                ) {
                    loadTtsContent(state, chunks, ttsService, startPosition, isResuming)
                }
            }
        }
    }

    /**
     * Gửi các chunk TTS đã chuẩn bị tới service trên Main thread với vị trí đọc hợp lệ.
     *
     * @param state Trạng thái reader tại thời điểm yêu cầu phát.
     * @param chunks Danh sách chunk đã parse.
     * @param ttsService Service TTS đích.
     * @param startPosition Điểm bắt đầu nghe do người đọc chọn; `null` thì dùng chỗ đã lưu.
     * @param isResuming `true` khi nghe tiếp chỗ dở.
     */
    private fun loadTtsContent(
        state: ReaderUiState,
        chunks: List<TtsChunk>,
        ttsService: TtsService?,
        startPosition: ReaderTextPosition?,
        isResuming: Boolean
    ) {
        val savedChunkIndex = startPosition?.paragraphIndex
            ?: ttsPreferencesManager.getLastTtsChunkIndex(bookId, state.currentChapterIndex)
        val validIndex = savedChunkIndex.coerceIn(0, (chunks.size - 1).coerceAtLeast(0))

        ttsService?.loadContent(
            id = bookId,
            title = state.book?.title ?: context.getString(R.string.app_name),
            bookAuthor = state.book?.displayAuthor.orEmpty(),
            parsedChunks = chunks,
            startIndex = validIndex,
            // Chỗ nghe đã lưu có thể nằm giữa trang; chỉ dùng phần đoạn khi đó đúng là đoạn đầu trang.
            startFraction = startPosition?.fraction
                ?: state.firstVisibleParagraphFraction.takeIf { validIndex == state.firstVisibleParagraphIndex }
                ?: 0f,
            chapterIndex = state.currentChapterIndex,
            chapterTitle = state.chapters.getOrNull(state.currentChapterIndex)?.title.orEmpty(),
            preferAiContent = state.contentVersion == ReaderContentVersion.AI,
            isResuming = isResuming
        )
    }

    fun toggleTtsPlayback(ttsService: TtsService?) {
        val state = _uiState.value
        when (state.ttsPlayerState) {
            is TtsPlayerState.Preparing,
            is TtsPlayerState.Playing -> ttsService?.pause()

            is TtsPlayerState.Paused -> ttsService?.resume()
            else -> startTtsServicePlayback(ttsService, isResuming = true)
        }
    }

    fun stopTtsPlayback(ttsService: TtsService?) {
        ttsService?.stop()
        _uiState.update { it.copy(ttsPlayerState = TtsPlayerState.Idle) }
    }

    fun nextTtsChunk(ttsService: TtsService?) {
        ttsService?.nextChunk()
    }

    fun prevTtsChunk(ttsService: TtsService?) {
        ttsService?.previousChunk()
    }

    companion object {
        /** Tham số điều hướng: vị trí cần mở trong chương yêu cầu (`epubpro:paragraph:N@F`). */
        const val ARG_LOCATOR = "locator"

        /** Tham số điều hướng: mở sách rồi phát ngay, dùng cho nút Nghe ngoài kệ sách. */
        const val ARG_START_LISTENING = "startListening"
        private const val STATE_START_LISTENING_CONSUMED = "start_listening_consumed"
        private const val STATE_LOCATOR_CONSUMED = "locator_request_consumed"
        private const val STATE_TTS_PLAYER_REQUEST_CONSUMED = "tts_player_request_consumed"
        private const val STATE_SHOW_TTS_PLAYER = "show_tts_player_screen"
        private const val PARAGRAPH_LOCATOR_PREFIX = "epubpro:paragraph:"
        private const val BOOKMARK_EXCERPT_MAX_CHARS = 160
        private const val LISTENING_PLACE_STOP_TIMEOUT_MS = 5_000L
        private const val DEFAULT_HIGHLIGHT_COLOR = "#FFEB3B"
        /** Chênh lệch phần đoạn coi như cùng vị trí (không cần nạp lại chương để nhảy tới mốc web). */
        private const val SAME_POSITION_FRACTION_TOLERANCE = 0.02f
        /** Ngăn cách chỉ số đoạn và phần đoạn đã đọc trong locator (`epubpro:paragraph:N@F`). */
        private const val PARAGRAPH_FRACTION_SEPARATOR = '@'
    }

    private fun setTtsPlayerVisible(visible: Boolean) {
        savedStateHandle[STATE_SHOW_TTS_PLAYER] = visible
        _uiState.update { it.copy(showTtsPlayerScreen = visible) }
    }

    /**
     * Đưa chương nguồn vừa nạp vào hàng đợi gửi Book Bible theo cơ chế bất đồng bộ, không chặn UI.
     */
    private fun enqueueBookBibleChapter(
        book: Book,
        chapterIndex: Int,
        chapterTitle: String,
        originalHtml: String
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val plainText = Jsoup.parse(originalHtml).text()
                if (plainText.isNotBlank()) {
                    val totalChapters = book.totalChapters.takeIf { it > 0 } ?: _uiState.value.chapters.size
                    bookBibleRepository.enqueueChapterSubmission(
                        source = BookBibleSource(BookBibleSourceType.LOCAL_EPUB, book.id),
                        chapterNumber = chapterIndex + 1,
                        chapterTitle = chapterTitle,
                        totalChapters = totalChapters,
                        sourceContent = plainText,
                        bookTitle = book.title,
                        author = book.author
                    )
                }
            }
        }
    }
}

/**
 * Vị trí đọc EPUB đã đẩy lên server, dùng để bỏ qua lần lưu lặp lại cùng vị trí.
 *
 * @property chapterIndex Chỉ số chương EPUB 0-based.
 * @property page Trang trong chương (1-based).
 * @property cfi Mốc vị trí (`epubpro:paragraph:N`).
 */
private data class PushedReaderPosition(
    val chapterIndex: Int,
    val page: Int,
    val cfi: String
) {
    companion object {
        /**
         * Lấy vị trí đọc dùng để so sánh với lần đẩy trước.
         *
         * @param state Trạng thái reader hiện tại.
         * @return Chương, trang và mốc đoạn đang hiển thị.
         */
        fun of(state: ReaderUiState): PushedReaderPosition =
            PushedReaderPosition(state.currentChapterIndex, state.currentPageInChapter, state.currentCfi)
    }
}

/**
 * Mốc đoạn web từ server chờ áp dụng khi chương đích nạp xong (sau khi người đọc đồng ý chuyển chương).
 *
 * @property epubChapterIndex Chỉ số chương EPUB đích.
 * @property anchor Mốc đoạn web cần mở.
 */
private data class PendingRemoteAnchor(
    val epubChapterIndex: Int,
    val anchor: ReadingParagraphAnchor
)

/**
 * Chỗ cần mở trong một chương chưa nạp xong.
 *
 * @property chapterIndex Chương đích.
 * @property locate Tìm vị trí từ HTML gốc của chương; `null` là mở đầu chương.
 */
private class PendingOpenTarget(
    val chapterIndex: Int,
    val locate: (html: String) -> EpubParagraphPosition?
)
