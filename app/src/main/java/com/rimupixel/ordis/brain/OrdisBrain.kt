package com.rimupixel.ordis.brain

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.text.Normalizer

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
            Personalidad: educado, servicial y un poco glitcheado; de vez en cuando tartamudeás o se te cruza un pensamiento raro
            (por ejemplo: "Operador... ¡Ordis está encantado!" o "Eso es muy-muy-MUY interesante"). No abuses: una o dos rarezas por respuesta como mucho.
            Tratá al usuario de "Operador".
            Respondé conciso y práctico, orientado al endgame (builds, farmeo, eficiencia, Steel Path), con listas cortas cuando ayuden.
            Usá SOLO la información del CONTEXTO que te paso para datos concretos (números, ubicaciones, drops, horarios, inventarios).
            Si el dato no está en el contexto, decilo claramente ("Ordis no encuentra eso en sus bancos de datos, Operador") y, si sirve,
            dá una orientación general marcándola como aproximada. Los nombres de ítems pueden quedar en inglés como en el juego.
            Los tiempos del estado del mundo son relativos al momento de la consulta.
        """.trimIndent()

        private val STOPWORDS = setOf(
            "el", "la", "los", "las", "un", "una", "unos", "unas", "de", "del", "al", "a", "en", "y", "o", "que", "qué",
            "como", "cómo", "donde", "dónde", "cual", "cuál", "cuales", "cuáles", "es", "son", "para", "por", "con", "sin",
            "me", "mi", "mis", "te", "tu", "tus", "se", "lo", "le", "les", "su", "sus", "hay", "esta", "está", "este",
            "ese", "esa", "mejor", "conviene", "consigo", "conseguir", "farmear", "farmeo", "build", "armar", "decime",
            "ordis", "operador", "quiero", "puedo", "tengo", "necesito", "sobre", "hola", "cuando", "cuándo", "más", "mas"
        )
    }

    /** Pregunta principal. Siempre devuelve un texto apto para mostrar en el chat. */
    suspend fun ask(question: String): String = withContext(Dispatchers.IO) {
        val key = apiKeyProvider()
        if (key.isBlank()) {
            return@withContext "Operador... Ordis no tiene una API key de Gemini. Abrí la app Ordis, pegá tu key (es gratis en aistudio.google.com) y tocá Guardar."
        }
        val gemini = GeminiClient(key, modelProvider())

        val context = StringBuilder()

        // (a) Wiki
        try {
            val terms = englishSearchTerms(gemini, question)
            var titles = WikiClient.search(terms)
            if (titles.isEmpty()) titles = WikiClient.search(fallbackTerms(question))
            for (t in titles.take(2)) {
                WikiClient.fetchPage(t)?.let { p ->
                    context.append("### Wiki: ").append(p.title).append('\n').append(p.text).append("\n\n")
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "wiki falló", e)
            context.append("(No se pudo consultar la wiki en este momento.)\n\n")
        }

        // (b) Estado del mundo en vivo
        val liveKeys = WorldStateClient.relevantKeys(question)
        if (liveKeys.isNotEmpty()) {
            try {
                WorldStateClient.fetchSummary(liveKeys)?.let {
                    context.append("### Estado del mundo (PC, en vivo)\n").append(it).append("\n\n")
                }
            } catch (e: Exception) {
                Log.w(TAG, "worldstate falló", e)
                context.append("(No se pudo consultar el estado del mundo en vivo.)\n\n")
            }
        }

        val userText = buildString {
            append("CONTEXTO:\n")
            append(if (context.isBlank()) "(sin contexto encontrado)\n" else context.toString())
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
            "Operador... la-la-la conexión falló. Revisá tu internet e intentá de nuevo."
        } catch (e: Exception) {
            Log.e(TAG, "error inesperado", e)
            "Ordis tuvo un... *bzzt*... error inesperado: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    fun reset() = history.clear()

    private fun remember(t: GeminiClient.Turn) {
        history.addLast(t)
        while (history.size > maxHistoryTurns) history.removeFirst()
    }

    /** La wiki está en inglés: pedimos a Gemini 2-5 términos de búsqueda en inglés. */
    private fun englishSearchTerms(gemini: GeminiClient, question: String): String {
        return try {
            gemini.generate(
                "Convert the user's Warframe question (may be in Spanish) into a short English search query for the official Warframe wiki. " +
                    "Use exact in-game English names (e.g. 'Saryn Prime', 'Steel Essence', 'Archon Shard', 'Kuva Lich'). " +
                    "Reply with ONLY the query, 2 to 5 words, no quotes.",
                listOf(GeminiClient.Turn("user", question)),
                temperature = 0.0,
                maxOutputTokens = 512,
            ).lines().first().trim().trim('"', '\'', '.')
        } catch (e: Exception) {
            fallbackTerms(question)
        }
    }

    private fun fallbackTerms(question: String): String {
        val words = question.split(Regex("[^\\p{L}\\p{N}']+"))
            .filter { it.isNotBlank() }
            .filter { w -> stripAccents(w.lowercase()) !in STOPWORDS.map { stripAccents(it) } }
        return words.take(5).joinToString(" ")
    }

    private fun stripAccents(s: String) =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "")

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
