package com.epubpro.core.reader.tts

import com.epubpro.core.tts.TtsVoiceCatalog
import com.epubpro.domain.model.CharacterVoice
import com.epubpro.domain.model.TtsSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Kiểm tra bảng giọng nhân vật giữ trong bộ nhớ của service. */
class TtsVoiceCastTest {

    private val voice = TtsVoiceCatalog.vieNeuVoices.first().id
    private val settings = TtsSettings(isAiVoice = true, voiceId = voice)
    private val books = mapOf(
        "a" to MutableStateFlow(
            listOf(CharacterVoice("Lâm Phong", voiceId = voice), CharacterVoice("Tô Nhi", voiceId = "vieneu:da-xoa"))
        ),
        "b" to MutableStateFlow(emptyList())
    )

    @Test
    fun followsOnlyTheCurrentBookAndDropsUnknownVoices() = runBlocking {
        val scope = CoroutineScope(Job() + Dispatchers.Unconfined)
        val cast = TtsVoiceCast(scope) { books.getValue(it) }

        cast.watch("a").join()
        assertEquals(listOf("Lâm Phong"), cast.usableFor(settings).map { it.name })
        books.getValue("a").value = listOf(CharacterVoice("Vương Lâm", voiceId = voice))
        assertEquals(listOf("Vương Lâm"), cast.usableFor(settings).map { it.name })

        cast.watch("b").join()
        assertTrue(cast.usableFor(settings).isEmpty())
        books.getValue("a").value = listOf(CharacterVoice("Lâm Phong", voiceId = voice))
        assertTrue(cast.usableFor(settings).isEmpty())
        scope.cancel()
    }
}
