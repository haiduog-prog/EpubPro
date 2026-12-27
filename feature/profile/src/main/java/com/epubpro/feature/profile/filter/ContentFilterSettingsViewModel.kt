package com.epubpro.feature.profile.filter

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.epubpro.core.designsystem.R
import com.epubpro.core.storage.ReaderPreferencesManager
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import com.epubpro.domain.model.isJavaScriptCompatibleRegex
import com.epubpro.domain.repository.BookRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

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
    val bookTitles: Map<String, String> = emptyMap()
)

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
    bookRepository: BookRepository,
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
        val replacement = currentState.newReplacementInput

        val error = validatePattern(pattern, currentState.isRegexMode)
        if (error != null || pattern.isEmpty()) {
            _uiState.update {
                it.copy(errorMessage = error ?: context.getString(R.string.content_filter_empty_pattern))
            }
            return
        }

        val newRule = ContentFilterRule(
            pattern = pattern,
            replacement = replacement,
            isRegex = currentState.isRegexMode,
            isEnabled = true,
            isSpeechOnly = currentState.isSpeechOnly,
            isCaseSensitive = currentState.isCaseSensitive,
            isWholeParagraph = currentState.isWholeParagraph
        )

        // Thêm quy tắc là người dùng muốn lọc ngay: bật luôn công tắc tương ứng, giống luồng "Thay thế"
        // trong Reader (withEnabledReplaceRule). Nếu không, quy tắc mới không có tác dụng gì.
        preferencesManager.updateFilterPreferences { prefs ->
            val duplicate = prefs.rules.firstOrNull { it.matchesSameAs(newRule) }
            val rules = if (duplicate == null) {
                prefs.rules + newRule
            } else {
                prefs.rules.map {
                    if (it.id == duplicate.id) it.copy(replacement = replacement, isEnabled = true) else it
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
     * Cho biết hai quy tắc khớp đúng cùng những chữ, chỉ có thể khác chữ thay thế.
     *
     * @param other Quy tắc cần so.
     * @return `true` khi cùng mẫu và cùng các cờ.
     */
    private fun ContentFilterRule.matchesSameAs(other: ContentFilterRule): Boolean =
        isRegex == other.isRegex && bookId == other.bookId && isSpeechOnly == other.isSpeechOnly &&
            isCaseSensitive == other.isCaseSensitive && isWholeParagraph == other.isWholeParagraph &&
            // Regex thì hoa thường đổi nghĩa mẫu: \s và \S trái ngược nhau.
            pattern.equals(other.pattern, ignoreCase = !isCaseSensitive && !isRegex)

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
