package com.epubpro.domain.model

/**
 * Giọng đọc chính của một sách. Loại giọng, ngôn ngữ và mã giọng chỉ có nghĩa khi đi cùng nhau.
 *
 * @property isAiVoice `true` với giọng AI, `false` với giọng hệ thống.
 * @property language Ngôn ngữ đọc, `vi` hoặc `en`.
 * @property voiceId Mã giọng, `null` là giọng mặc định của máy.
 */
data class NarratorVoice(
    val isAiVoice: Boolean,
    val language: String,
    val voiceId: String?
)

/**
 * Các lựa chọn giọng đọc riêng của một sách. Chỉ giữ phần khác với cài đặt chung; phần để `null` theo cài đặt chung,
 * nên sau này đổi cài đặt chung thì sách vẫn đổi theo ở những phần đó.
 *
 * @property narrator Giọng đọc chính.
 * @property speed Tốc độ đọc.
 * @property pitch Cao độ của giọng hệ thống.
 * @property vieNeuPreset Mức chất lượng của giọng VieNeu Nano.
 * @property dialogueVoiceId Giọng lời thoại; chuỗi rỗng là chủ động tắt dù cài đặt chung đang bật.
 * @property femaleDialogueVoiceId Giọng lời thoại nữ; chuỗi rỗng là chủ động tắt.
 * @property readsWithEmotion Đọc có cảm xúc.
 * @property rhythm Nhịp đọc theo ngữ cảnh.
 */
data class BookVoiceProfile(
    val narrator: NarratorVoice? = null,
    val speed: Float? = null,
    val pitch: Float? = null,
    val vieNeuPreset: VieNeuQualityPreset? = null,
    val dialogueVoiceId: String? = null,
    val femaleDialogueVoiceId: String? = null,
    val readsWithEmotion: Boolean? = null,
    val rhythm: ReadingRhythm? = null
) {
    /**
     * Ghép lựa chọn riêng lên cài đặt chung.
     *
     * @param defaults Cài đặt giọng đọc chung của máy.
     * @return Cài đặt dùng để đọc sách này.
     */
    fun resolve(defaults: TtsSettings): TtsSettings {
        val merged = defaults.copy(
            isAiVoice = narrator?.isAiVoice ?: defaults.isAiVoice,
            language = narrator?.language ?: defaults.language,
            voiceId = if (narrator != null) narrator.voiceId else defaults.voiceId,
            speed = speed ?: defaults.speed,
            pitch = pitch ?: defaults.pitch,
            dialogueVoiceId = dialogueVoiceId ?: defaults.dialogueVoiceId,
            femaleDialogueVoiceId = femaleDialogueVoiceId ?: defaults.femaleDialogueVoiceId,
            readsWithEmotion = readsWithEmotion ?: defaults.readsWithEmotion,
            rhythm = rhythm ?: defaults.rhythm
        )
        return if (vieNeuPreset != null) merged.withVieNeuPreset(vieNeuPreset) else merged.normalizedForPlayback()
    }

    companion object {
        /**
         * Lập lựa chọn riêng từ cài đặt người dùng vừa chọn cho một sách.
         *
         * @param settings Cài đặt đầy đủ vừa chọn.
         * @param defaults Cài đặt chung của máy.
         * @return Các phần khác với cài đặt chung; có thể trống khi chọn y như cài đặt chung.
         */
        fun from(settings: TtsSettings, defaults: TtsSettings): BookVoiceProfile {
            val chosen = settings.normalizedForPlayback()
            val base = defaults.normalizedForPlayback()
            return BookVoiceProfile(
                narrator = chosen.narrator.takeIf { it != base.narrator },
                speed = chosen.speed.takeIf { it != base.speed },
                pitch = chosen.pitch.takeIf { it != base.pitch },
                vieNeuPreset = chosen.vieNeuPreset.takeIf { it != base.vieNeuPreset },
                dialogueVoiceId = chosen.dialogueVoiceId.orEmpty().takeIf { it != base.dialogueVoiceId.orEmpty() },
                femaleDialogueVoiceId = chosen.femaleDialogueVoiceId.orEmpty()
                    .takeIf { it != base.femaleDialogueVoiceId.orEmpty() },
                readsWithEmotion = chosen.readsWithEmotion.takeIf { it != base.readsWithEmotion },
                rhythm = chosen.rhythm.takeIf { it != base.rhythm }
            )
        }

        private val TtsSettings.narrator: NarratorVoice get() = NarratorVoice(isAiVoice, language, voiceId)
    }
}
