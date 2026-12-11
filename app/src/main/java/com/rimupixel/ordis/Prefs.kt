package com.rimupixel.ordis

import android.content.Context

/** Preferencias locales. La API key vive sólo en el teléfono (SharedPreferences privadas). */
object Prefs {
    private const val FILE = "ordis_prefs"
    private const val KEY_API = "gemini_api_key"
    private const val KEY_MODEL = "gemini_model"
    private const val KEY_VOICE = "voice_enabled"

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

    /** Sólo guarda nombres de modelo válidos (ej. gemini-flash-latest); cualquier otra cosa queda vacía. */
    private fun cleanModel(value: String): String {
        val m = value.trim().lowercase().removePrefix("models/")
        return if (Regex("^gemini[a-z0-9.\\-]*$").matches(m)) m else ""
    }
}
