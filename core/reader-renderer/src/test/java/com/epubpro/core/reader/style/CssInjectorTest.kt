package com.epubpro.core.reader.style

import com.epubpro.domain.model.ReadingMode
import com.epubpro.domain.model.ReaderSettings
import com.epubpro.domain.model.ReaderThemeMode
import com.epubpro.domain.model.TextAlignment
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class CssInjectorTest {

    private companion object {
        /** Màu nhấn mặc định cho các test không quan tâm tới highlight TTS. */
        val ACCENT = 0xFF2B2623.toInt()
    }

    @Test
    fun `generateMetaAndViewport returns valid non-scalable viewport`() {
        val meta = CssInjector.generateMetaAndViewport()
        assertTrue(meta.contains("name=\"viewport\""))
        assertTrue(meta.contains("user-scalable=no"))
    }

    @Test
    fun `generateCss generates accurate theme colors and fractional font sizes`() {
        val sepiaSettings = ReaderSettings(
            themeMode = ReaderThemeMode.SEPIA,
            fontSizeSp = 17.5f,
            textAlignment = TextAlignment.JUSTIFY,
            lineHeightRatio = 1.6f
        )

        val css = CssInjector.generateCss(sepiaSettings, ACCENT)
        assertTrue("Should contain Sepia background", css.contains("#FBF0D9"))
        assertTrue("Should contain Sepia text color", css.contains("#4A3B32"))
        assertTrue("Should contain exact 17.5px font size", css.contains("17.5px"))
        assertTrue("Should contain text-align justify", css.contains("text-align: justify"))
    }

    /** Kiểm tra mỗi chế độ nền sinh đúng cặp màu nền/chữ trang đọc. */
    @Test
    fun `generateCss uses the page colors of every theme mode`() {
        val expected = mapOf(
            ReaderThemeMode.LIGHT to ("#FFFFFF" to "#0F172A"),
            ReaderThemeMode.DARK to ("#0F172A" to "#F8FAFC"),
            ReaderThemeMode.SEPIA to ("#FBF0D9" to "#4A3B32"),
            ReaderThemeMode.PAPER to ("#F5F0E8" to "#3C3530"),
            ReaderThemeMode.MIDNIGHT to ("#000000" to "#AAAAAA")
        )
        assertEquals(ReaderThemeMode.entries.toSet(), expected.keys)

        expected.forEach { (mode, colors) ->
            val css = CssInjector.generateCss(ReaderSettings(themeMode = mode), ACCENT)
            assertTrue("$mode background", css.contains("background-color: ${colors.first} !important"))
            assertTrue("$mode text", css.contains("color: ${colors.second} !important"))
        }
    }

    /** Kiểm tra màu nhấn tùy ý được dùng làm viền và nền rgba của đoạn TTS đang đọc. */
    @Test
    fun `generateCss applies TTS highlight from an arbitrary accent color`() {
        val css = CssInjector.generateCss(
            ReaderSettings(themeMode = ReaderThemeMode.LIGHT),
            0xFF1E88E5.toInt()
        )
        assertTrue(css.contains("border-left: 3px solid #1E88E5 !important"))
        assertTrue(css.contains("rgba(30, 136, 229, 0.16)"))
    }

    /** Kiểm tra độ đậm highlight theo màu có sắc/trung tính và nền sáng/tối, gồm cả MIDNIGHT. */
    @Test
    fun `resolveTtsHighlightColors picks alpha by chroma and reader polarity`() {
        val chromatic = 0xFFD97757.toInt()
        val neutral = 0xFF2B2623.toInt()
        listOf(ReaderThemeMode.LIGHT, ReaderThemeMode.SEPIA, ReaderThemeMode.PAPER).forEach { mode ->
            assertEquals(
                "rgba(217, 119, 87, 0.16)" to "#D97757",
                CssInjector.resolveTtsHighlightColors(chromatic, mode)
            )
            assertEquals(
                "rgba(43, 38, 35, 0.09)" to "#2B2623",
                CssInjector.resolveTtsHighlightColors(neutral, mode)
            )
        }
        listOf(ReaderThemeMode.DARK, ReaderThemeMode.MIDNIGHT).forEach { mode ->
            assertEquals(
                "rgba(217, 119, 87, 0.24)" to "#D97757",
                CssInjector.resolveTtsHighlightColors(chromatic, mode)
            )
            assertEquals(
                "rgba(43, 38, 35, 0.14)" to "#2B2623",
                CssInjector.resolveTtsHighlightColors(neutral, mode)
            )
        }
    }

    /** Kiểm tra số thập phân trong CSS vẫn dùng dấu chấm khi Locale mặc định là tiếng Việt. */
    @Test
    fun `generateCss keeps dot decimal separator under vietnamese locale`() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale("vi", "VN"))
            val css = CssInjector.generateCss(
                ReaderSettings(themeMode = ReaderThemeMode.DARK, fontSizeSp = 17.5f),
                0xFF1E88E5.toInt()
            )
            assertTrue(css.contains("rgba(30, 136, 229, 0.24)"))
            assertTrue(css.contains("17.5px"))
            assertFalse(css.contains("0,24"))
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun `generateCss for horizontal pagination applies strict multi-column math`() {
        val horizontalSettings = ReaderSettings(
            readingMode = ReadingMode.FLIP,
            isHorizontalPagination = true
        )

        val css = CssInjector.generateCss(horizontalSettings, ACCENT)
        assertTrue(css.contains("column-width:"))
        assertTrue(css.contains("column-gap:"))
        assertTrue(css.contains("overflow: hidden !important"))
    }

    @Test
    fun `generateCss for vertical scroll mode applies proper scrollable overflow`() {
        val scrollSettings = ReaderSettings(
            readingMode = ReadingMode.SCROLL,
            isHorizontalPagination = false
        )

        val css = CssInjector.generateCss(scrollSettings, ACCENT)
        assertTrue(css.contains("overflow-y: auto !important"))
        assertTrue(css.contains("overflow-x: hidden !important"))
        assertFalse(css.contains("column-width:"))
    }

    @Test
    fun generateJsBridgeScriptKeepsChapterNavigationEnabledWithoutLoadedPreview() {
        val script = CssInjector.generateJsBridgeScript(
            isHorizontalPagination = true,
            settings = ReaderSettings(),
            previousChapterHtml = null,
            nextChapterHtml = null,
            hasPreviousChapter = true,
            hasNextChapter = true
        )

        assertTrue(script.contains("var hasNextChapter = true;"))
        assertTrue(script.contains("var hasPreviousChapter = true;"))
        assertTrue(script.contains("var boundaryTriggered = hasAdjacentChapter && crossedBoundaryThreshold;"))
    }

    @Test
    fun generateJsBridgeScriptBlocksNavigationAtRealChapterBoundary() {
        val script = CssInjector.generateJsBridgeScript(
            isHorizontalPagination = true,
            settings = ReaderSettings(),
            hasPreviousChapter = false,
            hasNextChapter = false
        )

        assertTrue(script.contains("var hasNextChapter = false;"))
        assertTrue(script.contains("var hasPreviousChapter = false;"))
    }

    /**
     * Ki?m tra thao t?c ch?m ? c?nh trang cu?i c?ng ?i qua animation boundary
     * thay v? g?i callback native b? qua hi?u ?ng.
     */
    @Test
    fun generateJsBridgeScriptAnimatesTapAtChapterBoundary() {
        val script = CssInjector.generateJsBridgeScript(
            isHorizontalPagination = true,
            settings = ReaderSettings(),
            hasNextChapter = true,
            hasPreviousChapter = true
        )

        assertTrue(script.contains("function animateChapterBoundary(direction)"))
        assertTrue(script.contains("animateChapterBoundary(1);"))
        assertTrue(script.contains("animateChapterBoundary(-1);"))
    }

    @Test
    fun generateJsBridgeScriptProducesValidJsBridgeApiDefinitions() {
        val script = CssInjector.generateJsBridgeScript(
            isHorizontalPagination = true,
            initialPage = 1,
            settings = ReaderSettings()
        )

        assertTrue(script.contains("window.epubproHighlightTtsParagraph"))
        assertTrue(script.contains("window.epubproApplyContentFilter"))
        assertTrue(script.contains("window.epubproIsHorizontal"))
    }

    /**
     * Cuộn dọc phải báo vị trí theo chiều cao chương, không cố định trang 1/1: báo 1/1 làm chương cuối vừa mở
     * đã bị tính là đọc xong cả sách.
     */
    @Test
    fun verticalModeReportsMeasuredPositionInsteadOfSinglePage() {
        val script = CssInjector.generateJsBridgeScript(
            isHorizontalPagination = false,
            settings = ReaderSettings(isHorizontalPagination = false)
        )

        assertFalse(script.contains("onPageChanged(1, 1"))
        assertTrue(script.contains("function measureVerticalPosition()"))
        // Chương thiếu DOCTYPE chạy ở quirks mode: scrollingElement có thể null, scrollTop của html luôn bằng 0.
        assertTrue(script.contains("Math.max(0, window.scrollY || 0)"))
        assertFalse(script.contains("document.scrollingElement"))
        assertTrue(script.contains("verticalPosition.page, verticalPosition.total, verticalParagraphIndex"))
        assertTrue(script.contains("if (!hasRestoredVerticalPosition || isLeavingVerticalChapter) return;"))
        assertTrue(script.contains("window.epubproLeaveChapter = function()"))
    }

    /**
     * Tự cuộn phải có ở cả hai kiểu đọc, sang chương bằng đúng đường của thao tác chạm và đếm lại từ đầu khi chương
     * được thay tại chỗ (chương mới có thể trùng số trang với chương cũ).
     */
    @Test
    fun autoScrollIsAvailableInBothModesAndUsesTheTapPathToChangeChapter() {
        listOf(true, false).forEach { isHorizontal ->
            val script = CssInjector.generateJsBridgeScript(
                isHorizontalPagination = isHorizontal,
                settings = ReaderSettings(isHorizontalPagination = isHorizontal)
            )

            assertTrue(script.contains("window.epubproSetAutoScroll = function(charactersPerMinute)"))
            assertTrue(script.contains("window.epubproHoldAutoScroll = function(isHeld)"))
            val finishChapter = script
                .substringAfter("function finishAutoScrollChapter()")
                .substringBefore("function getAutoScrollPixelsPerSecond(")
            assertTrue(finishChapter.contains("window.epubproGoNextPage();"))
            assertTrue(finishChapter.contains("window.ReaderJsBridge.onAutoScrollFinished();"))
            val replaceChapter = script
                .substringAfter("function replaceAdjacentChapterInDocument(")
                .substringBefore("function mountPageOverlay(")
            assertTrue(replaceChapter.contains("resetAutoPageTurn();"))
        }
    }

    /**
     * Phần đoạn đã lưu bị làm tròn 4 chữ số: phải lấy ký tự gần nhất khi mở lại, nếu không sẽ lùi một trang.
     */
    @Test
    fun savedParagraphFractionResolvesToNearestCharacter() {
        val script = CssInjector.generateJsBridgeScript(
            isHorizontalPagination = true,
            settings = ReaderSettings()
        )

        assertTrue(script.contains("Math.min(total - 1, Math.round(fraction * total))"))
        assertFalse(script.contains("Math.floor(fraction * total)"))
    }

    /**
     * Kiểm tra script chỉ parse một lần danh sách rule đã quote và chạy sau khi DOM sẵn sàng.
     */
    @Test
    fun generateJsBridgeScriptParsesQuotedFilterRulesAfterDomReady() {
        val script = CssInjector.generateJsBridgeScript(
            isHorizontalPagination = false,
            filterPreferences = ContentFilterPreferences(
                isFilterEnabled = true,
                rules = listOf(ContentFilterRule(pattern = "quảng cáo"))
            )
        )

        assertTrue(script.contains("var rules = JSON.parse("))
        assertFalse(script.contains("JSON.parse(JSON.parse("))
        assertTrue(script.contains("document.addEventListener('DOMContentLoaded'"))
        assertTrue(script.contains("quảng cáo"))
    }

    /**
     * Kiểm tra rule Regex lỗi không làm vô hiệu hóa các rule hợp lệ còn lại.
     */
    @Test
    fun generateJsBridgeScriptSkipsInvalidRegexRuleWithoutDisablingValidRules() {
        val script = CssInjector.generateJsBridgeScript(
            isHorizontalPagination = false,
            filterPreferences = ContentFilterPreferences(
                isFilterEnabled = true,
                rules = listOf(
                    ContentFilterRule(pattern = "[invalid", isRegex = true),
                    ContentFilterRule(pattern = "hợp lệ")
                )
            )
        )

        assertTrue(script.contains("var flags = r.isCaseSensitive ? 'g' : 'gi';"))
        assertTrue(script.contains("new RegExp(r.pattern, flags)"))
        assertFalse(script.contains("new RegExp(r.pattern, 'i');"))
        assertTrue(script.contains("FILTER_RULE_ERROR"))
        assertTrue(script.contains("hợp lệ"))
    }

    @Test
    fun `sanitizeFontFamily strips css injection characters and falls back to serif`() {
        val maliciousSettings = ReaderSettings(
            fontFamily = "Roboto; } body { display: none; /*"
        )
        val css = CssInjector.generateCss(maliciousSettings, ACCENT)
        assertFalse(css.contains("body { display: none;"))
        assertTrue(css.contains("font-family: Roboto  body  display none, serif, sans-serif !important;"))
        org.junit.Assert.assertEquals("serif", CssInjector.sanitizeFontFamily(";;;{}/*"))
    }

    @Test
    fun `replaceAdjacentChapterInDocument sanitizes parsed body, strips tts class and resets scrollExtentBaseWidth`() {
        val script = CssInjector.generateJsBridgeScript(
            isHorizontalPagination = true,
            settings = ReaderSettings()
        )
        assertTrue(script.contains("sanitizePageLayer(parsed.body);"))
        assertTrue(script.contains("classList.remove('tts-active-paragraph')"))
        assertTrue(script.contains("scrollExtentBaseWidth = 0;"))
        assertEquals(1, Regex("var startTouchX = 0;").findAll(script).count())
    }

    /**
     * Kiểm tra script chứa thông tin thay thế từ ngữ (replacement) và áp dụng thay thế.
     */
    @Test
    fun generateJsBridgeScriptIncludesReplacementRules() {
        val script = CssInjector.generateJsBridgeScript(
            isHorizontalPagination = false,
            filterPreferences = ContentFilterPreferences(
                isFilterEnabled = true,
                rules = listOf(
                    ContentFilterRule(pattern = "tu sĩ", replacement = "pháp sư")
                )
            )
        )

        assertTrue(script.contains("tu sĩ"))
        assertTrue(script.contains("pháp sư"))
        assertTrue(script.contains("activeRules.push"))
    }

    /**
     * Kiểm tra script sử dụng function replacer và khối try-catch an toàn cho detectRegex.
     */
    @Test
    fun generateJsBridgeScriptUsesSafeDetectRegexAndFunctionReplacer() {
        val script = CssInjector.generateJsBridgeScript(
            isHorizontalPagination = false,
            filterPreferences = ContentFilterPreferences(
                isFilterEnabled = true,
                rules = listOf(
                    ContentFilterRule(pattern = "a", replacement = "$1", isRegex = true),
                    ContentFilterRule(pattern = "b", replacement = "$&", isRegex = true)
                )
            )
        )

        assertTrue(script.contains("FILTER_DETECT_REGEX_ERR"))
        assertTrue(script.contains("return activeRules[k].replacement;"))
    }

    /**
     * Quy tắc thường phải khớp trọn từ bằng lookaround Unicode (giống ContentSanitizer của TTS),
     * có đường lui khi WebView cũ không hỗ trợ, và regex phát hiện phải bật cờ 'u'.
     */
    @Test
    fun generateJsBridgeScriptMatchesPlainRulesAsWholeWords() {
        val script = CssInjector.generateJsBridgeScript(
            isHorizontalPagination = false,
            filterPreferences = ContentFilterPreferences(
                isFilterEnabled = true,
                rules = listOf(ContentFilterRule(pattern = "hạc", replacement = "sếu"))
            )
        )

        assertTrue(script.contains("var FILTER_WORD_CHAR_CLASS = '[\\\\p{L}\\\\p{M}\\\\p{N}_]';"))
        assertTrue(script.contains("var FILTER_WORD_START = '(?<!' + FILTER_WORD_CHAR_CLASS + ')';"))
        assertTrue(script.contains("var FILTER_WORD_END = '(?!' + FILTER_WORD_CHAR_CLASS + ')';"))
        assertTrue(script.contains("regex = new RegExp(wordPattern, flags + 'u');"))
        assertTrue(script.contains("FILTER_WORD_REGEX_ERR"))
        assertTrue(script.contains("detectRegex = new RegExp(detectPatterns.join('|'), 'iu');"))
    }
}
