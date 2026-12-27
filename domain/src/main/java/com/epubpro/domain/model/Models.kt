package com.epubpro.domain.model

data class Book(
    val id: String,
    val title: String,
    val author: String,
    val coverPath: String?,
    val filePath: String,
    val addedAt: Long,
    val lastReadAt: Long,
    val totalChapters: Int = 0,
    val onlineNovelId: String? = null,
    val sourceFormat: BookSourceFormat = BookSourceFormat.EPUB
) {
    /** Tác giả để hiển thị; rỗng khi file sách không ghi tác giả (lúc đó [author] là chữ thay thế "Unknown Author"). */
    val displayAuthor: String get() = author.takeUnless { it.equals("Unknown Author", ignoreCase = true) }.orEmpty()
}

/**
 * Định dạng nguồn mà người dùng đã nhập vào thư viện.
 *
 * Sách chữ (EPUB/PRC/MOBI/AZW3/TXT) luôn được lưu thành EPUB nội bộ; giá trị này chỉ phục vụ
 * hiển thị nguồn gốc và chẩn đoán quá trình chuyển đổi. Riêng [CBZ] được giữ nguyên
 * archive ảnh và phải mở bằng Reader truyện tranh thay vì Reader EPUB.
 */
enum class BookSourceFormat {
    EPUB,
    PRC,
    MOBI,
    AZW3,
    CBZ,
    TXT;

    /** true khi sách là archive ảnh, không có nội dung chữ để TTS/AI/FTS xử lý. */
    val isComic: Boolean get() = this == CBZ
}

data class ReadingProgress(
    val bookId: String,
    val currentCfi: String,
    val chapterIndex: Int,
    val pageIndex: Int = 1,
    val progressPercentage: Float,
    val totalChapters: Int = 0,
    val updatedAt: Long = System.currentTimeMillis()
)

data class Bookmark(
    val id: String,
    val bookId: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val cfi: String,
    val createdAt: Long
)

data class Highlight(
    val id: String,
    val bookId: String,
    val chapterIndex: Int,
    val startCfi: String,
    val endCfi: String,
    val selectedText: String,
    val colorHex: String,
    val note: String?,
    val createdAt: Long
)

/**
 * Một chỗ khớp từ khóa trong nội dung sách.
 *
 * @property bookId ID sách.
 * @property chapterIndex Vị trí chương trong sách (bắt đầu từ 0).
 * @property chapterTitle Tên chương.
 * @property snippet Chữ trích nguyên văn quanh chỗ khớp, cũng dùng để tìm lại đúng đoạn khi mở Reader.
 * @property matchStart Vị trí bắt đầu phần khớp trong [snippet].
 * @property matchLength Độ dài phần khớp.
 */
data class SearchResultItem(
    val bookId: String,
    val chapterIndex: Int,
    val chapterTitle: String,
    val snippet: String,
    val matchStart: Int,
    val matchLength: Int
)

/**
 * Kết quả tìm trong sách tính tới lúc này; sách dài được quét dần nên danh sách lớn lên theo thời gian.
 *
 * @property matches Các chỗ khớp đã tìm được, theo thứ tự trong sách.
 * @property isFinished `true` khi đã quét xong hoặc đã đủ số kết quả tối đa.
 * @property isIndexed `false` nếu sách chưa có dữ liệu tìm kiếm.
 * @property reachedLimit `true` nếu dừng sớm vì quá nhiều kết quả.
 */
data class BookSearchProgress(
    val matches: List<SearchResultItem> = emptyList(),
    val isFinished: Boolean = false,
    val isIndexed: Boolean = true,
    val reachedLimit: Boolean = false
)

/**
 * Chữ đã lập chỉ mục của một chương.
 *
 * @property index Chỉ số chương (bắt đầu từ 0).
 * @property title Tên chương.
 * @property text Toàn bộ chữ của chương.
 */
data class IndexedChapter(val index: Int, val title: String, val text: String)

/**
 * Tiến độ chuẩn bị dữ liệu tìm kiếm của một cuốn sách.
 *
 * @property indexedChapters Số chương đã xong.
 * @property totalChapters Tổng số chương của sách.
 */
data class SearchIndexProgress(val indexedChapters: Int, val totalChapters: Int)

enum class ReaderEngineType {
    WEBVIEW,
    READIUM
}

const val MIN_PAGE_TURN_SPEED_MS = 100
const val MAX_PAGE_TURN_SPEED_MS = 600
val PAGE_TURN_SPEED_PRESETS_MS = listOf(120, 220, 450)

enum class ReaderThemeMode {
    LIGHT,
    DARK,
    SEPIA,
    PAPER,
    MIDNIGHT
}

/**
 * Chủ đề màu nhấn (accent) cho toàn bộ giao diện ứng dụng, có thể đổi ngay trong Cài đặt.
 * Mặc định là [WARM_PAPER] (giấy ấm tối giản kiểu Kindle).
 */
enum class AppAccentTheme {
    WARM_PAPER,
    PURE_INK,
    CRISP_GRAPHITE,
    TERRACOTTA,

    /** Màu người dùng tự chọn: dùng màu gốc trong [ReaderSettings.appCustomAccentArgb]. */
    CUSTOM
}

/** Màu gốc mặc định (ARGB, đục) của màu chủ đạo tự chọn khi người dùng chưa chọn lần nào. */
const val DEFAULT_CUSTOM_ACCENT_ARGB: Int = 0xFF1565C0.toInt()

/**
 * Chế độ hiển thị sáng/tối tổng thể của ứng dụng.
 */
enum class AppThemeMode {
    LIGHT,
    DARK,
    SYSTEM
}

/** Chế độ đọc sách */
enum class ReadingMode {
    SCROLL,             // Cuộn dọc
    SCROLL_HORIZONTAL,  // Cuộn ngang
    FLIP,               // Lật trang (horizontal pagination)
    CONTINUOUS          // Cuốn liên tục
}

/** Căn chỉnh văn bản */
enum class TextAlignment {
    LEFT,
    JUSTIFY
}

/** Preset phông chữ */
enum class FontPreset(val fontFamily: String) {
    SERIF("serif"),
    SANS_SERIF("sans-serif"),
    MONOSPACE("monospace")
}
/** Layout vùng chạm lật trang */
enum class TapZoneLayout {
    HORIZONTAL,
    VERTICAL,
    BOTTOM_SPLIT
}

/** Hành động khi chạm vào vùng màn hình */
enum class TapZoneAction {
    PREV_PAGE,
    NEXT_PAGE,
    TOGGLE_CONTROLS
}

fun defaultTapZoneActions(layout: TapZoneLayout): List<TapZoneAction> = when (layout) {
    TapZoneLayout.HORIZONTAL -> List(9) { index ->
        when (index % 3) {
            0 -> TapZoneAction.PREV_PAGE
            2 -> TapZoneAction.NEXT_PAGE
            else -> TapZoneAction.TOGGLE_CONTROLS
        }
    }
    TapZoneLayout.VERTICAL -> List(9) { index ->
        when (index / 3) {
            0 -> TapZoneAction.PREV_PAGE
            2 -> TapZoneAction.NEXT_PAGE
            else -> TapZoneAction.TOGGLE_CONTROLS
        }
    }
    TapZoneLayout.BOTTOM_SPLIT -> List(9) { index ->
        when {
            index < 6 -> TapZoneAction.TOGGLE_CONTROLS
            index == 6 -> TapZoneAction.PREV_PAGE
            index == 8 -> TapZoneAction.NEXT_PAGE
            else -> TapZoneAction.TOGGLE_CONTROLS
        }
    }
}
data class ReaderSettings(
    val engineType: ReaderEngineType = ReaderEngineType.WEBVIEW,
    val fontSizeSp: Float = 18f,
    val fontFamily: String = "serif",
    val lineHeightRatio: Float = 1.5f,
    val marginTopDp: Int = 16,
    val marginBottomDp: Int = 16,
    val marginLeftDp: Int = 16,
    val marginRightDp: Int = 16,
    val themeMode: ReaderThemeMode = ReaderThemeMode.LIGHT,
    val isHorizontalPagination: Boolean = true,
    // Extended fields for Reading Defaults screen
    val readingMode: ReadingMode = ReadingMode.FLIP,
    val paragraphSpacingDp: Int = 8,
    val firstLineIndentDp: Int = 0,
    val textAlignment: TextAlignment = TextAlignment.LEFT,
    val showStatusBar: Boolean = true,
    val showScrollBar: Boolean = false,
    val keepScreenOn: Boolean = false,
    // Extended fields for Page Turn Control
    val tapZoneLayout: TapZoneLayout = TapZoneLayout.HORIZONTAL,
    val tapZoneActions: List<TapZoneAction> = defaultTapZoneActions(TapZoneLayout.HORIZONTAL),
    val enablePageAnimation: Boolean = true,
    val enableKeyboardNavigation: Boolean = true,
    val enableVolumeKeyNavigation: Boolean = false,
    val pageTurnSpeedMs: Int = 220,
    val brightness: Float = 0.5f,
    val autoResumeLastBookOnStartup: Boolean = false,
    val appAccentTheme: AppAccentTheme = AppAccentTheme.WARM_PAPER,
    val appThemeMode: AppThemeMode = AppThemeMode.LIGHT,
    val appCustomAccentArgb: Int = DEFAULT_CUSTOM_ACCENT_ARGB
) {
    val marginDp: Int get() = (marginLeftDp + marginRightDp) / 2
}

/**
 * Ngưỡng kích hoạt lớp phủ siêu tối (Extra Dim).
 * Khi độ sáng nhỏ hơn ngưỡng này, đèn nền phần cứng giữ ở mức tối thiểu và kích hoạt lớp phủ đen mờ.
 */
const val EXTRA_DIM_THRESHOLD = 0.2f

/**
 * Độ mờ (alpha) tối đa của lớp phủ siêu tối để đảm bảo nội dung chữ vẫn đọc được trong phòng tối.
 */
const val MAX_EXTRA_DIM_ALPHA = 0.75f

/**
 * Mức độ sáng đèn nền phần cứng tối thiểu của thiết bị.
 */
const val MIN_HARDWARE_BRIGHTNESS = 0.01f

/**
 * Kết quả tính toán độ sáng hybrid cho màn hình đọc sách.
 *
 * @property hardwareBrightness Độ sáng đèn nền phần cứng áp dụng cho Window (từ 0.01f đến 1.0f).
 * @property extraDimAlpha Độ mờ của lớp phủ đen siêu tối (từ 0.0f đến 0.75f).
 */
data class BrightnessOutput(
    val hardwareBrightness: Float,
    val extraDimAlpha: Float
)

/**
 * Tính toán mức độ sáng phần cứng và độ mờ lớp phủ siêu tối dựa trên giá trị độ sáng người dùng thiết lập.
 *
 * Hàm thuần túy (pure function) ánh xạ dải giá trị độ sáng:
 * - Dải 0.2f..1.0f: Ánh xạ tuyến tính sang độ sáng phần cứng (0.01f..1.0f), tắt lớp phủ siêu tối (alpha = 0.0f).
 * - Dải 0.0f..<0.2f: Giữ đèn nền ở mức tối thiểu (0.01f) và tăng dần độ mờ lớp phủ đen từ 0.0f lên tối đa 0.75f.
 *
 * @param brightness Mức độ sáng người dùng chọn trong dải 0.0f đến 1.0f.
 * @return Đối tượng [BrightnessOutput] chứa độ sáng phần cứng và độ mờ lớp phủ siêu tối.
 */
fun calculateBrightnessOutput(brightness: Float): BrightnessOutput {
    val clamped = brightness.coerceIn(0.0f, 1.0f)
    return if (clamped >= EXTRA_DIM_THRESHOLD) {
        val fraction = (clamped - EXTRA_DIM_THRESHOLD) / (1.0f - EXTRA_DIM_THRESHOLD)
        val hw = MIN_HARDWARE_BRIGHTNESS + fraction * (1.0f - MIN_HARDWARE_BRIGHTNESS)
        BrightnessOutput(hardwareBrightness = hw, extraDimAlpha = 0.0f)
    } else {
        val dimFraction = 1.0f - (clamped / EXTRA_DIM_THRESHOLD)
        BrightnessOutput(
            hardwareBrightness = MIN_HARDWARE_BRIGHTNESS,
            extraDimAlpha = dimFraction * MAX_EXTRA_DIM_ALPHA
        )
    }
}
