package com.rimupixel.ordis

import android.content.Context

/** Preferencias locales. La API key vive sólo en el teléfono (SharedPreferences privadas). */
object Prefs {
    private const val FILE = "ordis_prefs"
    private const val KEY_API = "gemini_api_key"
    private const val KEY_MODEL = "gemini_model"
    private const val KEY_VOICE = "voice_enabled"
    private const val KEY_VOICE_NAME = "tts_voice_name"
    private const val KEY_RATE = "tts_rate"
    private const val KEY_PITCH = "tts_pitch"

    const val RATE_DEFAULT = 1.0f
    const val PITCH_DEFAULT = 1.0f
    const val TTS_MIN = 0.7f
    const val TTS_MAX = 1.5f

    fun apiKey(ctx: Context): String =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_API, "")?.trim().orEmpty()

    fun setApiKey(ctx: Context, value: String) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_API, value.trim()).apply()
    }

    fun model(ctx: Context): String =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_MODEL, "")?.trim().orEmpty()

    fun setModel(ctx: Context, value: String) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_MODEL, cleanModel(value)).apply()
    }

    /** Voz de Ordis (TTS) activada; por defecto sí. */
    fun voiceEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_VOICE, true)

    fun setVoiceEnabled(ctx: Context, value: Boolean) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY_VOICE, value).apply()
    }

    /** Nombre de la voz TTS elegida ("" = automática). */
    fun voiceName(ctx: Context): String =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_VOICE_NAME, "").orEmpty()

    fun setVoiceName(ctx: Context, value: String) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_VOICE_NAME, value).apply()
    }

    fun speechRate(ctx: Context): Float =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getFloat(KEY_RATE, RATE_DEFAULT).coerceIn(TTS_MIN, TTS_MAX)

    fun setSpeechRate(ctx: Context, value: Float) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putFloat(KEY_RATE, value.coerceIn(TTS_MIN, TTS_MAX)).apply()
    }

    fun pitch(ctx: Context): Float =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getFloat(KEY_PITCH, PITCH_DEFAULT).coerceIn(TTS_MIN, TTS_MAX)

    fun setPitch(ctx: Context, value: Float) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putFloat(KEY_PITCH, value.coerceIn(TTS_MIN, TTS_MAX)).apply()
    }

    /** Sólo guarda nombres de modelo válidos (ej. gemini-flash-latest); cualquier otra cosa queda vacía. */
    private fun cleanModel(value: String): String {
        val m = value.trim().lowercase().removePrefix("models/")
        return if (Regex("^gemini[a-z0-9.\\-]*$").matches(m)) m else ""
    }
}
