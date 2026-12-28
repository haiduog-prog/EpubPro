package com.epubpro.domain.model

import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Công nghệ tổng hợp giọng đọc AI offline mà ứng dụng hỗ trợ.
 */
enum class AiTtsBackend {
    /** Bộ đọc Piper / VITS qua Sherpa-ONNX (tải lẻ từng giọng). */
    SHERPA_VITS,

    /** Bộ đọc VieNeu-TTS v3-Nano flow-matching + `sea-g2p` (gói dùng chung 11 giọng). */
    VIENEU_NANO,

    /** Bộ đọc VieNeu-TTS v3 Turbo tự hồi quy 48 kHz + codec MOSS (gói dùng chung, 25 giọng + giọng người dùng). */
    VIENEU_TURBO
}

/**
 * Các mức cấu hình tổng hợp chuẩn cho VieNeu-TTS v3-Nano.
 *
 * @property steps Số bước giải phương trình vi phân Euler.
 * @property cfg Hệ số Classifier-Free Guidance (`0f` bỏ qua pass unconditional).
 * @property sway Hệ số dịch lịch bước thời gian (`-1f` khuyên dùng cho 8 bước).
 */
enum class VieNeuQualityPreset(
    val steps: Int,
    val cfg: Float,
    val sway: Float
) {
    /** Mặc định tối ưu cho thiết bị flagship `arm64-v8a` (8 bước, giữ CFG 3.0). */
    FAST(steps = 8, cfg = 3.0f, sway = -1.0f),

    /** Ưu tiên chất lượng tối đa (16 bước, CFG 3.0, sway 0). */
    BALANCED(steps = 16, cfg = 3.0f, sway = 0.0f),

    /** Ưu tiên tốc độ phản hồi tối đa (8 bước, tắt CFG = 0). */
    TURBO(steps = 8, cfg = 0.0f, sway = -1.0f),

    /** Người dùng tự kéo các tham số chi tiết trong Cài đặt âm thanh. */
    CUSTOM(steps = 8, cfg = 3.0f, sway = -1.0f);

    companion object {
        private const val FLOAT_TOLERANCE = 1e-3f

        /**
         * Tìm preset khớp với bộ ba `(steps, cfg, sway)` hiện tại, hoặc trả về [CUSTOM] nếu không khớp.
         *
         * @param steps Số bước Euler hiện tại.
         * @param cfg Hệ số CFG hiện tại.
         * @param sway Hệ số Sway hiện tại.
         * @return Preset tương ứng hoặc [CUSTOM].
         */
        fun matchingPreset(steps: Int, cfg: Float, sway: Float): VieNeuQualityPreset =
            entries.firstOrNull { preset ->
                preset != CUSTOM &&
                    preset.steps == steps &&
                    abs(preset.cfg - cfg) <= FLOAT_TOLERANCE &&
                    abs(preset.sway - sway) <= FLOAT_TOLERANCE
            } ?: CUSTOM
    }
}

/**
 * Một câu hoặc một phần đoạn để đọc thành tiếng.
 *
 * @property id Số thứ tự trong chương.
 * @property paragraphIndex Chỉ số đoạn chứa câu, cùng cách đánh số với trang đọc.
 * @property text Nội dung cần đọc.
 * @property startFraction Phần của đoạn đứng trước câu này (`0f..1f`).
 * @property endFraction Phần của đoạn tính tới hết câu này; `0f..1f` nghĩa là câu chiếm cả đoạn.
 * @property parts Các phần của câu mang giọng hoặc thẻ cảm xúc riêng; rỗng thì đọc [text] như thường.
 *   Máy đọc không hỗ trợ nhiều giọng bỏ qua trường này và đọc [text].
 * @property pauseBeforeMs Khoảng lặng thêm trước câu, tính ở tốc độ 1.0; `0` là nối tiếp như thường.
 * @property speedFactor Hệ số nhân với tốc độ đang chọn; máy đọc không đổi được tốc độ từng câu thì bỏ qua.
 */
data class TtsChunk(
    val id: Int,
    val paragraphIndex: Int,
    val text: String,
    val startFraction: Float = 0f,
    val endFraction: Float = 1f,
    val parts: List<TtsSpeechPart> = emptyList(),
    val pauseBeforeMs: Int = 0,
    val speedFactor: Float = 1f
)

/** Mức thay đổi nhịp đọc theo ngữ cảnh: nghỉ khi chuyển cảnh, đổi người nói; nhanh chậm theo loại cảnh. */
enum class ReadingRhythm {
    /** Nghỉ đều giữa các câu. */
    OFF,

    /** Chỉ thêm khoảng nghỉ ngắn. */
    LIGHT,

    /** Khoảng nghỉ dài hơn và đổi tốc độ từng câu khi máy đọc làm được. */
    CLEAR
}

/**
 * Một phần của câu khi lời dẫn và lời thoại được đọc khác nhau.
 *
 * @property text Chữ để đọc, có thể mở đầu bằng thẻ cảm xúc như `[cười]`.
 * @property voiceId Giọng đọc riêng của phần này; `null` là giọng đang chọn.
 */
data class TtsSpeechPart(
    val text: String,
    val voiceId: String? = null
)

/**
 * Một nhân vật trong truyện và giọng đọc dành cho lời thoại của người đó, lưu riêng theo sách.
 *
 * @property name Tên chính của nhân vật, giữ nguyên chữ hoa thường như trong truyện.
 * @property aliases Các cách gọi khác của cùng người này.
 * @property voiceId Giọng đã gán; `null` là có trong danh sách nhưng chưa gán giọng.
 */
data class CharacterVoice(
    val name: String,
    val aliases: List<String> = emptyList(),
    val voiceId: String? = null
) {
    /** Tên chính và các cách gọi khác. */
    val allNames: List<String>
        get() = listOf(name) + aliases

    companion object {
        /**
         * Khóa để so hai tên: cùng chữ dù khác cách ghép dấu hay chữ hoa thường thì là một tên.
         *
         * @param name Tên cần so.
         * @return Tên đã chuẩn hóa NFC, bỏ khoảng trắng hai đầu và viết thường.
         */
        fun nameKey(name: String): String =
            Normalizer.normalize(name.trim(), Normalizer.Form.NFC).lowercase(Locale.ROOT)
    }
}

data class TtsVoice(
    val id: String,
    val name: String,
    val language: String,
    val isNetworkRequired: Boolean = false,
    val isDownloaded: Boolean = true,
    val aiBackend: AiTtsBackend? = null,
    val description: String? = null
)

data class TtsSettings(
    val isConfigured: Boolean = false,
    val isAiVoice: Boolean = false,
    val language: String = "vi",
    val voiceId: String? = null,
    val speed: Float = 1.0f,
    val pitch: Float = 1.0f,
    val vieNeuPreset: VieNeuQualityPreset = VieNeuQualityPreset.FAST,
    val vieNeuSteps: Int = DEFAULT_VIENEU_STEPS,
    val vieNeuCfg: Float = DEFAULT_VIENEU_CFG,
    val vieNeuSway: Float = DEFAULT_VIENEU_SWAY,
    val vieNeuThreads: Int = DEFAULT_VIENEU_THREADS,
    val dialogueVoiceId: String? = null,
    val femaleDialogueVoiceId: String? = null,
    val readsWithEmotion: Boolean = false,
    val rhythm: ReadingRhythm = ReadingRhythm.OFF
) {
    /**
     * Cho biết [voiceId] hiện tại có phải một giọng thuộc VieNeu-TTS v3-Nano hay không.
     */
    val isVieNeuVoiceSelected: Boolean
        get() = isAiVoice && isVieNeuVoiceId(voiceId)

    /**
     * Giọng lời thoại dùng được cùng giọng đang chọn. Lựa chọn thuộc loại giọng khác vẫn được lưu nhưng không áp dụng.
     *
     * @param id Mã giọng lời thoại cần xét.
     * @return [id] khi đang dùng giọng AI và hai giọng cùng loại VieNeu (Nano với Nano, Turbo với Turbo),
     *   ngược lại `null`.
     */
    fun playableDialogueVoice(id: String?): String? = id?.trim()?.takeIf {
        isAiVoice && (
            (isVieNeuVoiceId(voiceId) && isVieNeuVoiceId(it)) ||
                (isVieNeuTurboVoiceId(voiceId) && isVieNeuTurboVoiceId(it))
            )
    }

    /**
     * Cài đặt để đọc riêng một câu thoại, giữ nguyên tốc độ và các thông số khác.
     *
     * @param ids Các giọng theo thứ tự ưu tiên; giọng chưa chọn hoặc khác loại bị bỏ qua như khi nghe sách.
     * @return Bản sao dùng giọng đầu tiên đọc được, không có thì giữ giọng người dẫn.
     */
    fun withDialogueVoice(vararg ids: String?): TtsSettings =
        copy(voiceId = ids.firstNotNullOfOrNull(::playableDialogueVoice) ?: voiceId)

    /**
     * Trả về bản sao cài đặt đã áp dụng một [VieNeuQualityPreset] cụ thể.
     *
     * @param preset Mức cấu hình cần áp dụng.
     * @return [TtsSettings] mới với tham số `steps/cfg/sway` cập nhật theo [preset] (hoặc giữ nguyên nếu là [VieNeuQualityPreset.CUSTOM]).
     */
    fun withVieNeuPreset(preset: VieNeuQualityPreset): TtsSettings {
        val (steps, cfg, sway) = resolveVieNeuParamsForPreset(
            preset = preset,
            currentSteps = vieNeuSteps,
            currentCfg = vieNeuCfg,
            currentSway = vieNeuSway
        )
        return copy(
            vieNeuPreset = preset,
            vieNeuSteps = steps,
            vieNeuCfg = cfg,
            vieNeuSway = sway
        ).normalizedForPlayback()
    }

    companion object {
        const val VIENEU_VOICE_ID_PREFIX = "vieneu:"
        const val MIN_VIENEU_STEPS = 4
        const val MAX_VIENEU_STEPS = 24
        const val DEFAULT_VIENEU_STEPS = 8
        const val MIN_VIENEU_CFG = 0.0f
        const val MAX_VIENEU_CFG = 5.0f
        const val DEFAULT_VIENEU_CFG = 3.0f
        const val MIN_VIENEU_SWAY = -1.0f
        const val MAX_VIENEU_SWAY = 0.0f
        const val DEFAULT_VIENEU_SWAY = -1.0f
        const val DEFAULT_VIENEU_THREADS = 4

        /**
         * Kiểm tra một `voiceId` có mang tiền tố giọng VieNeu-TTS hay không.
         *
         * @param voiceId Mã giọng cần kiểm tra.
         * @return `true` nếu mã giọng bắt đầu bằng [VIENEU_VOICE_ID_PREFIX].
         */
        fun isVieNeuVoiceId(voiceId: String?): Boolean =
            voiceId?.trim()?.startsWith(VIENEU_VOICE_ID_PREFIX) == true

        /** Tiền tố mã giọng VieNeu-TTS v3 Turbo (không trùng [VIENEU_VOICE_ID_PREFIX] của Nano). */
        const val VIENEU_TURBO_VOICE_ID_PREFIX = "vieneu-turbo:"

        /**
         * Kiểm tra một `voiceId` có thuộc VieNeu-TTS v3 Turbo hay không.
         *
         * @param voiceId Mã giọng cần kiểm tra.
         * @return `true` nếu mã giọng bắt đầu bằng [VIENEU_TURBO_VOICE_ID_PREFIX].
         */
        fun isVieNeuTurboVoiceId(voiceId: String?): Boolean =
            voiceId?.trim()?.startsWith(VIENEU_TURBO_VOICE_ID_PREFIX) == true

        /**
         * Quy đổi một [VieNeuQualityPreset] sang bộ tham số `(steps, cfg, sway)`.
         *
         * @param preset Preset cần áp dụng.
         * @param currentSteps Số bước hiện tại nếu preset là [VieNeuQualityPreset.CUSTOM].
         * @param currentCfg Hệ số CFG hiện tại nếu preset là [VieNeuQualityPreset.CUSTOM].
         * @param currentSway Hệ số Sway hiện tại nếu preset là [VieNeuQualityPreset.CUSTOM].
         * @return Bộ ba `(steps, cfg, sway)`.
         */
        fun resolveVieNeuParamsForPreset(
            preset: VieNeuQualityPreset,
            currentSteps: Int = DEFAULT_VIENEU_STEPS,
            currentCfg: Float = DEFAULT_VIENEU_CFG,
            currentSway: Float = DEFAULT_VIENEU_SWAY
        ): Triple<Int, Float, Float> = if (preset == VieNeuQualityPreset.CUSTOM) {
            Triple(currentSteps, currentCfg, currentSway)
        } else {
            Triple(preset.steps, preset.cfg, preset.sway)
        }
    }
}

fun TtsSettings.normalizedForPlayback(): TtsSettings {
    val normalizedLanguage = if (isAiVoice) {
        "vi"
    } else {
        language.lowercase(Locale.ROOT).takeIf { it == "vi" || it == "en" } ?: "vi"
    }
    return copy(
        language = normalizedLanguage,
        voiceId = voiceId?.trim()?.takeIf { it.isNotEmpty() },
        speed = speed.coerceIn(0.5f, 2.0f),
        pitch = if (isAiVoice) 1.0f else pitch.coerceIn(0.5f, 1.5f),
        vieNeuSteps = vieNeuSteps.coerceIn(TtsSettings.MIN_VIENEU_STEPS, TtsSettings.MAX_VIENEU_STEPS),
        vieNeuCfg = vieNeuCfg.coerceIn(TtsSettings.MIN_VIENEU_CFG, TtsSettings.MAX_VIENEU_CFG),
        vieNeuSway = vieNeuSway.coerceIn(TtsSettings.MIN_VIENEU_SWAY, TtsSettings.MAX_VIENEU_SWAY),
        vieNeuThreads = if (vieNeuThreads <= 2) 2 else 4,
        dialogueVoiceId = dialogueVoiceId?.trim()?.takeIf { it.isNotEmpty() },
        femaleDialogueVoiceId = femaleDialogueVoiceId?.trim()?.takeIf { it.isNotEmpty() }
    )
}

sealed class TtsPlayerState {
    object Idle : TtsPlayerState()
    object Loading : TtsPlayerState()
    data class Preparing(
        val bookId: String = "",
        val chapterIndex: Int = 0,
        val currentChunkIndex: Int,
        val totalChunks: Int,
        val currentChunk: TtsChunk
    ) : TtsPlayerState()
    data class Playing(
        val bookId: String = "",
        val chapterIndex: Int = 0,
        val currentChunkIndex: Int,
        val totalChunks: Int,
        val currentChunk: TtsChunk,
        val progressMs: Long = 0L,
        val totalMs: Long = 0L
    ) : TtsPlayerState()
    data class Paused(
        val bookId: String = "",
        val chapterIndex: Int = 0,
        val currentChunkIndex: Int,
        val totalChunks: Int,
        val currentChunk: TtsChunk
    ) : TtsPlayerState()
    data class Completed(
        val bookId: String = "",
        val chapterIndex: Int = 0
    ) : TtsPlayerState()

    /**
     * Phiên nghe phải dừng vì lỗi.
     *
     * @property message Lý do để hiện cho người dùng.
     * @property bookId Sách đang nghe lúc lỗi, để màn đọc của sách khác không báo nhầm; rỗng khi không rõ.
     */
    data class Error(val message: String, val bookId: String = "") : TtsPlayerState()
}

/**
 * Bỏ vị trí phát, phần dịch vụ đọc cập nhật mỗi giây. Màn hình giữ trạng thái này thì chỉ vẽ lại khi sang câu khác
 * hoặc khi phát và tạm dừng; nơi cần đồng hồ thì hỏi thẳng dịch vụ đọc.
 *
 * @receiver Trạng thái nhận từ dịch vụ đọc.
 * @return Trạng thái giống hệt nhưng không kèm vị trí phát.
 */
fun TtsPlayerState.withoutClock(): TtsPlayerState =
    if (this is TtsPlayerState.Playing) copy(progressMs = 0L, totalMs = 0L) else this

/**
 * Lựa chọn hẹn giờ tắt.
 *
 * @property minutes Số phút nghe trước khi dừng; 0 khi lựa chọn không tính theo phút.
 */
enum class SleepTimerOption(val minutes: Int) {
    OFF(0),
    MIN_15(15),
    MIN_30(30),
    MIN_45(45),
    MIN_60(60),

    /** Dừng khi đọc xong một số chương, tính cả chương đang nghe. */
    END_OF_CHAPTER(0)
}

/**
 * Hẹn giờ đang chạy.
 *
 * @property option Lựa chọn hiện tại.
 * @property remainingSeconds Số giây còn lại, chỉ có nghĩa với lựa chọn tính theo phút.
 * @property isFinishingSentence `true` khi đã hết giờ và chỉ còn đọc nốt câu dở.
 * @property remainingChapters Số chương còn được nghe tính cả chương hiện tại, chỉ có nghĩa với
 *   [SleepTimerOption.END_OF_CHAPTER].
 */
data class SleepTimerState(
    val option: SleepTimerOption = SleepTimerOption.OFF,
    val remainingSeconds: Int = 0,
    val isFinishingSentence: Boolean = false,
    val remainingChapters: Int = 0
) {
    companion object {
        /** Số chương nhiều nhất hẹn được trong một lần. */
        const val MAX_CHAPTERS = 99
    }
}
