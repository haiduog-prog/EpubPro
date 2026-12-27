package com.epubpro.core.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/** Kiểm thử cách đọc câu trả lời tóm tắt và lỗi HTTP của Gemini. */
class GeminiClientTest {
    private val client = GeminiClient()

    /**
     * Lấy lý do lỗi khi đọc một câu trả lời hỏng.
     *
     * @param response JSON trả về.
     * @return Lý do lỗi.
     */
    private fun failure(response: String): AiErrorReason =
        assertThrows(AiServiceException::class.java) { client.parseSummaryResponse(response) }.reason

    @Test
    fun `reads summary paragraphs without markdown or thoughts`() {
        val response = """{"candidates":[{"finishReason":"STOP","content":{"parts":[
            {"text":"nháp","thought":true},
            {"text":"## Tóm tắt\n\n**Lâm Phong** rời sơn môn."},{"text":"\n\nHắn tới bến đò."}]}}]}"""

        assertEquals(
            listOf("Tóm tắt", "Lâm Phong rời sơn môn.", "Hắn tới bến đò."),
            client.parseSummaryResponse(response)
        )
    }

    @Test
    fun `explains why there is no summary`() {
        assertEquals(AiErrorReason.CONTENT_BLOCKED, failure("""{"promptFeedback":{"blockReason":"SAFETY"}}"""))
        assertEquals(
            AiErrorReason.CONTENT_BLOCKED,
            failure("""{"candidates":[{"finishReason":"PROHIBITED_CONTENT"}]}""")
        )
        assertEquals(
            "bị cắt giữa chừng",
            AiErrorReason.INVALID_RESPONSE,
            failure("""{"candidates":[{"finishReason":"MAX_TOKENS","content":{"parts":[{"text":"Lâm"}]}}]}""")
        )
        assertEquals(AiErrorReason.INVALID_RESPONSE, failure("<html>"))
    }

    @Test
    fun `recognizes a wrong key behind http 400`() {
        val body = """{"error":{"message":"API key not valid. Please pass a valid API key."}}"""

        assertEquals(AiErrorReason.INVALID_API_KEY, client.mapHttpError(400, body).reason)
        assertEquals(AiErrorReason.INVALID_REQUEST, client.mapHttpError(400, "{}").reason)
    }
}
