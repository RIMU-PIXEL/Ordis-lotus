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

    private val ORDIS_SELF = Regex("\\bOrdis (está|estuvo|no|necesita|tuvo|todavía|acaba|ya|va|quedó|encontró|puede)\\b")
    private val OPERADOR = Regex("\\bOperador\\b")

    /** Adapta los textos fijos (avisos, errores, carteles) a Lotus. Las respuestas de Gemini ya vienen con su estilo. */
    fun adapt(text: String): String {
        if (!lotus) return text
        return text.replace(ORDIS_SELF) { "Lotus ${it.groupValues[1]}" }
            .replace(OPERADOR, "Tenno")
            .replace("*bzzt*", "")
            .replace(Regex("\\.\\.\\.\\s*\\*[^*]+\\*"), "...")
            .replace("…  ", "… ").trimEnd()
    }
}
