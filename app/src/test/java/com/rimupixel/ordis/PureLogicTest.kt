package com.rimupixel.ordis

import com.rimupixel.ordis.brain.GeminiClient
import com.rimupixel.ordis.voice.Pronunciation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests rápidos (JVM, sin emulador) de la lógica pura: regex y normalización. */
class PureLogicTest {

    @Test fun speechFix_ordis() {
        assertEquals("mira Ordis", SpeechFix.apply("mira gordis"))
        assertEquals("mira Ordis", SpeechFix.apply("mira ortis"))
    }

    @Test fun speechFix_lotusYBuild() {
        assertEquals("mirá Lotus", SpeechFix.apply("mirá lotos"))
        assertEquals("una build", SpeechFix.apply("una will"))
        assertEquals("sistema Tau", SpeechFix.apply("sistema tao"))
    }

    @Test fun sanitize_modelo() {
        assertEquals("gemini-flash-latest", GeminiClient.sanitize("models/Gemini-Flash-Latest"))
        assertEquals(GeminiClient.DEFAULT_MODEL, GeminiClient.sanitize(""))
        assertEquals(GeminiClient.DEFAULT_MODEL, GeminiClient.sanitize("algo raro!"))
    }

    @Test fun pronunciacion_diccionario() {
        for (k in listOf("Tenno", "Lotus", "Grineer", "Kuva", "Orokin")) {
            val v = Pronunciation.DICTIONARY.getValue(k)
            assertEquals(v, Pronunciation.forTts("hola $k").removePrefix("hola "))
        }
    }

    @Test fun pronunciacion_tartamudeo() {
        assertEquals("sistemas", Pronunciation.forTts("S-sssiistemas").lowercase())
    }

    @Test fun pronunciacion_porciento() {
        assertTrue(Pronunciation.forTts("30%").contains("por ciento"))
    }
}
