package com.epubpro.core.reader.style

import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ReaderSettings
import com.epubpro.domain.model.ReaderThemeMode
import com.epubpro.domain.model.TextAlignment
import com.epubpro.domain.model.pageColors
import org.json.JSONArray
import org.json.JSONObject

object CssInjector {

    /** Chênh lệch tối thiểu giữa kênh lớn nhất và nhỏ nhất để coi màu nhấn là có sắc. */
    private const val CHROMATIC_CHANNEL_SPREAD = 40

    /** Độ đậm nền highlight TTS của màu nhấn có sắc trên nền đọc sáng. */
    private const val CHROMATIC_ALPHA_LIGHT = "0.16"

    /** Độ đậm nền highlight TTS của màu nhấn có sắc trên nền đọc tối. */
    private const val CHROMATIC_ALPHA_DARK = "0.24"

    /** Độ đậm nền highlight TTS của màu nhấn gần trung tính trên nền đọc sáng. */
    private const val NEUTRAL_ALPHA_LIGHT = "0.09"

    /** Độ đậm nền highlight TTS của màu nhấn gần trung tính trên nền đọc tối. */
    private const val NEUTRAL_ALPHA_DARK = "0.14"

    /** Nền đoạn người đọc đã tô, trên nền đọc sáng. */
    private const val SAVED_HIGHLIGHT_LIGHT = "rgba(255, 213, 79, 0.5)"

    /** Nền đoạn người đọc đã tô, trên nền đọc tối; nhạt hơn để chữ sáng vẫn rõ. */
    private const val SAVED_HIGHLIGHT_DARK = "rgba(255, 213, 79, 0.28)"

    fun generateMetaAndViewport(): String {
        return """
            <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
        """.trimIndent()
    }

    /**
     * Làm sạch tên font family trước khi nội suy vào CSS để chống CSS injection.
     * Chỉ giữ lại các ký tự `[a-zA-Z0-9\s\-_,']` và trả về `"serif"` nếu kết quả rỗng.
     *
     * @param raw Chuỗi tên font family thô từ cài đặt người dùng.
     * @return Chuỗi tên font family an toàn để nhúng vào CSS.
     */
    fun sanitizeFontFamily(raw: String): String {
        val cleaned = raw.replace(Regex("[^a-zA-Z0-9\\s\\-_,']"), "").trim()
        return cleaned.ifEmpty { "serif" }
    }

    /**
     * Tính cặp màu (nền RGBA, viền trái HEX) cho đoạn văn đang được TTS đọc từ màu nhấn thật của giao diện.
     * Màu nhấn gần trung tính được tô nhạt hơn màu có sắc; nền đọc tối được tô đậm hơn nền sáng.
     *
     * @param accentColorArgb Màu nhấn của giao diện (ARGB; kênh alpha bị bỏ qua).
     * @param themeMode Nền trang đọc hiện tại (sáng/tối).
     * @return Cặp `(backgroundColorRgba, borderLeftHex)`.
     */
    internal fun resolveTtsHighlightColors(
        accentColorArgb: Int,
        themeMode: ReaderThemeMode
    ): Pair<String, String> {
        val isDarkReader = themeMode.isDarkPage()
        val red = (accentColorArgb shr 16) and 0xFF
        val green = (accentColorArgb shr 8) and 0xFF
        val blue = accentColorArgb and 0xFF
        val isChromatic = maxOf(red, green, blue) - minOf(red, green, blue) >= CHROMATIC_CHANNEL_SPREAD
        val alpha = when {
            isChromatic && isDarkReader -> CHROMATIC_ALPHA_DARK
            isChromatic -> CHROMATIC_ALPHA_LIGHT
            isDarkReader -> NEUTRAL_ALPHA_DARK
            else -> NEUTRAL_ALPHA_LIGHT
        }
        return "rgba($red, $green, $blue, $alpha)" to toCssHex(accentColorArgb)
    }

    /**
     * Cho biết nền trang đọc là nền tối, để chọn độ đậm của các vùng tô.
     *
     * @return `true` với các nền chữ sáng trên nền tối.
     */
    private fun ReaderThemeMode.isDarkPage(): Boolean =
        this == ReaderThemeMode.DARK || this == ReaderThemeMode.MIDNIGHT

    /**
     * Đổi màu ARGB sang chuỗi CSS `#RRGGBB` chữ hoa, bỏ kênh alpha.
     *
     * @param argb Màu dạng ARGB.
     * @return Chuỗi `#RRGGBB`.
     */
    private fun toCssHex(argb: Int): String =
        "#%06X".format(java.util.Locale.US, argb and 0xFFFFFF)

    /**
     * Sinh khối `<style>` CSS cho trang đọc theo cài đặt hiện tại.
     *
     * @param settings Cài đặt đọc sách.
     * @param accentColorArgb Màu nhấn của giao diện (ARGB), dùng tô đoạn TTS đang đọc.
     * @param statusFooterHeightDp Chiều cao (dp) chừa thêm ở đáy cho thanh trạng thái.
     * @return Chuỗi HTML chứa thẻ `<style>` để chèn vào tài liệu chương.
     */
    fun generateCss(settings: ReaderSettings, accentColorArgb: Int, statusFooterHeightDp: Int = 0): String {
        val safeFontFamily = sanitizeFontFamily(settings.fontFamily)
        val (ttsHighlightBg, ttsHighlightBorder) =
            resolveTtsHighlightColors(accentColorArgb, settings.themeMode)
        val savedHighlightBg = if (settings.themeMode.isDarkPage()) SAVED_HIGHLIGHT_DARK else SAVED_HIGHLIGHT_LIGHT
        val pageColors = settings.themeMode.pageColors()
        val bgColor = toCssHex(pageColors.backgroundArgb)
        val textColor = toCssHex(pageColors.textArgb)

        val fontSizePx = if (settings.fontSizeSp % 1f == 0f) {
            "${settings.fontSizeSp.toInt()}"
        } else {
            "%.1f".format(java.util.Locale.US, settings.fontSizeSp)
        }
        val textAlign = if (settings.textAlignment == TextAlignment.JUSTIFY) "justify" else "left"
        val scrollbarCss = if (settings.showScrollBar) "" else """
            ::-webkit-scrollbar {
                width: 0 !important;
                height: 0 !important;
                display: none !important;
            }
        """.trimIndent()

        val paginationCss = if (settings.isHorizontalPagination) {
            """
            html {
                background-color: $bgColor !important;
                color: $textColor !important;
                width: 100vw !important;
                height: 100vh !important;
                margin: 0 !important;
                padding: 0 !important;
                overflow: hidden !important;
            }
            body {
                background-color: $bgColor !important;
                color: $textColor !important;
                font-family: $safeFontFamily, serif, sans-serif !important;
                font-size: ${fontSizePx}px !important;
                line-height: ${settings.lineHeightRatio} !important;
                margin: 0 !important;
                padding-top: ${settings.marginTopDp}px !important;
                padding-bottom: ${settings.marginBottomDp + statusFooterHeightDp}px !important;
                padding-left: ${settings.marginLeftDp}px !important;
                padding-right: ${settings.marginRightDp}px !important;
                box-sizing: border-box !important;
                word-wrap: break-word !important;
                overflow-wrap: break-word !important;

                width: 100vw !important;
                height: 100vh !important;

                -webkit-column-width: calc(100vw - ${settings.marginLeftDp + settings.marginRightDp}px) !important;
                -moz-column-width: calc(100vw - ${settings.marginLeftDp + settings.marginRightDp}px) !important;
                column-width: calc(100vw - ${settings.marginLeftDp + settings.marginRightDp}px) !important;

                -webkit-column-gap: ${settings.marginLeftDp + settings.marginRightDp}px !important;
                -moz-column-gap: ${settings.marginLeftDp + settings.marginRightDp}px !important;
                column-gap: ${settings.marginLeftDp + settings.marginRightDp}px !important;

                -webkit-column-fill: auto !important;
                -moz-column-fill: auto !important;
                column-fill: auto !important;

                overflow: visible !important;
            }
            body > *,
            .epubpro-page-layer > * {
                margin-left: 0 !important;
                margin-right: 0 !important;
                padding-left: 0 !important;
                padding-right: 0 !important;
                max-width: 100% !important;
                box-sizing: border-box !important;
            }
            body > div, body > section, body div, body section, body p, body span,
            .epubpro-page-layer > div, .epubpro-page-layer > section, .epubpro-page-layer div, .epubpro-page-layer section, .epubpro-page-layer p, .epubpro-page-layer span {
                margin-left: 0 !important;
                margin-right: 0 !important;
                padding-left: 0 !important;
                padding-right: 0 !important;
                width: auto !important;
                max-width: 100% !important;
            }
            """
        } else {
            """
            html {
                background-color: $bgColor !important;
                color: $textColor !important;
                overflow-x: hidden !important;
                overflow-y: auto !important;
                height: auto !important;
            }
            body {
                background-color: $bgColor !important;
                color: $textColor !important;
                font-family: $safeFontFamily, serif, sans-serif !important;
                font-size: ${fontSizePx}px !important;
                line-height: ${settings.lineHeightRatio} !important;
                padding-top: ${settings.marginTopDp}px !important;
                padding-bottom: ${settings.marginBottomDp + statusFooterHeightDp}px !important;
                padding-left: ${settings.marginLeftDp}px !important;
                padding-right: ${settings.marginRightDp}px !important;
                margin: 0 auto !important;
                box-sizing: border-box !important;
                word-wrap: break-word !important;
                overflow-wrap: break-word !important;
                overflow-x: hidden !important;
                overflow-y: auto !important;
                height: auto !important;
                width: 100% !important;
                max-width: 100% !important;
            }
            body > div, body > section, body div, body section, body p, body span {
                margin-left: 0 !important;
                margin-right: 0 !important;
                padding-left: 0 !important;
                padding-right: 0 !important;
                width: auto !important;
                max-width: 100% !important;
            }
            """
        }

        return """
            <style id="epubpro-injected-style">
                p, span, blockquote, li {
                    color: $textColor !important;
                    line-height: ${settings.lineHeightRatio} !important;
                }
                p {
                    margin-top: 0 !important;
                    margin-bottom: ${settings.paragraphSpacingDp}px !important;
                    text-indent: ${settings.firstLineIndentDp}px !important;
                    text-align: $textAlign !important;
                    word-break: break-word !important;
                    overflow-wrap: break-word !important;
                }
                p:empty {
                    display: none !important;
                }
                h1, h2, h3, h4, h5, h6 {
                    color: $textColor !important;
                    line-height: 1.3 !important;
                    margin-top: 0.5em !important;
                    margin-bottom: 0.5em !important;
                }
                img, svg, video, iframe {
                    max-width: 100% !important;
                    max-height: calc(100vh - ${settings.marginTopDp + settings.marginBottomDp + 16}px) !important;
                    object-fit: contain !important;
                    height: auto !important;
                    display: block !important;
                    margin: 0.5em auto !important;
                }
                * {
                    max-width: 100% !important;
                    box-sizing: border-box !important;
                }
                a {
                    color: inherit !important;
                    text-decoration: none !important;
                }
                /* Liên kết bấm được thì gạch chân mảnh theo màu chữ, để phân biệt với chữ thường ở mọi nền đọc. */
                a[href] {
                    text-decoration: underline 1px !important;
                    text-underline-offset: 0.2em !important;
                }
                ::selection {
                    background: rgba(30, 58, 138, 0.3) !important;
                }
                .tts-active-paragraph {
                    background-color: $ttsHighlightBg !important;
                    border-left: 3px solid $ttsHighlightBorder !important;
                    border-radius: 4px !important;
                    padding-left: 4px !important;
                    transition: background-color 0.3s ease !important;
                }
                /* Đã tô riêng câu đang đọc thì đoạn chỉ giữ vạch bên trái. */
                .tts-active-paragraph.tts-sentence-marked {
                    background-color: transparent !important;
                }
                ::highlight(epubpro-tts-sentence) {
                    background-color: $ttsHighlightBg;
                }
                epubpro-mark {
                    background-color: $savedHighlightBg !important;
                    border-radius: 2px !important;
                }
                $scrollbarCss
                $paginationCss
            </style>
        """.trimIndent()
    }

    /**
     * Mã hóa an toàn một chuỗi HTML/văn bản thành biểu thức chuỗi JSON để truyền làm tham số cho hàm JavaScript qua [android.webkit.WebView.evaluateJavascript].
     *
     * @param value Chuỗi văn bản/HTML cần mã hóa.
     * @return Chuỗi JSON an toàn đã escape các ký tự đặc biệt và dấu ngoặc nhọn.
     */
    fun quoteForJsArgument(value: String): String = JSONObject.quote(value)
        .replace("<", "\\u003C")
        .replace(">", "\\u003E")
        .replace("&", "\\u0026")

    fun generateJsBridgeScript(
        isHorizontalPagination: Boolean,
        initialPage: Int = 1,
        initialVisibleParagraphIndex: Int = 0,
        initialVisibleParagraphFraction: Float = 0f,
        settings: ReaderSettings = ReaderSettings(),
        statusFooterHeightDp: Int = 0,
        previousChapterHtml: String? = null,
        nextChapterHtml: String? = null,
        filterPreferences: ContentFilterPreferences = ContentFilterPreferences(),
        loadGeneration: Int = 0,
        hasPreviousChapter: Boolean = true,
        hasNextChapter: Boolean = true
    ): String {
        val bgColor = toCssHex(settings.themeMode.pageColors().backgroundArgb)

        val previousChapterHtmlJson = quoteForJsArgument(previousChapterHtml.orEmpty())
        val nextChapterHtmlJson = quoteForJsArgument(nextChapterHtml.orEmpty())
        val tapZoneActionsJson = JSONObject.quote(settings.tapZoneActions.joinToString(",") { it.name })

        val rulesJsonArray = JSONArray()
        if (filterPreferences.isFilterEnabled) {
            filterPreferences.rules.filter { it.isEnabled && it.pattern.isNotBlank() }.forEach { rule ->
                val obj = JSONObject().apply {
                    put("pattern", rule.pattern)
                    put("replacement", rule.replacement)
                    put("isRegex", rule.isRegex)
                    put("isEnabled", rule.isEnabled)
                    put("isCaseSensitive", rule.isCaseSensitive)
                    put("isWholeParagraph", rule.isWholeParagraph)
                }
                rulesJsonArray.put(obj)
            }
        }
        val filterRulesJson = quoteForJsArgument(rulesJsonArray.toString())
        val isFilterEnabled = filterPreferences.isFilterEnabled

        return """
            (function() {
                window.epubproIsHorizontal = $isHorizontalPagination;
                var targetInitPage = $initialPage;
                var targetInitParagraph = $initialVisibleParagraphIndex;
                var targetInitParagraphFraction = ${initialVisibleParagraphFraction.coerceIn(0f, 1f)};
                var marginTop = ${settings.marginTopDp};
                var marginBottom = ${settings.marginBottomDp + statusFooterHeightDp};
                var marginLeft = ${settings.marginLeftDp};
                var marginRight = ${settings.marginRightDp};
                var transitionSpeedMs = ${if (settings.enablePageAnimation) settings.pageTurnSpeedMs else 0};
                var currentPage = targetInitPage;
                var totalPages = 1;
                var startTouchX = 0;
                var startTouchY = 0;
                var startTouchTime = 0;
                var isExecutingScroll = false;
                var isLayoutReady = !window.epubproIsHorizontal;
                var hasInitializedLayout = false;
                var hasNotifiedLayoutReady = false;
                // Cuộn dọc: chưa cuộn tới chỗ đọc đã lưu thì không báo vị trí, tránh ghi nhầm đầu chương.
                var hasRestoredVerticalPosition = false;
                // Cuộn dọc: đang rời sang chương khác. Trang cũ báo vị trí lúc này sẽ bị ghi cho chương mới.
                var isLeavingVerticalChapter = false;
                var scrollExtentElement = null;
                var scrollExtentBaseWidth = 0;
                var scrollExtentWidth = 0;

                function dbg(tag, msg) {
                    try {
                        if (window.ReaderJsBridge && window.ReaderJsBridge.onDebugLog) {
                            window.ReaderJsBridge.onDebugLog(tag, msg);
                        }
                    } catch(e) {}
                }

                var filteredTtsParagraphs = null;
                var originalChapterHtml = null;

                // Tách đoạn như TtsTextParser: thẻ định dạng và liên kết không chia đôi cụm từ.
                function walkParagraphs(root, filter) {
                    var blockTags = ['body', 'section', 'article', 'main', 'center', 'td', 'th', 'p', 'h1', 'h2', 'h3', 'h4', 'h5', 'h6', 'li', 'blockquote', 'div'];
                    var paragraphs = [];
                    var block = null;
                    var text = '';
                    var nodes = [];
                    function finishParagraph() {
                        // Lưu vị trí trước khi xóa chữ để chỉ số đoạn vẫn trùng với TTS.
                        if (block && text.trim().length > 1) paragraphs.push(block);
                        if (filter && text.trim()) filter(nodes, text);
                        text = '';
                        nodes = [];
                    }
                    var walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT);
                    var node;
                    while (node = walker.nextNode()) {
                        if (node.nodeType === 1) {
                            if (node.tagName === 'BR' && block) {
                                text += ' ';
                                // Dấu ngắt chỉ tham gia so khớp, không thay đổi thẻ br trong sách.
                                if (filter) nodes.push({ nodeValue: ' ' });
                            }
                            continue;
                        }
                        var parent = node.parentNode;
                        while (parent && parent !== root && blockTags.indexOf(parent.tagName.toLowerCase()) < 0) {
                            parent = parent.parentNode;
                        }
                        if (parent !== block) {
                            finishParagraph();
                            block = parent;
                        }
                        text += node.nodeValue;
                        if (filter) nodes.push(node);
                    }
                    finishParagraph();
                    return paragraphs;
                }

                function getEpubproTtsParagraphs() {
                    return filteredTtsParagraphs || walkParagraphs(document.body, null);
                }

                function forceBodyDimensions() {
                    if (!window.epubproIsHorizontal) return;
                    var html = document.documentElement;
                    var body = document.body;
                    if (!html || !body) return;

                    var vh = window.innerHeight;
                    var vw = window.innerWidth;

                    // Force html dimensions via inline !important
                    html.style.setProperty('height', vh + 'px', 'important');
                    html.style.setProperty('width', vw + 'px', 'important');
                    html.style.setProperty('margin', '0', 'important');
                    html.style.setProperty('padding', '0', 'important');
                    html.style.setProperty('overflow', 'hidden', 'important');

                    var colWidth = vw - marginLeft - marginRight;
                    var colGap = marginLeft + marginRight;

                    // Force body dimensions via inline !important
                    body.style.setProperty('height', vh + 'px', 'important');
                    body.style.setProperty('width', vw + 'px', 'important');
                    body.style.setProperty('margin', '0', 'important');
                    body.style.setProperty('padding-top', marginTop + 'px', 'important');
                    body.style.setProperty('padding-bottom', marginBottom + 'px', 'important');
                    body.style.setProperty('padding-left', marginLeft + 'px', 'important');
                    body.style.setProperty('padding-right', marginRight + 'px', 'important');
                    body.style.setProperty('box-sizing', 'border-box', 'important');
                    body.style.setProperty('column-width', colWidth + 'px', 'important');
                    body.style.setProperty('-webkit-column-width', colWidth + 'px', 'important');
                    body.style.setProperty('column-gap', colGap + 'px', 'important');
                    body.style.setProperty('-webkit-column-gap', colGap + 'px', 'important');
                    body.style.setProperty('column-fill', 'auto', 'important');
                    body.style.setProperty('-webkit-column-fill', 'auto', 'important');
                    body.style.setProperty('overflow', 'visible', 'important');
                    body.style.setProperty('word-wrap', 'break-word', 'important');
                    body.style.setProperty('overflow-wrap', 'break-word', 'important');
                    // Keep the multi-column container at one viewport. Expanding
                    // the body changes the geometry of the final column.
                    body.style.removeProperty('min-width');

                    dbg('FORCE', 'vh=' + vh + ' vw=' + vw + ' bodyH=' + body.clientHeight);
                }

                function dumpLayout() {
                    try {
                        var html = document.documentElement;
                        var body = document.body;
                        if (!html || !body) { dbg('DUMP', 'html or body is null'); return; }

                        var htmlCS = window.getComputedStyle(html);
                        var bodyCS = window.getComputedStyle(body);

                        dbg('HTML', 'w=' + html.clientWidth + ' h=' + html.clientHeight
                            + ' scrollW=' + html.scrollWidth + ' scrollH=' + html.scrollHeight
                            + ' overflow=' + htmlCS.overflow);

                        dbg('BODY', 'w=' + body.clientWidth + ' h=' + body.clientHeight
                            + ' scrollW=' + body.scrollWidth + ' scrollH=' + body.scrollHeight
                            + ' colWidth=' + bodyCS.columnWidth + ' colGap=' + bodyCS.columnGap
                            + ' height=' + bodyCS.height + ' overflow=' + bodyCS.overflow
                            + ' bodyStyleAttr=' + (body.getAttribute('style') || 'none'));

                        dbg('WINDOW', 'innerW=' + window.innerWidth + ' innerH=' + window.innerHeight
                            + ' scrollX=' + window.scrollX);
                    } catch(e) {
                        dbg('ERROR', 'dumpLayout: ' + e.message);
                    }
                }

                function getFirstVisibleParagraphIndex() {
                    try {
                        var paragraphs = getEpubproTtsParagraphs();
                        var screenWidth = window.innerWidth || document.documentElement.clientWidth || 1;
                        var screenHeight = window.innerHeight || document.documentElement.clientHeight || 1;

                        for (var i = 0; i < paragraphs.length; i++) {
                            var rect = paragraphs[i].getBoundingClientRect();
                            if (window.epubproIsHorizontal) {
                                if (rect.right > 10 && rect.left < screenWidth - 10 && rect.bottom > 0 && rect.top < screenHeight) {
                                    return i;
                                }
                            } else {
                                if (rect.bottom > 0 && rect.top < screenHeight) {
                                    return i;
                                }
                            }
                        }
                    } catch(e) {}
                    return 0;
                }

                var ignoreScrollMetrics = false;
                var ignoreScrollTimeout = null;
                // Set when a completed page change could not be reported because an overlay
                // or drag was active; flushed once the overlay is cleaned up.
                var pendingPageMetrics = false;

                function suppressScrollMetrics(durationMs) {
                    ignoreScrollMetrics = true;
                    if (ignoreScrollTimeout) clearTimeout(ignoreScrollTimeout);
                    ignoreScrollTimeout = setTimeout(function() {
                        ignoreScrollMetrics = false;
                    }, durationMs || 250);
                }

                function setHorizontalScrollExtentWidth(requiredWidth) {
                    var html = document.documentElement;
                    if (!html) return;

                    if (!scrollExtentElement || !scrollExtentElement.parentNode) {
                        scrollExtentElement = document.createElement('div');
                        scrollExtentElement.id = 'epubpro-scroll-extent';
                        scrollExtentElement.setAttribute('aria-hidden', 'true');
                        scrollExtentElement.setAttribute('role', 'presentation');
                        scrollExtentElement.style.setProperty('position', 'absolute', 'important');
                        scrollExtentElement.style.setProperty('top', '0px', 'important');
                        scrollExtentElement.style.setProperty('width', '1px', 'important');
                        scrollExtentElement.style.setProperty('height', '1px', 'important');
                        scrollExtentElement.style.setProperty('margin', '0px', 'important');
                        scrollExtentElement.style.setProperty('padding', '0px', 'important');
                        scrollExtentElement.style.setProperty('opacity', '0', 'important');
                        scrollExtentElement.style.setProperty('pointer-events', 'none', 'important');
                        scrollExtentElement.style.setProperty('user-select', 'none', 'important');
                        html.appendChild(scrollExtentElement);
                    }

                    // This marker extends the document without participating in
                    // the body's multi-column flow.
                    scrollExtentElement.style.setProperty(
                        'left',
                        Math.max(0, requiredWidth - 1) + 'px',
                        'important'
                    );
                    scrollExtentWidth = requiredWidth;
                }

                function updateHorizontalScrollExtent(pageWidth) {
                    if (!window.epubproIsHorizontal) return;
                    var requiredWidth = Math.max(pageWidth, totalPages * pageWidth);
                    if (scrollExtentBaseWidth !== requiredWidth) {
                        scrollExtentBaseWidth = requiredWidth;
                        setHorizontalScrollExtentWidth(requiredWidth);
                    }
                }

                function measureTotalPages() {
                    var pw = window.innerWidth || document.documentElement.clientWidth || 1;
                    if (!window.epubproIsHorizontal) {
                        totalPages = 1;
                        return pw;
                    }
                    var body = document.body;
                    if (!body) return pw;

                    body.style.removeProperty('min-width');
                    var sw = body.scrollWidth;
                    totalPages = Math.max(1, Math.ceil((sw - 1) / pw));
                    updateHorizontalScrollExtent(pw);

                    return pw;
                }

                // Đoạn đầu tiên đang hiện theo lần báo gần nhất, dùng để giữ đúng chỗ đọc khi khung nhìn đổi cỡ.
                var lastVisibleParagraphIndex = -1;
                // Phần của đoạn đó đã nằm ở các trang trước (0..1), theo số ký tự.
                var lastVisibleParagraphFraction = 0;
                // Đoạn được giữ cố định sau khi khung nhìn đổi cỡ (ví dụ lúc đóng màn đọc): bố cục tạm thời
                // không được đổi chỗ đọc đã lưu. Gỡ khi người dùng tự lật/chuyển trang.
                var pinnedParagraphIndex = -1;
                var pinnedParagraphFraction = 0;

                // Đoạn báo cho app: đoạn đang ghim nếu có, nếu không là đoạn đầu tiên đang hiện.
                function getReportedParagraphIndex() {
                    return pinnedParagraphIndex >= 0 ? pinnedParagraphIndex : getFirstVisibleParagraphIndex();
                }

                // Đếm ký tự trong đoạn như khi gộp khoảng trắng (khớp cách app/server đếm độ dài đoạn web).
                // Thẻ br tính là một khoảng trắng như TtsTextParser: đếm lệch là chặn sai chỗ và lộ chữ chưa đọc.
                // stopNode/stopOffset: điểm cần đếm số ký tự đứng trước; targetCount: tìm điểm ứng với số ký tự này.
                function walkParagraphText(paragraph, stopNode, stopOffset, targetCount) {
                    var walker = document.createTreeWalker(
                        paragraph, NodeFilter.SHOW_TEXT | NodeFilter.SHOW_ELEMENT, null);
                    var count = 0, previousSpace = true, before = -1, found = null, node;
                    while ((node = walker.nextNode())) {
                        if (node.nodeType === 1) {
                            if (node.tagName === 'BR' && !previousSpace) { count++; previousSpace = true; }
                            continue;
                        }
                        var data = node.data;
                        for (var i = 0; i < data.length; i++) {
                            if (node === stopNode && i === stopOffset) before = count;
                            if (found === null && targetCount >= 0 && count >= targetCount) found = { node: node, offset: i };
                            if (/\s/.test(data.charAt(i))) {
                                if (!previousSpace) { count++; previousSpace = true; }
                            } else {
                                count++; previousSpace = false;
                            }
                        }
                        if (node === stopNode && stopOffset >= data.length && before < 0) before = count;
                    }
                    return { before: before, total: count, found: found };
                }

                // Phần đoạn (0..1) nằm trước ký tự đầu tiên ở góc trên trái vùng chữ của trang đang xem.
                function getParagraphFractionAtPageStart(paragraphIndex) {
                    try {
                        var paragraph = getEpubproTtsParagraphs()[paragraphIndex];
                        if (!paragraph || !document.caretRangeFromPoint) return 0;
                        var range = document.caretRangeFromPoint(marginLeft + 2, marginTop + 10);
                        if (!range || !paragraph.contains(range.startContainer)) return 0;
                        var measured = walkParagraphText(paragraph, range.startContainer, range.startOffset, -1);
                        if (measured.before <= 0 || measured.total <= 0) return 0;
                        return Math.min(1, measured.before / measured.total);
                    } catch (e) {
                        return 0;
                    }
                }

                // Toạ độ (viewport) của ký tự ứng với phần đoạn, hoặc null nếu không đo được.
                function getParagraphPointRect(paragraph, fraction) {
                    var total = walkParagraphText(paragraph, null, -1, -1).total;
                    if (total <= 0) return null;
                    // Phần đoạn đã bị làm tròn khi lưu: lấy ký tự gần nhất, vì làm tròn xuống sẽ rơi vào ký tự
                    // liền trước, tức cuối trang trước, và mỗi lần mở lại bị lùi một trang.
                    var targetCount = Math.min(total - 1, Math.round(fraction * total));
                    var point = walkParagraphText(paragraph, null, -1, targetCount).found;
                    if (!point) return null;
                    var range = document.createRange();
                    range.setStart(point.node, point.offset);
                    range.setEnd(point.node, Math.min(point.node.data.length, point.offset + 1));
                    var rects = range.getClientRects();
                    return rects.length ? rects[0] : null;
                }

                // Trang (1-based) để mở một đoạn neo, ưu tiên trang chứa đúng ký tự ứng với phần đoạn đã đọc.
                function resolvePageForParagraphPosition(anchor, fraction, preferredPage) {
                    if (fraction > 0) {
                        try {
                            var rect = getParagraphPointRect(anchor, fraction);
                            if (rect) {
                                var pw = window.innerWidth || 1;
                                return Math.floor((rect.left + (window.scrollX || 0)) / pw) + 1;
                            }
                        } catch (e) {}
                    }
                    return resolvePageForParagraph(anchor, preferredPage);
                }

                // Trang (1-based) để mở một đoạn neo ở chế độ lật trang ngang.
                // Đoạn neo là đoạn đầu tiên còn hiện trên trang, nên có thể bắt đầu từ trang trước:
                // giữ preferredPage nếu đoạn vẫn trải tới trang đó, nếu không thì mở trang đầu của đoạn.
                function resolvePageForParagraph(anchor, preferredPage) {
                    var pw = window.innerWidth || 1;
                    var scrollX0 = window.scrollX || 0;
                    var anchorRects = anchor.getClientRects();
                    var anchorBounds = anchor.getBoundingClientRect();
                    var firstRect = anchorRects.length ? anchorRects[0] : anchorBounds;
                    var startPage = Math.floor((firstRect.left + scrollX0) / pw) + 1;
                    var endPage = Math.max(startPage, Math.floor((anchorBounds.right - 1 + scrollX0) / pw) + 1);
                    if (preferredPage < startPage || preferredPage > endPage) return startPage;
                    return preferredPage;
                }

                // Đoạn bị bộ lọc xóa sạch thì ẩn hẳn và không có tọa độ: vị trí neo ở đó được dời sang đoạn còn hiện
                // kế tiếp (không có thì đoạn trước), nếu không trang nhảy về đầu chương và dấu trang hiện khắp nơi.
                function resolveVisibleAnchor(paragraphs, index, fraction) {
                    var paragraph = paragraphs[index];
                    if (!paragraph || paragraph.getClientRects().length) {
                        return { paragraph: paragraph, fraction: fraction };
                    }
                    for (var next = index + 1; next < paragraphs.length; next++) {
                        if (paragraphs[next].getClientRects().length) return { paragraph: paragraphs[next], fraction: 0 };
                    }
                    for (var previous = index - 1; previous >= 0; previous--) {
                        if (paragraphs[previous].getClientRects().length) {
                            return { paragraph: paragraphs[previous], fraction: 0 };
                        }
                    }
                    return { paragraph: paragraph, fraction: fraction };
                }

                function notifyPositionChanged(paragraphIndex) {
                    var fraction = paragraphIndex === pinnedParagraphIndex
                        ? pinnedParagraphFraction
                        : getParagraphFractionAtPageStart(paragraphIndex);
                    lastVisibleParagraphIndex = paragraphIndex;
                    lastVisibleParagraphFraction = fraction;
                    if (window.ReaderJsBridge && window.ReaderJsBridge.onCfiChanged) {
                        // Dạng epubpro:paragraph:N hoặc epubpro:paragraph:N@phần-đoạn-đã-đọc
                        var locator = 'epubpro:paragraph:' + Math.max(0, paragraphIndex);
                        if (fraction > 0.0005) locator += '@' + fraction.toFixed(4);
                        window.ReaderJsBridge.onCfiChanged(locator, $loadGeneration);
                    }
                }

                // Vị trí cuộn dọc. Chương EPUB thường thiếu DOCTYPE (quirks mode): scrollingElement có thể là
                // null và documentElement.scrollTop luôn bằng 0, nên phải đọc từ window.scrollY.
                function readVerticalScroll() {
                    var contentHeight = document.documentElement.scrollHeight;
                    var viewportHeight = window.innerHeight || document.documentElement.clientHeight || 1;
                    var top = Math.max(0, window.scrollY || 0);
                    return {
                        top: top,
                        contentHeight: contentHeight,
                        viewportHeight: viewportHeight,
                        atEnd: top + viewportHeight >= contentHeight - 2
                    };
                }

                // Cuộn dọc không có trang thật: quy vị trí cuộn về "trang" cao bằng một khung nhìn để app tính
                // tiến độ như lật ngang. Chỉ cuộn tới cuối chương mới là trang cuối.
                function measureVerticalPosition() {
                    var scroll = readVerticalScroll();
                    if (scroll.contentHeight - scroll.viewportHeight <= 2) return { page: 1, total: 1 };
                    var total = Math.max(2, Math.ceil(scroll.contentHeight / scroll.viewportHeight));
                    if (scroll.atEnd) return { page: total, total: total };
                    var page = Math.floor(scroll.top / scroll.viewportHeight) + 1;
                    return { page: Math.min(total - 1, page), total: total };
                }

                function updatePageMetrics(force) {
                    if (!window.epubproIsHorizontal) {
                        if (!hasRestoredVerticalPosition || isLeavingVerticalChapter) return;
                        var verticalParagraphIndex = getFirstVisibleParagraphIndex();
                        notifyPositionChanged(verticalParagraphIndex);
                        if (window.ReaderJsBridge && window.ReaderJsBridge.onPageChanged) {
                            var verticalPosition = measureVerticalPosition();
                            window.ReaderJsBridge.onPageChanged(
                                verticalPosition.page, verticalPosition.total, verticalParagraphIndex, $loadGeneration);
                        }
                        return;
                    }
                    if (!isLayoutReady || isExecutingScroll || isDraggingPage || isCoverOverlayActive) return;
                    // force bypasses only the post-cleanup scroll suppression window.
                    if (ignoreScrollMetrics && force !== true) return;
                    pendingPageMetrics = false;
                    var pw = measureTotalPages();
                    var sl = window.scrollX || window.pageXOffset || 0;
                    currentPage = Math.min(totalPages, Math.max(1, Math.round(sl / pw) + 1));

                    dbg('METRICS', 'pw=' + pw + ' totalPages=' + totalPages + ' currentPage=' + currentPage);

                    var visibleIndex = getReportedParagraphIndex();
                    notifyPositionChanged(visibleIndex);

                    if (window.ReaderJsBridge && window.ReaderJsBridge.onPageChanged) {
                        window.ReaderJsBridge.onPageChanged(currentPage, totalPages, visibleIndex, $loadGeneration);
                    }
                }

                function notifyPageChangeCompleted() {
                    if (isDraggingPage || isCoverOverlayActive) {
                        pendingPageMetrics = true;
                        return;
                    }
                    pendingPageMetrics = false;
                    if (window.ReaderJsBridge && window.ReaderJsBridge.onPageChanged) {
                        var visibleIndex = getReportedParagraphIndex();
                        notifyPositionChanged(visibleIndex);
                        window.ReaderJsBridge.onPageChanged(currentPage, totalPages, visibleIndex, $loadGeneration);
                    }
                }

                // Re-measures from scrollX instead of trusting currentPage, which can hold a
                // temporary sentinel (1000000) while a backward chapter commit is laying out.
                function flushPendingPageMetrics() {
                    if (!pendingPageMetrics || !window.epubproIsHorizontal) return;
                    if (!isLayoutReady || isExecutingScroll || isDraggingPage || isCoverOverlayActive) return;
                    updatePageMetrics(true);
                }

                function notifyReaderLayoutReady() {
                    if (hasNotifiedLayoutReady) return;
                    hasNotifiedLayoutReady = true;
                    window.requestAnimationFrame(function() {
                        if (window.ReaderJsBridge && window.ReaderJsBridge.onReaderLayoutReady) {
                            window.ReaderJsBridge.onReaderLayoutReady($loadGeneration);
                        }
                    });
                }

                function settlePageOffset(page, attemptsRemaining, onSettled) {
                    var pw = window.innerWidth || document.documentElement.clientWidth || 1;
                    var boundedPage = Math.min(totalPages, Math.max(1, page));
                    var targetX = (boundedPage - 1) * pw;
                    currentPage = boundedPage;
                    window.scrollTo(targetX, 0);

                    window.requestAnimationFrame(function() {
                        var actualX = window.scrollX || window.pageXOffset || 0;
                        var shortfall = targetX - actualX;
                        if (Math.abs(shortfall) <= 1 || attemptsRemaining <= 0) {
                            if (Math.abs(shortfall) > 1) {
                                dbg('SCROLL_MISMATCH', 'target=' + targetX + ' actual=' + actualX
                                    + ' pages=' + totalPages + ' extent=' + scrollExtentWidth);
                            } else if (boundedPage === totalPages) {
                                dbg('LAST_PAGE_OFFSET', 'target=' + targetX + ' actual=' + actualX
                                    + ' pages=' + totalPages + ' extent=' + scrollExtentWidth);
                            }
                            if (onSettled) onSettled(actualX, targetX);
                            return;
                        }
                        if (shortfall > 1) {
                            // Calibrate against the WebView's real native clamp.
                            // This uses the measured shortfall, never a margin-
                            // specific compensation.
                            setHorizontalScrollExtentWidth(scrollExtentWidth + shortfall);
                        }
                        settlePageOffset(boundedPage, attemptsRemaining - 1, onSettled);
                    });
                }

                function scrollToPage(page, animate, onSettled, keepPinnedParagraph) {
                    if (!window.epubproIsHorizontal) return;
                    if (keepPinnedParagraph !== true) pinnedParagraphIndex = -1;
                    var pw = window.innerWidth || document.documentElement.clientWidth || 1;
                    var targetX = (page - 1) * pw;
                    isExecutingScroll = true;
                    currentPage = page;

                    if (animate !== false && transitionSpeedMs > 0) {
                        var startX = window.scrollX || window.pageXOffset;
                        var distance = targetX - startX;
                        var duration = transitionSpeedMs;
                        var startTime = null;

                        function step(timestamp) {
                            if (!startTime) startTime = timestamp;
                            var progress = timestamp - startTime;
                            var percent = Math.min(progress / duration, 1);
                            var easeOut = 1 - Math.pow(1 - percent, 3);
                            window.scrollTo(startX + distance * easeOut, 0);

                            if (progress < duration) {
                                window.requestAnimationFrame(step);
                            } else {
                                settlePageOffset(currentPage, 2, function() {
                                    isExecutingScroll = false;
                                    suppressScrollMetrics(100);
                                    notifyPageChangeCompleted();
                                    if (onSettled) onSettled();
                                });
                            }
                        }
                        window.requestAnimationFrame(step);
                    } else {
                        settlePageOffset(currentPage, 2, function() {
                            isExecutingScroll = false;
                            suppressScrollMetrics(100);
                            notifyPageChangeCompleted();
                            if (onSettled) onSettled();
                        });
                    }
                }

                function requestFallbackBoundary(direction) {
                    if (!window.ReaderJsBridge) return;
                    if (direction > 0 && typeof window.ReaderJsBridge.onNextChapterRequested === 'function') {
                        window.ReaderJsBridge.onNextChapterRequested();
                    } else if (direction < 0 && typeof window.ReaderJsBridge.onPreviousChapterRequested === 'function') {
                        window.ReaderJsBridge.onPreviousChapterRequested();
                    }
                }

                function animateChapterBoundary(direction) {
                    var hasAdjacentChapter = direction > 0 ? hasNextChapter : hasPreviousChapter;
                    if (!hasAdjacentChapter) {
                        requestFallbackBoundary(direction);
                        return;
                    }
                    var adjacentPreviewHtml = direction > 0 ? nextChapterHtml : previousChapterHtml;
                    if (!adjacentPreviewHtml || !adjacentPreviewHtml.trim()) {
                        // Without a preview the slide would reveal an empty layer (a white flash).
                        // The native fallback covers the reload with a PixelCopy snapshot instead.
                        requestFallbackBoundary(direction);
                        return;
                    }

                    if (!isCoverOverlayActive) {
                        initCoverOverlay(direction > 0 ? -1 : 1);
                    }
                    var boundaryOverlay = activeTopOverlay;
                    if (!boundaryOverlay) {
                        requestFallbackBoundary(direction);
                        return;
                    }

                    var token = gestureToken;
                    var pageWidth = window.innerWidth || document.documentElement.clientWidth || 1;
                    var chapterCommitted = false;
                    function finishTapBoundary() {
                        if (chapterCommitted || token !== gestureToken) return;
                        chapterCommitted = true;
                        var adjacentHtml = direction > 0 ? nextChapterHtml : previousChapterHtml;
                        var committedInDocument = replaceAdjacentChapterInDocument(adjacentHtml, direction);
                        if (committedInDocument && window.ReaderJsBridge && window.ReaderJsBridge.onAdjacentChapterCommitted) {
                            window.ReaderJsBridge.onAdjacentChapterCommitted(direction);
                        } else {
                            requestFallbackBoundary(direction);
                        }
                        setTimeout(function() {
                            if (token === gestureToken) {
                                // cleanupCoverOverlay() flushes metrics deferred while the overlay was active.
                                cleanupCoverOverlay();
                            }
                        }, Math.max(transitionSpeedMs + 120, 180));
                    }

                    boundaryOverlay.addEventListener('transitionend', function onTapBoundaryEnd(event) {
                        if (event.propertyName !== 'transform') return;
                        boundaryOverlay.removeEventListener('transitionend', onTapBoundaryEnd);
                        finishTapBoundary();
                    });
                    boundaryOverlay.style.transition =
                        'transform ' + (transitionSpeedMs / 1000).toFixed(2) + 's cubic-bezier(0.2, 0.8, 0.2, 1)';
                    boundaryOverlay.style.transform =
                        direction > 0 ? 'translateX(-' + pageWidth + 'px)' : 'translateX(' + pageWidth + 'px)';
                    setTimeout(finishTapBoundary, transitionSpeedMs + 100);
                }

                window.epubproGoNextPage = function() {
                    if (!window.epubproIsHorizontal) {
                        if (readVerticalScroll().atEnd && window.ReaderJsBridge && window.ReaderJsBridge.onNextChapterRequested) {
                            window.ReaderJsBridge.onNextChapterRequested();
                        } else {
                            isLeavingVerticalChapter = false;
                            window.scrollBy({ top: window.innerHeight * 0.85, behavior: transitionSpeedMs > 0 ? 'smooth' : 'auto' });
                        }
                        return;
                    }
                    // totalPages is provisional until the layout is measured; acting now could
                    // misread page 1 as the last page and commit another chapter.
                    if (!isLayoutReady) return;
                    if (currentPage < totalPages) {
                        scrollToPage(currentPage + 1, true);
                    } else {
                        animateChapterBoundary(1);
                    }
                };

                window.epubproGoPrevPage = function() {
                    if (!window.epubproIsHorizontal) {
                        if (readVerticalScroll().top <= 2 && window.ReaderJsBridge && window.ReaderJsBridge.onPreviousChapterRequested) {
                            window.ReaderJsBridge.onPreviousChapterRequested();
                        } else {
                            isLeavingVerticalChapter = false;
                            window.scrollBy({ top: -window.innerHeight * 0.85, behavior: transitionSpeedMs > 0 ? 'smooth' : 'auto' });
                        }
                        return;
                    }
                    if (!isLayoutReady) return;
                    if (currentPage > 1) {
                        scrollToPage(currentPage - 1, true);
                    } else {
                        animateChapterBoundary(-1);
                    }
                };

                // Tìm những vị trí đang nằm trên trang người đọc nhìn thấy, để app biết trang này đã có dấu trang.
                // places: mảng [chỉ số đoạn, phần đoạn]; trả về chỉ số các phần tử nằm trên trang.
                window.epubproFindPlacesOnPage = function(places) {
                    if (!isLayoutReady) return [];
                    var paragraphs = getEpubproTtsParagraphs();
                    var found = [];
                    places.forEach(function(place, index) {
                        var anchor = resolveVisibleAnchor(paragraphs, place[0], place[1]);
                        var paragraph = anchor.paragraph;
                        if (!paragraph) return;
                        if (window.epubproIsHorizontal) {
                            if (resolvePageForParagraphPosition(paragraph, anchor.fraction, 0) === currentPage) {
                                found.push(index);
                            }
                            return;
                        }
                        var rect = getParagraphPointRect(paragraph, anchor.fraction) || paragraph.getBoundingClientRect();
                        if (rect.bottom > 0 && rect.top < window.innerHeight) found.push(index);
                    });
                    return found;
                };

                // Nhảy thẳng tới một trang của chương (thanh kéo của app). Kéo nhanh gửi nhiều yêu cầu liền nhau:
                // đang cuộn dở thì chỉ giữ yêu cầu mới nhất, vì hai lần cuộn chồng nhau làm lệch mép trang.
                var pendingPageJump = 0;
                window.epubproGoToPage = function(page) {
                    if (!window.epubproIsHorizontal) {
                        isLeavingVerticalChapter = false;
                        var scroll = readVerticalScroll();
                        var isLastPage = page >= measureVerticalPosition().total;
                        window.scrollTo(0, isLastPage ? scroll.contentHeight : (page - 1) * scroll.viewportHeight);
                        return;
                    }
                    if (!isLayoutReady || isDraggingPage || isCoverOverlayActive) return;
                    if (isExecutingScroll) {
                        if (pendingPageJump === 0) {
                            setTimeout(function() {
                                var pendingPage = pendingPageJump;
                                pendingPageJump = 0;
                                window.epubproGoToPage(pendingPage);
                            }, 30);
                        }
                        pendingPageJump = page;
                        return;
                    }
                    var targetPage = Math.min(totalPages, Math.max(1, page));
                    if (targetPage !== currentPage) scrollToPage(targetPage, false);
                };

                window.epubproUpdateMetrics = updatePageMetrics;

                // App gọi ngay khi bắt đầu chuyển chương. Nếu không chuyển được thì lần chạm hoặc cuộn trang
                // kế tiếp sẽ cho báo vị trí trở lại.
                window.epubproLeaveChapter = function() {
                    isLeavingVerticalChapter = !window.epubproIsHorizontal;
                };

                var scrollTimeout = null;
                function schedulePageMetrics() {
                    if (scrollTimeout) clearTimeout(scrollTimeout);
                    scrollTimeout = setTimeout(updatePageMetrics, 80);
                }
                window.addEventListener('scroll', function() {
                    if (ignoreScrollMetrics || isDraggingPage || isCoverOverlayActive) return;
                    schedulePageMetrics();
                }, { passive: true });
                $AUTO_SCROLL_SCRIPT

                window.addEventListener('resize', function() {
                    if (!hasInitializedLayout) return;
                    var pageToRestore = currentPage;
                    isLayoutReady = !window.epubproIsHorizontal;
                    forceBodyDimensions();
                    window.requestAnimationFrame(function() {
                        window.requestAnimationFrame(function() {
                            if (window.epubproIsHorizontal) {
                                measureTotalPages();
                                // Giữ đoạn đang đọc thay vì số trang: đổi cỡ khung nhìn làm các trang chia lại.
                                var resizeAnchor = lastVisibleParagraphIndex > 0
                                    ? resolveVisibleAnchor(getEpubproTtsParagraphs(),
                                        lastVisibleParagraphIndex, lastVisibleParagraphFraction)
                                    : null;
                                if (resizeAnchor && resizeAnchor.paragraph) {
                                    pageToRestore = resolvePageForParagraphPosition(
                                        resizeAnchor.paragraph, resizeAnchor.fraction, pageToRestore);
                                    pinnedParagraphIndex = lastVisibleParagraphIndex;
                                    pinnedParagraphFraction = lastVisibleParagraphFraction;
                                }
                                isLayoutReady = true;
                                scrollToPage(Math.min(totalPages, Math.max(1, pageToRestore)), false, null, true);
                            } else {
                                updatePageMetrics();
                            }
                        });
                    });
                }, { passive: true });

                function initLayout() {
                    if (hasInitializedLayout || document.readyState !== 'complete' || !document.body) return;
                    hasInitializedLayout = true;
                    dbg('INIT', 'initLayout called, readyState=' + document.readyState + ', targetInitPage=' + targetInitPage);
                    forceBodyDimensions();
                    dumpLayout();
                    window.requestAnimationFrame(function() {
                        window.requestAnimationFrame(function() {
                            measureTotalPages();
                            var paragraphs = getEpubproTtsParagraphs();
                            var initAnchor = resolveVisibleAnchor(paragraphs,
                                Math.min(paragraphs.length - 1, Math.max(0, targetInitParagraph)),
                                targetInitParagraphFraction);
                            var anchor = initAnchor.paragraph;
                            if (anchor && (targetInitParagraph > 0 || targetInitParagraphFraction > 0)) {
                                if (window.epubproIsHorizontal) {
                                    targetInitPage = resolvePageForParagraphPosition(
                                        anchor, initAnchor.fraction, targetInitPage);
                                } else {
                                    anchor.scrollIntoView({ block: 'start', behavior: 'auto' });
                                    var pointRect = initAnchor.fraction > 0
                                        ? getParagraphPointRect(anchor, initAnchor.fraction)
                                        : null;
                                    if (pointRect) window.scrollBy(0, pointRect.top);
                                }
                            } else if (!window.epubproIsHorizontal && targetInitPage > 1) {
                                // Lùi chương xin mở ở trang cuối bằng số trang rất lớn: cuộn quá tay sẽ dừng ở cuối chương.
                                window.scrollTo(0, (targetInitPage - 1) * window.innerHeight);
                            }
                            targetInitPage = Math.min(totalPages, Math.max(1, targetInitPage));
                            if (window.epubproIsHorizontal) {
                                isLayoutReady = true;
                                scrollToPage(targetInitPage, false, notifyReaderLayoutReady);
                            } else {
                                hasRestoredVerticalPosition = true;
                                updatePageMetrics();
                                notifyReaderLayoutReady();
                            }
                        });
                    });
                }

                function scheduleInitLayout() {
                    var scheduleAfterFonts = function() {
                        window.requestAnimationFrame(function() {
                            window.requestAnimationFrame(initLayout);
                        });
                    };
                    if (document.fonts && document.fonts.ready) {
                        document.fonts.ready.then(scheduleAfterFonts, scheduleAfterFonts);
                    } else {
                        scheduleAfterFonts();
                    }
                }

                if (document.readyState === 'complete') {
                    scheduleInitLayout();
                } else {
                    window.addEventListener('load', scheduleInitLayout, { once: true });
                }
                setTimeout(initLayout, 500);

                var startScrollX = 0;
                var currentDeltaX = 0;
                var isDraggingPage = false;
                var isHorizontalDragConfirmed = false;
                // A gesture that starts before the horizontal layout is measured (e.g. right after an
                // adjacent chapter was swapped into the DOM, when totalPages is still the provisional 1)
                // would be misread as a chapter boundary and skip a whole chapter, so it is swallowed.
                var isGestureBlockedByLayout = false;
                var activeTopOverlay = null;
                var activeBottomOverlay = null;
                var isCoverOverlayActive = false;
                var dragDirection = 0;
                var gestureToken = 0;
                var themeBgColor = '$bgColor';
                var previousChapterHtml = $previousChapterHtmlJson;
                var nextChapterHtml = $nextChapterHtmlJson;
                var hasPreviousChapter = $hasPreviousChapter;
                var hasNextChapter = $hasNextChapter;
                var tapZoneActions = $tapZoneActionsJson.split(',');

                window.epubproDocumentGeneration = $loadGeneration;
                window.epubproSetAdjacentChapters = function(generation, prevHtml, nextHtml, hasPrev, hasNext) {
                    if (generation !== window.epubproDocumentGeneration) return;
                    previousChapterHtml = prevHtml || '';
                    nextChapterHtml = nextHtml || '';
                    if (typeof hasPrev === 'boolean') hasPreviousChapter = hasPrev;
                    if (typeof hasNext === 'boolean') hasNextChapter = hasNext;
                };

                window.epubproApplyRuntimeSettings = function(speedMs, actionsCsv) {
                    transitionSpeedMs = Math.max(0, Number(speedMs) || 0);
                    if (typeof actionsCsv === 'string') {
                        var parsedActions = actionsCsv.split(',');
                        if (parsedActions.length === 9) tapZoneActions = parsedActions;
                    }
                };

                var lastHandledLinkTapAt = 0;

                function findLinkHrefAt(x, y) {
                    var element = document.elementFromPoint(x, y);
                    var anchor = element && element.closest ? element.closest('a[href]') : null;
                    if (!anchor) return null;
                    var href = anchor.getAttribute('href');
                    return href ? href.trim() : null;
                }

                function findFragmentElement(rawId) {
                    if (!rawId) return null;
                    var id = rawId;
                    try { id = decodeURIComponent(rawId); } catch (e) {}
                    var el = document.getElementById(id);
                    if (el) return el;
                    var byName = document.getElementsByName(id);
                    return (byName && byName.length > 0) ? byName[0] : null;
                }

                function measureFragmentRect(target) {
                    var rects = target.getClientRects ? target.getClientRects() : null;
                    if (rects && rects.length > 0 && (rects[0].width > 0 || rects[0].height > 0)) {
                        return rects[0];
                    }
                    var rect = target.getBoundingClientRect();
                    if (rect.width > 0 || rect.height > 0) return rect;
                    // Neo rỗng dạng <a id="fn1"></a> thường trả rect (0,0,0,0) trong multi-column; đo theo phần tử liền kề hoặc cha.
                    var fallback = target.nextElementSibling || target.parentElement;
                    return fallback ? fallback.getBoundingClientRect() : rect;
                }

                window.epubproScrollToFragment = function(rawId) {
                    var target = findFragmentElement(rawId);
                    if (!target) return false;
                    if (!window.epubproIsHorizontal) {
                        isLeavingVerticalChapter = false;
                        target.scrollIntoView({ behavior: 'auto', block: 'start' });
                        schedulePageMetrics();
                        return true;
                    }
                    if (!isLayoutReady) return false;
                    var rect = measureFragmentRect(target);
                    var pw = window.innerWidth || document.documentElement.clientWidth || 1;
                    var scrollX = window.scrollX || window.pageXOffset || 0;
                    var absLeft = rect.left + scrollX;
                    var targetPage = Math.min(totalPages, Math.max(1, Math.floor(absLeft / pw) + 1));
                    scrollToPage(targetPage, false);
                    return true;
                };

                document.addEventListener('click', function(e) {
                    var anchor = e.target && e.target.closest ? e.target.closest('a[href]') : null;
                    if (!anchor) return;
                    var href = (anchor.getAttribute('href') || '').trim();
                    if (!href) return;
                    e.preventDefault();
                    if (Date.now() - lastHandledLinkTapAt < 400) return;
                    if (window.ReaderJsBridge && window.ReaderJsBridge.onLinkTapped) {
                        lastHandledLinkTapAt = Date.now();
                        window.ReaderJsBridge.onLinkTapped(href);
                    }
                }, true);

                function handleConfiguredTap(x, y) {
                    var highlightId = findSavedHighlightAt(x, y);
                    if (highlightId && window.ReaderJsBridge && window.ReaderJsBridge.onHighlightTapped) {
                        // Chữ tô nằm trên liên kết: đã mở ghi chú thì bỏ qua sự kiện click của liên kết theo sau.
                        lastHandledLinkTapAt = Date.now();
                        window.ReaderJsBridge.onHighlightTapped(highlightId);
                        return;
                    }
                    var linkHref = findLinkHrefAt(x, y);
                    if (linkHref && window.ReaderJsBridge && window.ReaderJsBridge.onLinkTapped) {
                        lastHandledLinkTapAt = Date.now();
                        window.ReaderJsBridge.onLinkTapped(linkHref);
                        return;
                    }
                    var width = window.innerWidth || 1;
                    var height = window.innerHeight || 1;
                    var column = Math.min(2, Math.max(0, Math.floor(x / (width / 3))));
                    var row = Math.min(2, Math.max(0, Math.floor(y / (height / 3))));
                    var zoneIndex = row * 3 + column;
                    var action = tapZoneActions[zoneIndex] || 'TOGGLE_CONTROLS';
                    if (action === 'PREV_PAGE') {
                        window.epubproGoPrevPage();
                    } else if (action === 'NEXT_PAGE') {
                        window.epubproGoNextPage();
                    } else if (window.ReaderJsBridge && window.ReaderJsBridge.onPageTapped) {
                        window.ReaderJsBridge.onPageTapped();
                    }
                }

                function cleanupCoverOverlay() {
                    // Restore body scroll ability
                    var body = document.body;
                    if (body) body.style.removeProperty('touch-action');
                    var html = document.documentElement;
                    if (html) html.style.removeProperty('touch-action');
                    if (activeTopOverlay && activeTopOverlay.parentNode) {
                        activeTopOverlay.parentNode.removeChild(activeTopOverlay);
                    }
                    if (activeBottomOverlay && activeBottomOverlay.parentNode) {
                        activeBottomOverlay.parentNode.removeChild(activeBottomOverlay);
                    }
                    if (window.activeBackdropOverlay && window.activeBackdropOverlay.parentNode) {
                        window.activeBackdropOverlay.parentNode.removeChild(window.activeBackdropOverlay);
                    }
                    activeTopOverlay = null;
                    activeBottomOverlay = null;
                    window.activeBackdropOverlay = null;
                    isCoverOverlayActive = false;
                    dragDirection = 0;
                    isDraggingPage = false;
                    isHorizontalDragConfirmed = false;
                    currentDeltaX = 0;
                    suppressScrollMetrics(300);
                    flushPendingPageMetrics();
                }

                function configurePageLayer(layer, pw, vh, bg) {
                    var bodyStyle = window.getComputedStyle(document.body);
                    layer.className = 'epubpro-page-layer';
                    layer.setAttribute('aria-hidden', 'true');
                    layer.style.setProperty('position', 'absolute', 'important');
                    layer.style.setProperty('top', '0px', 'important');
                    layer.style.setProperty('left', '0px', 'important');
                    layer.style.setProperty('display', 'block', 'important');
                    layer.style.setProperty('width', pw + 'px', 'important');
                    layer.style.setProperty('min-width', pw + 'px', 'important');
                    layer.style.setProperty('max-width', 'none', 'important');
                    layer.style.setProperty('height', vh + 'px', 'important');
                    layer.style.setProperty('margin', '0px', 'important');
                    layer.style.setProperty('padding-top', marginTop + 'px', 'important');
                    layer.style.setProperty('padding-bottom', marginBottom + 'px', 'important');
                    var colWidth = pw - marginLeft - marginRight;
                    var colGap = marginLeft + marginRight;

                    layer.style.setProperty('padding-left', marginLeft + 'px', 'important');
                    layer.style.setProperty('padding-right', marginRight + 'px', 'important');
                    layer.style.setProperty('box-sizing', 'border-box', 'important');
                    layer.style.setProperty('column-width', colWidth + 'px', 'important');
                    layer.style.setProperty('-webkit-column-width', colWidth + 'px', 'important');
                    layer.style.setProperty('column-gap', colGap + 'px', 'important');
                    layer.style.setProperty('-webkit-column-gap', colGap + 'px', 'important');
                    layer.style.setProperty('column-fill', 'auto', 'important');
                    layer.style.setProperty('-webkit-column-fill', 'auto', 'important');
                    layer.style.setProperty('overflow', 'visible', 'important');
                    layer.style.setProperty('pointer-events', 'none', 'important');
                    layer.style.setProperty('touch-action', 'none', 'important');
                    layer.style.setProperty('background-color', bg, 'important');
                    layer.style.setProperty('color', bodyStyle.color, 'important');
                    layer.style.setProperty('font-family', bodyStyle.fontFamily, 'important');
                    layer.style.setProperty('font-size', bodyStyle.fontSize, 'important');
                    layer.style.setProperty('line-height', bodyStyle.lineHeight, 'important');
                }

                function sanitizePageLayer(layer) {
                    var removable = layer.querySelectorAll(
                        'script, #epubpro-top-overlay, #epubpro-bottom-overlay, #epubpro-backdrop-overlay'
                    );
                    for (var i = 0; i < removable.length; i++) {
                        if (removable[i].parentNode) removable[i].parentNode.removeChild(removable[i]);
                    }

                    var elementsWithIds = layer.querySelectorAll('[id]');
                    for (var j = 0; j < elementsWithIds.length; j++) {
                        elementsWithIds[j].removeAttribute('id');
                    }
                }

                function createPageLayerFromNodes(nodes, pw, vh, bg) {
                    var layer = document.createElement('div');
                    for (var i = 0; i < nodes.length; i++) {
                        layer.appendChild(nodes[i].cloneNode(true));
                    }
                    sanitizePageLayer(layer);
                    configurePageLayer(layer, pw, vh, bg);
                    return layer;
                }

                function createCurrentChapterLayer(body, pw, vh, bg) {
                    return createPageLayerFromNodes(body.childNodes, pw, vh, bg);
                }

                function createAdjacentChapterLayer(html, pw, vh, bg) {
                    if (!html || !html.trim()) return null;
                    try {
                        var parsed = new DOMParser().parseFromString(html, 'text/html');
                        if (!parsed.body) return null;
                        window.epubproApplyContentFilter(parsed.body);
                        return createPageLayerFromNodes(parsed.body.childNodes, pw, vh, bg);
                    } catch (error) {
                        dbg('PREVIEW_ERROR', error.message || 'Unable to parse adjacent chapter');
                        return null;
                    }
                }

                function replaceAdjacentChapterInDocument(html, direction) {
                    if (!html || !html.trim() || !document.body) return false;
                    try {
                        var parsed = new DOMParser().parseFromString(html, 'text/html');
                        if (!parsed.body) return false;
                        sanitizePageLayer(parsed.body);
                        var activeTtsInParsed = parsed.body.querySelectorAll('.tts-active-paragraph');
                        for (var k = 0; k < activeTtsInParsed.length; k++) {
                            activeTtsInParsed[k].classList.remove('tts-active-paragraph');
                        }
                        var activeTtsInBody = document.body.querySelectorAll('.tts-active-paragraph');
                        for (var m = 0; m < activeTtsInBody.length; m++) {
                            activeTtsInBody[m].classList.remove('tts-active-paragraph');
                        }
                        clearSavedHighlights();
                        // Khi quay lại, lọc từ bản gốc thay vì áp dụng lần hai lên chữ đã thay.
                        var oldHtml = originalChapterHtml === null ? document.body.innerHTML : originalChapterHtml;
                        originalChapterHtml = null;
                        filteredTtsParagraphs = null;
                        var nodes = [];
                        for (var i = 0; i < parsed.body.childNodes.length; i++) {
                            nodes.push(parsed.body.childNodes[i].cloneNode(true));
                        }
                        document.body.innerHTML = '';
                        for (var j = 0; j < nodes.length; j++) {
                            document.body.appendChild(nodes[j]);
                        }
                        if (direction > 0) {
                            previousChapterHtml = oldHtml;
                            nextChapterHtml = '';
                            targetInitPage = 1;
                        } else {
                            previousChapterHtml = '';
                            nextChapterHtml = oldHtml;
                            targetInitPage = 1000000;
                        }
                        targetInitParagraph = 0;
                        targetInitParagraphFraction = 0;
                        currentPage = targetInitPage;
                        totalPages = 1;
                        pendingPageMetrics = false;
                        resetAutoPageTurn();
                        scrollExtentBaseWidth = 0;
                        hasInitializedLayout = false;
                        hasNotifiedLayoutReady = false;
                        isLayoutReady = !window.epubproIsHorizontal;
                        forceBodyDimensions();
                        if (window.epubproApplyContentFilter) window.epubproApplyContentFilter();
                        scheduleInitLayout();
                        // Same safety net as the initial load: if fonts.ready never settles, still lay out,
                        // otherwise isLayoutReady stays false and every gesture keeps being swallowed.
                        setTimeout(initLayout, 500);
                        return true;
                    } catch (error) {
                        dbg('CHAPTER_COMMIT_ERROR', error && error.message ? error.message : 'Unable to replace chapter DOM');
                        return false;
                    }
                }

                function mountPageOverlay(layer, pageOffset, pw, vh, bg, zIndex, shadowStyle, overlayId) {
                    if (!layer) return null;

                    var wrapper = document.createElement('div');
                    wrapper.style.cssText = 'position:absolute;top:0;left:0;width:' + pw + 'px;height:' + vh + 'px;pointer-events:none;background-color:' + bg + ';';
                    wrapper.appendChild(layer);

                    var overlay = document.createElement('div');
                    overlay.id = overlayId;
                    overlay.style.cssText = 'position:fixed;top:0;left:0;width:' + pw + 'px;height:' + vh + 'px;z-index:' + zIndex + ';overflow:hidden;pointer-events:none;background-color:' + bg + ';will-change:transform;';
                    if (shadowStyle) overlay.style.boxShadow = shadowStyle;
                    overlay.appendChild(wrapper);
                    document.documentElement.appendChild(overlay);

                    var contentWidth = Math.max(pw, layer.scrollWidth);
                    var pageCount = Math.max(1, Math.ceil((contentWidth - 1) / pw));
                    var resolvedOffset = pageOffset === 'last' ? (pageCount - 1) * pw : pageOffset;
                    resolvedOffset = Math.min((pageCount - 1) * pw, Math.max(0, resolvedOffset || 0));
                    wrapper.style.width = contentWidth + 'px';
                    wrapper.style.transform = 'translateX(-' + resolvedOffset + 'px)';

                    return overlay;
                }

                function initCoverOverlay(direction) {
                    if (isCoverOverlayActive) return;

                    isCoverOverlayActive = true;
                    dragDirection = direction;
                    suppressScrollMetrics(10000);

                    var pw = window.innerWidth || document.documentElement.clientWidth || 1;
                    var vh = window.innerHeight || document.documentElement.clientHeight || 1;
                    var body = document.body;
                    if (!body) {
                        isCoverOverlayActive = false;
                        return;
                    }

                    var bg = themeBgColor || '#FFFFFF';
                    var shadowStyle = direction < 0
                        ? '14px 0 36px rgba(0,0,0,0.45)'
                        : '-14px 0 36px rgba(0,0,0,0.45)';

                    var backdropOverlay = document.createElement('div');
                    backdropOverlay.id = 'epubpro-backdrop-overlay';
                    backdropOverlay.style.cssText = 'position:fixed;top:0;left:0;width:' + pw + 'px;height:' + vh + 'px;z-index:19997;pointer-events:none;background-color:' + bg + ';';
                    document.documentElement.appendChild(backdropOverlay);
                    window.activeBackdropOverlay = backdropOverlay;

                    var targetScrollX = startScrollX + (direction < 0 ? pw : -pw);
                    var isNextBoundary = direction < 0 && currentPage >= totalPages;
                    var isPreviousBoundary = direction > 0 && currentPage <= 1;
                    var targetLayer = null;
                    var targetOffset = targetScrollX;

                    if (isNextBoundary) {
                        targetLayer = createAdjacentChapterLayer(nextChapterHtml, pw, vh, bg);
                        targetOffset = 0;
                    } else if (isPreviousBoundary) {
                        targetLayer = createAdjacentChapterLayer(previousChapterHtml, pw, vh, bg);
                        targetOffset = 'last';
                    } else {
                        targetLayer = createCurrentChapterLayer(body, pw, vh, bg);
                    }

                    activeBottomOverlay = mountPageOverlay(
                        targetLayer,
                        targetOffset,
                        pw,
                        vh,
                        bg,
                        19998,
                        '',
                        'epubpro-bottom-overlay'
                    );

                    var currentLayer = createCurrentChapterLayer(body, pw, vh, bg);
                    activeTopOverlay = mountPageOverlay(
                        currentLayer,
                        startScrollX,
                        pw,
                        vh,
                        bg,
                        19999,
                        shadowStyle,
                        'epubpro-top-overlay'
                    );

                    body.style.setProperty('touch-action', 'none', 'important');
                    document.documentElement.style.setProperty('touch-action', 'none', 'important');
                }
                document.addEventListener('touchstart', function(e) {
                    pinnedParagraphIndex = -1;
                    // Trang tải mãi chưa xong (ảnh từ mạng) mà người đọc đã tự cuộn thì vị trí đó là thật.
                    hasRestoredVerticalPosition = true;
                    isLeavingVerticalChapter = false;
                    if (e.touches && e.touches.length === 1) {
                        isGestureBlockedByLayout = !!window.epubproIsHorizontal && !isLayoutReady;
                        if (isGestureBlockedByLayout) {
                            // Remember where the blocked touch started so a plain tap can still toggle controls.
                            startTouchX = e.touches[0].clientX;
                            startTouchY = e.touches[0].clientY;
                            startTouchTime = Date.now();
                            isDraggingPage = false;
                            return;
                        }
                        gestureToken += 1;
                        if (window.epubproIsHorizontal) {
                            cleanupCoverOverlay();
                        }
                        startTouchX = e.touches[0].clientX;
                        startTouchY = e.touches[0].clientY;
                        startTouchTime = Date.now();
                        startScrollX = window.scrollX || window.pageXOffset || 0;
                        currentDeltaX = 0;
                        isDraggingPage = true;
                        isHorizontalDragConfirmed = false;
                    }
                }, { passive: true });

                document.addEventListener('touchmove', function(e) {
                    if (isGestureBlockedByLayout) {
                        // Keep native horizontal scrolling from moving the half-laid-out document.
                        if (e.cancelable) e.preventDefault();
                        return;
                    }
                    if (!window.epubproIsHorizontal || !isDraggingPage || !e.touches || e.touches.length === 0) return;

                    // MUST preventDefault IMMEDIATELY before WebView commits scroll gesture
                    e.preventDefault();

                    var touchX = e.touches[0].clientX;
                    var touchY = e.touches[0].clientY;
                    var deltaX = touchX - startTouchX;
                    var deltaY = touchY - startTouchY;

                    if (!isHorizontalDragConfirmed) {
                        if (Math.abs(deltaX) > 8 && Math.abs(deltaX) > Math.abs(deltaY) * 1.2) {
                            isHorizontalDragConfirmed = true;
                        } else if (Math.abs(deltaY) > 8) {
                            isDraggingPage = false;
                            return;
                        }
                    }

                    if (isHorizontalDragConfirmed) {
                        currentDeltaX = deltaX;
                        var pw = window.innerWidth || document.documentElement.clientWidth || 1;

                        if (!isCoverOverlayActive) {
                            if (deltaX < 0) {
                                initCoverOverlay(-1);
                            } else if (deltaX > 0) {
                                initCoverOverlay(1);
                            }
                        }

                        if (isCoverOverlayActive && activeTopOverlay) {
                            var clampedX = deltaX;
                            var hasNextPreview = !!(nextChapterHtml && nextChapterHtml.trim());
                            var hasPreviousPreview = !!(previousChapterHtml && previousChapterHtml.trim());
                            // No adjacent chapter, or its preview has not arrived yet: dragging further would
                            // reveal an empty bottom layer (white), so apply rubber-band resistance instead.
                            var isBlockedNextBoundary = dragDirection < 0 && currentPage === totalPages &&
                                (!hasNextChapter || !hasNextPreview);
                            var isBlockedPreviousBoundary = dragDirection > 0 && currentPage === 1 &&
                                (!hasPreviousChapter || !hasPreviousPreview);

                            if (isBlockedNextBoundary) {
                                clampedX = Math.max(-pw * 0.3, deltaX * 0.3);
                            } else if (isBlockedPreviousBoundary) {
                                clampedX = Math.min(pw * 0.3, deltaX * 0.3);
                            } else {
                                if (dragDirection < 0) clampedX = Math.min(0, Math.max(-pw, deltaX));
                                if (dragDirection > 0) clampedX = Math.max(0, Math.min(pw, deltaX));
                            }
                            activeTopOverlay.style.transform = 'translateX(' + clampedX + 'px)';
                        }
                    }
                }, { passive: false });

                document.addEventListener('touchend', function(e) {
                    if (isGestureBlockedByLayout) {
                        isGestureBlockedByLayout = false;
                        // A plain tap still runs its configured action: page turns are ignored by
                        // epubproGoNext/PrevPage until the layout is ready, but toggling controls works.
                        if (e.changedTouches && e.changedTouches.length > 0) {
                            var blockedEndX = e.changedTouches[0].clientX;
                            var blockedEndY = e.changedTouches[0].clientY;
                            if (Math.abs(blockedEndX - startTouchX) <= 15 &&
                                Math.abs(blockedEndY - startTouchY) <= 15 &&
                                Date.now() - startTouchTime <= 300) {
                                handleConfiguredTap(blockedEndX, blockedEndY);
                            }
                        }
                        return;
                    }
                    if (!isDraggingPage) return;
                    isDraggingPage = false;

                    if (!window.epubproIsHorizontal) {
                        if (e.changedTouches && e.changedTouches.length > 0) {
                            var endX = e.changedTouches[0].clientX;
                            var endY = e.changedTouches[0].clientY;
                            var diffX = endX - startTouchX;
                            var diffY = endY - startTouchY;
                            var duration = Date.now() - startTouchTime;

                            if (Math.abs(diffX) <= 15 && Math.abs(diffY) <= 15 && duration <= 300) {
                                handleConfiguredTap(endX, endY);
                            }
                        }
                        // Sự kiện scroll bị bỏ qua lúc ngón tay còn chạm: kéo rồi nhấc tay phải tự đo lại.
                        schedulePageMetrics();
                        return;
                    }

                    if (!isHorizontalDragConfirmed) {
                        cleanupCoverOverlay();
                        if (!e.changedTouches || e.changedTouches.length === 0) return;
                        var endX = e.changedTouches[0].clientX;
                        var endY = e.changedTouches[0].clientY;
                        var diffX = endX - startTouchX;
                        var diffY = endY - startTouchY;
                        var duration = Date.now() - startTouchTime;

                        if (Math.abs(diffX) <= 15 && Math.abs(diffY) <= 15 && duration <= 300) {
                            handleConfiguredTap(endX, endY);
                        }
                        return;
                    }

                    var duration = Math.max(1, Date.now() - startTouchTime);
                    var pw = window.innerWidth || document.documentElement.clientWidth || 1;
                    var velocity = Math.abs(currentDeltaX) / duration;
                    var threshold = pw * 0.30; // Yêu cầu kéo qua 30% màn hình mới chuyển trang
                    var completingGestureToken = gestureToken;
                    var isNextBoundary = dragDirection < 0 && currentPage >= totalPages;
                    var isPreviousBoundary = dragDirection > 0 && currentPage <= 1;

                    if (isNextBoundary || isPreviousBoundary) {
                        var hasAdjacentPreview = isNextBoundary
                            ? !!(nextChapterHtml && nextChapterHtml.trim())
                            : !!(previousChapterHtml && previousChapterHtml.trim());
                        var crossedBoundaryThreshold = isNextBoundary
                            ? (currentDeltaX <= -threshold || (currentDeltaX < -pw * 0.20 && velocity > 0.35))
                            : (currentDeltaX >= threshold || (currentDeltaX > pw * 0.20 && velocity > 0.35));
                        var hasAdjacentChapter = isNextBoundary ? hasNextChapter : hasPreviousChapter;
                        var boundaryTriggered = hasAdjacentChapter && crossedBoundaryThreshold;
                        // Without a preview, sliding the page out would reveal an empty layer. Snap back to
                        // the current page instead and let native cover the reload with a PixelCopy snapshot.
                        var useCoveredFallback = boundaryTriggered && !hasAdjacentPreview;
                        if (boundaryTriggered) {
                            if (isNextBoundary && window.ReaderJsBridge && window.ReaderJsBridge.onNextChapterPrefetchRequested) {
                                window.ReaderJsBridge.onNextChapterPrefetchRequested();
                            } else if (isPreviousBoundary && window.ReaderJsBridge && window.ReaderJsBridge.onPreviousChapterPrefetchRequested) {
                                window.ReaderJsBridge.onPreviousChapterPrefetchRequested();
                            }
                        }
                        var boundaryOverlay = activeTopOverlay;
                        var boundaryDone = false;

                        function finishBoundaryGesture() {
                            if (boundaryDone || completingGestureToken !== gestureToken) return;
                            boundaryDone = true;

                            if (!boundaryTriggered) {
                                cleanupCoverOverlay();
                                return;
                            }

                            var chapterDirection = isNextBoundary ? 1 : -1;
                            if (useCoveredFallback) {
                                cleanupCoverOverlay();
                                requestFallbackBoundary(chapterDirection);
                                return;
                            }

                            var chapterRequested = false;
                            var adjacentHtml = isNextBoundary ? nextChapterHtml : previousChapterHtml;
                            var committedInDocument = replaceAdjacentChapterInDocument(adjacentHtml, chapterDirection);
                            if (committedInDocument && window.ReaderJsBridge && window.ReaderJsBridge.onAdjacentChapterCommitted) {
                                chapterRequested = true;
                                window.ReaderJsBridge.onAdjacentChapterCommitted(chapterDirection);
                            } else if (isNextBoundary && window.ReaderJsBridge && window.ReaderJsBridge.onNextChapterRequested) {
                                chapterRequested = true;
                                window.ReaderJsBridge.onNextChapterRequested();
                            } else if (isPreviousBoundary && window.ReaderJsBridge && window.ReaderJsBridge.onPreviousChapterRequested) {
                                chapterRequested = true;
                                window.ReaderJsBridge.onPreviousChapterRequested();
                            }

                            if (!chapterRequested) {
                                cleanupCoverOverlay();
                                return;
                            }

                            setTimeout(function() {
                                if (completingGestureToken === gestureToken) {
                                    // cleanupCoverOverlay() flushes metrics deferred while the overlay was active.
                                    cleanupCoverOverlay();
                                }
                            }, Math.max(transitionSpeedMs + 120, 180));
                        }

                        if (boundaryOverlay) {
                            boundaryOverlay.addEventListener('transitionend', function onBoundaryTransitionEnd(ev) {
                                if (ev.propertyName !== 'transform') return;
                                boundaryOverlay.removeEventListener('transitionend', onBoundaryTransitionEnd);
                                finishBoundaryGesture();
                            });
                            boundaryOverlay.style.transition = 'transform ' + (transitionSpeedMs / 1000).toFixed(2) + 's cubic-bezier(0.2, 0.8, 0.2, 1)';
                            boundaryOverlay.style.transform = (boundaryTriggered && !useCoveredFallback)
                                ? (isNextBoundary ? 'translateX(-' + pw + 'px)' : 'translateX(' + pw + 'px)')
                                : 'translateX(0px)';
                        }
                        setTimeout(finishBoundaryGesture, transitionSpeedMs + 100);
                        return;
                    }

                    if (isCoverOverlayActive && activeTopOverlay) {
                        var speedSec = (transitionSpeedMs / 1000).toFixed(2);
                        if (dragDirection < 0) { // Dragging left to go next
                            if (currentDeltaX <= -threshold || (currentDeltaX < -pw * 0.20 && velocity > 0.35)) {
                                // COMMIT: slide overlay out, scroll native body, then cleanup
                                var commitOverlay = activeTopOverlay;
                                var commitDone = false;
                                function doCommitLeft() {
                                    if (commitDone || completingGestureToken !== gestureToken) return;
                                    commitDone = true;
                                    currentPage = Math.min(totalPages, currentPage + 1);
                                    settlePageOffset(currentPage, 2, function() {
                                        cleanupCoverOverlay();
                                        notifyPageChangeCompleted();
                                    });
                                }
                                activeTopOverlay.addEventListener('transitionend', function onTE(ev) {
                                    if (ev.propertyName !== 'transform') return;
                                    commitOverlay.removeEventListener('transitionend', onTE);
                                    doCommitLeft();
                                });
                                setTimeout(doCommitLeft, transitionSpeedMs + 100);
                                activeTopOverlay.style.transition = 'transform ' + speedSec + 's cubic-bezier(0.2, 0.8, 0.2, 1)';
                                activeTopOverlay.style.transform = 'translateX(-' + pw + 'px)';
                            } else {
                                // SNAP-BACK: body never moved, slide overlay back then cleanup
                                var snapOverlay = activeTopOverlay;
                                var snapDone = false;
                                function doSnapLeft() {
                                    if (snapDone || completingGestureToken !== gestureToken) return;
                                    snapDone = true;
                                    window.scrollTo(startScrollX, 0);
                                    dbg('SNAP_BACK', 'left: done');
                                    cleanupCoverOverlay();
                                }
                                activeTopOverlay.addEventListener('transitionend', function onTE2(ev) {
                                    if (ev.propertyName !== 'transform') return;
                                    snapOverlay.removeEventListener('transitionend', onTE2);
                                    doSnapLeft();
                                });
                                setTimeout(doSnapLeft, transitionSpeedMs + 100);
                                activeTopOverlay.style.transition = 'transform ' + speedSec + 's cubic-bezier(0.2, 0.8, 0.2, 1)';
                                activeTopOverlay.style.transform = 'translateX(0px)';
                                dbg('SNAP_BACK', 'left: anim start');
                            }
                        } else if (dragDirection > 0) { // Dragging right to go prev
                            if (currentDeltaX >= threshold || (currentDeltaX > pw * 0.20 && velocity > 0.35)) {
                                // COMMIT: slide overlay out, scroll native body, then cleanup
                                var commitOverlay = activeTopOverlay;
                                var commitDone = false;
                                function doCommitRight() {
                                    if (commitDone || completingGestureToken !== gestureToken) return;
                                    commitDone = true;
                                    currentPage = Math.max(1, currentPage - 1);
                                    settlePageOffset(currentPage, 2, function() {
                                        cleanupCoverOverlay();
                                        notifyPageChangeCompleted();
                                    });
                                }
                                activeTopOverlay.addEventListener('transitionend', function onTE3(ev) {
                                    if (ev.propertyName !== 'transform') return;
                                    commitOverlay.removeEventListener('transitionend', onTE3);
                                    doCommitRight();
                                });
                                setTimeout(doCommitRight, transitionSpeedMs + 100);
                                activeTopOverlay.style.transition = 'transform ' + speedSec + 's cubic-bezier(0.2, 0.8, 0.2, 1)';
                                activeTopOverlay.style.transform = 'translateX(' + pw + 'px)';
                            } else {
                                // SNAP-BACK: body never moved, slide overlay back then cleanup
                                var snapOverlay = activeTopOverlay;
                                var snapDone = false;
                                function doSnapRight() {
                                    if (snapDone || completingGestureToken !== gestureToken) return;
                                    snapDone = true;
                                    window.scrollTo(startScrollX, 0);
                                    dbg('SNAP_BACK', 'right: done');
                                    cleanupCoverOverlay();
                                }
                                activeTopOverlay.addEventListener('transitionend', function onTE4(ev) {
                                    if (ev.propertyName !== 'transform') return;
                                    snapOverlay.removeEventListener('transitionend', onTE4);
                                    doSnapRight();
                                });
                                setTimeout(doSnapRight, transitionSpeedMs + 100);
                                activeTopOverlay.style.transition = 'transform ' + speedSec + 's cubic-bezier(0.2, 0.8, 0.2, 1)';
                                activeTopOverlay.style.transform = 'translateX(0px)';
                                dbg('SNAP_BACK', 'right: anim start');
                            }
                        }
                    } else {
                        cleanupCoverOverlay();
                    }
                }, { passive: true });

                document.addEventListener('touchcancel', function() {
                    if (isGestureBlockedByLayout) {
                        isGestureBlockedByLayout = false;
                        return;
                    }
                    if (!window.epubproIsHorizontal) {
                        // WebView giành cử chỉ để cuộn: bỏ cờ kéo, nếu không mọi lần cuộn sau đều không được đo.
                        isDraggingPage = false;
                        schedulePageMetrics();
                        return;
                    }
                    gestureToken += 1;
                    window.scrollTo(startScrollX, 0);
                    cleanupCoverOverlay();
                }, { passive: true });

                // Chỗ câu TTS vừa đọc, để biết người đọc còn đang xem theo hay đã lật đi chỗ khác.
                var lastTtsParagraph = -1;
                var lastTtsFraction = 0;
                var lastTtsEndFraction = 1;
                var lastTtsPage = 0;

                // Tô riêng câu đang đọc mà không chèn thẻ vào trang. WebView cũ không hỗ trợ thì trả về false.
                function markTtsSentence(paragraph, startFraction, endFraction) {
                    if (!window.CSS || !CSS.highlights || typeof Highlight !== 'function') return false;
                    var total = walkParagraphText(paragraph, null, -1, -1).total;
                    if (total <= 0) return false;
                    var start = walkParagraphText(
                        paragraph, null, -1, Math.min(total - 1, Math.round(startFraction * total))).found;
                    var end = walkParagraphText(paragraph, null, -1, Math.round(endFraction * total)).found;
                    if (!start) return false;
                    var range = document.createRange();
                    range.setStart(start.node, start.offset);
                    if (end) range.setEnd(end.node, end.offset);
                    else range.setEndAfter(paragraph.lastChild);
                    CSS.highlights.set('epubpro-tts-sentence', new Highlight(range));
                    return true;
                }

                // Đưa trang tới câu đang đọc. Vẫn trong cùng đoạn thì chỉ đi theo khi người đọc còn ở chỗ câu
                // trước; họ lật đi xem chỗ khác thì để yên tới đoạn kế tiếp.
                function followTtsSentence(target, index, startFraction, endFraction, shouldFollow) {
                    var isSameParagraph = index === lastTtsParagraph;
                    var previousFraction = lastTtsFraction;
                    var previousPage = lastTtsPage;
                    lastTtsParagraph = index;
                    lastTtsFraction = startFraction;
                    lastTtsEndFraction = endFraction;

                    if (window.epubproIsHorizontal) {
                        var pw = window.innerWidth || document.documentElement.clientWidth || 1;
                        var targetX = target.getBoundingClientRect().left + (window.scrollX || window.pageXOffset || 0);
                        var startPage = Math.floor(targetX / pw) + 1;
                        var page = startFraction > 0
                            ? resolvePageForParagraphPosition(target, startFraction, startPage)
                            : startPage;
                        page = Math.min(totalPages, Math.max(1, page));
                        lastTtsPage = page;
                        if (!shouldFollow || page === currentPage) return;
                        if (isSameParagraph && currentPage !== previousPage) return;
                        // Câu bắt đầu từ trang trước nhưng đọc hết ở trang đang xem thì không cần lật lùi.
                        var endPage = page < currentPage
                            ? resolvePageForParagraphPosition(target, Math.max(startFraction, endFraction - 0.001), page)
                            : page;
                        if (endPage === currentPage) {
                            lastTtsPage = currentPage;
                            return;
                        }
                        scrollToPage(page, true);
                        return;
                    }

                    if (!shouldFollow) return;
                    var viewportHeight = window.innerHeight || 1;
                    if (startFraction <= 0 && target.getBoundingClientRect().height <= viewportHeight * 0.6) {
                        target.scrollIntoView({ behavior: 'smooth', block: 'center' });
                        return;
                    }
                    if (isSameParagraph) {
                        var previousRect = getParagraphPointRect(target, previousFraction);
                        if (previousRect && (previousRect.bottom < 0 || previousRect.top > viewportHeight)) return;
                    }
                    var rect = getParagraphPointRect(target, startFraction);
                    if (!rect || (rect.top >= viewportHeight * 0.1 && rect.top <= viewportHeight * 0.7)) return;
                    window.scrollBy({ top: rect.top - viewportHeight * 0.3, behavior: 'smooth' });
                }

                // index < 0 để bỏ tô. startFraction/endFraction là phần đoạn mà câu đang đọc chiếm.
                window.epubproHighlightTtsParagraph = function(index, startFraction, endFraction, shouldFollow) {
                    try {
                        var paragraphs = getEpubproTtsParagraphs();
                        dbg('TTS_HL', 'index=' + index + ' paragraphs=' + paragraphs.length);
                        
                        var oldElements = document.querySelectorAll('.tts-active-paragraph');
                        for (var i = 0; i < oldElements.length; i++) {
                            oldElements[i].classList.remove('tts-active-paragraph', 'tts-sentence-marked');
                        }
                        if (window.CSS && CSS.highlights) CSS.highlights.delete('epubpro-tts-sentence');
                        if (index >= 0 && index < paragraphs.length) {
                            var target = paragraphs[index];
                            var start = Math.min(1, Math.max(0, Number(startFraction) || 0));
                            var end = endFraction > start && endFraction < 1 ? Number(endFraction) : 1;
                            var isMarked = (start > 0 || end < 1) && markTtsSentence(target, start, end);
                            target.classList.add('tts-active-paragraph');
                            if (isMarked) target.classList.add('tts-sentence-marked');
                            followTtsSentence(target, index, start, end, shouldFollow !== false);
                        } else {
                            lastTtsParagraph = -1;
                            dbg('TTS_HL_WARN', 'Index out of bounds or negative');
                        }
                    } catch(e) {
                        dbg('TTS_HL_ERR', e.message);
                    }
                };

                // Khoảng trắng và ký tự ẩn không tham gia so chữ: chữ lấy từ vùng chọn có xuống dòng giữa các đoạn,
                // còn trong trang thì không.
                var IGNORED_CHARACTERS = /[\s\u200B\u00AD\u2060\uFEFF]/;

                // Chữ nằm trong range, bỏ ký tự ẩn, kèm chỗ của từng chữ trong trang.
                function collectCharacters(range) {
                    var root = range.commonAncestorContainer;
                    var walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT, null);
                    var characters = [], nodes = [], offsets = [];
                    var node = root.nodeType === 3 ? root : walker.nextNode();
                    while (node) {
                        if (range.intersectsNode(node)) {
                            var from = node === range.startContainer ? range.startOffset : 0;
                            var to = node === range.endContainer ? range.endOffset : node.data.length;
                            for (var i = from; i < to; i++) {
                                var character = node.data.charAt(i);
                                if (IGNORED_CHARACTERS.test(character)) continue;
                                characters.push(character);
                                nodes.push(node);
                                offsets.push(i);
                            }
                        } else if (nodes.length > 0) {
                            break;
                        }
                        node = walker.nextNode();
                    }
                    return { text: characters.join(''), nodes: nodes, offsets: offsets };
                }

                function rangeOfParagraphs(first, last) {
                    var range = document.createRange();
                    range.setStartBefore(first);
                    range.setEndAfter(last);
                    return range;
                }

                // Chỉ số đoạn chứa nút chữ, hoặc -1 nếu chữ nằm ngoài các đoạn đọc được.
                function indexOfParagraphContaining(node, paragraphs) {
                    for (var element = node.parentNode; element; element = element.parentNode) {
                        var index = paragraphs.indexOf(element);
                        if (index >= 0) return index;
                    }
                    return -1;
                }

                // Chữ đang bôi đen và chỗ của nó, dạng JSON; chuỗi rỗng khi không chọn gì hoặc không định vị được.
                window.epubproDescribeSelection = function() {
                    try {
                        var selection = window.getSelection();
                        if (!selection || !selection.rangeCount) return '';
                        var selected = collectCharacters(selection.getRangeAt(0));
                        var last = selected.nodes.length - 1;
                        if (last < 0) return '';
                        var paragraphs = getEpubproTtsParagraphs();
                        var startParagraph = indexOfParagraphContaining(selected.nodes[0], paragraphs);
                        var endParagraph = indexOfParagraphContaining(selected.nodes[last], paragraphs);
                        if (startParagraph < 0 || endParagraph < 0) return '';
                        var start = walkParagraphText(
                            paragraphs[startParagraph], selected.nodes[0], selected.offsets[0], -1);
                        var end = walkParagraphText(
                            paragraphs[endParagraph], selected.nodes[last], selected.offsets[last], -1);
                        return JSON.stringify({
                            text: selection.toString().trim(),
                            startParagraph: startParagraph,
                            startFraction: Math.max(0, start.before) / Math.max(1, start.total),
                            endParagraph: endParagraph,
                            endFraction: Math.min(1, (Math.max(0, end.before) + 1) / Math.max(1, end.total))
                        });
                    } catch (e) {
                        dbg('SELECTION_ERR', e.message);
                        return '';
                    }
                };

                function findSavedHighlightAt(x, y) {
                    var element = document.elementFromPoint(x, y);
                    var mark = element && element.closest ? element.closest('epubpro-mark') : null;
                    return mark ? mark.getAttribute('data-id') : null;
                }

                function clearSavedHighlights() {
                    var marks = document.querySelectorAll('epubpro-mark');
                    for (var i = 0; i < marks.length; i++) {
                        var parent = marks[i].parentNode;
                        if (!parent) continue;
                        while (marks[i].firstChild) parent.insertBefore(marks[i].firstChild, marks[i]);
                        parent.removeChild(marks[i]);
                        parent.normalize();
                    }
                }

                // Bọc các chữ [from, to) bằng thẻ nội dòng riêng, không đổi cách chia đoạn và chia trang.
                function wrapCharacters(collected, from, to, id) {
                    var pieces = [];
                    for (var i = from; i < to; i++) {
                        var piece = pieces[pieces.length - 1];
                        if (!piece || piece.node !== collected.nodes[i]) {
                            // Khoảng trắng giữa hai phần liền nhau cũng thuộc vùng tô.
                            if (piece) piece.end = piece.node.data.length;
                            pieces.push({
                                node: collected.nodes[i],
                                start: piece ? 0 : collected.offsets[i],
                                end: collected.offsets[i] + 1
                            });
                        } else {
                            piece.end = collected.offsets[i] + 1;
                        }
                    }
                    for (var j = 0; j < pieces.length; j++) {
                        var node = pieces[j].node;
                        if (pieces[j].end < node.data.length) node.splitText(pieces[j].end);
                        if (pieces[j].start > 0) node = node.splitText(pieces[j].start);
                        var mark = document.createElement('epubpro-mark');
                        mark.setAttribute('data-id', id);
                        node.parentNode.insertBefore(mark, node);
                        mark.appendChild(node);
                    }
                }

                function nearestIndexOf(text, needle, expected) {
                    var nearest = -1;
                    for (var i = text.indexOf(needle); i >= 0; i = text.indexOf(needle, i + 1)) {
                        if (nearest < 0 || Math.abs(i - expected) < Math.abs(nearest - expected)) nearest = i;
                    }
                    return nearest;
                }

                // Tô lại các đoạn đã lưu. Chỉ tô khi chữ trên trang còn khớp chữ đã lưu, vì bản AI, bản Convert
                // hoặc bộ lọc có thể làm chương đang xem khác với lúc người đọc tô.
                window.epubproSetHighlights = function(highlights) {
                    try {
                        clearSavedHighlights();
                        var paragraphs = getEpubproTtsParagraphs();
                        for (var i = 0; i < highlights.length; i++) {
                            var item = highlights[i];
                            var first = paragraphs[item.startParagraph];
                            var last = paragraphs[Math.max(item.startParagraph, item.endParagraph)];
                            if (!first || !last) continue;
                            var needle = Array.from(item.text).filter(function(character) {
                                return !IGNORED_CHARACTERS.test(character);
                            }).join('');
                            if (!needle) continue;
                            var collected = collectCharacters(rangeOfParagraphs(first, last));
                            var expected = item.startFraction *
                                collectCharacters(rangeOfParagraphs(first, first)).text.length;
                            var start = nearestIndexOf(collected.text, needle, expected);
                            if (start >= 0) wrapCharacters(collected, start, start + needle.length, item.id);
                        }
                        // Bọc chữ làm vùng tô câu đang nghe bị lệch, nên tô lại câu đó.
                        var spoken = document.querySelector('.tts-sentence-marked');
                        if (spoken) markTtsSentence(spoken, lastTtsFraction, lastTtsEndFraction);
                    } catch (e) {
                        dbg('HIGHLIGHT_ERR', e.message);
                    }
                };

                var FILTER_WORD_CHAR_CLASS = '[\\p{L}\\p{M}\\p{N}_]';
                var FILTER_WORD_START = '(?<!' + FILTER_WORD_CHAR_CLASS + ')';
                var FILTER_WORD_END = '(?!' + FILTER_WORD_CHAR_CLASS + ')';
                function isFilterWordChar(ch) {
                    if (!ch) return false;
                    try {
                        return new RegExp('^' + FILTER_WORD_CHAR_CLASS + '${'$'}', 'u').test(ch);
                    } catch (e) {
                        return /^[A-Za-z0-9_\u00C0-\u024F\u1E00-\u1EFF]${'$'}/.test(ch);
                    }
                }

                // Tính lại vị trí ngăn cách các nút sau mỗi quy tắc. Phần thay thế nằm ở nút
                // đầu tiên của kết quả khớp, chữ bên ngoài vẫn giữ thẻ và định dạng ban đầu.
                function filterParagraph(nodes, text, activeRules) {
                    var ends = [];
                    var length = 0;
                    for (var i = 0; i < nodes.length; i++) {
                        length += nodes[i].nodeValue.length;
                        ends.push(length);
                    }
                    for (var k = 0; k < activeRules.length; k++) {
                        var boundary = 0;
                        var delta = 0;
                        activeRules[k].regex.lastIndex = 0;
                        text = text.replace(activeRules[k].regex, function(match) {
                            // Nhóm bắt có tên thêm đối số groups cuối callback của String.replace.
                            var named = typeof arguments[arguments.length - 1] === 'object';
                            var start = arguments[arguments.length - (named ? 3 : 2)];
                            var end = start + match.length;
                            var replacementLength = activeRules[k].replacement.length;
                            while (boundary < ends.length && ends[boundary] <= start) {
                                ends[boundary++] += delta;
                            }
                            while (boundary < ends.length && ends[boundary] < end) {
                                ends[boundary++] = start + delta + replacementLength;
                            }
                            delta += replacementLength - match.length;
                            return activeRules[k].replacement;
                        });
                        while (boundary < ends.length) ends[boundary++] += delta;
                        ends[ends.length - 1] = text.length;
                    }
                    for (var j = 0; j < nodes.length; j++) {
                        var value = text.slice(j ? ends[j - 1] : 0, ends[j]);
                        if (value !== nodes[j].nodeValue) nodes[j].nodeValue = value.replace(/\s+/g, ' ');
                    }
                }

                // Chuẩn hóa chữ trước khi so cả đoạn, giống WholeParagraphFilter phía giọng đọc.
                function normalizeFilterParagraph(text) {
                    return text.normalize('NFC').replace(/[\s\u200B\uFEFF]+/g, ' ').trim();
                }

                // Quy tắc cả đoạn neo ^...$ nên chỉ khớp khi toàn bộ đoạn trùng mẫu.
                function compileWholeParagraphRule(rule) {
                    var source = rule.isRegex
                        ? rule.pattern.normalize('NFC').replace(/\u00A0/g, ' ')
                        : normalizeFilterParagraph(rule.pattern).replace(/[.*+?^${'$'}{}()|[\]\\]/g, '\\${'$'}&');
                    var flags = rule.isCaseSensitive ? '' : 'i';
                    var anchored = '^(?:' + source + ')${'$'}';
                    try {
                        // Regex của người dùng giữ chế độ thường như quy tắc Regex một phần.
                        return new RegExp(anchored, rule.isRegex ? flags : flags + 'u');
                    } catch (error) {
                        if (rule.isRegex) throw error;
                        return new RegExp(anchored, flags);
                    }
                }

                // Đoạn đã xóa hết chữ nhưng còn thẻ br hay thẻ định dạng vẫn chiếm một khoảng trống nên phải ẩn.
                function hideEmptiedBlock(nodes) {
                    var block = null;
                    for (var i = 0; i < nodes.length && !block; i++) block = nodes[i].parentNode;
                    // Bản xem trước chương kề chưa gắn vào trang nên không có display, phải xét theo tên thẻ.
                    var inlineTags = /^(a|b|i|u|s|em|strong|span|font|small|big|sub|sup|mark|cite|q|code|ins|del|strike|abbr|label|tt|kbd|ruby)${'$'}/i;
                    while (block && block.nodeType === 1 && block.tagName !== 'BODY') {
                        var display = window.getComputedStyle(block).display;
                        if (display ? display !== 'inline' : !inlineTags.test(block.tagName)) break;
                        block = block.parentNode;
                    }
                    if (!block || block.tagName === 'BODY' || block.nodeType !== 1 || block.textContent.trim()) return;
                    if (block.querySelector('img, svg, image, picture, video, audio, table, hr')) return;
                    block.style.setProperty('display', 'none', 'important');
                }

                // Cả đoạn thành chữ thay thế; thẻ bao quanh giữ nguyên nên chỉ số đoạn không đổi.
                function replaceWholeParagraph(nodes, text, wholeRules) {
                    var normalized = normalizeFilterParagraph(text);
                    for (var i = 0; i < wholeRules.length; i++) {
                        if (!wholeRules[i].regex.test(normalized)) continue;
                        for (var j = 0; j < nodes.length; j++) {
                            nodes[j].nodeValue = j === 0 ? wholeRules[i].replacement : '';
                        }
                        if (!wholeRules[i].replacement) hideEmptiedBlock(nodes);
                        return true;
                    }
                    return false;
                }

                window.epubproApplyContentFilter = function(root) {
                    try {
                        root = root || document.body;
                        // filterRulesJson là JSON string literal đã được quote an toàn cho JavaScript,
                        // nên chỉ parse một lần để lấy lại mảng rule thực tế.
                        var rules = JSON.parse($filterRulesJson);
                        var isEnabled = $isFilterEnabled;
                        if (!isEnabled || !rules || rules.length === 0) return;

                        var activeRules = [];
                        var wholeRules = [];
                        var detectPatterns = [];
                        // Mẫu phân biệt hoa thường không gộp được vào phép dò bỏ qua hoa thường.
                        var canDetect = true;
                        for (var i = 0; i < rules.length; i++) {
                            var r = rules[i];
                            if (!r.isEnabled || !r.pattern) continue;
                            if (r.isWholeParagraph) {
                                try {
                                    wholeRules.push({
                                        regex: compileWholeParagraphRule(r), replacement: r.replacement || ''
                                    });
                                } catch (wholeError) {
                                    dbg('FILTER_RULE_ERROR', wholeError.toString());
                                }
                                continue;
                            }
                            var flags = r.isCaseSensitive ? 'g' : 'gi';
                            if (r.isCaseSensitive) canDetect = false;
                            if (r.isRegex) {
                                try {
                                    var regex = new RegExp(r.pattern, flags);
                                    activeRules.push({ regex: regex, replacement: r.replacement || '' });
                                    detectPatterns.push('(?:' + r.pattern + ')');
                                } catch (regexError) {
                                    dbg('FILTER_RULE_ERROR', regexError.toString());
                                }
                            } else {
                                var escaped = r.pattern.replace(/[.*+?^${'$'}{}()|[\]\\]/g, '\\${'$'}&');
                                // Quy tắc thường chỉ khớp trọn từ (giống ContentSanitizer phía TTS):
                                // "hạc" không được khớp bên trong "thạch". \b của JS không hiểu chữ
                                // có dấu nên dùng lookaround với \p{L}/\p{M}/\p{N} và cờ 'u'.
                                escaped = escaped.replace(/[\s\u200B]+/g, '[\\s\\u200B]+');
                                var chars = Array.from(r.pattern);
                                var wordPattern = (isFilterWordChar(chars[0]) ? FILTER_WORD_START : '') +
                                    escaped +
                                    (isFilterWordChar(chars[chars.length - 1]) ? FILTER_WORD_END : '');
                                var regex;
                                try {
                                    regex = new RegExp(wordPattern, flags + 'u');
                                    detectPatterns.push('(?:' + wordPattern + ')');
                                } catch (wordRegexError) {
                                    // WebView quá cũ không hỗ trợ lookbehind/\p{...}: quay về khớp chuỗi như trước.
                                    dbg('FILTER_WORD_REGEX_ERR', wordRegexError.toString());
                                    regex = new RegExp(escaped, flags);
                                    detectPatterns.push('(?:' + escaped + ')');
                                }
                                activeRules.push({ regex: regex, replacement: r.replacement || '' });
                            }
                        }
                        if (activeRules.length === 0 && wholeRules.length === 0) return;
                        var detectRegex = null;
                        if (canDetect && detectPatterns.length > 0) {
                            try {
                                // Cờ 'u' để \p{...} của quy tắc thường có nghĩa. Regex người dùng nào
                                // không hợp lệ ở chế độ 'u' sẽ rơi vào catch và dùng cách test từng rule.
                                detectRegex = new RegExp(detectPatterns.join('|'), 'iu');
                            } catch (detectErr) {
                                dbg('FILTER_DETECT_REGEX_ERR', detectErr.toString());
                            }
                        }

                        if (root === document.body) originalChapterHtml = root.innerHTML;
                        var paragraphs = walkParagraphs(root, function(nodes, text) {
                            // So cả đoạn trên chữ gốc, trước mọi quy tắc thay thế khác.
                            if (replaceWholeParagraph(nodes, text, wholeRules)) return;
                            if (activeRules.length === 0 || (detectRegex && !detectRegex.test(text))) return;
                            filterParagraph(nodes, text, activeRules);
                        });
                        if (root === document.body) filteredTtsParagraphs = paragraphs;
                        root.normalize();
                    } catch(e) {
                        dbg('FILTER_ERROR', e ? e.toString() : 'Filter error');
                    }
                };

                if (document.readyState === 'loading') {
                    document.addEventListener('DOMContentLoaded', function() {
                        window.epubproApplyContentFilter();
                    });
                } else {
                    window.epubproApplyContentFilter();
                }
            })();
        """.trimIndent()
    }
}
