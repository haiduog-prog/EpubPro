package com.epubpro.feature.reader

import com.epubpro.core.ai.AiErrorReason
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm tra câu báo lỗi của AI thuần Việt. */
class AiErrorMessagesTest {

    /** Mỗi lý do có câu riêng: dùng chung câu thì người đọc không biết phải sửa key, đợi hay thử lại. */
    @Test
    fun everyReasonHasItsOwnMessage() {
        val messages = AiErrorReason.entries.map { it.messageRes() }

        assertEquals(AiErrorReason.entries.size, messages.distinct().size)
    }
}
