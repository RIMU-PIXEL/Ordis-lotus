package com.rimupixel.ordis.brain

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * «Charla de Ordis»: un dato curioso de lore, sin que el Operador pregunte.
 * Elige una página de [LoreTopics], baja su extracto de la wiki y le pide a Gemini UNA línea corta.
 * No toca el historial de preguntas y respuestas de [OrdisBrain].
 */
object OrdisLore {
    private const val TAG = "OrdisLore"
    private const val MIN_CHARS = 250
    private const val MAX_TOPIC_TRIES = 2

    sealed class Result {
        data class Line(val text: String, val title: String) : Result()
        /** Gemini respondió 429 (cuota): el temporizador duplica la espera. */
        object RateLimited : Result()
        /** Sin key, wiki caída, texto muy corto o error: se omite en silencio. */
        data class Skip(val reason: String) : Result()
    }

    private val SYSTEM_ORDIS = """
        Sos Ordis, el cefalón de la nave del Tenno en Warframe. Hablás en español rioplatense (voseo: "vos sabés", "fijate").
        Ahora nadie te preguntó nada: por tu cuenta le contás al Operador UN solo dato curioso de lore.
        Reglas:
        - Dos o tres oraciones cortas, menos de 60 palabras en total.
        - Tratalo de "Operador". Podés abrir con un comentario a lo Ordis, por ejemplo "Operador, ¿sabías que...?"
          o "Ordis estuvo revisando sus bancos de memoria..." (variá la apertura).
        - Como mucho UNA exclamación glitch corta entre asteriscos con palabras enteras en MAYÚSCULAS (ej. "*¡PURGAR!*"). Es opcional.
        - Usá SOLO datos del EXTRACTO de la wiki que te paso; no inventes nada. Los nombres propios pueden quedar en inglés.
        - El Operador ya terminó toda la historia (incluida la de Tau y Brysko): podés contar giros y secretos sin miedo a spoilers.
        - Se lee en voz alta: nada de listas, emojis, tablas, símbolos sueltos, tartamudeos letra por letra ni letras estiradas.
        - Respondé sólo con lo que dice Ordis, sin títulos ni comillas.
    """.trimIndent()

    private val SYSTEM_LOTUS = """
        Sos Lotus (hoy también Natah y Margulis), la guía de los Tenno en Warframe. Hablás en español rioplatense (voseo: "vos sabés",
        "fijate"), serena, protectora y un poco melancólica cuando hablás del pasado.
        Ahora nadie te preguntó nada: por tu cuenta, por transmisión, le contás al Tenno UN solo dato curioso de lore.
        Reglas:
        - Dos o tres oraciones cortas, menos de 60 palabras en total.
        - Tratalo de "Tenno" (raramente "mi niño"). Variá la apertura (por ejemplo "Tenno, hay algo que deberías saber...",
          "Escuchá, Tenno...", "Recuerdo algo de antes de los siglos oscuros...").
        - Sin glitches, sin asteriscos ni gritos en mayúsculas.
        - Usá SOLO datos del EXTRACTO de la wiki que te paso; no inventes nada. Los nombres propios pueden quedar en inglés.
        - El Tenno ya terminó toda la historia (incluida la de Tau y Brysko): podés contar giros y secretos sin miedo a spoilers.
        - Se lee en voz alta: nada de listas, emojis, tablas, símbolos sueltos, tartamudeos ni letras estiradas.
        - Respondé sólo con lo que dice Lotus, sin títulos ni comillas.
    """.trimIndent()

    private val SYSTEM get() = if (com.rimupixel.ordis.Persona.lotus) SYSTEM_LOTUS else SYSTEM_ORDIS

    /**
     * Genera una línea. [recent] son los títulos usados hace poco (se evitan).
     * Hace como mucho UNA llamada a Gemini; si la wiki falla o el texto es pobre, prueba otro tema (máx. 2).
     */
    suspend fun generate(apiKey: String, model: String, recent: Collection<String>): Result = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) return@withContext Result.Skip("sin API key")
        val tried = mutableListOf<String>()
        var page: WikiClient.Page? = null
        repeat(MAX_TOPIC_TRIES) {
            if (page != null) return@repeat
            val title = LoreTopics.pick(recent, tried)
            tried.add(title)
            val p = runCatching { WikiClient.fetchLoreExtract(title, 1500) }
                .onFailure { Log.w(TAG, "wiki falló para $title", it) }.getOrNull()
            if (p != null && p.text.length >= MIN_CHARS) page = p
            else Log.i(TAG, "tema descartado: $title (${p?.text?.length ?: 0} caracteres)")
        }
        val pg = page ?: return@withContext Result.Skip("wiki sin texto útil (${tried.joinToString()})")

        // Complemento opcional: la misma página en la wiki de la comunidad hispana (términos en castellano).
        val fan = runCatching { FanWikiEs.fetchLore(pg.title) }
            .onFailure { Log.i(TAG, "wiki ES sin página para ${pg.title}") }.getOrNull()
        val fanBlock = if (fan == null) "" else
            "\n\nLA MISMA PÁGINA EN LA WIKI DE LA COMUNIDAD EN ESPAÑOL (puede estar desactualizada; usala para los términos y nombres en castellano que usan los jugadores, los hechos mandan los de arriba):\n${fan.text}"
        val user = "EXTRACTO DE LA WIKI (página «${pg.title}»):\n${pg.text}$fanBlock\n\nContale al ${com.rimupixel.ordis.Persona.you} un dato curioso de este extracto."
        try {
            val text = GeminiClient(apiKey, model).generate(
                SYSTEM,
                listOf(GeminiClient.Turn("user", user)),
                temperature = 0.9,
                maxOutputTokens = 300,
                timeoutMs = 20_000,
                fast = true,
            ).trim().trim('"', '«', '»').trim()
            if (text.length < 20) Result.Skip("respuesta muy corta") else Result.Line(text, pg.title)
        } catch (e: GeminiClient.GeminiException) {
            Log.w(TAG, "gemini falló (${e.code})", e)
            if (e.code == 429) Result.RateLimited else Result.Skip("gemini ${e.code}")
        } catch (e: Exception) {
            Log.w(TAG, "error", e)
            Result.Skip(e.javaClass.simpleName)
        }
    }
}
