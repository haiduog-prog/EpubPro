package com.epubpro.core.reader.filter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Kiểm thử câu mẫu chỉ dùng với đúng từ đã tìm. */
class FoundSampleTest {
    @Test
    fun sampleDisappearsAsSoonAsTheWordChanges() {
        val found = FoundSample("Liora", "Anh gọi Liora.")
        assertEquals("Anh gọi Liora.", found.sampleFor("Liora"))
        assertNull(found.sampleFor("Lior"))
        assertNull(FoundSample<String>("Liora", null).sampleFor("Liora"))
    }
}
