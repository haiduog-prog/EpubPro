package com.epubpro.core.reader.style

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.epubpro.core.reader.filter.EpubHtmlSanitizer
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.text.Normalizer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Chạy mã lọc của Reader trên DOM thực, gồm cả bước tách nút của WebView Android. */
@RunWith(AndroidJUnit4::class)
class ContentFilterWebViewTest {

    /** Xóa dòng nguồn có liên kết, giữ thẻ xung quanh và chỉ số đoạn gốc để TTS tô sáng. */
    @Test
    fun filtersInlineSourcesWithoutShiftingSpeechHighlights() {
        val prefs = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf(
                ContentFilterRule(pattern = "Nguồn: http://truyenfull.xyz"),
                ContentFilterRule(pattern = "Nguồn: read.st"),
                ContentFilterRule(pattern = "tu sĩ", replacement = "pháp $1"),
                ContentFilterRule(pattern = "𠀀", replacement = "X"),
                ContentFilterRule(pattern = "hạc", replacement = "sếu")
            )
        )
        val result = render(
            """
            <p><b>Nguồn:</b>&nbsp;<a>http://truyenfull.xyz</a></p>
            <p>Nguồn: <i>READ.ST</i></p>
            <p>Vị <em>tu</em> sĩ gặp <b>hạc</b> và t<i>hạc</i>h.</p>
            <p>Nguồn: readXst 𠀀b 𠀀</p>
            """.trimIndent(),
            prefs,
            highlight = 2
        )

        assertEquals("", result.getString(0).trim())
        assertEquals("", result.getString(1).trim())
        assertEquals("Vị pháp $1 gặp sếu và thạch.", result.getString(2))
        assertEquals("Nguồn: readXst 𠀀b X", result.getString(3))
        assertEquals("sếu", result.getString(4))
        assertEquals(2, result.getInt(5))
    }

    /** Vị trí chữ bôi đen phải tính thẻ br là một khoảng trắng như TtsTextParser, không thì lộ chữ chưa đọc. */
    @Test
    fun selectionFractionCountsLineBreaksLikeTheSpeechParser() {
        val result = render(
            "<p>một</p><p>hai</p><p>ab cd<br/>Klein<br/><br/>x<br/>y<br/>z<b></b></p>",
            ContentFilterPreferences(isFilterEnabled = false),
            highlight = 0,
            read = """
                var last = document.querySelectorAll('p')[2];
                getSelection().selectAllChildren(last);
                getSelection().setBaseAndExtent(last.childNodes[2], 0, last.childNodes[2], 5);
                return [window.epubproDescribeSelection()];
            """
        )
        val selection = JSONObject(result.getString(0))

        assertEquals(2, selection.getInt("startParagraph"))
        // "ab cd Klein x y z": 17 ký tự, 6 ký tự đứng trước Klein.
        assertEquals(6.0 / 17, selection.getDouble("startFraction"), 0.0001)
    }

    /** Cùng bộ câu với `WholeParagraphFilterTest` phía giọng đọc, sửa bên này thì sửa cả bên kia. */
    @Test
    fun filtersWholeParagraphsLikeTheSpeechSide() {
        val junk = "Mời các bạn ghé nhóm. Nhớ đề cử nhé! Cảm ơn."
        val longJunk = "Truyện đăng ở trang mẫu, mời bạn đọc ghé thăm. ".repeat(9).trim()
        val unbroken = "x".repeat(600)
        val prefs = ContentFilterPreferences(
            isFilterEnabled = true,
            rules = listOf("Cảm ơn", junk, longJunk, unbroken, "Hết.Còn nữa")
                .map { ContentFilterRule(pattern = it, isWholeParagraph = true) } +
                ContentFilterRule(pattern = """Chương \d+ đã hết\.""", isRegex = true, isWholeParagraph = true) +
                ContentFilterRule(pattern = "AI", replacement = "ây ai", isCaseSensitive = true)
        )
        val paragraphs = listOf(
            "Cảm ơn",
            "Cảm ơn ngươi đã tới.",
            "Hắn đứng dậy. Cảm ơn.",
            junk,
            "Mời&nbsp;các bạn ghé&#160;nhóm.  Nhớ đề cử nhé! Cảm ơn.",
            Normalizer.normalize("Cảm ơn", Normalizer.Form.NFD),
            "Mời các bạn ghé nhóm.<br/>Nhớ đề cử nhé!<br/>Cảm ơn.",
            longJunk,
            "$longJunk Hắn đọc xong.",
            unbroken,
            "Hết.Còn nữa",
            "CHƯƠNG 12 đã hết.",
            "Chương mười đã hết.",
            "AI và ai"
        )

        val result = render(
            paragraphs.joinToString("") { "<p>$it</p>" },
            prefs,
            highlight = 1,
            read = """
                var all = Array.from(document.querySelectorAll('p'));
                return all.map(p => p.textContent).concat(
                    all.indexOf(document.querySelector('.tts-active-paragraph')));
            """
        )

        val removed = setOf(0, 3, 4, 5, 6, 7, 9, 10, 11)
        val expected = paragraphs.mapIndexed { index, text ->
            when {
                index in removed -> ""
                index == paragraphs.lastIndex -> "ây ai và ai"
                else -> text
            }
        }
        assertEquals(expected, List(paragraphs.size) { result.getString(it) })
        assertEquals(1, result.getInt(paragraphs.size))
    }

    /** Đoạn bị xóa hết chữ nhưng còn thẻ br không được để lại khoảng trống; đoạn có ảnh thì ảnh vẫn hiện. */
    @Test
    fun removedParagraphsLeaveNoGap() {
        val result = render(
            "<p>một</p><p><b>Cảm ơn</b><br/></p><p>Cảm ơn<img src=\"a.png\"/></p>",
            ContentFilterPreferences(
                isFilterEnabled = true,
                rules = listOf(ContentFilterRule(pattern = "Cảm ơn", isWholeParagraph = true))
            ),
            highlight = 0,
            read = "return Array.from(document.querySelectorAll('p')).map(p => p.getClientRects().length > 0);"
        )

        assertEquals(listOf(true, false, true), List(3) { result.getBoolean(it) })
    }

    /** Bản xem trước chương kề nằm ngoài trang cũng phải ẩn cả đoạn, không chỉ thẻ in đậm bên trong. */
    @Test
    fun removedParagraphLeavesNoGapInDetachedPreview() {
        val result = render(
            "<p>một</p>",
            ContentFilterPreferences(
                isFilterEnabled = true,
                rules = listOf(ContentFilterRule(pattern = "Cảm ơn", isWholeParagraph = true))
            ),
            highlight = 0,
            read = "var page = new DOMParser().parseFromString('<p><b>Cảm ơn</b></p><p>hai</p>', 'text/html');" +
                "window.epubproApplyContentFilter(page.body);" +
                "return Array.from(page.querySelectorAll('p')).map(p => p.style.display === 'none');"
        )

        assertEquals(listOf(true, false), List(2) { result.getBoolean(it) })
    }

    /**
     * Nạp HTML mẫu đã làm sạch cùng script Reader, rồi lấy văn bản và vị trí tô sáng sau khi tải.
     *
     * @param html Nội dung chương dùng trong kiểm thử.
     * @param preferences Quy tắc cần áp dụng.
     * @param highlight Chỉ số đoạn gốc do TTS gửi đến.
     * @param read Thân hàm JavaScript trả mảng cần kiểm tra.
     * @return Mảng do [read] trả về; mặc định là văn bản các đoạn, nội dung thẻ in đậm cuối và vị trí đoạn đang tô sáng.
     */
    private fun render(
        html: String,
        preferences: ContentFilterPreferences,
        highlight: Int,
        read: String = READ_PARAGRAPHS
    ): JSONArray {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val ready = CountDownLatch(1)
        val script = CssInjector.generateJsBridgeScript(false, filterPreferences = preferences)
        val page = EpubHtmlSanitizer.sanitize(html).rawHtml
            .replace("</head>", "<script>$script</script></head>")
        lateinit var webView: WebView
        var result: String? = null
        try {
            instrumentation.runOnMainSync {
                webView = WebView(instrumentation.targetContext)
                webView.settings.javaScriptEnabled = true
                webView.webViewClient = object : WebViewClient() {
                    /**
                     * Đọc DOM sau khi sự kiện DOMContentLoaded đã kích hoạt bộ lọc.
                     *
                     * @param view WebView đang hiển thị chương mẫu.
                     * @param url Địa chỉ của tài liệu kiểm thử.
                     */
                    override fun onPageFinished(view: WebView, url: String?) {
                        view.evaluateJavascript(
                            """
                            (function() {
                                window.epubproHighlightTtsParagraph($highlight);
                                $read
                            })();
                            """.trimIndent()
                        ) {
                            result = it
                            ready.countDown()
                        }
                    }
                }
                webView.loadDataWithBaseURL(null, page, "text/html", "utf-8", null)
            }
            assertTrue(ready.await(15, TimeUnit.SECONDS))
            return JSONArray(result)
        } finally {
            instrumentation.runOnMainSync { webView.destroy() }
        }
    }

    private companion object {
        /** Đọc văn bản các đoạn, thẻ in đậm của đoạn thứ ba và vị trí đoạn đang tô sáng. */
        const val READ_PARAGRAPHS = """
            var paragraphs = Array.from(document.querySelectorAll('p'));
            return paragraphs.map(p => p.textContent).concat(
                document.querySelector('p:nth-of-type(3) b').textContent,
                paragraphs.indexOf(document.querySelector('.tts-active-paragraph'))
            );
        """
    }
}
