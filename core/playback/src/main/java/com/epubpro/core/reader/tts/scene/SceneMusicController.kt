package com.epubpro.core.reader.tts.scene

import com.epubpro.core.reader.filter.ContentSanitizer
import com.epubpro.core.reader.filter.WholeParagraphFilter
import com.epubpro.domain.model.ContentFilterPreferences
import com.epubpro.domain.model.SceneMood
import com.epubpro.domain.model.SceneMusicSettings
import com.epubpro.domain.model.TtsChunk
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Nối chương đang nghe, trạng thái giọng và cài đặt với [SceneMusicDirector] rồi ra lệnh cho trình phát. Khi nhạc
 * nền tắt thì không chấm cảnh và không tạo trình phát nào. Mọi lời gọi trên main thread như `TtsService`.
 *
 * @param scope Scope sống cùng service.
 * @param output Trình phát nhạc.
 * @param nowMs Đồng hồ đơn điệu.
 * @param markUnreadable Ghi lại file mở được hay không để màn cài đặt báo.
 * @param computeDispatcher Luồng chấm cảnh.
 */
internal class SceneMusicController(
    private val scope: CoroutineScope,
    private val output: SceneMusicOutput,
    private val nowMs: () -> Long,
    private val markUnreadable: (uri: String, unreadable: Boolean) -> Unit,
    private val computeDispatcher: CoroutineDispatcher = Dispatchers.Default
) {
    private val director = SceneMusicDirector()
    private var settings = SceneMusicSettings()
    private var voice: SceneVoice = SceneVoice.Stopped(fades = false)
    private var paragraphIndex = 0
    private var chunks: List<TtsChunk> = emptyList()
    private var filters: () -> ContentFilterPreferences = { ContentFilterPreferences() }

    /** Loại cảnh theo `paragraphIndex` của [chunks], `null` khi chưa chấm. */
    private var moods: Map<Int, SceneMood>? = null
    private var moodJob: Job? = null
    private var recheckJob: Job? = null

    /** File không mở được trong phiên này, không thử lại cho tới khi người dùng chọn lại. */
    private val unreadable = HashSet<String>()

    /**
     * Nhận các câu của chương mới.
     *
     * @param chapterChunks Các câu của chương, rỗng khi chưa tải xong.
     * @param filterPreferences Đọc quy tắc lọc; chỉ được gọi khi cần chấm cảnh.
     */
    fun onChapter(chapterChunks: List<TtsChunk>, filterPreferences: () -> ContentFilterPreferences) {
        chunks = chapterChunks
        filters = filterPreferences
        moodJob?.cancel()
        moodJob = null
        moods = null
        scoreChapter()
    }

    /**
     * Nhận cài đặt mới, áp dụng ngay.
     *
     * @param newSettings Cài đặt nhạc nền.
     */
    fun onSettings(newSettings: SceneMusicSettings) {
        settings = newSettings
        unreadable.retainAll(newSettings.tracks.values.filter { it.isUnreadable }.map { it.uri }.toSet())
        output.setVolume(newSettings.volumePercent)
        scoreChapter()
        apply()
    }

    /**
     * Nhận trạng thái giọng đọc.
     *
     * @param newVoice Trạng thái giọng.
     * @param newParagraphIndex Đoạn đang đọc.
     */
    fun onVoice(newVoice: SceneVoice, newParagraphIndex: Int) {
        voice = newVoice
        // Hết sách hoặc giọng lỗi cũng là hết phiên: lần nghe sau được thử lại file lỗi tạm thời.
        if (newVoice == SceneVoice.Stopped(fades = true)) unreadable.clear()
        paragraphIndex = newParagraphIndex
        apply()
    }

    /**
     * File đang phát không mở được: tắt nhạc dùng file đó trong phiên.
     *
     * @param uri Địa chỉ file.
     */
    fun onUnreadable(uri: String) {
        unreadable.add(uri)
        markUnreadable(uri, true)
        apply()
    }

    /**
     * File phát được, xóa đánh dấu lỗi cũ.
     *
     * @param uri Địa chỉ file.
     */
    fun onReadable(uri: String) = markUnreadable(uri, false)

    /** Phiên nghe đã đóng: phiên sau được thử lại file lỗi. */
    fun onSessionEnded() = unreadable.clear()

    /** Giải phóng khi service bị hủy; đang nhỏ dần thì để trình phát tắt nốt. */
    fun release() {
        moodJob?.cancel()
        recheckJob?.cancel()
        output.release()
    }

    /** Chấm cảnh cho chương hiện tại một lần, chỉ khi đang bật nhạc nền. */
    private fun scoreChapter() {
        val source = chunks
        if (!settings.isEnabled || source.isEmpty() || moods != null || moodJob != null) return
        val rules = filters().forDisplay()
        moodJob = scope.launch {
            moods = withContext(computeDispatcher) { score(source, rules) }
            moodJob = null
            apply()
        }
    }

    /**
     * Ghép chữ hiển thị theo đoạn rồi chấm cảnh.
     *
     * @param source Các câu của chương.
     * @param rules Quy tắc lọc chữ hiển thị.
     * @return Loại cảnh theo `paragraphIndex`.
     */
    private fun score(source: List<TtsChunk>, rules: ContentFilterPreferences): Map<Int, SceneMood> {
        val whole = WholeParagraphFilter(source, rules)
        val paragraphs = LinkedHashMap<Int, StringBuilder>()
        source.forEachIndexed { index, chunk ->
            val text = whole.textFor(index) ?: ContentSanitizer.sanitize(chunk.text, rules)
            paragraphs.getOrPut(chunk.paragraphIndex) { StringBuilder() }.append(text).append(' ')
        }
        val detected = SceneMoodDetector.detect(paragraphs.values.map { it.toString() })
        return paragraphs.keys.zip(detected).toMap()
    }

    /** Hỏi [director] rồi làm theo, và hẹn hỏi lại khi đang chờ tiếng đọc. */
    private fun apply() {
        val tracks = settings.tracks
            .filterValues { it.uri !in unreadable }
            .mapValues { it.value.uri }
        val command = director.decide(
            enabled = settings.isEnabled,
            voice = voice,
            scene = moods?.let { it[paragraphIndex] ?: SceneMood.CALM },
            tracks = tracks,
            nowMs = nowMs()
        )
        when (command) {
            is SceneMusicCommand.Play -> output.play(command.uri)
            SceneMusicCommand.FadeOut -> output.fadeOut()
            SceneMusicCommand.Cut -> output.cut()
            SceneMusicCommand.Hold -> Unit
        }
        recheckJob?.cancel()
        recheckJob = director.recheckAtMs?.let { at ->
            scope.launch {
                delay((at - nowMs()).coerceAtLeast(0L))
                recheckJob = null
                apply()
            }
        }
    }
}
