package com.epubpro.feature.reader.cast

import com.epubpro.domain.model.CharacterVoice
import org.junit.Assert.assertEquals
import org.junit.Test

/** Kiểm tra các phép sửa trên bảng nhân vật. */
class CastEditorTest {

    @Test
    fun `rows list assigned people, then saved, then suggestions`() {
        val cast = listOf(CharacterVoice("Tô Nhi"), CharacterVoice("Lâm Phong", listOf("Phong ca"), "vieneu:a"))
        val suggestions = listOf(NameCandidate("Phong Ca", 2, 3), NameCandidate("Klein", 1, 1), NameCandidate("Y", 1, 1))

        val rows = CastEditor.rows(cast, suggestions, hidden = setOf("y"))

        assertEquals(listOf("Lâm Phong", "Tô Nhi", "Klein"), rows.map { it.person.name })
        assertEquals(2, rows.first().speechCount)
    }

    @Test
    fun `merge, split, assign, add and remove`() {
        var cast = CastEditor.assignVoice(emptyList(), "Chu Minh Thụy", "vieneu:a")
        cast = CastEditor.merge(cast, "Chu Minh Thụy", "Klein")
        assertEquals(listOf(CharacterVoice("Klein", listOf("Chu Minh Thụy"), "vieneu:a")), cast)

        cast = CastEditor.split(cast, "Chu Minh Thụy")
        assertEquals(listOf(CharacterVoice("Klein", voiceId = "vieneu:a"), CharacterVoice("Chu Minh Thụy")), cast)

        cast = CastEditor.add(CastEditor.add(cast, "  Tô   Nhi "), "tô nhi")
        assertEquals(listOf("Klein", "Chu Minh Thụy", "Tô Nhi"), cast.map { it.name })
        assertEquals(cast, CastEditor.merge(cast, "Klein", "klein"))
        assertEquals(listOf("Klein", "Tô Nhi"), CastEditor.remove(cast, "Chu Minh Thụy").map { it.name })
    }
}
