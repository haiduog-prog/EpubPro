package com.epubpro.core.reader.style

import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.epubpro.core.reader.filter.EpubHtmlSanitizer
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.ContentFilterRule
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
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

    /**
     * Nạp HTML mẫu đã làm sạch cùng script Reader, rồi lấy văn bản và vị trí tô sáng sau khi tải.
     *
     * @param html Nội dung chương dùng trong kiểm thử.
     * @param preferences Quy tắc cần áp dụng.
     * @param highlight Chỉ số đoạn gốc do TTS gửi đến.
     * @return Văn bản các đoạn, nội dung thẻ in đậm cuối và vị trí đoạn đang tô sáng.
     */
    private fun render(html: String, preferences: ContentFilterPreferences, highlight: Int): JSONArray {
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
                                var paragraphs = Array.from(document.querySelectorAll('p'));
                                return paragraphs.map(p => p.textContent).concat(
                                    document.querySelector('p:nth-of-type(3) b').textContent,
                                    paragraphs.indexOf(document.querySelector('.tts-active-paragraph'))
                                );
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
}
