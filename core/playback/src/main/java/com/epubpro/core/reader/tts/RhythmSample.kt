package com.epubpro.core.reader.tts

import com.epubpro.core.reader.filter.SpokenTextCleaner
import com.epubpro.domain.model.TtsChunk
import com.epubpro.domain.model.TtsSettings

/** Dựng đoạn truyện mẫu để nghe thử nhịp đọc, theo đúng quy tắc dùng khi nghe sách. */
internal object RhythmSample {

    /**
     * Chia đoạn mẫu thành các câu có giọng và nhịp.
     *
     * @param text Đoạn mẫu, mỗi dòng là một đoạn; dòng `***` là chỗ ngắt cảnh.
     * @param settings Cài đặt đọc cần thử.
     * @param firstId Mã của câu đầu, các câu sau tăng dần.
     * @return Các câu theo thứ tự đọc.
     */
    fun chunks(text: String, settings: TtsSettings, firstId: Int): List<TtsChunk> {
        val result = ArrayList<TtsChunk>()
        var previous = emptyList<String>()
        var crossesSceneBreak = false
        text.lines().filter { it.isNotBlank() }.forEachIndexed { paragraph, line ->
            if (SpeechRhythm.isSceneBreak(line)) {
                crossesSceneBreak = true
                return@forEachIndexed
            }
            val sentences = TtsSentenceSegmenter.segment(listOf(TtsChunk(paragraph, paragraph, line))).map { it.text }
            sentences.indices.forEach { index ->
                val delivery = SpeechRhythm.deliver(
                    settings.rhythm,
                    SpeechRhythm.Moment(sentences, index, previous, crossesSceneBreak)
                )
                result += TtsChunk(
                    id = firstId + result.size,
                    paragraphIndex = paragraph,
                    text = SpokenTextCleaner.clean(sentences[index]),
                    parts = SpeechPlanner.plan(sentences, index, previous, settings),
                    pauseBeforeMs = delivery.pauseBeforeMs,
                    speedFactor = delivery.speedFactor
                )
            }
            previous = sentences
            crossesSceneBreak = false
        }
        return result
    }
}
