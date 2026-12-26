package com.epubpro.core.reader.tts

import com.epubpro.core.tts.ChunkGap
import com.epubpro.core.tts.PreparedChunk
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.model.TtsSpeechPart

/**
 * Một chunk con đã chuẩn hoá kèm giọng phải dùng để tổng hợp nó.
 *
 * @property chunk Chunk con đưa vào model.
 * @property voiceId Mã giọng của chunk con.
 */
internal class VoicedChunk(val chunk: PreparedChunk, val voiceId: String?)

/**
 * Tách câu thành các chunk con có giọng, dùng chung cho hai máy đọc VieNeu ở cả đường đọc và đường chuẩn bị trước.
 * Câu không có [TtsChunk.parts] được tách đúng một lần bằng giọng mặc định.
 *
 * @param defaultVoiceId Giọng đang chọn, dùng cho phần không có giọng riêng.
 * @param prepare Hàm tách và chuyển âm vị của runtime.
 * @return Các chunk con còn âm vị để đọc; chunk đầu của phần thứ hai trở đi nghỉ như giữa hai câu.
 */
internal suspend fun TtsChunk.toVoicedChunks(
    defaultVoiceId: String?,
    prepare: suspend (String) -> List<PreparedChunk>
): List<VoicedChunk> {
    val result = ArrayList<VoicedChunk>()
    for (part in parts.ifEmpty { listOf(TtsSpeechPart(text)) }) {
        val voiceId = part.voiceId ?: defaultVoiceId
        prepare(part.text).filter { it.phonemes.isNotBlank() }.forEachIndexed { index, prepared ->
            val startsNewPart = index == 0 && result.isNotEmpty() && prepared.gapBefore == ChunkGap.FIRST
            val adjusted = if (startsNewPart) prepared.copy(gapBefore = ChunkGap.SENTENCE) else prepared
            result += VoicedChunk(adjusted, voiceId)
        }
    }
    return result
}
