package com.epubpro.core.storage

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.whenever

/** Kiểm tra danh sách trang ebook và câu truy vấn Google. */
class EbookSiteStoreTest {
    private val prefs = InMemoryPreferences()
    private val context = mock<Context>().also { whenever(it.getSharedPreferences(any(), any())).thenReturn(prefs) }
    private val store = EbookSiteStore(context)

    /** Có trang mặc định; thêm không trùng, từ chối địa chỉ sai và không cho chèn toán tử tìm kiếm. */
    @Test
    fun addsValidHostsOnce() {
        assertTrue(store.contains("https://www.dtv-ebook.com.vn/a_1.html"))
        assertTrue(store.add("https://www.Sach.net/x"))
        assertTrue(store.add("sach.net"))
        assertFalse(store.add("khong hop le"))
        assertFalse(store.add("localhost"))
        assertEquals(listOf("dtv-ebook.com.vn", "sach.net"), store.hosts.value)
        assertEquals(store.hosts.value, EbookSiteStore(context).hosts.value)
    }

    /** Truy vấn giới hạn theo tên miền; không có trang hoặc từ khóa thì không tìm. */
    @Test
    fun buildsGoogleQuery() {
        assertEquals("đế bá ebook site:dtv-ebook.com.vn", store.googleQuery(" đế bá ebook "))
        store.add("sach.net")
        assertEquals("a (site:dtv-ebook.com.vn OR site:sach.net)", store.googleQuery("a"))
        assertNull(store.googleQuery(" "))
        store.hosts.value.forEach(store::remove)
        assertNull(store.googleQuery("a"))
        assertEquals(emptyList<String>(), EbookSiteStore(context).hosts.value)
    }
}
