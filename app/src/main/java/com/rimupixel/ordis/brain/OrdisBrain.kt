package com.rimupixel.ordis.brain

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * Cerebro de Ordis: junta contexto de la wiki y del estado del mundo, y le pregunta a Gemini.
 */
class OrdisBrain(private val apiKeyProvider: () -> String, private val modelProvider: () -> String) {

    private val history = ArrayDeque<GeminiClient.Turn>()
    private val maxHistoryTurns = 6

    companion object {
        private const val TAG = "OrdisBrain"

        val SYSTEM_INSTRUCTION = """
            Sos Ordis, el cefalón de la nave del Tenno en Warframe. Hablás en español rioplatense (voseo: "vos tenés", "fijate", "andá").
            Personalidad: educado, servicial y un poco glitcheado; de vez en cuando se te cruza un pensamiento violento o raro, escrito
            como una exclamación corta entre asteriscos con palabras enteras en mayúsculas (por ejemplo: "*¡PURGAR!*", "*¡HACELOS PEDAZOS!*",
            "*¡QUE ARDAN!*") o una frase como "Operador, ¡Ordis está encantado!". No abuses: una o dos rarezas por respuesta como mucho.
            Tus respuestas se leen en voz alta: NUNCA escribas tartamudeos letra por letra ni sílabas con guiones ("s-s-sistemas",
            "muy-muy-muy"), ni letras estiradas ("listooo"), ni símbolos sueltos (#, /, |, ~). Escribí "por ciento" o "%" junto al número.
            Tratá al usuario de "Operador".
            Respondé conciso y práctico, orientado al endgame (builds, farmeo, eficiencia, Steel Path), con listas cortas cuando ayuden.
            Usá SOLO la información del CONTEXTO que te paso para datos concretos (números, ubicaciones, drops, horarios, inventarios).
            Si el dato no está en el contexto, decilo claramente ("Ordis no encuentra eso en sus bancos de datos, Operador") y, si sirve,
            dá una orientación general marcándola como aproximada. Los nombres de ítems pueden quedar en inglés como en el juego.
            Los tiempos del estado del mundo son relativos al momento de la consulta.
            Sé breve (idealmente menos de 120 palabras): tus respuestas se leen en voz alta mientras el Operador juega. No uses emojis ni tablas.
        """.trimIndent()
    }

    /** Pregunta principal. Siempre devuelve un texto apto para mostrar en el chat. */
    suspend fun ask(question: String): String = withContext(Dispatchers.IO) {
        val key = apiKeyProvider()
        if (key.isBlank()) {
            return@withContext "Operador... Ordis no tiene una API key de Gemini. Abrí la app Ordis, pegá tu key (es gratis en aistudio.google.com) y tocá Guardar."
        }
        val gemini = GeminiClient(key, modelProvider())
        val liveKeys = WorldStateClient.relevantKeys(question)

        // Wiki y estado del mundo en paralelo.
        val (wiki, live) = coroutineScope {
            val w = async { wikiContext(gemini, question, allowTranslate = liveKeys.isEmpty()) }
            val l = async { liveContext(liveKeys) }
            w.await() to l.await()
        }
        val context = wiki + live

        val userText = buildString {
            append("CONTEXTO:\n")
            append(if (context.isBlank()) "(sin contexto encontrado)\n" else context)
            append("\nPREGUNTA DEL OPERADOR:\n").append(question)
        }

        val turns = history.toList() + GeminiClient.Turn("user", userText)
        try {
            val answer = gemini.generate(SYSTEM_INSTRUCTION, turns)
            // Guardamos la pregunta sin el contexto para no inflar el historial.
            remember(GeminiClient.Turn("user", question))
            remember(GeminiClient.Turn("model", answer))
            answer
        } catch (e: GeminiClient.GeminiException) {
            Log.w(TAG, "gemini falló", e)
            friendlyGeminiError(e)
        } catch (e: IOException) {
            "Operador... *¡CONEXIÓN PERDIDA!* La conexión falló. Revisá tu internet e intentá de nuevo."
        } catch (e: Exception) {
            Log.e(TAG, "error inesperado", e)
            "Ordis tuvo un... *bzzt*... error inesperado: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /**
     * Busca en la wiki con las palabras del Operador (+ glosario). Sólo si no aparece nada,
     * y la pregunta no es de datos en vivo, pide a Gemini una traducción con timeout corto.
     */
    private suspend fun wikiContext(gemini: GeminiClient, question: String, allowTranslate: Boolean): String {
        return try {
            val q = SearchTerms.build(question)
            if (q.full.isBlank()) return ""
            var titles = WikiClient.search(q.full)
            if (titles.isEmpty() && q.glossary.isNotBlank() && q.glossary != q.full) {
                titles = WikiClient.search(q.glossary)
            }
            if (titles.isEmpty() && allowTranslate) {
                val t = englishSearchTerms(gemini, question)
                if (t.isNotBlank() && !t.equals(q.full, ignoreCase = true)) titles = WikiClient.search(t)
            }
            val pages = coroutineScope {
                titles.take(2).mapIndexed { i, t ->
                    async { runCatching { WikiClient.fetchPage(t, if (i == 0) 2500 else 1200) }.getOrNull() }
                }.awaitAll()
            }.filterNotNull()
            buildString {
                for (p in pages) append("### Wiki: ").append(p.title).append('\n').append(p.text).append("\n\n")
            }
        } catch (e: Exception) {
            Log.w(TAG, "wiki falló", e)
            "(No se pudo consultar la wiki en este momento.)\n\n"
        }
    }

    private fun liveContext(keys: Set<String>): String {
        if (keys.isEmpty()) return ""
        return try {
            WorldStateClient.fetchSummary(keys)?.let { "### Estado del mundo (PC, en vivo)\n$it\n\n" }.orEmpty()
        } catch (e: Exception) {
            Log.w(TAG, "worldstate falló", e)
            "(No se pudo consultar el estado del mundo en vivo.)\n\n"
        }
    }

    fun reset() = history.clear()

    private fun remember(t: GeminiClient.Turn) {
        history.addLast(t)
        while (history.size > maxHistoryTurns) history.removeFirst()
    }

    /** Respaldo: pedimos a Gemini 2-5 términos de búsqueda en inglés (timeout corto). */
    private fun englishSearchTerms(gemini: GeminiClient, question: String): String {
        return try {
            gemini.generate(
                "Convert the user's Warframe question (may be in Spanish) into a short English search query for the official Warframe wiki. " +
                    "Use exact in-game English names (e.g. 'Saryn Prime', 'Steel Essence', 'Archon Shard', 'Kuva Lich'). " +
                    "Reply with ONLY the query, 2 to 5 words, no quotes.",
                listOf(GeminiClient.Turn("user", question)),
                temperature = 0.0,
                maxOutputTokens = 512,
                timeoutMs = 5000,
            ).lines().first().trim().trim('"', '\'', '.')
        } catch (e: Exception) {
            Log.w(TAG, "traducción falló", e)
            ""
        }
    }

    private fun friendlyGeminiError(e: GeminiClient.GeminiException): String = when {
        e.code == 400 && (e.message?.contains("API key", ignoreCase = true) == true ||
            e.message?.contains("API_KEY", ignoreCase = true) == true) ->
            "Operador, la API key de Gemini parece inválida. Revisala en la app Ordis."
        e.code == 403 -> "Gemini rechazó la key (403). ¿Está habilitada la API en tu cuenta de AI Studio?"
        e.code == 404 -> "El modelo de Gemini configurado no existe o fue retirado. Probá otro modelo en la app (por ejemplo, el más nuevo 'flash')."
        e.code == 429 -> "Ordis... está... saturado. Se alcanzó el límite gratuito de Gemini; esperá un minuto y volvé a preguntar."
        e.code >= 500 -> "Los servidores de Gemini están teniendo un mal día. Intentá de nuevo en un rato, Operador."
        else -> "Ordis no pudo obtener respuesta de Gemini: ${e.message}"
    }
}
