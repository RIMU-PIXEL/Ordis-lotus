package com.rimupixel.ordis

import android.content.Context
import com.rimupixel.ordis.brain.GeminiClient

/** Preferencias locales. La API key vive sólo en el teléfono, cifrada con el Android Keystore. */
object Prefs {
    private const val FILE = "ordis_prefs"
    private const val KEY_API = "gemini_api_key"
    private const val KEY_MODEL = "gemini_model"
    private const val KEY_VOICE = "voice_enabled"
    private const val KEY_PERSONA = "persona"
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
    private const val KEY_LIVE = "live_alerts_enabled"
    private const val KEY_LIVE_TYPE = "live_type_"
    private const val KEY_LIVE_SEEN = "live_seen"
    private const val KEY_RESET = "reset_reminder_enabled"
    private const val KEY_RESET_HOURS = "reset_reminder_hours"
    private const val KEY_RESET_LAST = "reset_reminder_last"

    const val PRESET_FAST = "fast"
    const val PRESET_BALANCED = "balanced"
    const val PRESET_CUSTOM = "custom"

    const val RATE_DEFAULT = 1.0f
    const val PITCH_DEFAULT = 1.0f
    const val TTS_MIN = 0.7f
    const val TTS_MAX = 1.5f
    /** El tono puede bajar más que la velocidad (voces más graves, por ejemplo para Lotus). */
    const val PITCH_MIN = 0.5f
    const val ROBOT_INTENSITY_DEFAULT = 60

    /** Tamaños de subtítulo (sp): chico, mediano, grande, enorme. */
    val SUBS_SIZES = listOf(14, 18, 22, 28)
    const val SUBS_SIZE_DEFAULT = 18

    /** Cómo se esconde la burbuja: «fantasma» (casi invisible en el lugar) o «pestaña» (pegada al borde). */
    const val HIDE_GHOST = "ghost"
    const val HIDE_TAB = "tab"

    /** Tipos de «Avisos en vivo» que vienen prendidos (las fisuras de Acero no: aparecen muy seguido). */
    val LIVE_TYPES_DEFAULT_OFF = setOf(com.rimupixel.ordis.brain.WorldWatch.SP_FISSURES)
    val RESET_HOURS = listOf(1, 2, 4)
    const val RESET_HOURS_DEFAULT = 2

    /** Opciones de intervalo de la «Charla de Ordis», en minutos. */
    val LORE_INTERVALS = listOf(2, 5, 10, 15)
    const val LORE_INTERVAL_DEFAULT = 5
    private const val LORE_RECENT_MAX = 40

    /** Copia en memoria de la key ya descifrada (se pide en cada pregunta). */
    @Volatile private var apiKeyCache: String? = null

    /**
     * La key se guarda cifrada con el Android Keystore ([SecretBox]). Una key vieja en texto plano
     * se cifra sola la primera vez que se lee.
     */
    fun apiKey(ctx: Context): String {
        apiKeyCache?.let { return it }
        val sp = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val stored = sp.getString(KEY_API, "")?.trim().orEmpty()
        val plain = when {
            stored.isEmpty() -> ""
            SecretBox.isEncrypted(stored) -> SecretBox.decrypt(stored) ?: return ""
            else -> {
                SecretBox.encrypt(stored)?.let { sp.edit().putString(KEY_API, it).apply() }
                stored
            }
        }
        apiKeyCache = plain
        return plain
    }

    fun setApiKey(ctx: Context, value: String) {
        val v = value.trim()
        val stored = if (v.isEmpty()) "" else SecretBox.encrypt(v) ?: v
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_API, stored).apply()
        apiKeyCache = v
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

    /** Personalidad: "ordis" (por defecto) o "lotus". Voz, velocidad, tono y efecto se guardan aparte para cada una. */
    fun persona(ctx: Context): String =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_PERSONA, "ordis").orEmpty().ifBlank { "ordis" }

    fun setPersona(ctx: Context, value: String) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_PERSONA, value).apply()
    }

    fun isLotus(ctx: Context): Boolean = persona(ctx) == "lotus"

    /** Clave de voz propia de la personalidad activa (Ordis usa las de siempre). */
    private fun pk(ctx: Context, key: String) = if (isLotus(ctx)) "lotus_$key" else key

    /** Voz de Ordis (TTS) activada; por defecto sí. */
    fun voiceEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_VOICE, true)

    fun setVoiceEnabled(ctx: Context, value: Boolean) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY_VOICE, value).apply()
    }

    /** Nombre de la voz TTS elegida ("" = automática). */
    fun voiceName(ctx: Context): String =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(pk(ctx, KEY_VOICE_NAME), "").orEmpty()

    fun setVoiceName(ctx: Context, value: String) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(pk(ctx, KEY_VOICE_NAME), value).apply()
    }

    fun speechRate(ctx: Context): Float =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getFloat(pk(ctx, KEY_RATE), RATE_DEFAULT).coerceIn(TTS_MIN, TTS_MAX)

    fun setSpeechRate(ctx: Context, value: Float) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putFloat(pk(ctx, KEY_RATE), value.coerceIn(TTS_MIN, TTS_MAX)).apply()
    }

    fun pitch(ctx: Context): Float =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getFloat(pk(ctx, KEY_PITCH), PITCH_DEFAULT).coerceIn(PITCH_MIN, TTS_MAX)

    fun setPitch(ctx: Context, value: Float) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putFloat(pk(ctx, KEY_PITCH), value.coerceIn(PITCH_MIN, TTS_MAX)).apply()
    }

    /** «Efecto Ordis (robot)»: voz procesada como cefalón; por defecto sí. */
    fun robotEffect(ctx: Context): Boolean =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(pk(ctx, KEY_ROBOT), !isLotus(ctx))

    fun setRobotEffect(ctx: Context, value: Boolean) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(pk(ctx, KEY_ROBOT), value).apply()
    }

    /** Intensidad del efecto, 0 a 100 (por defecto 60). */
    fun robotIntensity(ctx: Context): Int =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getInt(pk(ctx, KEY_ROBOT_INTENSITY), ROBOT_INTENSITY_DEFAULT).coerceIn(0, 100)

    fun setRobotIntensity(ctx: Context, value: Int) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putInt(pk(ctx, KEY_ROBOT_INTENSITY), value.coerceIn(0, 100)).apply()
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

    /** «Avisos en vivo» (Baro, alertas, invasiones, Teshin...): interruptor general; por defecto sí. */
    fun liveEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_LIVE, true)

    fun setLiveEnabled(ctx: Context, value: Boolean) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY_LIVE, value).apply()
    }

    fun liveType(ctx: Context, type: String): Boolean =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_LIVE_TYPE + type, type !in LIVE_TYPES_DEFAULT_OFF)

    fun setLiveType(ctx: Context, type: String, value: Boolean) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY_LIVE_TYPE + type, value).apply()
    }

    /** Avisos ya vistos: clave -> vencimiento (epoch ms). Vacío = nunca se revisó. */
    fun liveSeen(ctx: Context): MutableMap<String, Long> {
        val raw = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_LIVE_SEEN, null) ?: return mutableMapOf()
        return runCatching {
            val o = org.json.JSONObject(raw)
            o.keys().asSequence().associateWith { o.optLong(it) }.toMutableMap()
        }.getOrDefault(mutableMapOf())
    }

    fun setLiveSeen(ctx: Context, seen: Map<String, Long>) {
        val o = org.json.JSONObject()
        seen.entries.sortedByDescending { it.value }.take(400).forEach { o.put(it.key, it.value) }
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY_LIVE_SEEN, o.toString()).apply()
    }

    fun hasLiveSeen(ctx: Context): Boolean =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).contains(KEY_LIVE_SEEN)

    /** Recordatorio del reinicio diario; por defecto sí, cada 2 h. */
    fun resetReminder(ctx: Context): Boolean =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getBoolean(KEY_RESET, true)

    fun setResetReminder(ctx: Context, value: Boolean) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putBoolean(KEY_RESET, value).apply()
    }

    fun resetHours(ctx: Context): Int {
        val v = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getInt(KEY_RESET_HOURS, RESET_HOURS_DEFAULT)
        return if (v in RESET_HOURS) v else RESET_HOURS_DEFAULT
    }

    fun setResetHours(ctx: Context, value: Int) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putInt(KEY_RESET_HOURS, if (value in RESET_HOURS) value else RESET_HOURS_DEFAULT).apply()
    }

    /** Último recordatorio dicho (epoch ms), así no se repite al reabrir la burbuja. */
    fun resetLast(ctx: Context): Long =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getLong(KEY_RESET_LAST, 0L)

    fun setResetLast(ctx: Context, value: Long) {
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putLong(KEY_RESET_LAST, value).apply()
    }

    /** Sólo guarda nombres de modelo válidos (ej. gemini-flash-latest); cualquier otra cosa queda vacía. */
    private fun cleanModel(value: String): String {
        val m = value.trim().lowercase().removePrefix("models/")
        return if (Regex("^gemini[a-z0-9.\\-]*$").matches(m)) m else ""
    }
}
