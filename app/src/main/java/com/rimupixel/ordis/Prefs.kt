package com.rimupixel.ordis

import android.content.Context
import com.rimupixel.ordis.brain.GeminiClient

/** Preferencias locales. La API key vive sólo en el teléfono (SharedPreferences privadas). */
object Prefs {
    private const val FILE = "ordis_prefs"
    private const val KEY_API = "gemini_api_key"
    private const val KEY_MODEL = "gemini_model"
    private const val KEY_VOICE = "voice_enabled"
    private const val KEY_VOICE_NAME = "tts_voice_name"
    private const val KEY_RATE = "tts_rate"
    private const val KEY_PITCH = "tts_pitch"
    private const val KEY_PRESET = "model_preset"
    private const val KEY_TIMINGS = "show_timings"
    private const val KEY_ROBOT = "robot_effect"
    private const val KEY_ROBOT_INTENSITY = "robot_intensity"
    private const val KEY_LORE = "lore_enabled"
    private const val KEY_LORE_INTERVAL = "lore_interval_min"
    private const val KEY_LORE_RECENT = "lore_recent_titles"
    private const val KEY_SUBS = "subtitles_enabled"
    private const val KEY_SUBS_SIZE = "subtitles_size_sp"
    private const val KEY_PTT = "bubble_push_to_talk"
    private const val KEY_HIDE_MODE = "bubble_hide_mode"

    const val PRESET_FAST = "fast"
    const val PRESET_BALANCED = "balanced"
    const val PRESET_CUSTOM = "custom"

    const val RATE_DEFAULT = 1.0f
    const val PITCH_DEFAULT = 1.0f
    const val TTS_MIN = 0.7f
    const val TTS_MAX = 1.5f
    const val ROBOT_INTENSITY_DEFAULT = 60

    /** Tamaños de subtítulo (sp): chico, mediano, grande, enorme. */
    val SUBS_SIZES = listOf(14, 18, 22, 28)
    const val SUBS_SIZE_DEFAULT = 18

    /** Cómo se esconde la burbuja: «fantasma» (casi invisible en el lugar) o «pestaña» (pegada al borde). */
    const val HIDE_GHOST = "ghost"
    const val HIDE_TAB = "tab"

    /** Opciones de intervalo de la «Charla de Ordis», en minutos. */
    val LORE_INTERVALS = listOf(2, 5, 10, 15)
    const val LORE_INTERVAL_DEFAULT = 5
    private const val LORE_RECENT_MAX = 40

    fun apiKey(ctx: Context): String =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_API, "")?.trim().orEmpty()

    fun setApiKey(ctx: Context, value: String) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_API, value.trim()).apply()
    }

    /**
     * Preset de modelo: "fast" (gemini-flash-lite-latest, predeterminado), "balanced" (gemini-flash-latest)
     * o "custom" (lo que escribió el Operador). Migración desde v0.2.x: sin modelo guardado → rápido;
     * gemini-flash-latest escrito a mano → equilibrado; cualquier otro → personalizado.
     */
    fun modelPreset(ctx: Context): String {
        val sp = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        sp.getString(KEY_PRESET, null)?.let { return it }
        val saved = sp.getString(KEY_MODEL, "")?.trim().orEmpty()
        return when {
            saved.isEmpty() -> PRESET_FAST
            saved == GeminiClient.BALANCED_MODEL -> PRESET_BALANCED
            else -> PRESET_CUSTOM
        }
    }

    fun setModelPreset(ctx: Context, value: String) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_PRESET, value).apply()
    }

    /** Modelo personalizado escrito a mano ("" = ninguno). */
    fun customModel(ctx: Context): String =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_MODEL, "")?.trim().orEmpty()

    /** Modelo efectivo según el preset. */
    fun model(ctx: Context): String = when (modelPreset(ctx)) {
        PRESET_BALANCED -> GeminiClient.BALANCED_MODEL
        PRESET_CUSTOM -> customModel(ctx).ifBlank { GeminiClient.DEFAULT_MODEL }
        else -> GeminiClient.FAST_MODEL
    }

    fun setModel(ctx: Context, value: String) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_MODEL, cleanModel(value)).apply()
    }

    /** Mostrar la línea de tiempos (⏱) debajo de cada respuesta; por ahora sí por defecto. */
    fun showTimings(ctx: Context): Boolean =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_TIMINGS, true)

    fun setShowTimings(ctx: Context, value: Boolean) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY_TIMINGS, value).apply()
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

    /** «Efecto Ordis (robot)»: voz procesada como cefalón; por defecto sí. */
    fun robotEffect(ctx: Context): Boolean =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_ROBOT, true)

    fun setRobotEffect(ctx: Context, value: Boolean) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY_ROBOT, value).apply()
    }

    /** Intensidad del efecto, 0 a 100 (por defecto 60). */
    fun robotIntensity(ctx: Context): Int =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getInt(KEY_ROBOT_INTENSITY, ROBOT_INTENSITY_DEFAULT).coerceIn(0, 100)

    fun setRobotIntensity(ctx: Context, value: Int) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putInt(KEY_ROBOT_INTENSITY, value.coerceIn(0, 100)).apply()
    }

    /** «Charla de Ordis (lore)»: datos curiosos cada tanto mientras la burbuja está activa; por defecto sí. */
    fun loreEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_LORE, true)

    fun setLoreEnabled(ctx: Context, value: Boolean) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY_LORE, value).apply()
    }

    /** Minutos entre datos (2, 5, 10 o 15; por defecto 5). */
    fun loreIntervalMin(ctx: Context): Int {
        val v = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getInt(KEY_LORE_INTERVAL, LORE_INTERVAL_DEFAULT)
        return if (v in LORE_INTERVALS) v else LORE_INTERVAL_DEFAULT
    }

    fun setLoreIntervalMin(ctx: Context, value: Int) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putInt(KEY_LORE_INTERVAL, if (value in LORE_INTERVALS) value else LORE_INTERVAL_DEFAULT).apply()
    }

    /** Últimos títulos de la wiki usados (más nuevo al final), para no repetir. */
    fun loreRecent(ctx: Context): List<String> =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_LORE_RECENT, "").orEmpty()
            .split('\n').filter { it.isNotBlank() }

    fun addLoreRecent(ctx: Context, title: String) {
        val list = (loreRecent(ctx).filter { it != title } + title).takeLast(LORE_RECENT_MAX)
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_LORE_RECENT, list.joinToString("\n")).apply()
    }

    /** Subtítulos en pantalla mientras Ordis habla; por defecto sí. */
    fun subtitlesEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_SUBS, true)

    fun setSubtitlesEnabled(ctx: Context, value: Boolean) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY_SUBS, value).apply()
    }

    /** Tamaño del texto de los subtítulos en sp (14, 18, 22 o 28; por defecto 18). */
    fun subtitlesSize(ctx: Context): Int {
        val v = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getInt(KEY_SUBS_SIZE, SUBS_SIZE_DEFAULT)
        return if (v in SUBS_SIZES) v else SUBS_SIZE_DEFAULT
    }

    fun setSubtitlesSize(ctx: Context, value: Int) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putInt(KEY_SUBS_SIZE, if (value in SUBS_SIZES) value else SUBS_SIZE_DEFAULT).apply()
    }

    /** Mantener apretada la burbuja para hablarle (sin abrir el panel); por defecto sí. */
    fun pushToTalk(ctx: Context): Boolean =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_PTT, true)

    fun setPushToTalk(ctx: Context, value: Boolean) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY_PTT, value).apply()
    }

    /** Modo de ocultar: [HIDE_GHOST] (por defecto) o [HIDE_TAB]. */
    fun hideMode(ctx: Context): String {
        val v = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_HIDE_MODE, HIDE_GHOST)
        return if (v == HIDE_TAB) HIDE_TAB else HIDE_GHOST
    }

    fun setHideMode(ctx: Context, value: String) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString(KEY_HIDE_MODE, if (value == HIDE_TAB) HIDE_TAB else HIDE_GHOST).apply()
    }

    /** Sólo guarda nombres de modelo válidos (ej. gemini-flash-latest); cualquier otra cosa queda vacía. */
    private fun cleanModel(value: String): String {
        val m = value.trim().lowercase().removePrefix("models/")
        return if (Regex("^gemini[a-z0-9.\\-]*$").matches(m)) m else ""
    }
}
