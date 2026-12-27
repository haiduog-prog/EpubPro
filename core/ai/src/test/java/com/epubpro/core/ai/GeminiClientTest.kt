package com.epubpro.core.ai

import com.epubpro.domain.model.StoryAnswerPart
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
    fun `answer parts without a real source are dropped`() {
        val answer = """{\"parts\":[{\"text\":\"Tô Vũ giữ cổng.\",\"sources\":[\"S2\",\"S9\"]},
            {\"text\":\"Nàng là gián điệp.\",\"sources\":[\"S9\"]},{\"text\":\"Đoán.\",\"sources\":[]}]}"""
            .replace("\n", " ")
        val response = """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"$answer"}]}}]}"""

        val parts = client.parseAnswerResponse(response)

        assertEquals(3, parts.size)
        assertEquals(listOf(StoryAnswerPart("Tô Vũ giữ cổng.", listOf("S2"))), keepSourced(parts, setOf("S1", "S2")))
    }

    @Test
    fun `a broken answer is an error, an empty one is not`() {
        val empty = """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"{\"parts\":[]}"}]}}]}"""
        val broken = """{"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":"xin chào"}]}}]}"""

        assertEquals(0, client.parseAnswerResponse(empty).size)
        assertEquals(
            AiErrorReason.INVALID_RESPONSE,
            assertThrows(AiServiceException::class.java) { client.parseAnswerResponse(broken) }.reason
        )
    }

    @Test
    fun `recognizes a wrong key behind http 400`() {
        val body = """{"error":{"message":"API key not valid. Please pass a valid API key."}}"""

        assertEquals(AiErrorReason.INVALID_API_KEY, client.mapHttpError(400, body).reason)
        assertEquals(AiErrorReason.INVALID_REQUEST, client.mapHttpError(400, "{}").reason)
    }
}
