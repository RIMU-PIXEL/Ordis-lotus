package com.rimupixel.ordis.voice

import android.content.Context
import android.speech.tts.TextToSpeech
import android.util.Log
import com.rimupixel.ordis.OrdisText
import java.util.Locale

/**
 * Voz de Ordis con el TextToSpeech del sistema (sin clonar ninguna voz).
 * Español rioplatense si está instalado; si no, español de España o cualquier español.
 */
class VoiceOutput(context: Context) {

    private var ready = false
    private var pending: String? = null
    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        if (status == TextToSpeech.SUCCESS) {
            configure()
            ready = true
            pending?.let { speak(it) }
            pending = null
        } else {
            Log.w(TAG, "TTS no disponible (status=$status)")
        }
    }

    private fun configure() {
        val candidates = listOf(Locale("es", "AR"), Locale("es", "US"), Locale("es", "ES"), Locale("es"))
        val chosen = candidates.firstOrNull {
            runCatching { tts.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }.getOrDefault(false)
        }
        if (chosen != null) runCatching { tts.setLanguage(chosen) }
        tts.setPitch(1.15f)
        tts.setSpeechRate(1.05f)
    }

    /** Lee el texto (limpio de markdown, asteriscos y emojis). Corta lo que se estaba leyendo. */
    fun speak(raw: String) {
        val text = OrdisText.forSpeech(raw)
        if (text.isBlank()) return
        if (!ready) { pending = text; return }
        val max = runCatching { TextToSpeech.getMaxSpeechInputLength() }.getOrDefault(4000).coerceAtMost(3900)
        val chunks = chunk(text, max)
        chunks.forEachIndexed { i, c ->
            tts.speak(c, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "ordis-$i")
        }
    }

    fun stop() {
        pending = null
        if (ready) runCatching { tts.stop() }
    }

    fun shutdown() {
        stop()
        runCatching { tts.shutdown() }
        ready = false
    }

    private fun chunk(text: String, max: Int): List<String> {
        if (text.length <= max) return listOf(text)
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        for (sentence in text.split(Regex("(?<=[.!?\\n])\\s+"))) {
            if (sb.length + sentence.length + 1 > max && sb.isNotEmpty()) { out.add(sb.toString()); sb.clear() }
            if (sentence.length > max) sentence.chunked(max).forEach { out.add(it) } else sb.append(sentence).append(' ')
        }
        if (sb.isNotBlank()) out.add(sb.toString())
        return out
    }

    companion object { private const val TAG = "OrdisVoice" }
}
