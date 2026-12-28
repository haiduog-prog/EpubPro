package com.epubpro.core.reader.tts

import com.epubpro.core.tts.TtsVoiceCatalog
import com.epubpro.domain.model.CharacterVoice
import com.epubpro.domain.model.TtsSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Giữ bảng giọng nhân vật của sách đang nghe trong bộ nhớ, để phần chia câu trên main thread không phải đọc file.
 * Chỉ gọi trên một luồng (main thread của service).
 *
 * @param scope Vòng đời theo dõi.
 * @param observe Theo dõi bảng nhân vật của một sách: giá trị hiện tại rồi mỗi lần đổi.
 */
class TtsVoiceCast(
    private val scope: CoroutineScope,
    private val observe: (String) -> Flow<List<CharacterVoice>>
) {
    private var bookId: String? = null
    private var job: Job? = null
    private var loaded: Job = Job().apply { complete() }
    private var cast: List<CharacterVoice> = emptyList()
    private var usableSource: List<CharacterVoice>? = null
    private var usableVoiceKey: Pair<Boolean, String?>? = null
    private var usable: List<CharacterVoice> = emptyList()

    /**
     * Chuyển sang theo dõi bảng của một sách; đang theo dõi đúng sách đó thì giữ nguyên.
     *
     * @param id ID sách.
     * @return Việc nạp lần đầu, chờ trước khi đọc câu đầu tiên.
     */
    fun watch(id: String): Job {
        if (id == bookId) return loaded
        clear()
        bookId = id
        val first = Job()
        loaded = first
        job = scope.launch {
            observe(id).collect {
                cast = it
                first.complete()
            }
        }.also { it.invokeOnCompletion { first.complete() } }
        return first
    }

    /** Bỏ bảng đang giữ và ngừng theo dõi. */
    fun clear() {
        job?.cancel()
        job = null
        bookId = null
        cast = emptyList()
    }

    /**
     * Các nhân vật có giọng đọc được với cài đặt hiện tại: cùng loại VieNeu với giọng đang chọn và còn trong danh sách
     * giọng của máy đọc. Kết quả được nhớ tới khi bảng hoặc giọng đang chọn đổi.
     *
     * @param settings Cài đặt đọc đang dùng.
     * @return Những nhân vật dùng được.
     */
    fun usableFor(settings: TtsSettings): List<CharacterVoice> {
        val key = settings.isAiVoice to settings.voiceId
        if (usableSource !== cast || usableVoiceKey != key) {
            usableSource = cast
            usableVoiceKey = key
            usable = usableOf(cast, settings)
        }
        return usable
    }

    companion object {
        /**
         * Lọc các nhân vật có giọng đọc được với một cài đặt.
         *
         * @param cast Bảng nhân vật của sách.
         * @param settings Cài đặt đọc.
         * @return Những nhân vật dùng được.
         */
        fun usableOf(cast: List<CharacterVoice>, settings: TtsSettings): List<CharacterVoice> = cast.filter {
            val voice = settings.playableDialogueVoice(it.voiceId)
            voice != null && voice in KNOWN_VOICE_IDS
        }

        private val KNOWN_VOICE_IDS: Set<String> by lazy {
            (TtsVoiceCatalog.vieNeuVoices.map { it.id } + TtsVoiceCatalog.vieNeuTurboVoices.map { it.id }).toSet()
        }
    }
}
