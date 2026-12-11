package com.rimupixel.ordis.voice

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log

/**
 * Reconocimiento de voz con el SpeechRecognizer del sistema (gratis).
 * Crear y usar SIEMPRE en el hilo principal.
 */
class VoiceInput(
    private val context: Context,
    private val onPartial: (String) -> Unit,
    private val onFinal: (String) -> Unit,
    private val onError: (String?) -> Unit,
    private val onStateChange: (Boolean) -> Unit,
) {
    private var recognizer: SpeechRecognizer? = null
    private var language = LANG_PRIMARY
    var isListening = false
        private set

    fun isAvailable(): Boolean = SpeechRecognizer.isRecognitionAvailable(context)

    fun start() {
        if (isListening) return
        val r = recognizer ?: SpeechRecognizer.createSpeechRecognizer(context).also {
            it.setRecognitionListener(listener)
            recognizer = it
        }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        }
        try {
            r.startListening(intent)
            setListening(true)
        } catch (e: Exception) {
            Log.w(TAG, "startListening falló", e)
            destroyRecognizer()
            setListening(false)
            onError("No se pudo iniciar el micrófono.")
        }
    }

    /** Termina de escuchar: el reconocedor entrega el resultado final (onFinal). */
    fun stop() {
        if (!isListening) return
        runCatching { recognizer?.stopListening() }
    }

    fun cancel() {
        runCatching { recognizer?.cancel() }
        setListening(false)
    }

    fun release() {
        cancel()
        destroyRecognizer()
    }

    private fun destroyRecognizer() {
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    private fun setListening(v: Boolean) {
        if (isListening == v) return
        isListening = v
        onStateChange(v)
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {}
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onEvent(eventType: Int, params: Bundle?) {}

        override fun onPartialResults(partialResults: Bundle?) {
            val t = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (!t.isNullOrBlank()) onPartial(t)
        }

        override fun onResults(results: Bundle?) {
            setListening(false)
            val t = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
            onFinal(t)
        }

        override fun onError(error: Int) {
            setListening(false)
            // es-AR no soportado por el servicio: reintentamos con es-ES.
            if ((error == ERROR_LANGUAGE_NOT_SUPPORTED || error == ERROR_LANGUAGE_UNAVAILABLE) && language != LANG_FALLBACK) {
                language = LANG_FALLBACK
                start()
                return
            }
            if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY || error == SpeechRecognizer.ERROR_CLIENT) {
                destroyRecognizer()
            }
            onError(
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "No te escuché bien, Operador."
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Falta el permiso de micrófono. Dalo en la app Ordis."
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                        "El reconocimiento de voz necesita internet."
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "El micrófono está ocupado, probá de nuevo."
                    SpeechRecognizer.ERROR_CLIENT -> null // suele venir de cancelar; no molestamos
                    else -> "Error de reconocimiento de voz ($error)."
                }
            )
        }
    }

    companion object {
        private const val TAG = "OrdisMic"
        const val LANG_PRIMARY = "es-AR"
        const val LANG_FALLBACK = "es-ES"
        // Constantes de API 31+, definidas acá para compilar sin depender del nivel.
        private const val ERROR_LANGUAGE_NOT_SUPPORTED = 12
        private const val ERROR_LANGUAGE_UNAVAILABLE = 13
    }
}
