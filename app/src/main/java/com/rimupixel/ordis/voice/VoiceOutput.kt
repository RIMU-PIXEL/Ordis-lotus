package com.rimupixel.ordis.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.rimupixel.ordis.OrdisText
import com.rimupixel.ordis.Prefs
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap

/**
 * Voz de Ordis con el TextToSpeech del sistema (sin clonar ninguna voz).
 * Usa la voz elegida en la app; si no hay, intenta una voz masculina de Google en español;
 * si tampoco, el idioma es-AR → es-US → es-ES. Velocidad y tono salen de Prefs en cada lectura.
 * Con «Efecto Ordis» activado (Prefs.robotEffect) cada oración pasa por [RobotSpeaker]
 * (síntesis a WAV + DSP + AudioTrack); si eso falla, se usa speak() normal.
 */
class VoiceOutput(context: Context, private val onReady: ((VoiceOutput) -> Unit)? = null) {

    private val appCtx = context.applicationContext
    private var ready = false
    private var pending: String? = null
    /** Nombre de la voz aplicada ahora, para no llamar setVoice en cada lectura. */
    private var appliedVoice: String? = null
    private var appliedPref: String? = null
    /** Esperas de onDone por utteranceId (synthesizeToFile y speak de respaldo del modo robot). */
    private val waiters = ConcurrentHashMap<String, CompletableFuture<Boolean>>()
    @Volatile private var robot: RobotSpeaker? = null
    private val main = Handler(Looper.getMainLooper())
    /** Texto a mostrar por utteranceId (modo normal): se publica como subtítulo cuando empieza a sonar. */
    private val subtitleById = ConcurrentHashMap<String, String>()

    /**
     * Subtítulos: se llama en el hilo principal con la oración que EMPIEZA a sonar,
     * o con null cuando se corta la voz ([stop]). Sincronizado con el audio real (también en modo robot).
     */
    var onSubtitle: ((String?) -> Unit)? = null

    private fun postSubtitle(text: String?) {
        main.post { runCatching { onSubtitle?.invoke(text) } }
    }

    private val tts: TextToSpeech = TextToSpeech(appCtx) { status ->
        if (status == TextToSpeech.SUCCESS) {
            ready = true
            installListener()
            initRobot()
            applySettings()
            val p = pending
            pending = null
            p?.let { speak(it) }
            runCatching { onReady?.invoke(this) }
        } else {
            Log.w(TAG, "TTS no disponible (status=$status)")
        }
    }

    val isReady: Boolean get() = ready

    /** true si Ordis está hablando (o tiene oraciones pendientes), con o sin efecto robot. */
    val isSpeaking: Boolean
        get() = pending != null ||
            robot?.isActive == true ||
            (ready && runCatching { tts.isSpeaking }.getOrDefault(false))

    private fun installListener() {
        runCatching {
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {
                    utteranceId?.let { id -> subtitleById.remove(id)?.let { postSubtitle(it) } }
                }
                override fun onDone(utteranceId: String?) { finish(utteranceId, true) }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) { finish(utteranceId, false) }
                override fun onError(utteranceId: String?, errorCode: Int) { finish(utteranceId, false) }
                override fun onStop(utteranceId: String?, interrupted: Boolean) { finish(utteranceId, false) }
            })
        }
    }

    private fun initRobot() {
        robot = runCatching { RobotSpeaker(appCtx, tts, waiters) { postSubtitle(it) } }
            .onFailure { Log.w(TAG, "Efecto Ordis no disponible", it) }.getOrNull()
    }

    private fun finish(id: String?, ok: Boolean) {
        if (id != null) waiters[id]?.complete(ok)
    }

    /** El modo robot se decide en cada lectura (el switch de la app aplica sin reiniciar la burbuja). */
    private fun robotOrNull(): RobotSpeaker? {
        val r = robot ?: return null
        if (r.broken || !Prefs.robotEffect(appCtx)) return null
        return r
    }

    /** Parte en oraciones para que la primera suene enseguida en modo robot. */
    private fun sentences(text: String): List<String> =
        text.split(Regex("(?<=[.!?\\n…])\\s+")).map { it.trim() }.filter { it.isNotEmpty() }

    /** Voces en español instaladas y usables, ordenadas (locales primero). */
    fun spanishVoices(): List<Voice> {
        if (!ready) return emptyList()
        val all = runCatching { tts.voices?.toList() }.getOrNull().orEmpty()
        return all.filter { isSpanish(it) && isInstalled(it) }
            .sortedWith(compareBy<Voice>({ it.isNetworkConnectionRequired }, { it.locale.toString() }, { it.name }))
    }

    /** Aplica voz, velocidad y tono guardados. Se llama antes de cada lectura (cambios "en vivo"). */
    private fun applySettings() {
        if (!ready) return
        val pref = Prefs.persona(appCtx) + "|" + Prefs.voiceName(appCtx)
        if (pref != appliedPref || appliedVoice == null) {
            appliedPref = pref
            val voices = spanishVoices()
            val target = voices.firstOrNull { it.name == Prefs.voiceName(appCtx) } ?: pickDefault(voices, female = Prefs.isLotus(appCtx))
            val ok = target != null && runCatching { tts.setVoice(target) == TextToSpeech.SUCCESS }.getOrDefault(false)
            if (ok) {
                appliedVoice = target!!.name
            } else {
                fallbackLanguage()
                appliedVoice = runCatching { tts.voice?.name }.getOrNull() ?: "default"
            }
        }
        runCatching { tts.setSpeechRate(Prefs.speechRate(appCtx)) }
        runCatching { tts.setPitch(Prefs.pitch(appCtx)) }
    }

    private fun fallbackLanguage() {
        val candidates = listOf(Locale("es", "AR"), Locale("es", "US"), Locale("es", "ES"), Locale("es"))
        val chosen = candidates.firstOrNull {
            runCatching { tts.isLanguageAvailable(it) >= TextToSpeech.LANG_AVAILABLE }.getOrDefault(false)
        }
        if (chosen != null) runCatching { tts.setLanguage(chosen) }
    }

    /** Lee el texto (limpio de markdown, emojis y con pronunciación corregida). Corta lo que se estaba leyendo. */
    fun speak(raw: String) {
        if (!ready) { pending = raw; return }
        val display = OrdisText.forSpeech(raw)
        if (display.isBlank()) return
        applySettings()
        if (robotOrNull() != null) stop()
        var first = true
        for (s in sentences(display)) {
            if (speakOne(s, raw, flush = first)) first = false
        }
    }

    private var seq = 0

    /**
     * Para el streaming: lee una oración apenas está completa. [flush]=true corta lo anterior
     * (primera oración de una respuesta); si no, se encola detrás (QUEUE_ADD).
     */
    fun speakSentence(raw: String, flush: Boolean) {
        if (!ready) {
            pending = if (flush || pending == null) raw else pending + " " + raw
            return
        }
        val display = OrdisText.forSpeech(raw)
        if (display.isBlank()) return
        if (flush) applySettings()
        if (flush && robotOrNull() != null) stop()
        speakOne(display, raw, flush)
    }

    /**
     * Encola una oración (texto ya limpio para mostrar). Devuelve true si se encoló algo.
     * El subtítulo va sólo con el primer pedazo de la oración.
     */
    private fun speakOne(display: String, raw: String, flush: Boolean): Boolean {
        val max = runCatching { TextToSpeech.getMaxSpeechInputLength() }.getOrDefault(4000).coerceAtMost(3900)
        // Cada oración se parte en sus comas: cada pedazo lleva su subtítulo y una micropausa al final.
        val pieces = chunk(display, max).flatMap { clauses(it) }
            .map { c -> Triple(Pronunciation.forTts(askMarks(c)), c.replace('\n', ' ').trim(), pauseFor(c)) }
            .filter { it.first.isNotBlank() }
        if (pieces.isEmpty()) return false
        val r = robotOrNull()
        if (r != null) {
            pieces.forEach { (tts, sub, pause) -> r.enqueue(tts, raw, sub, pause) }
            return true
        }
        if (flush) subtitleById.clear() // lo encolado antes se corta y nunca empieza
        pieces.forEachIndexed { i, (c, sub, pause) ->
            val mode = if (flush && i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val id = "ordis-s${seq++}"
            subtitleById[id] = sub
            tts.speak(c, mode, null, id)
            if (pause > 0) runCatching { tts.playSilentUtterance(pause.toLong(), TextToSpeech.QUEUE_ADD, "ordis-p${seq++}") }
        }
        return true
    }

    /** Parte en las comas (no las preguntas: se perdería la entonación). Junta pedazos muy cortos. */
    private fun clauses(text: String): List<String> {
        val t = text.trim()
        if (t.endsWith("?") || t.length < 40) return listOf(t)
        val out = mutableListOf<String>()
        val sb = StringBuilder()
        for (p in t.split(Regex("(?<=,)\\s+"))) {
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(p)
            if (sb.length >= MIN_CLAUSE) { out.add(sb.toString()); sb.clear() }
        }
        if (sb.isNotEmpty()) {
            if (out.isNotEmpty() && sb.length < MIN_CLAUSE) out[out.lastIndex] = out.last() + " " + sb else out.add(sb.toString())
        }
        return out
    }

    /** Si una pregunta no trae "¿", se la agrega para que el TTS la entone como pregunta. */
    private fun askMarks(s: String): String {
        val t = s.trim()
        return if (t.endsWith("?") && '¿' !in t) "¿$t" else t
    }

    private fun pauseFor(c: String): Int {
        val last = c.trimEnd().lastOrNull() ?: return 0
        return when (last) {
            ',', ';' -> PAUSE_COMMA_MS
            '.', '!', '?', '…', ':' -> PAUSE_STOP_MS
            else -> PAUSE_COMMA_MS
        }
    }

    fun stop() {
        pending = null
        subtitleById.clear()
        postSubtitle(null)
        robot?.stop()
        if (ready) runCatching { tts.stop() }
    }

    fun shutdown() {
        stop()
        robot?.shutdown()
        robot = null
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

    companion object {
        private const val TAG = "OrdisVoice"
        /** Micropausas pedidas por Ivan: ~200 ms en comas, ~400 ms en puntos. */
        const val PAUSE_COMMA_MS = 200
        const val PAUSE_STOP_MS = 400
        private const val MIN_CLAUSE = 18

        /** Prefijos de voces de Google que suelen ser masculinas (heurística, puede variar por versión). */
        private val LIKELY_MALE = listOf("es-us-x-esd", "es-es-x-eed", "es-es-x-eef")
        /** Suelen ser femeninas: se dejan para el final. */
        private val LIKELY_FEMALE = listOf("es-us-x-sfb", "es-us-x-esc", "es-us-x-esf", "es-es-x-eea", "es-es-x-eec")

        fun isSpanish(v: Voice): Boolean {
            val lang = v.locale?.language?.lowercase().orEmpty()
            return lang == "es" || lang == "spa"
        }

        fun isInstalled(v: Voice): Boolean {
            val f = runCatching { v.features }.getOrNull().orEmpty()
            return TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in f
        }

        /** Voz automática: masculina conocida (local antes que online), si no "male" en el nombre, si no ninguna. */
        fun pickDefault(voices: List<Voice>, female: Boolean = false): Voice? {
            if (female) {
                for (prefix in LIKELY_FEMALE) {
                    val matches = voices.filter { it.name.lowercase().startsWith(prefix) }
                    (matches.firstOrNull { !it.isNetworkConnectionRequired } ?: matches.firstOrNull())?.let { return it }
                }
                val named = voices.filter { it.name.lowercase().contains("female") }
                (named.firstOrNull { !it.isNetworkConnectionRequired } ?: named.firstOrNull())?.let { return it }
                return null
            }
            for (prefix in LIKELY_MALE) {
                val matches = voices.filter { it.name.lowercase().startsWith(prefix) }
                (matches.firstOrNull { !it.isNetworkConnectionRequired } ?: matches.firstOrNull())?.let { return it }
            }
            val named = voices.filter {
                val n = it.name.lowercase()
                n.contains("male") && !n.contains("female")
            }
            (named.firstOrNull { !it.isNetworkConnectionRequired } ?: named.firstOrNull())?.let { return it }
            return null
        }

        fun likelyGender(v: Voice): String? {
            val n = v.name.lowercase()
            return when {
                LIKELY_MALE.any { n.startsWith(it) } || (n.contains("male") && !n.contains("female")) -> "masculina"
                LIKELY_FEMALE.any { n.startsWith(it) } || n.contains("female") -> "femenina"
                else -> null
            }
        }

        /** Etiqueta amigable: "español (Estados Unidos) · es-us-x-esd-local · masculina (online)". */
        fun label(v: Voice): String {
            val loc = v.locale.getDisplayName(Locale("es")).ifBlank { v.locale.toString() }
            val g = likelyGender(v)?.let { " · probable $it" }.orEmpty()
            val online = if (v.isNetworkConnectionRequired) " (online)" else ""
            return "$loc · ${v.name}$g$online"
        }
    }
}
