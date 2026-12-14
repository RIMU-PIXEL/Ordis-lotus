package com.rimupixel.ordis

import android.content.Context

/**
 * Personalidad activa: Ordis (cefalón glitcheado) o Lotus (guía serena del Tenno).
 * Mismas funciones; cambian el nombre, el trato, los textos fijos, el prompt y la voz (ver Prefs.pk).
 */
object Persona {
    @Volatile var lotus = false
        private set

    fun load(ctx: Context): Boolean { lotus = Prefs.isLotus(ctx); return lotus }

    val name get() = if (lotus) "Lotus" else "Ordis"
    val header get() = if (lotus) "LOTUS" else "ORDIS"
    /** Cómo trata al jugador. */
    val you get() = if (lotus) "Tenno" else "Operador"

    private val LOTUS_GREETINGS = listOf(
        "Tenno. Te guiaré, como siempre lo hice. ¿Qué necesitás saber?",
        "Te escucho, Tenno. ¿Cuál es el objetivo?",
        "Tenno, estoy con vos. ¿Qué necesitás?",
        "Bienvenido, Tenno. ¿En qué te ayudo hoy?",
    )
    val greeting get() = if (lotus) LOTUS_GREETINGS.random() else "¡Operador! Ordis está encantado de verte. ¿Qué necesitás saber?"
    val thinking get() = if (lotus) "Lotus está pensando…" else "Ordis está pensando… *bzzt*"
    val looking get() = if (lotus) "Lotus está mirando…" else "Ordis está mirando… *bzzt*"
    val hint get() = "Preguntale a $name…"
    val sample get() = if (lotus) "Tenno, soy Lotus. Te guiaré, como siempre lo hice. Buena suerte." else "Operador, Ordis está listo. Todos los sistemas del Orbiter funcionan."

    /** «Ordis + verbo» de los textos fijos → primera persona de Lotus (así casi nunca dice su propio nombre). */
    private val FIRST_PERSON: List<Pair<String, String>> = listOf(
        "no pudo" to "no pude", "no puede" to "no puedo", "no tiene" to "no tengo", "no encontró" to "no encontré",
        "todavía está" to "todavía estoy", "ya está" to "ya estoy", "está" to "estoy", "estuvo" to "estuve",
        "necesita" to "necesito", "tuvo" to "tuve", "acaba" to "acabo", "va" to "voy", "quedó" to "quedé",
        "encontró" to "encontré", "puede" to "puedo",
    )
    private val ORDIS_SELF = Regex("\\bOrdis (" + FIRST_PERSON.joinToString("|") { Regex.escape(it.first) } + ")\\b")
    private val OPERADOR = Regex("\\bOperador\\b")
    private val VOCATIVES = listOf("Tenno", "Tenno", "Tenno", "mi niño", "mi guerrero")

    /** Adapta los textos fijos (avisos, errores, carteles) a Lotus. Las respuestas de Gemini ya vienen con su estilo. */
    fun adapt(text: String): String {
        if (!lotus) return text
        val first = FIRST_PERSON.toMap()
        return text.replace(ORDIS_SELF) { m ->
            val v = first[m.groupValues[1]] ?: m.groupValues[1]
            val atStart = m.range.first == 0 || text.substring(0, m.range.first).trimEnd().let { it.isEmpty() || it.last() in ".!?…" }
            if (atStart) v.replaceFirstChar { it.uppercase() } else v
        }
            .replace(OPERADOR) { m ->
                val voc = VOCATIVES.random()
                if (m.range.first == 0) voc.replaceFirstChar { it.uppercase() } else voc
            }
            .replace("*bzzt*", "")
            .replace(Regex("\\.\\.\\.\\s*\\*[^*]+\\*"), "...")
            .replace("…  ", "… ").trimEnd()
    }
}
