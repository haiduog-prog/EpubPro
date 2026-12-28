package com.epubpro.feature.profile.filter

import android.content.Context
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.PronunciationFile
import com.epubpro.core.storage.ReaderPreferencesManager
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.ImportedRules
import com.epubpro.domain.model.OnlineBookId
import com.epubpro.domain.model.isJavaScriptCompatibleRegex
import com.epubpro.domain.model.matchesSameAs
import com.epubpro.domain.model.withImported
import com.epubpro.domain.repository.BookRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.inject.Inject

/**
 * Câu báo ngắn sau khi xuất hoặc nhập từ điển phát âm.
 *
 * @property res Chuỗi cần hiện.
 * @property args Các số điền vào chuỗi.
 */
data class FilterNotice(@StringRes val res: Int, val args: List<Int> = emptyList())

/**
 * Trạng thái màn Lọc & Thay thế.
 *
 * @property preferences Cấu hình lọc đang lưu.
 * @property newPatternInput Mẫu đang nhập cho quy tắc mới.
 * @property newReplacementInput Chữ thay thế đang nhập.
 * @property isRegexMode Quy tắc mới là Regex.
 * @property isSpeechOnly Quy tắc mới chỉ đổi cách phát âm.
 * @property isCaseSensitive Quy tắc mới phân biệt hoa thường.
 * @property isWholeParagraph Quy tắc mới chỉ khớp cả đoạn.
 * @property errorMessage Lỗi của mẫu đang nhập.
 * @property editingRule Quy tắc đang mở để sửa.
 * @property bookTitles Tên các sách có trên kệ theo mã sách, để ghi trên quy tắc riêng của sách.
 * @property notice Câu báo đang chờ hiện.
 */
data class ContentFilterSettingsUiState(
    val preferences: ContentFilterPreferences = ContentFilterPreferences(),
    val newPatternInput: String = "",
    val newReplacementInput: String = "",
    val isRegexMode: Boolean = false,
    val isSpeechOnly: Boolean = false,
    val isCaseSensitive: Boolean = false,
    val isWholeParagraph: Boolean = false,
    val errorMessage: String? = null,
    val editingRule: ContentFilterRule? = null,
    val bookTitles: Map<String, String> = emptyMap(),
    val notice: FilterNotice? = null
) {
    /** Quy tắc sẽ bị thay nếu bấm Thêm với những gì đang nhập, `null` khi chưa có. */
    val duplicateRule: ContentFilterRule?
        get() = newRule().takeIf { it.pattern.isNotEmpty() }?.let { new -> preferences.rules.firstOrNull { it.matchesSameAs(new) } }

    /**
     * Tạo quy tắc từ những gì đang nhập.
     *
     * @return Quy tắc mới, mẫu có thể rỗng.
     */
    internal fun newRule(): ContentFilterRule = ContentFilterRule(
        pattern = newPatternInput.trim(),
        replacement = newReplacementInput,
        isRegex = isRegexMode,
        isSpeechOnly = isSpeechOnly,
        isCaseSensitive = isCaseSensitive,
        isWholeParagraph = isWholeParagraph
    )
}

/**
 * ViewModel quản lý màn hình cài đặt Lọc & Thay thế nội dung.
 *
 * @param preferencesManager Quản lý cấu hình đọc sách và bộ lọc nội dung.
 * @param bookRepository Nguồn tên sách cho các quy tắc riêng của sách.
 * @param context Context ứng dụng dùng để đọc String Resource cho UI state.
 */
@HiltViewModel
class ContentFilterSettingsViewModel @Inject constructor(
    private val preferencesManager: ReaderPreferencesManager,
    private val bookRepository: BookRepository,
    @ApplicationContext private val context: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(
        ContentFilterSettingsUiState(
            preferences = preferencesManager.getFilterPreferences()
        )
    )
    val uiState: StateFlow<ContentFilterSettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            preferencesManager.filterPreferences.collect { filterPrefs ->
                _uiState.update { it.copy(preferences = filterPrefs) }
            }
        }
        viewModelScope.launch {
            bookRepository.getAllBooks().collect { books ->
                _uiState.update { state -> state.copy(bookTitles = books.associate { it.id to it.title }) }
            }
        }
    }

    /**
     * Bật hoặc tắt việc lọc chữ trên trang; từ điển phát âm không bị ảnh hưởng.
     *
     * @param enabled `true` để bật, `false` để tắt.
     */
    fun onToggleFilter(enabled: Boolean) {
        preferencesManager.updateFilterPreferences { prefs ->
            prefs.copy(isFilterEnabled = enabled)
        }
    }

    /**
     * Bật hoặc tắt từ điển phát âm; việc lọc chữ trên trang không bị ảnh hưởng.
     *
     * @param enabled `true` để bật, `false` để tắt.
     */
    fun onTogglePronunciation(enabled: Boolean) {
        preferencesManager.updateFilterPreferences { it.copy(isPronunciationEnabled = enabled) }
    }

    /**
     * Cập nhật chuỗi văn bản từ gốc khi người dùng nhập vào ô nhập liệu.
     *
     * @param input Chuỗi từ khóa hoặc mẫu Regex mới.
     */
    fun onPatternInputChanged(input: String) {
        _uiState.update {
            it.copy(
                newPatternInput = input,
                errorMessage = validatePattern(input, it.isRegexMode)
            )
        }
    }

    /**
     * Cập nhật chuỗi văn bản thay thế khi người dùng nhập vào ô nhập liệu.
     *
     * @param input Chuỗi mới thay thế (để trống nếu muốn xóa).
     */
    fun onReplacementInputChanged(input: String) {
        _uiState.update {
            it.copy(newReplacementInput = input)
        }
    }

    /**
     * Chuyển đổi chế độ biểu thức chính quy (Regex) khi thêm quy tắc mới.
     *
     * @param isRegex `true` nếu áp dụng chế độ Regex.
     */
    fun onRegexModeChanged(isRegex: Boolean) {
        _uiState.update {
            it.copy(
                isRegexMode = isRegex,
                errorMessage = validatePattern(it.newPatternInput, isRegex)
            )
        }
    }

    /**
     * Chọn quy tắc sắp thêm chỉ đổi cách phát âm hay đổi cả chữ trên trang.
     *
     * @param isSpeechOnly `true` nếu chỉ đổi cách giọng đọc phát âm.
     */
    fun onSpeechOnlyChanged(isSpeechOnly: Boolean) {
        _uiState.update { it.copy(isSpeechOnly = isSpeechOnly) }
    }

    /**
     * Chọn quy tắc sắp thêm có phân biệt chữ hoa, chữ thường hay không.
     *
     * @param isCaseSensitive `true` nếu chỉ khớp đúng chữ như mẫu.
     */
    fun onCaseSensitiveChanged(isCaseSensitive: Boolean) {
        _uiState.update { it.copy(isCaseSensitive = isCaseSensitive) }
    }

    /**
     * Chọn quy tắc sắp thêm chỉ khớp khi trùng cả đoạn hay khớp cả bên trong đoạn.
     *
     * @param isWholeParagraph `true` nếu chỉ khớp khi trùng cả đoạn.
     */
    fun onWholeParagraphChanged(isWholeParagraph: Boolean) {
        _uiState.update { it.copy(isWholeParagraph = isWholeParagraph) }
    }

    /**
     * Bắt đầu chỉnh sửa một quy tắc lọc/thay thế bằng cách mở BottomSheet.
     *
     * @param rule Quy tắc được chọn để chỉnh sửa.
     */
    fun onStartEditRule(rule: ContentFilterRule) {
        _uiState.update { it.copy(editingRule = rule) }
    }

    /**
     * Đóng BottomSheet chỉnh sửa quy tắc.
     */
    fun onDismissEditRule() {
        _uiState.update { it.copy(editingRule = null) }
    }

    /**
     * Lưu thông tin quy tắc sau khi chỉnh sửa vào cấu hình bộ lọc.
     *
     * @param ruleId Định danh duy nhất của quy tắc cần sửa.
     * @param pattern Chuỗi từ gốc hoặc mẫu Regex mới.
     * @param replacement Chuỗi mới thay thế (để trống để xóa).
     * @param isRegex `true` nếu quy tắc sử dụng Regex.
     * @param isSpeechOnly `true` nếu chỉ đổi cách giọng đọc phát âm.
     * @param isCaseSensitive `true` nếu phân biệt chữ hoa, chữ thường.
     * @param isWholeParagraph `true` nếu chỉ khớp khi trùng cả đoạn.
     * @param isBookOnly `false` để quy tắc riêng của một sách thành quy tắc cho mọi sách.
     */
    fun onSaveEditedRule(
        ruleId: String,
        pattern: String,
        replacement: String,
        isRegex: Boolean,
        isSpeechOnly: Boolean,
        isCaseSensitive: Boolean = false,
        isWholeParagraph: Boolean = false,
        isBookOnly: Boolean = true
    ) {
        val trimmedPattern = pattern.trim()
        val error = validatePattern(trimmedPattern, isRegex)
        if (error != null || trimmedPattern.isEmpty()) return

        preferencesManager.updateFilterPreferences { prefs ->
            val updatedRules = prefs.rules.map { rule ->
                if (rule.id == ruleId) {
                    // Mẫu cách đọc như "Lv" nuốt khoảng trắng trước số; dấu cách cuối không nhìn thấy nên dễ bị xóa mất.
                    val needsSpace = isRegex && isSpeechOnly && trimmedPattern == rule.pattern &&
                        rule.replacement.endsWith(' ') && replacement.isNotBlank()
                    rule.copy(
                        pattern = trimmedPattern,
                        replacement = if (needsSpace) replacement.trimEnd() + " " else replacement,
                        isRegex = isRegex,
                        isSpeechOnly = isSpeechOnly,
                        isCaseSensitive = isCaseSensitive,
                        isWholeParagraph = isWholeParagraph,
                        bookId = rule.bookId.takeIf { isSpeechOnly && isBookOnly }
                    )
                } else rule
            }
            prefs.copy(rules = updatedRules)
        }
        onDismissEditRule()
    }

    /**
     * Thêm quy tắc lọc & thay thế mới từ thông tin người dùng đã nhập và bật công tắc của
     * phần tương ứng (lọc chữ hoặc từ điển phát âm) để quy tắc có tác dụng ngay.
     */
    fun onAddRule() {
        val currentState = _uiState.value
        val pattern = currentState.newPatternInput.trim()

        val error = validatePattern(pattern, currentState.isRegexMode)
        if (error != null || pattern.isEmpty()) {
            _uiState.update {
                it.copy(errorMessage = error ?: context.getString(R.string.content_filter_empty_pattern))
            }
            return
        }

        val newRule = currentState.newRule()

        // Thêm quy tắc là người dùng muốn lọc ngay: bật luôn công tắc tương ứng, giống luồng "Thay thế"
        // trong Reader (withEnabledReplaceRule). Nếu không, quy tắc mới không có tác dụng gì.
        preferencesManager.updateFilterPreferences { prefs ->
            val duplicate = prefs.rules.firstOrNull { it.matchesSameAs(newRule) }
            val rules = if (duplicate == null) {
                prefs.rules + newRule
            } else {
                prefs.rules.map {
                    if (it.id == duplicate.id) it.copy(replacement = newRule.replacement, isEnabled = true) else it
                }
            }
            if (newRule.isSpeechOnly) {
                prefs.copy(isPronunciationEnabled = true, rules = rules)
            } else {
                prefs.copy(isFilterEnabled = true, rules = rules)
            }
        }

        _uiState.update {
            it.copy(
                newPatternInput = "",
                newReplacementInput = "",
                isRegexMode = false,
                isSpeechOnly = false,
                isCaseSensitive = false,
                isWholeParagraph = false,
                errorMessage = null
            )
        }
    }

    /**
     * Ghi mọi cách phát âm ra một file người dùng vừa chọn.
     *
     * @param uri File đích.
     */
    fun exportPronunciations(uri: Uri) {
        val rules = preferencesManager.getFilterPreferences().rules.filter { it.isSpeechOnly }
        viewModelScope.launch {
            val content = withContext(Dispatchers.Default) { PronunciationFile.encode(rules) }
            if (content == null) {
                showNotice(FilterNotice(R.string.pronunciation_export_too_large))
                return@launch
            }
            val isSaved = withContext(Dispatchers.IO) {
                try {
                    val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException()
                    output.use { it.write(content) }
                    true
                } catch (_: IOException) {
                    false
                } catch (_: SecurityException) {
                    false
                }
            }
            showNotice(
                if (isSaved) FilterNotice(R.string.pronunciation_exported, listOf(rules.size))
                else FilterNotice(R.string.pronunciation_export_failed)
            )
        }
    }

    /**
     * Gộp cách phát âm trong một file vào từ điển và bật từ điển.
     *
     * @param uri File người dùng vừa chọn.
     */
    fun importPronunciations(uri: Uri) {
        viewModelScope.launch {
            val text = withContext(Dispatchers.IO) { readText(uri) }
            showNotice(text?.let { importText(it) } ?: FilterNotice(R.string.pronunciation_import_failed))
        }
    }

    /**
     * Gộp nội dung một file từ điển phát âm.
     *
     * @param text Nội dung file.
     * @return Câu báo kết quả, `null` khi đây không phải từ điển phát âm.
     */
    internal suspend fun importText(text: String): FilterNotice? {
        val known = bookRepository.getAllBooks().first().mapTo(HashSet()) { it.id }
        val file = withContext(Dispatchers.Default) {
            PronunciationFile.decode(text) { it in known || OnlineBookId.novelIdOrNull(it) != null }
        } ?: return null
        var result: ImportedRules? = null
        preferencesManager.updateFilterPreferences { prefs ->
            prefs.withImported(file.rules).also { result = it }.preferences
        }
        val counts = listOf(result?.added ?: 0, result?.updated ?: 0)
        return if (file.skipped == 0) {
            FilterNotice(R.string.pronunciation_imported, counts)
        } else {
            FilterNotice(R.string.pronunciation_imported_skipped, counts + file.skipped)
        }
    }

    /**
     * Đọc file chữ, dừng ngay khi file lớn quá mức của một từ điển phát âm.
     *
     * @param uri File cần đọc.
     * @return Nội dung, hoặc `null` khi không đọc được hay file quá lớn.
     */
    private fun readText(uri: Uri): String? = try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val bytes = ByteArrayOutputStream()
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            var count = input.read(buffer)
            while (count >= 0 && bytes.size() <= PronunciationFile.MAX_BYTES) {
                bytes.write(buffer, 0, count)
                count = input.read(buffer)
            }
            bytes.takeIf { it.size() <= PronunciationFile.MAX_BYTES }?.toString("UTF-8")
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

    /**
     * Đưa câu báo ra màn hình.
     *
     * @param notice Câu báo.
     */
    private fun showNotice(notice: FilterNotice) = _uiState.update { it.copy(notice = notice) }

    /** Máy không có ứng dụng chọn file. */
    fun onNoFilePicker() = showNotice(FilterNotice(R.string.library_backup_no_picker))

    /** Màn hình đã hiện câu báo. */
    fun onNoticeShown() = _uiState.update { it.copy(notice = null) }

    /**
     * Bật hoặc tắt trạng thái kích hoạt của một quy tắc theo ID.
     *
     * @param ruleId Định danh duy nhất của quy tắc cần đổi trạng thái.
     */
    fun onToggleRule(ruleId: String) {
        preferencesManager.updateFilterPreferences { prefs ->
            val updatedRules = prefs.rules.map { rule ->
                if (rule.id == ruleId) rule.copy(isEnabled = !rule.isEnabled) else rule
            }
            prefs.copy(rules = updatedRules)
        }
    }

    /**
     * Xóa một quy tắc khỏi danh sách theo ID.
     *
     * @param ruleId Định danh duy nhất của quy tắc cần xóa.
     */
    fun onDeleteRule(ruleId: String) {
        preferencesManager.updateFilterPreferences { prefs ->
            val updatedRules = prefs.rules.filterNot { it.id == ruleId }
            prefs.copy(rules = updatedRules)
        }
    }

    /**
     * Kiểm tra tính hợp lệ của chuỗi từ khóa hoặc cú pháp biểu thức Regex.
     *
     * @param pattern Chuỗi mẫu cần kiểm tra.
     * @param isRegex `true` nếu là biểu thức Regex.
     * @return Thông báo lỗi nếu cú pháp không hợp lệ, hoặc `null` nếu hợp lệ.
     */
    private fun validatePattern(pattern: String, isRegex: Boolean): String? {
        if (pattern.isBlank()) return null
        return if (isRegex && !isJavaScriptCompatibleRegex(pattern)) {
            context.getString(R.string.content_filter_invalid_regex)
        } else {
            null
        }
    }
}
